// Author: kelexine <https://github.com/kelexine>
// Purpose: Internal LLM providers (OpenAI, Anthropic, Gemini, loopback-only Local), strict host validation, and SSE streaming.

package dev.kelexine.llm

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** Supported internal LLM providers with locked canonical hosts. */
enum class LlmProviderType(
  val id: String,
  val displayName: String,
  val defaultEndpoint: String,
  val allowedHosts: Set<String>,
  val defaultModel: String,
  val requiresHttps: Boolean,
  val requiresApiKey: Boolean,
) {
  OPENAI(
    id = "openai",
    displayName = "OpenAI",
    defaultEndpoint = "https://api.openai.com/v1/chat/completions",
    allowedHosts = setOf("api.openai.com"),
    defaultModel = "gpt-6-luna",
    requiresHttps = true,
    requiresApiKey = true,
  ),
  ANTHROPIC(
    id = "anthropic",
    displayName = "Anthropic",
    defaultEndpoint = "https://api.anthropic.com/v1/messages",
    allowedHosts = setOf("api.anthropic.com"),
    defaultModel = "claude-sonnet-5-6",
    requiresHttps = true,
    requiresApiKey = true,
  ),
  GEMINI(
    id = "gemini",
    displayName = "Gemini",
    defaultEndpoint = "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    allowedHosts = setOf("generativelanguage.googleapis.com"),
    defaultModel = "gemini-4-hydrogen",
    requiresHttps = true,
    requiresApiKey = true,
  ),
  NVIDIA_NIM(
    id = "nvidia-nim",
    displayName = "NVIDIA NIM",
    defaultEndpoint = "https://integrate.api.nvidia.com/v1/chat/completions",
    allowedHosts = setOf("integrate.api.nvidia.com"),
    defaultModel = "nvidia/nemotron-3-nano-30b-a3b",
    requiresHttps = true,
    requiresApiKey = true,
  ),
  LOCAL(
    id = "local",
    displayName = "Local",
    defaultEndpoint = "http://127.0.0.1:8080/v1/chat/completions",
    allowedHosts = setOf("127.0.0.1", "localhost", "::1"),
    defaultModel = "local-model",
    requiresHttps = false,
    requiresApiKey = false,
  );

  companion object {
    fun fromId(id: String?): LlmProviderType =
      entries.firstOrNull { it.id.equals(id?.trim(), ignoreCase = true) } ?: OPENAI
  }
}

/** Strict sans-IO validator ensuring cloud traffic only hits locked provider hosts and local traffic stays on loopback. */
object LlmEndpointValidator {
  private val BLOCKED_WILDCARD_HOSTS = setOf("0.0.0.0", "::", "[::]")

  fun validate(providerType: LlmProviderType, rawUrl: String): Result<String> {
    val trimmed = rawUrl.trim()
    val uri = runCatching { URI(trimmed) }.getOrElse {
      return Result.failure(IllegalArgumentException("Invalid LLM endpoint URL: ${it.message}"))
    }
    val scheme = uri.scheme?.lowercase()
      ?: return Result.failure(IllegalArgumentException("LLM endpoint URL must include a scheme"))
    if (providerType.requiresHttps && scheme != "https") {
      return Result.failure(IllegalArgumentException("${providerType.displayName} endpoint must use https://"))
    }
    if (scheme != "http" && scheme != "https") {
      return Result.failure(IllegalArgumentException("LLM endpoint URL must start with http:// or https://"))
    }
    if (!uri.userInfo.isNullOrEmpty()) {
      return Result.failure(IllegalArgumentException("LLM endpoint URL must not contain embedded credentials"))
    }
    val rawHost = uri.host?.lowercase()?.removeSurrounding("[", "]")
      ?: return Result.failure(IllegalArgumentException("LLM endpoint URL must include a valid host"))
    if (rawHost in BLOCKED_WILDCARD_HOSTS) {
      return Result.failure(IllegalArgumentException("Wildcard host '$rawHost' is blocked; use 127.0.0.1 or localhost"))
    }
    if (rawHost !in providerType.allowedHosts) {
      val allowed = providerType.allowedHosts.joinToString(", ")
      return Result.failure(
        IllegalArgumentException(
          "Host '$rawHost' is not permitted for ${providerType.displayName}; allowed: $allowed",
        ),
      )
    }
    return Result.success(trimmed)
  }

