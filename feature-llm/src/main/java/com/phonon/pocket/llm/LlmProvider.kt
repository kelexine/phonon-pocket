// Author: kelexine <https://github.com/kelexine>
// Purpose: Extensible LLM provider contract, OpenAI-compatible streaming client, SSE parser, and history manager.

package com.phonon.pocket.llm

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
import java.util.concurrent.TimeUnit

/** Single turn in an LLM conversation history. */
data class ChatMessage(
  val role: String,
  val content: String,
)

/** Configuration for an OpenAI-compatible (or custom) LLM provider endpoint. */
data class LlmEndpointConfig(
  val providerId: String = "openai-compatible",
  val displayName: String = "OpenAI-Compatible",
  val baseUrl: String = "http://127.0.0.1:8081/v1/chat/completions",
  val model: String = "local-model",
  val apiKey: String = "",
  val systemPrompt: String = "You are Phonon Pocket, a concise, helpful on-device voice assistant. Respond naturally for speech without markdown clutter.",
  val maxHistoryMessages: Int = 24,
  val idleTimeoutMs: Long = 30_000L,
  val connectTimeoutMs: Long = 10_000L,
)

/** Events emitted while streaming a completion from an LLM provider. */
sealed interface LlmStreamEvent {
  data class TokenDelta(val text: String, val isReasoning: Boolean = false) : LlmStreamEvent
  data class Completed(val fullText: String) : LlmStreamEvent
}

/** Provider interface allowing OpenAI-compatible endpoints first and additional backends later. */
interface LlmProvider {
  val providerId: String
  fun streamChat(
    config: LlmEndpointConfig,
    messages: List<ChatMessage>,
  ): Flow<LlmStreamEvent>
}

/** Pure SSE parser mirroring `phonon-tts/src/llm/sse.rs` semantics. */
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

/** Streaming OpenAI-compatible `/v1/chat/completions` client with idle timeouts and instant cancellation. */
class OpenAiCompatibleProvider(
  private val clientFactory: (LlmEndpointConfig) -> OkHttpClient = { cfg ->
    OkHttpClient.Builder()
      .connectTimeout(cfg.connectTimeoutMs, TimeUnit.MILLISECONDS)
      .readTimeout(cfg.idleTimeoutMs, TimeUnit.MILLISECONDS)
      .writeTimeout(15, TimeUnit.SECONDS)
      .build()
  },
) : LlmProvider {
  override val providerId: String = "openai-compatible"

  override fun streamChat(
    config: LlmEndpointConfig,
    messages: List<ChatMessage>,
  ): Flow<LlmStreamEvent> = flow {
    require(config.baseUrl.startsWith("http://") || config.baseUrl.startsWith("https://")) {
      "LLM endpoint URL must start with http:// or https://"
    }
    val payload = JSONObject().apply {
      put("model", config.model.ifBlank { "local-model" })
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

    val reqBuilder = Request.Builder()
      .url(config.baseUrl.trim())
      .header("Accept", "text/event-stream")
      .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
    if (config.apiKey.isNotBlank()) {
      reqBuilder.header("Authorization", "Bearer ${config.apiKey.trim()}")
    }

    val call = clientFactory(config).newCall(reqBuilder.build())
    val fullReply = StringBuilder()
    val thinkFilter = ThinkTagFilter()

    try {
      call.execute().use { response ->
        if (!response.isSuccessful) {
          val errText = response.body?.string()?.take(300).orEmpty()
          throw IOException("LLM endpoint returned HTTP ${response.code}: $errText")
        }
        val source = response.body?.source() ?: throw IOException("LLM endpoint returned empty stream")
        var done = false
        while (!done) {
          val line = withTimeout(config.idleTimeoutMs) {
            source.readUtf8Line()
          } ?: break

          when (val parsed = OpenAiSseParser.parseLine(line)) {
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
}
