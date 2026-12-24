// Author: kelexine <https://github.com/kelexine>
// Purpose: Sequential installed-model A/B benchmark runner with cancellable progress and warm-state restore helpers.

package dev.kelexine.benchmark

import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelBundleSpec
import dev.kelexine.models.ModelCatalog
import dev.kelexine.models.ModelStatus
import dev.kelexine.nativebridge.BenchmarkMetrics
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.nativebridge.SpeechRuntime
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One installed TTS checkpoint benchmarked with the voice effective for that model. */
data class BenchmarkMatrixTarget(
  val modelId: ModelBundleId,
  val modelDir: String,
  val voice: String,
)

/** Measured result for one model in the A/B matrix. */
data class BenchmarkMatrixResult(
  val modelId: ModelBundleId,
  val voice: String,
  val metrics: BenchmarkMetrics,
)

/** UI-facing state for the sequential installed-model A/B matrix. */
data class BenchmarkMatrixState(
  val isRunning: Boolean = false,
  val isCancelling: Boolean = false,
  val currentModelId: ModelBundleId? = null,
  val totalModels: Int = 0,
  val results: List<BenchmarkMatrixResult> = emptyList(),
  val statusMessage: String? = null,
) {
  val completedModels: Int
    get() = results.size

  val progress: Float
    get() = if (totalModels <= 0) 0f else (completedModels.toFloat() / totalModels).coerceIn(0f, 1f)
}

/** Snapshot of warm engine residency before the matrix starts. */
data class WarmEngineSnapshot(
  val ttsWasReady: Boolean,
  val activeTtsDir: String?,
  val activeTtsVoice: String,
  val sttWasReady: Boolean,
  val sttDir: String?,
)

/** Installed TTS checkpoints in catalog order (4.5M, 13.3M, 31M). */
fun installedTtsModels(statuses: Map<ModelBundleId, ModelStatus>): List<ModelBundleSpec> =
  ModelCatalog.ttsBundles.filter { statuses[it.id] is ModelStatus.Installed }

/** Captures whether active TTS/STT engines were warm so the matrix can preserve residency. */
fun snapshotWarmEngines(
  runtime: SpeechRuntime,
  activeTtsDir: String?,
  activeTtsVoice: String,
  sttDir: String?,
): WarmEngineSnapshot = WarmEngineSnapshot(
  ttsWasReady = runtime.ttsState.value is EngineLoadState.Ready,
  activeTtsDir = activeTtsDir,
  activeTtsVoice = activeTtsVoice,
  sttWasReady = runtime.sttState.value is EngineLoadState.Ready,
  sttDir = sttDir,
)

/**
 * Restores only engines that were warm before the matrix and are no longer ready afterward.
 * Returns explicit failure messages instead of silently discarding restore errors.
 */
suspend fun restoreWarmEngines(
  runtime: SpeechRuntime,
  snapshot: WarmEngineSnapshot,
): List<String> {
  val failures = mutableListOf<String>()
  val activeTtsDir = snapshot.activeTtsDir
  val currentTts = runtime.ttsState.value
  val needsTtsRestore = snapshot.ttsWasReady &&
    activeTtsDir != null &&
    (currentTts !is EngineLoadState.Ready || currentTts.modelDir != activeTtsDir)
  if (needsTtsRestore) {
    runtime.ensureTtsLoaded(activeTtsDir, "q8", snapshot.activeTtsVoice).onFailure { error ->
      failures += "TTS warm restore failed: ${error.message ?: "unknown error"}"
    }
  }
  val sttDir = snapshot.sttDir
  val currentStt = runtime.sttState.value
  val needsSttRestore = snapshot.sttWasReady &&
    sttDir != null &&
    (currentStt !is EngineLoadState.Ready || currentStt.modelDir != sttDir)
  if (needsSttRestore) {
    runtime.ensureSttLoaded(sttDir, "q8").onFailure { error ->
      failures += "STT warm restore failed: ${error.message ?: "unknown error"}"
    }
  }
  return failures
}

/**
 * Benchmarks each target sequentially on the same utterance and STT checkpoint.
 * Cancellation is observed before each model and immediately after a native call returns.
 */
suspend fun runBenchmarkMatrix(
  runtime: SpeechRuntime,
  targets: List<BenchmarkMatrixTarget>,
  sttDir: String,
  sampleText: String,
  onModelStarted: (modelId: ModelBundleId, completedCount: Int, totalModels: Int) -> Unit,
  onModelFinished: (BenchmarkMatrixResult) -> Unit,
): List<BenchmarkMatrixResult> {
  val results = mutableListOf<BenchmarkMatrixResult>()
  for ((index, target) in targets.withIndex()) {
    currentCoroutineContext().ensureActive()
    onModelStarted(target.modelId, index, targets.size)
    val metrics = runtime.runBenchmark(
      ttsDir = target.modelDir,
      sttDir = sttDir,
      voice = target.voice,
      sampleText = sampleText,
    )
    currentCoroutineContext().ensureActive()
    val result = BenchmarkMatrixResult(
      modelId = target.modelId,
      voice = target.voice,
      metrics = metrics,
    )
    results += result
    onModelFinished(result)
  }
  return results
}
