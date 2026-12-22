// Author: kelexine <https://github.com/kelexine>
// Purpose: Process-wide engine lifecycle coordinator keeping Phonon TTS & Moonshine STT hot in memory.

package dev.kelexine.nativebridge

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** Lifecycle state of a single on-device speech engine (TTS or STT). */
sealed interface EngineLoadState {
  data object Unloaded : EngineLoadState
  data object Loading : EngineLoadState
  data class Ready(val loadTimeMs: Long, val modelDir: String) : EngineLoadState
  data class Error(val message: String) : EngineLoadState
}

/** Opaque handle for one native TTS synthesis call; cancellation is scoped to this session. */
@JvmInline
value class TtsSession(val id: Long)

/** Injectable abstraction over native Rust speech operations so every Android module is unit-testable. */
interface SpeechRuntime {
  val isNativeAvailable: Boolean
  val nativeLoadError: String?
  val ttsState: StateFlow<EngineLoadState>
  val sttState: StateFlow<EngineLoadState>

  fun builtinVoices(): List<VoiceProfile>
  suspend fun ensureTtsLoaded(modelDir: String, quant: String = "q8", defaultVoice: String = "Tilly"): Result<Long>
  suspend fun ensureSttLoaded(modelDir: String, quant: String = "q8"): Result<Long>
  fun unloadTts()
  fun unloadStt()
  fun createTtsSession(): TtsSession
  fun closeTtsSession(session: TtsSession)
  fun cancelTts(session: TtsSession)
  fun ttsSampleRate(): Int

  suspend fun synthesizeStream(
    session: TtsSession,
    text: String,
    voice: String,
    temperature: Float = -1f,
    seed: Long = -1L,
    callback: NativeAudioChunkCallback,
  ): Result<Int>

  suspend fun transcribePcm16k(samples: FloatArray): Result<String>
  fun validateGgufHeader(path: String): Int
  fun chunkText(text: String, maxChars: Int = 200): List<String>
  fun rewriteForSpeech(text: String): String
  fun trimMemory(level: Int)
  suspend fun runBenchmark(ttsDir: String, sttDir: String, voice: String, sampleText: String): BenchmarkMetrics
}

/** Singleton coordinator keeping TTS and STT models resident in memory (~1.7 s cold load avoided on reuse). */
object PhononEngineManager : SpeechRuntime {
  private val ttsMutex = Mutex()
  private val sttMutex = Mutex()

  private val _ttsState = MutableStateFlow<EngineLoadState>(EngineLoadState.Unloaded)
  override val ttsState: StateFlow<EngineLoadState> = _ttsState.asStateFlow()

  private val _sttState = MutableStateFlow<EngineLoadState>(EngineLoadState.Unloaded)
  override val sttState: StateFlow<EngineLoadState> = _sttState.asStateFlow()

  private var loadedTtsDir: String? = null
  private var loadedSttDir: String? = null

  override val isNativeAvailable: Boolean
    get() = PhononNativeBridge.isLibraryLoaded

  override val nativeLoadError: String?
    get() = PhononNativeBridge.loadError

  override fun builtinVoices(): List<VoiceProfile> {
    if (!isNativeAvailable) return PhononNativeBridge.fallbackVoices
    return runCatching {
      val arr = JSONArray(PhononNativeBridge.nativeGetBuiltinVoicesJson())
      buildList(arr.length()) {
        for (i in 0 until arr.length()) {
          val obj = arr.getJSONObject(i)
          add(
            VoiceProfile(
              name = obj.getString("name"),
              checkpointId = obj.getString("id"),
              gender = obj.getString("gender"),
            ),
          )
        }
      }
    }.getOrDefault(PhononNativeBridge.fallbackVoices)
  }

