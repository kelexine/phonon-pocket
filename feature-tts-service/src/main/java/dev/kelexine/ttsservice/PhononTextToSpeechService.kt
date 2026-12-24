// Author: kelexine <https://github.com/kelexine>
// Purpose: Android system TextToSpeechService streaming on-device Phonon TTS audio to TalkBack and all apps.

package dev.kelexine.ttsservice

import android.content.Context
import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.speech.tts.Voice
import android.util.Log
import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelCatalog
import dev.kelexine.models.ModelIntegrityResult
import dev.kelexine.models.ModelIntegrityValidator
import dev.kelexine.nativebridge.NativeAudioChunkCallback
import dev.kelexine.nativebridge.PhononEngineManager
import dev.kelexine.nativebridge.SpeechRuntime
import dev.kelexine.nativebridge.TtsSession
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Shared preferences bridge for default system TTS voice and active model selection. */
object TtsServicePreferences {
  private const val PREFS_NAME = "phonon_tts_service_prefs"
  private const val KEY_DEFAULT_VOICE = "default_voice"
  private const val KEY_ACTIVE_TTS_MODEL = "active_tts_model"

  fun getDefaultVoice(context: Context): String {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    return prefs.getString(KEY_DEFAULT_VOICE, "Tilly") ?: "Tilly"
  }

  fun setDefaultVoice(context: Context, voiceName: String) {
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_DEFAULT_VOICE, voiceName)
      .apply()
  }

  fun getActiveTtsModelId(context: Context): ModelBundleId {
    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val saved = prefs.getString(KEY_ACTIVE_TTS_MODEL, null)
    return ModelBundleId.entries.firstOrNull { it.isTts && it.name == saved }
      ?: ModelBundleId.PHONON_TTS_4_5M_Q8
  }

  fun setActiveTtsModelId(context: Context, id: ModelBundleId) {
    require(id.isTts) { "Model bundle $id is not a TTS model" }
    context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
      .edit()
      .putString(KEY_ACTIVE_TTS_MODEL, id.name)
      .apply()
  }

  fun activeTtsSpec(context: Context) = ModelCatalog.findById(getActiveTtsModelId(context))

  fun modelsRootDir(context: Context): File = File(context.filesDir, "models")

  fun ttsModelDir(context: Context): File =
    File(modelsRootDir(context), getActiveTtsModelId(context).dirName)
}

/**
 * Android System Text-to-Speech Service powered by on-device Phonon TTS (4.5M / 13.3M / 31M).
 *
 * Keeps weights resident in memory across utterances (~1.7 s cold load paid once) and
 * streams 24 kHz 16-bit mono PCM chunks immediately into Android's [SynthesisCallback].
 */
class PhononTextToSpeechService : TextToSpeechService() {
  companion object {
    private const val TAG = "PhononTtsService"
    private const val DEFAULT_SAMPLE_RATE = 24_000
    internal const val VOICE_PREFIX = "phonon-en-"

    fun voiceIdForName(name: String): String = "$VOICE_PREFIX${name.lowercase(Locale.US)}"

    fun voiceNameFromId(voiceId: String?): String? {
      if (voiceId.isNullOrBlank()) return null
      val trimmed = voiceId.trim()
      return if (trimmed.startsWith(VOICE_PREFIX, ignoreCase = true)) {
        trimmed.removePrefix(VOICE_PREFIX)
          .replaceFirstChar { it.uppercaseChar() }
      } else {
        trimmed
      }
    }
  }

  private data class ActiveSynthesis(
    val session: TtsSession,
    val stopRequested: AtomicBoolean,
  )

  internal var runtime: SpeechRuntime = PhononEngineManager

  @Volatile
  private var activeSynthesis: ActiveSynthesis? = null

  @Volatile
  private var activeVoiceName: String = "Tilly"

  override fun onCreate() {
    super.onCreate()
    activeVoiceName = TtsServicePreferences.getDefaultVoice(this)
    Log.i(TAG, "PhononTextToSpeechService created (defaultVoice=$activeVoiceName)")
  }

