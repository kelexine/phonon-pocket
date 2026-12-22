// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit and Robolectric tests for :feature-llm (provider allowlists, loopback validation, OpenAI/Anthropic SSE, ThinkTagFilter, history).

package dev.kelexine.llm

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LlmProviderTest {

  @Test
  fun `LlmEndpointValidator enforces locked cloud hosts and HTTPS`() {
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.OPENAI, "https://api.openai.com/v1/chat/completions").isSuccess)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.ANTHROPIC, "https://api.anthropic.com/v1/messages").isSuccess)
    assertTrue(
      LlmEndpointValidator.validate(
        LlmProviderType.GEMINI,
        "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
      ).isSuccess,
    )
    assertTrue(
      LlmEndpointValidator.validate(
        LlmProviderType.NVIDIA_NIM,
        "https://integrate.api.nvidia.com/v1/chat/completions",
      ).isSuccess,
    )
    assertTrue(
      LlmEndpointValidator.validate(
        LlmProviderType.NVIDIA_NIM,
        "http://integrate.api.nvidia.com/v1/chat/completions",
      ).isFailure,
    )

    assertTrue(LlmEndpointValidator.validate(LlmProviderType.OPENAI, "http://api.openai.com/v1/chat/completions").isFailure)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.OPENAI, "https://evil.example.com/v1/chat/completions").isFailure)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.ANTHROPIC, "https://api.openai.com/v1/messages").isFailure)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.GEMINI, "https://user:pass@generativelanguage.googleapis.com/v1beta").isFailure)
  }

  @Test
  fun `LlmEndpointValidator restricts LOCAL strictly to loopback and blocks 0_0_0_0`() {
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "http://127.0.0.1:8080/v1/chat/completions").isSuccess)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "http://localhost:11434/v1/chat/completions").isSuccess)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "http://[::1]:8080/v1/chat/completions").isSuccess)

    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "http://0.0.0.0:8080/v1/chat/completions").isFailure)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "http://[::]:8080/v1/chat/completions").isFailure)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "http://192.168.1.10:8080/v1/chat/completions").isFailure)
    assertTrue(LlmEndpointValidator.validate(LlmProviderType.LOCAL, "https://api.openai.com/v1/chat/completions").isFailure)
  }

  @Test
  fun `OpenAiSseParser handles delta, DONE, keepalive comments, and malformed JSON`() {
    val delta = OpenAiSseParser.parseLine("""data: {"choices":[{"delta":{"content":"Hello"}}]}""")
    assertEquals(OpenAiSseParser.ParsedLine.Delta("Hello"), delta)
    assertEquals(OpenAiSseParser.ParsedLine.Done, OpenAiSseParser.parseLine("data: [DONE]"))
    assertEquals(OpenAiSseParser.ParsedLine.Ignore, OpenAiSseParser.parseLine(": keep-alive"))
    assertEquals(OpenAiSseParser.ParsedLine.Ignore, OpenAiSseParser.parseLine("data: {broken"))
    assertEquals(
      OpenAiSseParser.ParsedLine.Ignore,
      OpenAiSseParser.parseLine("""data: {"choices":[{"delta":{"role":"assistant"}}]}"""),
    )
  }

  @Test
  fun `AnthropicSseParser handles text deltas and message_stop`() {
    val delta = AnthropicSseParser.parseLine(
      """data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hi!"}}""",
    )
    assertEquals(OpenAiSseParser.ParsedLine.Delta("Hi!"), delta)
    assertEquals(OpenAiSseParser.ParsedLine.Done, AnthropicSseParser.parseLine("""data: {"type":"message_stop"}"""))
    assertEquals(OpenAiSseParser.ParsedLine.Ignore, AnthropicSseParser.parseLine("""data: {"type":"ping"}"""))
  }

  @Test
  fun `ThinkTagFilter separates reasoning spans even when tags split across token boundaries`() {
    val filter = ThinkTagFilter()
    val chunks = listOf("Hi <th", "ink>plan ", "carefully</th", "ink> world!")
    val emitted = mutableListOf<LlmStreamEvent.TokenDelta>()
    for (c in chunks) {
      emitted.addAll(filter.push(c))
    }
    emitted.addAll(filter.finish())

    val visible = emitted.filter { !it.isReasoning }.joinToString("") { it.text }
    val reasoning = emitted.filter { it.isReasoning }.joinToString("") { it.text }
    assertEquals("Hi  world!", visible)
    assertEquals("plan carefully", reasoning)
  }

  @Test
  fun `ConversationHistoryManager preserves system prompt, bounds size, and drops dangling user on failure`() {
    val history = mutableListOf(
      ChatMessage("system", "be brief"),
      ChatMessage("user", "u1"),
      ChatMessage("assistant", "a1"),
      ChatMessage("user", "u2"),
      ChatMessage("assistant", "a2"),
      ChatMessage("user", "u3"),
    )
    ConversationHistoryManager.trimHistory(history, maxMessages = 3)
    assertEquals("system", history.first().role)
    assertEquals("user", history[1].role)

    ConversationHistoryManager.recordTurnOutcome(history, assistantReply = null, failed = true)
    assertTrue("Dangling user turn should be removed on failure", history.last().role != "user")
  }

  @Test
  fun `OpenAiCompatibleProvider streams Anthropic SSE with x-api-key header`() = runTest {
    val ssePayload = """
      data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Hello "}}

      data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Claude!"}}

      data: {"type":"message_stop"}
    """.trimIndent()

    var capturedKey: String? = null
    var capturedVersion: String? = null
    val interceptor = Interceptor { chain ->
      capturedKey = chain.request().header("x-api-key")
      capturedVersion = chain.request().header("anthropic-version")
      Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
        .build()
    }

    val provider = OpenAiCompatibleProvider {
      OkHttpClient.Builder().addInterceptor(interceptor).build()
    }
    val cfg = LlmEndpointConfig(
      providerType = LlmProviderType.ANTHROPIC,
      model = "claude-sonnet-5-6",
      apiKey = "sk-ant-test",
    )

    val events = provider.streamChat(cfg, listOf(ChatMessage("system", "be brief"), ChatMessage("user", "Hi"))).toList()
    assertEquals("sk-ant-test", capturedKey)
    assertEquals("2023-06-01", capturedVersion)
    assertEquals("Hello Claude!", events.filterIsInstance<LlmStreamEvent.Completed>().single().fullText)
  }

  @Test
  fun `OpenAiCompatibleProvider streams LOCAL SSE deltas and filters think tags end-to-end`() = runTest {
    val ssePayload = """
      data: {"choices":[{"delta":{"content":"<think>step 1</think>"}}]}

      data: {"choices":[{"delta":{"content":"Hello "}}]}

      data: {"choices":[{"delta":{"content":"Phonon!"}}]}

      data: [DONE]
    """.trimIndent()

    var capturedAuth: String? = null
    val interceptor = Interceptor { chain ->
      capturedAuth = chain.request().header("Authorization")
      Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body(ssePayload.toResponseBody("text/event-stream".toMediaType()))
        .build()
    }

    val provider = OpenAiCompatibleProvider {
      OkHttpClient.Builder().addInterceptor(interceptor).build()
    }
    val cfg = LlmEndpointConfig(
      providerType = LlmProviderType.LOCAL,
      baseUrl = "http://127.0.0.1:8080/v1/chat/completions",
      model = "qwen2.5",
      apiKey = "sk-test-123",
    )

    val events = provider.streamChat(cfg, listOf(ChatMessage("user", "Hi"))).toList()
    assertEquals("Bearer sk-test-123", capturedAuth)

    val reasoning = events.filterIsInstance<LlmStreamEvent.TokenDelta>()
      .filter { it.isReasoning }
      .joinToString("") { it.text }
    val completed = events.filterIsInstance<LlmStreamEvent.Completed>().single()
    assertEquals("step 1", reasoning)
    assertEquals("Hello Phonon!", completed.fullText)
  }

  @Test
  fun `OpenAiCompatibleProvider reuses a shared OkHttpClient across turns and timeout configs`() = runTest {
    var factoryCalls = 0
    val interceptor = Interceptor { chain ->
      Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(200)
        .message("OK")
        .body("data: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType()))
        .build()
    }
    val provider = OpenAiCompatibleProvider {
      factoryCalls++
      OkHttpClient.Builder().addInterceptor(interceptor).build()
    }
    val baseCfg = LlmEndpointConfig(
      providerType = LlmProviderType.LOCAL,
      baseUrl = "http://127.0.0.1:8080/v1/chat/completions",
      model = "qwen2.5",
    )
    provider.streamChat(baseCfg, listOf(ChatMessage("user", "one"))).toList()
    provider.streamChat(baseCfg, listOf(ChatMessage("user", "two"))).toList()
    provider.streamChat(baseCfg.copy(idleTimeoutMs = 5_000L), listOf(ChatMessage("user", "three"))).toList()
    assertEquals(1, factoryCalls)
  }

  @Test
  fun `OpenAiCompatibleProvider rejects invalid URL scheme and wildcard bind`() = runTest {
    val provider = OpenAiCompatibleProvider()
    for (badUrl in listOf("ftp://localhost:8080", "http://0.0.0.0:8080/v1/chat/completions")) {
      val badCfg = LlmEndpointConfig(providerType = LlmProviderType.LOCAL, baseUrl = badUrl)
      var caught: Throwable? = null
      try {
        provider.streamChat(badCfg, listOf(ChatMessage("user", "Hi"))).toList()
      } catch (t: Throwable) {
        caught = t
      }
      assertTrue("Expected IllegalArgumentException for $badUrl", caught is IllegalArgumentException)
    }
  }
}