  override suspend fun ensureTtsLoaded(
    modelDir: String,
    quant: String,
    defaultVoice: String,
  ): Result<Long> = ttsMutex.withLock {
    val current = _ttsState.value
    if (current is EngineLoadState.Ready && loadedTtsDir == modelDir && isNativeAvailable && PhononNativeBridge.nativeIsTtsLoaded()) {
      return@withLock Result.success(current.loadTimeMs)
    }
    if (!isNativeAvailable) {
      val err = "Native speech library unavailable: ${nativeLoadError ?: "not loaded"}"
      _ttsState.value = EngineLoadState.Error(err)
      return@withLock Result.failure(IllegalStateException(err))
    }
    _ttsState.value = EngineLoadState.Loading
    withContext(Dispatchers.IO) {
      runCatching {
        val elapsedMs = PhononNativeBridge.nativeLoadTts(modelDir, quant, defaultVoice)
        if (elapsedMs < 0) error("Failed to load Phonon TTS weights from $modelDir")
        loadedTtsDir = modelDir
        _ttsState.value = EngineLoadState.Ready(elapsedMs, modelDir)
        elapsedMs
      }.onFailure { t ->
        _ttsState.value = EngineLoadState.Error(t.message ?: "Failed to load TTS weights")
      }
    }
  }

  override suspend fun ensureSttLoaded(modelDir: String, quant: String): Result<Long> = sttMutex.withLock {
    val current = _sttState.value
    if (current is EngineLoadState.Ready && loadedSttDir == modelDir && isNativeAvailable && PhononNativeBridge.nativeIsSttLoaded()) {
      return@withLock Result.success(current.loadTimeMs)
    }
    if (!isNativeAvailable) {
      val err = "Native speech library unavailable: ${nativeLoadError ?: "not loaded"}"
      _sttState.value = EngineLoadState.Error(err)
      return@withLock Result.failure(IllegalStateException(err))
    }
    _sttState.value = EngineLoadState.Loading
    withContext(Dispatchers.IO) {
      runCatching {
        val elapsedMs = PhononNativeBridge.nativeLoadStt(modelDir, quant)
        if (elapsedMs < 0) error("Failed to load Moonshine STT weights from $modelDir")
        loadedSttDir = modelDir
        _sttState.value = EngineLoadState.Ready(elapsedMs, modelDir)
        elapsedMs
      }.onFailure { t ->
        _sttState.value = EngineLoadState.Error(t.message ?: "Failed to load STT weights")
      }
    }
  }

  override fun unloadTts() {
    if (isNativeAvailable) PhononNativeBridge.nativeUnloadTts()
    loadedTtsDir = null
    _ttsState.value = EngineLoadState.Unloaded
  }

  override fun unloadStt() {
    if (isNativeAvailable) PhononNativeBridge.nativeUnloadStt()
    loadedSttDir = null
    _sttState.value = EngineLoadState.Unloaded
  }

  override fun createTtsSession(): TtsSession =
    TtsSession(
      if (isNativeAvailable) {
        runCatching { PhononNativeBridge.nativeCreateTtsSession() }.getOrDefault(0L)
      } else {
        0L
      },
    )

  override fun closeTtsSession(session: TtsSession) {
    if (isNativeAvailable && session.id > 0L) {
      runCatching { PhononNativeBridge.nativeCloseTtsSession(session.id) }
    }
  }

  override fun cancelTts(session: TtsSession) {
    if (isNativeAvailable && session.id > 0L) {
      runCatching { PhononNativeBridge.nativeCancelTts(session.id) }
    }
  }

  override fun ttsSampleRate(): Int =
    if (isNativeAvailable) PhononNativeBridge.nativeTtsSampleRate() else 24_000

  override suspend fun synthesizeStream(
    session: TtsSession,
    text: String,
    voice: String,
    temperature: Float,
    seed: Long,
    callback: NativeAudioChunkCallback,
  ): Result<Int> = withContext(Dispatchers.Default) {
    if (text.isBlank() || text.none { it.isLetterOrDigit() }) {
      return@withContext Result.success(0)
    }
    if (!isNativeAvailable) {
      return@withContext Result.failure(IllegalStateException("Native TTS library not loaded"))
    }
    runCatching {
      val frames = PhononNativeBridge.nativeSynthesizeStream(
        session.id,
        text,
        voice,
        temperature,
        seed,
        callback,
      )
      if (frames < 0) error("Native TTS synthesis failed")
      frames
    }
  }

  override suspend fun transcribePcm16k(samples: FloatArray): Result<String> = withContext(Dispatchers.Default) {
    if (samples.isEmpty()) return@withContext Result.success("")
    if (!isNativeAvailable) {
      return@withContext Result.failure(IllegalStateException("Native STT library not loaded"))
    }
    runCatching {
      PhononNativeBridge.nativeTranscribePcm16k(samples).trim()
    }
  }