  fun resolvedUrl(config: LlmEndpointConfig): String =
    if (config.providerType == LlmProviderType.LOCAL) {
      config.baseUrl.ifBlank { LlmProviderType.LOCAL.defaultEndpoint }.trim()
    } else {
      config.providerType.defaultEndpoint
    }
}

/** Single turn in an LLM conversation history. */
data class ChatMessage(
  val role: String,
  val content: String,
)

/** Configuration for an internal LLM provider endpoint. Never persist plaintext apiKey in DataStore. */
data class LlmEndpointConfig(
  val providerType: LlmProviderType = LlmProviderType.OPENAI,
  val baseUrl: String = providerType.defaultEndpoint,
  val model: String = providerType.defaultModel,
  val apiKey: String = "",
  val systemPrompt: String = "You are Phonon Pocket, a concise, helpful on-device voice assistant. Respond naturally for speech without markdown clutter.",
  val maxHistoryMessages: Int = 24,
  val idleTimeoutMs: Long = 30_000L,
  val connectTimeoutMs: Long = 10_000L,
) {
  val providerId: String get() = providerType.id
  val displayName: String get() = providerType.displayName
}

/** Events emitted while streaming a completion from an LLM provider. */
sealed interface LlmStreamEvent {
  data class TokenDelta(val text: String, val isReasoning: Boolean = false) : LlmStreamEvent
  data class Completed(val fullText: String) : LlmStreamEvent
}

/** Provider interface for streaming chat completions. */
interface LlmProvider {
  val providerId: String
  fun streamChat(
    config: LlmEndpointConfig,
    messages: List<ChatMessage>,
  ): Flow<LlmStreamEvent>
}

/** Pure SSE parser for OpenAI / Gemini OpenAI-compatible chat completions streams. */
object OpenAiSseParser {
  sealed interface ParsedLine {
    data class Delta(val content: String) : ParsedLine
    data object Done : ParsedLine
    data object Ignore : ParsedLine
  }

  fun parseLine(line: String): ParsedLine {
    if (!line.startsWith("data:")) return ParsedLine.Ignore
    val payload = line.removePrefix("data:").trim()
    if (payload == "[DONE]") return ParsedLine.Done
    return runCatching {
      val json = JSONObject(payload)
      val choices = json.optJSONArray("choices") ?: return ParsedLine.Ignore
      if (choices.length() == 0) return ParsedLine.Ignore
      val delta = choices.getJSONObject(0).optJSONObject("delta") ?: return ParsedLine.Ignore
      val content = if (delta.has("content") && !delta.isNull("content")) {
        delta.optString("content", "")
      } else {
        ""
      }
      if (content.isNotEmpty()) ParsedLine.Delta(content) else ParsedLine.Ignore
    }.getOrDefault(ParsedLine.Ignore)
  }
}

/** Pure SSE parser for Anthropic `/v1/messages` streaming events. */
object AnthropicSseParser {
  fun parseLine(line: String): OpenAiSseParser.ParsedLine {
    if (!line.startsWith("data:")) return OpenAiSseParser.ParsedLine.Ignore
    val payload = line.removePrefix("data:").trim()
    return runCatching {
      val json = JSONObject(payload)
      when (json.optString("type")) {
        "message_stop" -> OpenAiSseParser.ParsedLine.Done
        "content_block_delta" -> {
          val delta = json.optJSONObject("delta") ?: return OpenAiSseParser.ParsedLine.Ignore
          if (delta.optString("type") == "text_delta") {
            val text = delta.optString("text", "")
            if (text.isNotEmpty()) OpenAiSseParser.ParsedLine.Delta(text) else OpenAiSseParser.ParsedLine.Ignore
          } else {
            OpenAiSseParser.ParsedLine.Ignore
          }
        }
        else -> OpenAiSseParser.ParsedLine.Ignore
      }
    }.getOrDefault(OpenAiSseParser.ParsedLine.Ignore)
  }
}

/**
 * Stateful splitter separating `<think>...</think>` reasoning spans from speakable assistant text
 * across arbitrary token boundaries.
 */
class ThinkTagFilter {
  private var inThink = false
  private val pending = StringBuilder()