  public override fun onIsLanguageAvailable(lang: String?, country: String?, variant: String?): Int {
    val normalized = lang?.lowercase(Locale.US).orEmpty()
    val isEnglish = normalized == "eng" || normalized == "en"
    if (!isEnglish) return TextToSpeech.LANG_NOT_SUPPORTED

    val dir = TtsServicePreferences.ttsModelDir(this)
    val spec = TtsServicePreferences.activeTtsSpec(this)
    val check = ModelIntegrityValidator.validateBundle(spec, dir, runtime)
    if (check !is ModelIntegrityResult.Valid) {
      return TextToSpeech.LANG_MISSING_DATA
    }
    return if (!country.isNullOrBlank()) {
      TextToSpeech.LANG_COUNTRY_AVAILABLE
    } else {
      TextToSpeech.LANG_AVAILABLE
    }
  }

  override fun onGetLanguage(): Array<String> = arrayOf("eng", "USA", "")

  override fun onLoadLanguage(lang: String?, country: String?, variant: String?): Int {
    val availability = onIsLanguageAvailable(lang, country, variant)
    if (availability < TextToSpeech.LANG_AVAILABLE) return availability

    val dir = TtsServicePreferences.ttsModelDir(this)
    val modelId = TtsServicePreferences.getActiveTtsModelId(this)
    val defaultVoice = ModelCatalog.effectiveVoiceFor(modelId, activeVoiceName)
    val loadRes = runBlocking {
      runtime.ensureTtsLoaded(dir.absolutePath, "q8", defaultVoice)
    }
    return if (loadRes.isSuccess) availability else TextToSpeech.LANG_MISSING_DATA
  }

  override fun onGetVoices(): List<Voice> {
    val dir = TtsServicePreferences.ttsModelDir(this)
    val spec = TtsServicePreferences.activeTtsSpec(this)
    val installed = ModelIntegrityValidator.validateBundle(
      spec,
      dir,
      runtime,
    ) is ModelIntegrityResult.Valid
    val features = if (installed) emptySet() else setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)

    if (!ModelCatalog.supportsBuiltinVoices(spec.id)) {
      return listOf(
        Voice(
          voiceIdForName(ModelCatalog.DEFAULT_MODEL_VOICE),
          Locale.US,
          Voice.QUALITY_HIGH,
          Voice.LATENCY_LOW,
          false,
          features,
        ),
      )
    }