  override fun validateGgufHeader(path: String): Int {
    if (!isNativeAvailable) return -1
    return runCatching { PhononNativeBridge.nativeValidateGgufHeader(path) }.getOrDefault(-1)
  }

  override fun chunkText(text: String, maxChars: Int): List<String> {
    if (text.isBlank()) return emptyList()
    if (isNativeAvailable) {
      return runCatching { PhononNativeBridge.nativeChunkText(text, maxChars).toList() }
        .getOrElse { fallbackChunkText(text, maxChars) }
    }
    return fallbackChunkText(text, maxChars)
  }

  override fun rewriteForSpeech(text: String): String {
    if (!isNativeAvailable) return text
    return runCatching { PhononNativeBridge.nativeRewriteForSpeech(text) }.getOrDefault(text)
  }

  override fun trimMemory(level: Int) {
    if (isNativeAvailable) PhononNativeBridge.nativeTrimMemory(level)
    if (level >= 80) {
      loadedSttDir = null
      loadedTtsDir = null
      _sttState.value = EngineLoadState.Unloaded
      _ttsState.value = EngineLoadState.Unloaded
    } else if (level >= 15) {
      loadedSttDir = null
      _sttState.value = EngineLoadState.Unloaded
    }
  }

  override suspend fun runBenchmark(
    ttsDir: String,
    sttDir: String,
    voice: String,
    sampleText: String,
  ): BenchmarkMetrics = withContext(Dispatchers.Default) {
    if (!isNativeAvailable) {
      return@withContext BenchmarkMetrics(error = "Native library not loaded in this runtime")
    }
    runCatching {
      val rawJson = PhononNativeBridge.nativeRunBenchmark(ttsDir, sttDir, voice, sampleText)
      parseBenchmarkJson(rawJson)
    }.getOrElse { t ->
      BenchmarkMetrics(error = t.message ?: "Benchmark failed")
    }
  }

  internal fun parseBenchmarkJson(rawJson: String): BenchmarkMetrics {
    val obj = JSONObject(rawJson)
    return BenchmarkMetrics(
      ttsLoadMs = obj.optLongOrNull("tts_load_ms"),
      sttLoadMs = obj.optLongOrNull("stt_load_ms"),
      timeToFirstAudioMs = obj.optLongOrNull("time_to_first_audio_ms"),
      ttsSynthMs = obj.optLongOrNull("tts_synth_ms"),
      ttsAudioDurationSec = obj.optDoubleOrNull("tts_audio_duration_sec"),
      ttsRtf = obj.optDoubleOrNull("tts_rtf"),
      sttTranscribeMs = obj.optLongOrNull("stt_transcribe_ms"),
      sttAudioDurationSec = obj.optDoubleOrNull("stt_audio_duration_sec"),
      sttRtf = obj.optDoubleOrNull("stt_rtf"),
      transcript = obj.optStringOrNull("transcript"),
      peakRssKb = obj.optLongOrNull("peak_rss_kb"),
      currentRssKb = obj.optLongOrNull("current_rss_kb"),
      peakRssReset = obj.optBoolean("peak_rss_reset", false),
      baselineRssKb = obj.optLongOrNull("baseline_rss_kb"),
      error = obj.optStringOrNull("error"),
    )
  }

  internal fun fallbackChunkText(text: String, maxChars: Int): List<String> {
    val cap = maxChars.coerceAtLeast(32)
    val cleaned = text
      .replace(Regex("<think>[\\s\\S]*?</think>"), " ")
      .replace(Regex("```[\\s\\S]*?```"), " ")
      .replace(Regex("\\s+"), " ")
      .trim()
    if (cleaned.none { it.isLetterOrDigit() }) return emptyList()
    val result = mutableListOf<String>()
    var remaining = cleaned
    while (remaining.length > cap) {
      val cut = remaining.lastIndexOfAny(charArrayOf('.', '!', '?', ';', ' '), startIndex = cap)
        .takeIf { it > 0 } ?: cap
      val part = remaining.substring(0, cut + 1).trim()
      if (part.any { it.isLetterOrDigit() }) result.add(part)
      remaining = remaining.substring((cut + 1).coerceAtMost(remaining.length)).trim()
    }
    if (remaining.any { it.isLetterOrDigit() }) result.add(remaining)
    return result
  }

  private fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) getLong(key) else null

  private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) getDouble(key) else null

  private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key) else null
}