  fun push(delta: String): List<LlmStreamEvent.TokenDelta> {
    pending.append(delta)
    val events = mutableListOf<LlmStreamEvent.TokenDelta>()
    while (pending.isNotEmpty()) {
      val tag = if (inThink) "</think>" else "<think>"
      val text = pending.toString()
      val idx = text.indexOf(tag)
      if (idx >= 0) {
        if (idx > 0) {
          events.add(LlmStreamEvent.TokenDelta(text.substring(0, idx), isReasoning = inThink))
        }
        pending.delete(0, idx + tag.length)
        inThink = !inThink
      } else {
        val keepTail = partialTagSuffixLength(text, tag)
        val safeLen = text.length - keepTail
        if (safeLen > 0) {
          events.add(LlmStreamEvent.TokenDelta(text.substring(0, safeLen), isReasoning = inThink))
          pending.delete(0, safeLen)
        }
        break
      }
    }
    return events
  }

  fun finish(): List<LlmStreamEvent.TokenDelta> {
    if (pending.isEmpty()) return emptyList()
    val rest = pending.toString()
    pending.clear()
    val wasThink = inThink
    inThink = false
    return listOf(LlmStreamEvent.TokenDelta(rest, isReasoning = wasThink))
  }

  private fun partialTagSuffixLength(text: String, tag: String): Int {
    val max = minOf(text.length, tag.length - 1)
    for (k in max downTo 1) {
      if (text.endsWith(tag.substring(0, k))) return k
    }
    return 0
  }
}

/**
 * Conversation history invariants mirroring `phonon-tts/src/cli/voice_chat.rs`:
 * - Always preserves leading system prompt.
 * - Bounds history to `maxMessages` (0 = unlimited).
 * - Never starts retained turns with an `assistant` message.
 * - Removes dangling `user` message if the turn failed or returned empty text.
 */
object ConversationHistoryManager {
  fun trimHistory(history: MutableList<ChatMessage>, maxMessages: Int) {
    if (maxMessages <= 0) return
    val firstSlot = if (history.firstOrNull()?.role == "system") 1 else 0
    val keepFrom = (history.size - maxMessages).coerceAtLeast(firstSlot)
    if (keepFrom > firstSlot) {
      history.subList(firstSlot, keepFrom).clear()
    }
    while (history.getOrNull(firstSlot)?.role == "assistant") {
      history.removeAt(firstSlot)
    }
  }

  fun recordTurnOutcome(history: MutableList<ChatMessage>, assistantReply: String?, failed: Boolean) {
    if (!failed && !assistantReply.isNullOrBlank()) {
      history.add(ChatMessage("assistant", assistantReply.trim()))
    } else if (history.lastOrNull()?.role == "user") {
      history.removeAt(history.lastIndex)
    }
  }
}

private const val LLM_WRITE_TIMEOUT_SECONDS = 15L

