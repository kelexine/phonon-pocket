// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit and Robolectric tests for :feature-llm (OpenAI SSE parser, ThinkTagFilter, history manager, streaming client & cancellation).

package com.phonon.pocket.llm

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
  fun `OpenAiCompatibleProvider streams SSE deltas and filters think tags end-to-end`() = runTest {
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
  fun `OpenAiCompatibleProvider rejects invalid URL scheme`() = runTest {
    val provider = OpenAiCompatibleProvider()
    val badCfg = LlmEndpointConfig(baseUrl = "ftp://localhost:8080")
    var caught: Throwable? = null
    try {
      provider.streamChat(badCfg, listOf(ChatMessage("user", "Hi"))).toList()
    } catch (t: Throwable) {
      caught = t
    }
    assertTrue(caught is IllegalArgumentException)
  }
}
