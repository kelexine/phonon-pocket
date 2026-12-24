// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit tests for sequential A/B matrix execution, progress callbacks, cancellation, and warm-state restore.

package dev.kelexine.benchmark

import dev.kelexine.models.ModelBundleId
import dev.kelexine.nativebridge.BenchmarkMetrics
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.nativebridge.NativeAudioChunkCallback
import dev.kelexine.nativebridge.SpeechRuntime
import dev.kelexine.nativebridge.TtsSession
import dev.kelexine.nativebridge.VoiceProfile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BenchmarkMatrixRunnerTest {

  @Test
  fun `matrix benchmarks targets sequentially with the same STT dir and utterance`() = runTest {
    var runIndex = 0
    val fake = FakeSpeechRuntime(
      benchmarkHandler = { _, _, _, _ ->
        runIndex += 1
        BenchmarkMetrics(
          ttsLoadMs = runIndex.toLong(),
          timeToFirstAudioMs = 100L * runIndex,
          ttsRtf = 0.1 * runIndex,
          sttRtf = 0.1 * runIndex,
          peakRssKb = 10_000L * runIndex,
          transcript = "run-$runIndex",
        )
      },
    )
    val targets = listOf(
      BenchmarkMatrixTarget(ModelBundleId.PHONON_TTS_4_5M_Q8, "/models/4.5m", "Tilly"),
      BenchmarkMatrixTarget(ModelBundleId.PHONON_TTS_13_3M_Q8, "/models/13.3m", "default"),
      BenchmarkMatrixTarget(ModelBundleId.PHONON_TTS_31M_Q8, "/models/31m", "default"),
    )
    val started = mutableListOf<Triple<ModelBundleId, Int, Int>>()
    val finished = mutableListOf<BenchmarkMatrixResult>()

    val results = runBenchmarkMatrix(
      runtime = fake,
      targets = targets,
      sttDir = "/models/moonshine",
      sampleText = "Hello matrix",
      onModelStarted = { modelId, completed, total -> started += Triple(modelId, completed, total) },
      onModelFinished = { finished += it },
    )

    assertEquals(targets.map { it.modelId }, started.map { it.first })
    assertEquals(listOf(0, 1, 2), started.map { it.second })
    assertEquals(listOf(3, 3, 3), started.map { it.third })
    assertEquals(
      listOf("/models/4.5m", "/models/13.3m", "/models/31m"),
      fake.benchmarkCalls.map { it.ttsDir },
    )
    assertTrue(fake.benchmarkCalls.all { it.sttDir == "/models/moonshine" })
    assertTrue(fake.benchmarkCalls.all { it.sampleText == "Hello matrix" })
    assertEquals(listOf("Tilly", "default", "default"), fake.benchmarkCalls.map { it.voice })
    assertEquals(results, finished)
    assertEquals(3, results.size)
    assertEquals(200L, results[1].metrics.timeToFirstAudioMs)
  }

  @Test
  fun `cancellation stops before the next model and preserves completed results`() = runTest {
    val secondStarted = CompletableDeferred<Unit>()
    var runIndex = 0
    val fake = FakeSpeechRuntime(
      benchmarkHandler = { _, _, _, _ ->
        runIndex += 1
        if (runIndex == 2) {
          secondStarted.complete(Unit)
          awaitCancellation()
        }
        BenchmarkMetrics(timeToFirstAudioMs = 100L * runIndex)
      },
    )
    val targets = listOf(
      BenchmarkMatrixTarget(ModelBundleId.PHONON_TTS_4_5M_Q8, "/models/4.5m", "Tilly"),
      BenchmarkMatrixTarget(ModelBundleId.PHONON_TTS_13_3M_Q8, "/models/13.3m", "default"),
      BenchmarkMatrixTarget(ModelBundleId.PHONON_TTS_31M_Q8, "/models/31m", "default"),
    )
    val finished = mutableListOf<BenchmarkMatrixResult>()

    val job = launch {
      runBenchmarkMatrix(
        runtime = fake,
        targets = targets,
        sttDir = "",
        sampleText = "Hello",
        onModelStarted = { _, _, _ -> },
        onModelFinished = { finished += it },
      )
    }
    secondStarted.await()
    job.cancelAndJoin()

    assertEquals(2, fake.benchmarkCalls.size)
    assertEquals(listOf(ModelBundleId.PHONON_TTS_4_5M_Q8), finished.map { it.modelId })
    assertTrue(job.isCancelled)
  }

  @Test
  fun `restoreWarmEngines reloads only engines that were previously warm`() = runTest {
    val fake = FakeSpeechRuntime(
      initialTtsState = EngineLoadState.Ready(10L, "/models/4.5m"),
      initialSttState = EngineLoadState.Ready(20L, "/models/moonshine"),
    )
    val snapshot = snapshotWarmEngines(
      runtime = fake,
      activeTtsDir = "/models/4.5m",
      activeTtsVoice = "Tilly",
      sttDir = "/models/moonshine",
    )
    fake.setStates(EngineLoadState.Unloaded, EngineLoadState.Unloaded)

    val failures = restoreWarmEngines(fake, snapshot)

    assertTrue(failures.isEmpty())
    assertEquals(listOf(Triple("/models/4.5m", "q8", "Tilly")), fake.ttsLoadCalls)
    assertEquals(listOf("/models/moonshine" to "q8"), fake.sttLoadCalls)
  }

  @Test
  fun `restoreWarmEngines leaves cold snapshots cold and reports restore failures`() = runTest {
    val coldFake = FakeSpeechRuntime()
    val coldSnapshot = snapshotWarmEngines(coldFake, "/models/4.5m", "Tilly", "/models/moonshine")
    assertTrue(restoreWarmEngines(coldFake, coldSnapshot).isEmpty())
    assertTrue(coldFake.ttsLoadCalls.isEmpty())
    assertTrue(coldFake.sttLoadCalls.isEmpty())

    val failingFake = FakeSpeechRuntime(initialTtsState = EngineLoadState.Ready(10L, "/models/4.5m"))
    val snapshot = snapshotWarmEngines(failingFake, "/models/4.5m", "Tilly", null)
    failingFake.setStates(EngineLoadState.Unloaded, EngineLoadState.Unloaded)
    failingFake.failNextTtsLoad = "out of memory"

    val failures = restoreWarmEngines(failingFake, snapshot)

    assertEquals(1, failures.size)
    assertTrue(failures.single().contains("TTS warm restore failed: out of memory"))
    assertTrue(failingFake.ttsState.value is EngineLoadState.Error)
    assertFalse(failingFake.sttLoadCalls.isNotEmpty())
  }
}

