// Author: kelexine <https://github.com/kelexine>

package dev.kelexine.models

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelSelectionPolicyTest {
  private fun ready(vararg ids: ModelBundleId): Map<ModelBundleId, ModelStatus> =
    ids.associateWith { ModelStatus.Installed(1L, emptyMap()) }

  @Test
  fun fallsBackToAnotherInstalledTtsModel() {
    val statuses = ready(ModelBundleId.PHONON_TTS_13_3M_Q8, ModelBundleId.PHONON_TTS_31M_Q8)
    assertEquals(
      ModelBundleId.PHONON_TTS_13_3M_Q8,
      ModelSelectionPolicy.fallbackTtsModel(ModelBundleId.PHONON_TTS_31M_Q8, statuses),
    )
  }

  @Test
  fun fallsBackToDefaultWhenNothingElseIsInstalled() {
    assertEquals(
      ModelBundleId.PHONON_TTS_4_5M_Q8,
      ModelSelectionPolicy.fallbackTtsModel(ModelBundleId.PHONON_TTS_31M_Q8, ready(ModelBundleId.PHONON_TTS_31M_Q8)),
    )
  }

  @Test
  fun pendingBytesFollowTheSelectedModel() {
    val stt = ready(ModelBundleId.MOONSHINE_STT_TINY_Q8)
    assertEquals(
      ModelCatalog.phononTts31M.approxSizeBytes,
      ModelSelectionPolicy.pendingDownloadBytes(ModelBundleId.PHONON_TTS_31M_Q8, stt),
    )
    val both = ready(ModelBundleId.MOONSHINE_STT_TINY_Q8, ModelBundleId.PHONON_TTS_31M_Q8)
    assertEquals(0L, ModelSelectionPolicy.pendingDownloadBytes(ModelBundleId.PHONON_TTS_31M_Q8, both))
  }
}
