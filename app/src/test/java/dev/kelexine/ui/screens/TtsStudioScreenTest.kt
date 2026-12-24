// Author: kelexine <https://github.com/kelexine>
// Purpose: Robolectric UI tests for Voices & TTS banner, preview state, default-voice card, and engine controls.

package dev.kelexine.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dev.kelexine.models.ModelBundleId
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.nativebridge.PhononNativeBridge
import dev.kelexine.nativebridge.VoiceProfile
import dev.kelexine.ui.theme.PhononPocketTheme
import dev.kelexine.viewmodel.PhononUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TtsStudioScreenTest {

  @get:Rule
  val composeRule = createComposeRule()

  private fun screenState(
    activeTtsModelId: ModelBundleId = ModelBundleId.PHONON_TTS_4_5M_Q8,
    ttsEngineState: EngineLoadState = EngineLoadState.Unloaded,
    sttEngineState: EngineLoadState = EngineLoadState.Unloaded,
    statusBanner: String? = null,
    nativeLoadError: String? = null,
    isNativeAvailable: Boolean = true,
    voices: List<VoiceProfile> = PhononNativeBridge.fallbackVoices,
    isPreviewSpeaking: Boolean = false,
  ) = PhononUiState(
    activeTtsModelId = activeTtsModelId,
    ttsEngineState = ttsEngineState,
    sttEngineState = sttEngineState,
    statusBanner = statusBanner,
    nativeLoadError = nativeLoadError,
    isNativeAvailable = isNativeAvailable,
    voices = voices,
    isPreviewSpeaking = isPreviewSpeaking,
  )

  private fun setScreen(
    state: PhononUiState,
    onSpeakPreview: (String, String) -> Unit = { _, _ -> },
    onSelectVoice: (String) -> Unit = {},
    onCancelPreview: () -> Unit = {},
    onDismissBanner: () -> Unit = {},
    onPreloadTts: () -> Unit = {},
    onUnloadEngines: () -> Unit = {},
  ) {
    composeRule.setContent {
      PhononPocketTheme(darkTheme = true) {
        TtsStudioScreen(
          state = state,
          onSelectVoice = onSelectVoice,
          onSpeakPreview = onSpeakPreview,
          onCancelPreview = onCancelPreview,
          onRewritePreview = { it },
          onOpenAndroidTtsSettings = {},
          onPreloadTts = onPreloadTts,
          onUnloadEngines = onUnloadEngines,
          onToggleKeepHot = {},
          onDismissBanner = onDismissBanner,
        )
      }
    }
  }

  @Test
  fun `status banner shows and dismiss invokes callback`() {
    var dismissed = false
    setScreen(
      state = screenState(statusBanner = "Preview failed: missing weights"),
      onDismissBanner = { dismissed = true },
    )

    composeRule.onNodeWithText("Preview failed: missing weights").assertIsDisplayed()
    composeRule.onNodeWithTag("tts_dismiss_banner_button").performClick()
    assertTrue(dismissed)
  }

  @Test
  fun `native load error banner is persistent and engine badge reports unavailable`() {
    setScreen(
      state = screenState(
        isNativeAvailable = false,
        nativeLoadError = "libphonon_pocket_jni missing",
      ),
    )

    composeRule.onNodeWithText("Native speech runtime unavailable: libphonon_pocket_jni missing")
      .assertIsDisplayed()
    composeRule.onNodeWithTag("tts_dismiss_banner_button").assertDoesNotExist()
    composeRule.onNodeWithText("TTS Unavailable").assertIsDisplayed()
  }

  @Test
  fun `non-4_5M model shows default voice card and auditions with model default voice`() {
    var preview: Pair<String, String>? = null
    setScreen(
      state = screenState(activeTtsModelId = ModelBundleId.PHONON_TTS_13_3M_Q8),
      onSpeakPreview = { text, voice -> preview = text to voice },
    )

    composeRule.onNodeWithTag("tts_studio_list")
      .performScrollToNode(hasTestTag("voice_card_default"))
    composeRule.onNodeWithTag("voice_card_default").assertIsDisplayed()
    composeRule.onNodeWithTag("voice_card_tilly").assertDoesNotExist()
    composeRule.onNodeWithTag("tts_studio_list")
      .performScrollToNode(hasTestTag("voice_audition_default"))
    composeRule.onNodeWithTag("voice_audition_default").performClick()

    val captured = preview
    assertEquals("default", captured?.second)
    assertTrue(captured?.first?.isNotBlank() == true)
  }

  @Test
  fun `preview playing disables auditions and exposes stop near voices`() {
    var cancelled = false
    setScreen(
      state = screenState(isPreviewSpeaking = true),
      onCancelPreview = { cancelled = true },
    )

    composeRule.onNodeWithTag("tts_studio_list")
      .performScrollToNode(hasTestTag("tts_preview_active_row"))
    composeRule.onNodeWithTag("tts_preview_active_row").assertIsDisplayed()
    composeRule.onNodeWithTag("tts_stop_preview_button").performClick()
    assertTrue(cancelled)
    composeRule.onNodeWithTag("tts_studio_list")
      .performScrollToNode(hasTestTag("voice_audition_tilly"))
    composeRule.onNodeWithTag("voice_audition_tilly").assertIsNotEnabled()
  }

  @Test
  fun `engine controls reflect unloaded and ready states`() {
    var uiState by mutableStateOf(screenState())
    composeRule.setContent {
      PhononPocketTheme(darkTheme = true) {
        TtsStudioScreen(
          state = uiState,
          onSelectVoice = {},
          onSpeakPreview = { _, _ -> },
          onCancelPreview = {},
          onRewritePreview = { it },
          onOpenAndroidTtsSettings = {},
          onPreloadTts = {},
          onUnloadEngines = {},
          onToggleKeepHot = {},
          onDismissBanner = {},
        )
      }
    }

    composeRule.onNodeWithTag("tts_studio_list")
      .performScrollToNode(hasTestTag("unload_engines_button"))
    composeRule.onNodeWithTag("preload_tts_button").assertIsEnabled()
    composeRule.onNodeWithTag("unload_engines_button").assertIsNotEnabled()

    composeRule.runOnUiThread {
      uiState = screenState(
        ttsEngineState = EngineLoadState.Ready(1200L, "/models/phonon-4.5m-en-9voices"),
      )
    }
    composeRule.onNodeWithTag("preload_tts_button").assertIsNotEnabled()
    composeRule.onNodeWithTag("unload_engines_button").assertIsEnabled()
  }

  @Test
  fun `preview utterance prefers speakable sandbox text`() {
    assertEquals("Hello world", previewUtteranceFor("  Hello world  ", "fallback"))
    assertEquals("fallback", previewUtteranceFor(" ... ", "fallback"))
    assertEquals("fallback", previewUtteranceFor("", "fallback"))
  }
}
