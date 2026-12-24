// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit tests for ModelCatalog built-in voice capabilities, effective voice mapping, and model license coverage.

package dev.kelexine.models

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogVoiceTest {

  @Test
  fun `only the 4_5M model supports selectable built-in voices`() {
    assertTrue(ModelCatalog.supportsBuiltinVoices(ModelBundleId.PHONON_TTS_4_5M_Q8))
    assertFalse(ModelCatalog.supportsBuiltinVoices(ModelBundleId.PHONON_TTS_13_3M_Q8))
    assertFalse(ModelCatalog.supportsBuiltinVoices(ModelBundleId.PHONON_TTS_31M_Q8))
    assertFalse(ModelCatalog.supportsBuiltinVoices(ModelBundleId.MOONSHINE_STT_TINY_Q8))
  }

  @Test
  fun `effective voice keeps requested voice on 4_5M and uses default elsewhere`() {
    assertEquals(
      "Tilly",
      ModelCatalog.effectiveVoiceFor(ModelBundleId.PHONON_TTS_4_5M_Q8, "Tilly"),
    )
    assertEquals(
      ModelCatalog.DEFAULT_MODEL_VOICE,
      ModelCatalog.effectiveVoiceFor(ModelBundleId.PHONON_TTS_13_3M_Q8, "Tilly"),
    )
    assertEquals(
      ModelCatalog.DEFAULT_MODEL_VOICE,
      ModelCatalog.effectiveVoiceFor(ModelBundleId.PHONON_TTS_31M_Q8, "Tilly"),
    )
  }

  @Test
  fun `license registry covers every bundled TTS and STT model`() {
    val byComponent = ModelCatalog.licenseAttributions.associateBy { it.component }

    assertEquals("CC BY-NC 4.0 (Non-Commercial)", byComponent["Phonon 4.5M EN 9-Voices Weights"]?.license)
    assertEquals("CC BY-NC 4.0 (Non-Commercial)", byComponent["Phonon 13.3M EN Weights"]?.license)
    assertEquals("Apache-2.0", byComponent["Phonon 31M EN Weights"]?.license)
    assertEquals("MIT License", byComponent["Moonshine Streaming Tiny & Q8_0 GGUF"]?.license)
  }
}
