// Author: kelexine <https://github.com/kelexine>
// Purpose: Robolectric integration tests for :feature-tts-service (PhononTextToSpeechService voices, streaming, empty input, cancellation).

package dev.kelexine.ttsservice

import android.media.AudioFormat
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import dev.kelexine.models.ModelBundleId
import dev.kelexine.nativebridge.BenchmarkMetrics
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.nativebridge.NativeAudioChunkCallback
import dev.kelexine.nativebridge.PhononNativeBridge
import dev.kelexine.nativebridge.SpeechRuntime
import dev.kelexine.nativebridge.TtsSession
import dev.kelexine.nativebridge.VoiceProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhononTextToSpeechServiceTest {

  private class FakeSpeechRuntime(
    var shouldFailLoad: Boolean = false,
    var chunksToEmit: List<ByteArray> = listOf(ByteArray(4096) { 1 }, ByteArray(2048) { 2 }),
  ) : SpeechRuntime {
    override val isNativeAvailable: Boolean = true
    override val nativeLoadError: String? = null
    override val ttsState: StateFlow<EngineLoadState> = MutableStateFlow(EngineLoadState.Unloaded)
    override val sttState: StateFlow<EngineLoadState> = MutableStateFlow(EngineLoadState.Unloaded)

    var lastSynthesizedVoice: String? = null
    var lastSession: TtsSession? = null
    val cancelledSessions = mutableListOf<TtsSession>()
    val closedSessions = mutableListOf<TtsSession>()
    var onSynthesize: (() -> Unit)? = null
    private var nextSessionId = 1L

    override fun builtinVoices(): List<VoiceProfile> = PhononNativeBridge.fallbackVoices
    override suspend fun ensureTtsLoaded(modelDir: String, quant: String, defaultVoice: String): Result<Long> =
      if (shouldFailLoad) Result.failure(IllegalStateException("missing weights")) else Result.success(150L)

    override suspend fun ensureSttLoaded(modelDir: String, quant: String): Result<Long> = Result.success(100L)
    override fun unloadTts() = Unit
    override fun unloadStt() = Unit
    override fun createTtsSession(): TtsSession = TtsSession(nextSessionId++)
    override fun closeTtsSession(session: TtsSession) {
      closedSessions.add(session)
    }
    override fun cancelTts(session: TtsSession) {
      cancelledSessions.add(session)
    }

    override fun ttsSampleRate(): Int = 24_000
    override suspend fun synthesizeStream(
      session: TtsSession,
      text: String,
      voice: String,
      temperature: Float,
      seed: Long,
      callback: NativeAudioChunkCallback,
    ): Result<Int> {
      lastSession = session
      lastSynthesizedVoice = voice
      onSynthesize?.invoke()
      var total = 0
      for (chunk in chunksToEmit) {
        val keepGoing = callback.onAudioChunk(chunk, 24_000)
        total += chunk.size / 2
        if (!keepGoing) break
      }
      return Result.success(total)
    }

    override suspend fun transcribePcm16k(samples: FloatArray): Result<String> = Result.success("")
    override fun validateGgufHeader(path: String): Int = 10
    override fun chunkText(text: String, maxChars: Int): List<String> = listOf(text)
    override fun rewriteForSpeech(text: String): String = text
    override fun trimMemory(level: Int) = Unit
    override suspend fun runBenchmark(ttsDir: String, sttDir: String, voice: String, sampleText: String): BenchmarkMetrics =
      BenchmarkMetrics()
  }

  private class RecordingSynthesisCallback : SynthesisCallback {
    var startedSampleRate: Int = -1
    var startedFormat: Int = -1
    var startedChannels: Int = -1
    var totalAudioBytes: Int = 0
    var doneCalled: Boolean = false
    var errorCode: Int? = null

    override fun getMaxBufferSize(): Int = 2048
    override fun start(sampleRateInHz: Int, audioFormat: Int, channelCount: Int): Int {
      startedSampleRate = sampleRateInHz
      startedFormat = audioFormat
      startedChannels = channelCount
      return TextToSpeech.SUCCESS
    }

    override fun audioAvailable(buffer: ByteArray?, offset: Int, length: Int): Int {
      totalAudioBytes += length
      return TextToSpeech.SUCCESS
    }

    override fun done(): Int {
      doneCalled = true
      return TextToSpeech.SUCCESS
    }

    override fun error() {
      errorCode = TextToSpeech.ERROR
    }

    override fun error(errorCode: Int) {
      this.errorCode = errorCode
    }

    override fun hasStarted(): Boolean = startedSampleRate > 0
    override fun hasFinished(): Boolean = doneCalled || errorCode != null
  }

  @Test
  fun `service exposes all 9 Phonon voices and validates voice names`() {
    val service = Robolectric.setupService(PhononTextToSpeechService::class.java)
    service.runtime = FakeSpeechRuntime()

    val voices = service.onGetVoices()
    assertEquals(9, voices.size)
    assertTrue(voices.any { it.name == "phonon-en-tilly" })
    assertTrue(voices.any { it.name == "phonon-en-reuben" })

    assertEquals(TextToSpeech.SUCCESS, service.onIsValidVoiceName("phonon-en-harper"))
    assertEquals(TextToSpeech.ERROR, service.onIsValidVoiceName("phonon-en-nonexistent"))
    assertEquals(TextToSpeech.SUCCESS, service.onLoadVoice("phonon-en-freya"))
    assertEquals("phonon-en-freya", service.onGetDefaultVoiceNameFor("eng", "USA", ""))
  }

  @Test
  fun `non-4_5M TTS models expose a single default voice without overwriting the 4_5M voice`() {
    listOf(ModelBundleId.PHONON_TTS_13_3M_Q8, ModelBundleId.PHONON_TTS_31M_Q8).forEach { modelId ->
      val service = Robolectric.setupService(PhononTextToSpeechService::class.java)
      service.runtime = FakeSpeechRuntime()
      TtsServicePreferences.setActiveTtsModelId(service, modelId)
      TtsServicePreferences.setDefaultVoice(service, "Freya")

      val voices = service.onGetVoices()
      assertEquals(1, voices.size)
      assertEquals("phonon-en-default", voices.single().name)
      assertEquals("phonon-en-default", service.onGetDefaultVoiceNameFor("eng", "USA", ""))
      assertEquals(TextToSpeech.SUCCESS, service.onIsValidVoiceName("phonon-en-default"))
      assertEquals(TextToSpeech.ERROR, service.onIsValidVoiceName("phonon-en-tilly"))
      assertEquals(TextToSpeech.SUCCESS, service.onLoadVoice("phonon-en-default"))
      assertEquals("Freya", TtsServicePreferences.getDefaultVoice(service))
    }
  }

  @Test
  fun `onIsLanguageAvailable rejects non-English and reports missing data when weights absent`() {
    val service = Robolectric.setupService(PhononTextToSpeechService::class.java)
    service.runtime = FakeSpeechRuntime()

    assertEquals(TextToSpeech.LANG_NOT_SUPPORTED, service.onIsLanguageAvailable("fra", "FRA", ""))
    assertEquals(TextToSpeech.LANG_MISSING_DATA, service.onIsLanguageAvailable("eng", "USA", ""))
  }

  @Test
  fun `onSynthesizeText streams 24kHz PCM16 chunks and handles empty text cleanly`() {
    val service = Robolectric.setupService(PhononTextToSpeechService::class.java)
    val fake = FakeSpeechRuntime()
    service.runtime = fake

    val cb = RecordingSynthesisCallback()
    val req = SynthesisRequest("Hello Phonon Pocket", android.os.Bundle())
    service.onSynthesizeText(req, cb)

    assertEquals(24_000, cb.startedSampleRate)
    assertEquals(AudioFormat.ENCODING_PCM_16BIT, cb.startedFormat)
    assertEquals(1, cb.startedChannels)
    assertEquals(6144, cb.totalAudioBytes)
    assertTrue(cb.doneCalled)

    // Punctuation-only input finishes cleanly without error.
    val emptyCb = RecordingSynthesisCallback()
    service.onSynthesizeText(SynthesisRequest("   ...   ", android.os.Bundle()), emptyCb)
    assertTrue(emptyCb.doneCalled)
    assertEquals(0, emptyCb.totalAudioBytes)
  }

  @Test
  fun `onStop cancels only the active synthesis session`() {
    val service = Robolectric.setupService(PhononTextToSpeechService::class.java)
    val fake = FakeSpeechRuntime()
    service.runtime = fake
    fake.onSynthesize = { service.onStop() }

    val cb = RecordingSynthesisCallback()
    service.onSynthesizeText(SynthesisRequest("Hello Phonon Pocket", android.os.Bundle()), cb)

    assertEquals(listOf(fake.lastSession), fake.cancelledSessions)
    assertEquals(listOf(fake.lastSession), fake.closedSessions)
    assertTrue(cb.doneCalled)
  }
}