private data class BenchmarkCall(
  val ttsDir: String,
  val sttDir: String,
  val voice: String,
  val sampleText: String,
)

private class FakeSpeechRuntime(
  initialTtsState: EngineLoadState = EngineLoadState.Unloaded,
  initialSttState: EngineLoadState = EngineLoadState.Unloaded,
  private val benchmarkHandler: suspend (String, String, String, String) -> BenchmarkMetrics =
    { _, _, _, _ -> BenchmarkMetrics(timeToFirstAudioMs = 100L) },
) : SpeechRuntime {
  override val isNativeAvailable: Boolean = true
  override val nativeLoadError: String? = null
  private val mutableTtsState = MutableStateFlow(initialTtsState)
  private val mutableSttState = MutableStateFlow(initialSttState)
  override val ttsState: StateFlow<EngineLoadState> = mutableTtsState
  override val sttState: StateFlow<EngineLoadState> = mutableSttState

  val ttsLoadCalls = mutableListOf<Triple<String, String, String>>()
  val sttLoadCalls = mutableListOf<Pair<String, String>>()
  val benchmarkCalls = mutableListOf<BenchmarkCall>()
  var failNextTtsLoad: String? = null

  fun setStates(tts: EngineLoadState, stt: EngineLoadState) {
    mutableTtsState.value = tts
    mutableSttState.value = stt
  }

  override fun builtinVoices(): List<VoiceProfile> = emptyList()

  override suspend fun ensureTtsLoaded(
    modelDir: String,
    quant: String,
    defaultVoice: String,
  ): Result<Long> {
    ttsLoadCalls += Triple(modelDir, quant, defaultVoice)
    val failure = failNextTtsLoad
    if (failure != null) {
      failNextTtsLoad = null
      mutableTtsState.value = EngineLoadState.Error(failure)
      return Result.failure(IllegalStateException(failure))
    }
    mutableTtsState.value = EngineLoadState.Ready(1L, modelDir)
    return Result.success(1L)
  }

  override suspend fun ensureSttLoaded(modelDir: String, quant: String): Result<Long> {
    sttLoadCalls += modelDir to quant
    mutableSttState.value = EngineLoadState.Ready(2L, modelDir)
    return Result.success(2L)
  }

  override fun unloadTts() {
    mutableTtsState.value = EngineLoadState.Unloaded
  }

  override fun unloadStt() {
    mutableSttState.value = EngineLoadState.Unloaded
  }

  override fun createTtsSession(): TtsSession = TtsSession(1L)

  override fun closeTtsSession(session: TtsSession) = Unit

  override fun cancelTts(session: TtsSession) = Unit

  override fun ttsSampleRate(): Int = 24_000

  override suspend fun synthesizeStream(
    session: TtsSession,
    text: String,
    voice: String,
    temperature: Float,
    seed: Long,
    callback: NativeAudioChunkCallback,
  ): Result<Int> = Result.success(0)

  override suspend fun transcribePcm16k(samples: FloatArray): Result<String> = Result.success("")

  override fun validateGgufHeader(path: String): Int = -1

  override fun chunkText(text: String, maxChars: Int): List<String> = emptyList()

  override fun rewriteForSpeech(text: String): String = text

  override fun trimMemory(level: Int) = Unit

  override suspend fun runBenchmark(
    ttsDir: String,
    sttDir: String,
    voice: String,
    sampleText: String,
  ): BenchmarkMetrics {
    benchmarkCalls += BenchmarkCall(ttsDir, sttDir, voice, sampleText)
    return benchmarkHandler(ttsDir, sttDir, voice, sampleText)
  }
}