    return runtime.builtinVoices().map { profile ->
      Voice(
        voiceIdForName(profile.name),
        Locale.US,
        Voice.QUALITY_HIGH,
        Voice.LATENCY_LOW,
        false,
        features,
      )
    }
  }

  override fun onIsValidVoiceName(voiceName: String?): Int {
    val candidate = voiceNameFromId(voiceName) ?: return TextToSpeech.ERROR
    val modelId = TtsServicePreferences.getActiveTtsModelId(this)
    if (!ModelCatalog.supportsBuiltinVoices(modelId)) {
      return if (candidate.equals(ModelCatalog.DEFAULT_MODEL_VOICE, ignoreCase = true)) {
        TextToSpeech.SUCCESS
      } else {
        TextToSpeech.ERROR
      }
    }
    val matched = runtime.builtinVoices().any { it.name.equals(candidate, ignoreCase = true) }
    return if (matched) TextToSpeech.SUCCESS else TextToSpeech.ERROR
  }

  override fun onLoadVoice(voiceName: String?): Int {
    val candidate = voiceNameFromId(voiceName) ?: return TextToSpeech.ERROR
    val modelId = TtsServicePreferences.getActiveTtsModelId(this)
    if (!ModelCatalog.supportsBuiltinVoices(modelId)) {
      return if (candidate.equals(ModelCatalog.DEFAULT_MODEL_VOICE, ignoreCase = true)) {
        activeVoiceName = ModelCatalog.DEFAULT_MODEL_VOICE
        TextToSpeech.SUCCESS
      } else {
        TextToSpeech.ERROR
      }
    }
    val matched = runtime.builtinVoices().firstOrNull { it.name.equals(candidate, ignoreCase = true) }
      ?: return TextToSpeech.ERROR
    activeVoiceName = matched.name
    TtsServicePreferences.setDefaultVoice(this, matched.name)
    return TextToSpeech.SUCCESS
  }

  override fun onGetDefaultVoiceNameFor(lang: String?, country: String?, variant: String?): String {
    val modelId = TtsServicePreferences.getActiveTtsModelId(this)
    if (!ModelCatalog.supportsBuiltinVoices(modelId)) {
      return voiceIdForName(ModelCatalog.DEFAULT_MODEL_VOICE)
    }
    val current = TtsServicePreferences.getDefaultVoice(this)
    return voiceIdForName(current)
  }

  public override fun onStop() {
    activeSynthesis?.let { active ->
      active.stopRequested.set(true)
      runtime.cancelTts(active.session)
    }
  }

  public override fun onSynthesizeText(request: SynthesisRequest?, callback: SynthesisCallback?) {
    if (request == null || callback == null) return
    val stopRequested = AtomicBoolean(false)
    val session = runtime.createTtsSession()
    val active = ActiveSynthesis(session, stopRequested)
    activeSynthesis = active
    try {
      val text = request.charSequenceText?.toString().orEmpty().trim()
      val modelId = TtsServicePreferences.getActiveTtsModelId(this)
      val requestedVoice = if (!ModelCatalog.supportsBuiltinVoices(modelId)) {
        ModelCatalog.DEFAULT_MODEL_VOICE
      } else {
        voiceNameFromId(request.voiceName)
          ?.takeIf { candidate -> runtime.builtinVoices().any { it.name.equals(candidate, ignoreCase = true) } }
          ?: TtsServicePreferences.getDefaultVoice(this)
      }

      // Handle empty / punctuation-only inputs cleanly without failing the caller.
      if (text.isEmpty() || text.none { it.isLetterOrDigit() }) {
        callback.start(DEFAULT_SAMPLE_RATE, AudioFormat.ENCODING_PCM_16BIT, 1)
        callback.done()
        return
      }

      val dir = TtsServicePreferences.ttsModelDir(this)
      val loadResult = runBlocking {
        runtime.ensureTtsLoaded(dir.absolutePath, "q8", requestedVoice)
      }
      if (loadResult.isFailure) {
        Log.e(TAG, "Cannot synthesize: TTS weights not loaded", loadResult.exceptionOrNull())
        callback.error(TextToSpeech.ERROR_NOT_INSTALLED_YET)
        return
      }

      val sampleRate = runtime.ttsSampleRate().coerceAtLeast(8_000)
      if (callback.start(sampleRate, AudioFormat.ENCODING_PCM_16BIT, 1) != TextToSpeech.SUCCESS) {
        return
      }
      if (stopRequested.get()) {
        callback.done()
        return
      }

      val maxChunkBytes = callback.maxBufferSize.coerceAtLeast(2048)
      val synthResult = runBlocking {
        runtime.synthesizeStream(
          session = session,
          text = text,
          voice = requestedVoice,
          callback = NativeAudioChunkCallback { bytes, _ ->
            if (stopRequested.get()) return@NativeAudioChunkCallback false
            var offset = 0
            while (offset < bytes.size) {
              if (stopRequested.get()) return@NativeAudioChunkCallback false
              val sliceLen = minOf(maxChunkBytes, bytes.size - offset)
              val status = callback.audioAvailable(bytes, offset, sliceLen)
              if (status != TextToSpeech.SUCCESS) {
                return@NativeAudioChunkCallback false
              }
              offset += sliceLen
            }
            true
          },
        )
      }

      if (stopRequested.get()) {
        callback.done()
      } else if (synthResult.isSuccess) {
        callback.done()
      } else {
        Log.e(TAG, "Synthesis error", synthResult.exceptionOrNull())
        callback.error(TextToSpeech.ERROR_SYNTHESIS)
      }
    } finally {
      if (activeSynthesis === active) {
        activeSynthesis = null
      }
      runtime.closeTtsSession(session)
    }
  }

  override fun onTrimMemory(level: Int) {
    super.onTrimMemory(level)
    runtime.trimMemory(level)
  }
}