private fun OkHttpClient.Builder.applyLlmTimeouts(cfg: LlmEndpointConfig): OkHttpClient.Builder =
  connectTimeout(cfg.connectTimeoutMs, TimeUnit.MILLISECONDS)
    .readTimeout(cfg.idleTimeoutMs, TimeUnit.MILLISECONDS)
    .writeTimeout(LLM_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
    .followRedirects(false)
    .followSslRedirects(false)

private fun defaultLlmHttpClient(cfg: LlmEndpointConfig): OkHttpClient =
  OkHttpClient.Builder().applyLlmTimeouts(cfg).build()

/** Unified streaming LLM client locked to internal provider allowlists with redirects disabled. */
class OpenAiCompatibleProvider(
  private val clientFactory: (LlmEndpointConfig) -> OkHttpClient = ::defaultLlmHttpClient,
) : LlmProvider {
  override val providerId: String = "internal-router"

  companion object {
    private const val ANTHROPIC_VERSION = "2023-06-01"
    private const val ANTHROPIC_DEFAULT_MAX_TOKENS = 1024
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
  }

  private data class ClientTimeouts(
    val connectTimeoutMs: Long,
    val idleTimeoutMs: Long,
  )

  private val baseClient: OkHttpClient by lazy { clientFactory(LlmEndpointConfig()) }
  private val clients = ConcurrentHashMap<ClientTimeouts, OkHttpClient>()

  private fun clientFor(config: LlmEndpointConfig): OkHttpClient {
    val key = ClientTimeouts(config.connectTimeoutMs, config.idleTimeoutMs)
    return clients.computeIfAbsent(key) {
      baseClient.newBuilder().applyLlmTimeouts(config).build()
    }
  }

  override fun streamChat(
    config: LlmEndpointConfig,
    messages: List<ChatMessage>,
  ): Flow<LlmStreamEvent> = flow {
    val targetUrl = LlmEndpointValidator
      .validate(config.providerType, LlmEndpointValidator.resolvedUrl(config))
      .getOrThrow()

    if (config.providerType.requiresApiKey && config.apiKey.isBlank()) {
      throw IllegalArgumentException("${config.providerType.displayName} API key is required.")
    }

    val request = buildRequest(config, targetUrl, messages)
    val call = clientFor(config).newCall(request)
    val fullReply = StringBuilder()
    val thinkFilter = ThinkTagFilter()
    val parseLine: (String) -> OpenAiSseParser.ParsedLine =
      if (config.providerType == LlmProviderType.ANTHROPIC) {
        AnthropicSseParser::parseLine
      } else {
        OpenAiSseParser::parseLine
      }

    try {
      call.execute().use { response ->
        if (!response.isSuccessful) {
          val errText = response.body?.string()?.take(300).orEmpty()
          throw IOException("${config.providerType.displayName} returned HTTP ${response.code}: $errText")
        }
        val source = response.body?.source() ?: throw IOException("LLM endpoint returned empty stream")
        var done = false
        while (!done) {
          val line = withTimeout(config.idleTimeoutMs) {
            source.readUtf8Line()
          } ?: break

          when (val parsed = parseLine(line)) {
            is OpenAiSseParser.ParsedLine.Delta -> {
              for (ev in thinkFilter.push(parsed.content)) {
                if (!ev.isReasoning) fullReply.append(ev.text)
                emit(ev)
              }
            }
            OpenAiSseParser.ParsedLine.Done -> done = true
            OpenAiSseParser.ParsedLine.Ignore -> Unit
          }
        }
        for (ev in thinkFilter.finish()) {
          if (!ev.isReasoning) fullReply.append(ev.text)
          emit(ev)
        }
        emit(LlmStreamEvent.Completed(fullReply.toString()))
      }
    } catch (ce: CancellationException) {
      call.cancel()
      throw ce
    }
  }.flowOn(Dispatchers.IO)

  private fun buildRequest(
    config: LlmEndpointConfig,
    targetUrl: String,
    messages: List<ChatMessage>,
  ): Request {
    val reqBuilder = Request.Builder()
      .url(targetUrl)
      .header("Accept", "text/event-stream")

    val payload = if (config.providerType == LlmProviderType.ANTHROPIC) {
      reqBuilder
        .header("x-api-key", config.apiKey.trim())
        .header("anthropic-version", ANTHROPIC_VERSION)
      buildAnthropicPayload(config, messages)
    } else {
      if (config.apiKey.isNotBlank()) {
        reqBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
      }
      buildOpenAiPayload(config, messages)
    }

    return reqBuilder
      .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
      .build()
  }

  private fun buildOpenAiPayload(config: LlmEndpointConfig, messages: List<ChatMessage>): JSONObject =
    JSONObject().apply {
      put("model", config.model.ifBlank { config.providerType.defaultModel })
      put("stream", true)
      val arr = JSONArray()
      messages.forEach { msg ->
        arr.put(JSONObject().apply {
          put("role", msg.role)
          put("content", msg.content)
        })
      }
      put("messages", arr)
    }

  private fun buildAnthropicPayload(config: LlmEndpointConfig, messages: List<ChatMessage>): JSONObject {
    val systemText = messages.filter { it.role == "system" }.joinToString("\n\n") { it.content }
    val turns = messages.filter { it.role != "system" }
    return JSONObject().apply {
      put("model", config.model.ifBlank { config.providerType.defaultModel })
      put("max_tokens", ANTHROPIC_DEFAULT_MAX_TOKENS)
      put("stream", true)
      if (systemText.isNotBlank()) {
        put("system", systemText)
      }
      val arr = JSONArray()
      turns.forEach { msg ->
        arr.put(JSONObject().apply {
          put("role", msg.role)
          put("content", msg.content)
        })
      }
      put("messages", arr)
    }
  }
}
