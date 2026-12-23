// Author: kelexine <https://github.com/kelexine>
// Purpose: Pure rules for TTS fallback after deletion and for the low-storage warning.

package dev.kelexine.models

object ModelSelectionPolicy {
  /** TTS model to use once [deleted] is gone: the first installed one, else the default. */
  fun fallbackTtsModel(deleted: ModelBundleId, statuses: Map<ModelBundleId, ModelStatus>): ModelBundleId =
    ModelCatalog.ttsBundles
      .map { it.id }
      .firstOrNull { it != deleted && statuses[it] is ModelStatus.Installed }
      ?: ModelBundleId.PHONON_TTS_4_5M_Q8

  /** Bytes still needed for the selected TTS model plus speech-to-text. Zero when both are installed. */
  fun pendingDownloadBytes(activeTts: ModelBundleId, statuses: Map<ModelBundleId, ModelStatus>): Long =
    listOf(activeTts, ModelBundleId.MOONSHINE_STT_TINY_Q8)
      .filter { statuses[it] !is ModelStatus.Installed }
      .sumOf { ModelCatalog.findById(it).approxSizeBytes }
}
