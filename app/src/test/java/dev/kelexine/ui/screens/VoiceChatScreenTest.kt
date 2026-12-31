// Author: kelexine <https://github.com/kelexine>
// Purpose: Robolectric UI tests for Voice Chat telemetry, empty state, typed fallback, PTT, reasoning foldout, and banner dismissal.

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
import androidx.compose.ui.test.performTextInput
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.ui.theme.PhononPocketTheme
import dev.kelexine.viewmodel.ChatBubble
import dev.kelexine.viewmodel.PhononUiState
import dev.kelexine.viewmodel.VoiceTurnPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceChatScreenTest {

  @get:Rule
  val composeRule = createComposeRule()

  private fun baseState(
    ttsEngineState: EngineLoadState = EngineLoadState.Ready(1200L, "/models/tts"),
    sttEngineState: EngineLoadState = EngineLoadState.Ready(900L, "/models/stt"),
    turnPhase: VoiceTurnPhase = VoiceTurnPhase.IDLE,
    messages: List<ChatBubble> = emptyList(),
    statusBanner: String? = null,
    micPermissionGranted: Boolean = true,
  ): PhononUiState = PhononUiState(
    ttsEngineState = ttsEngineState,
    sttEngineState = sttEngineState,
    turnPhase = turnPhase,
    messages = messages,
    statusBanner = statusBanner,
    micPermissionGranted = micPermissionGranted,
  )

  private fun setScreen(
    state: PhononUiState,
    onPushToTalk: () -> Unit = {},
    onCancelTurn: () -> Unit = {},
    onSendTyped: (String) -> Unit = {},
    onClearChat: () -> Unit = {},
    onRequestMicPermission: () -> Unit = {},
    onNavigateToModels: () -> Unit = {},
    onDismissBanner: () -> Unit = {},
  ) {
    composeRule.setContent {
      PhononPocketTheme(darkTheme = true) {
        VoiceChatScreen(
          state = state,
          onPushToTalk = onPushToTalk,
          onCancelTurn = onCancelTurn,
          onSendTyped = onSendTyped,
          onClearChat = onClearChat,
          onRequestMicPermission = onRequestMicPermission,
          onNavigateToModels = onNavigateToModels,
          onDismissBanner = onDismissBanner,
        )
      }
    }
  }

  @Test
  fun `cold empty state shows telemetry setup card and quick prompt actions`() {
    var navigated = false
    var prompt: String? = null
    setScreen(
      state = baseState(
        ttsEngineState = EngineLoadState.Unloaded,
        sttEngineState = EngineLoadState.Unloaded,
      ),
      onNavigateToModels = { navigated = true },
      onSendTyped = { prompt = it },
    )

    composeRule.onNodeWithText("TTS COLD").assertIsDisplayed()
    composeRule.onNodeWithText("STT COLD").assertIsDisplayed()
    composeRule.onNodeWithText("SPEAKER").assertIsDisplayed()
    composeRule.onNodeWithTag("chat_empty_state")
      .performScrollToNode(hasTestTag("quick_prompt_1"))
    composeRule.onNodeWithTag("quick_prompt_1").assertIsDisplayed()
    composeRule.onNodeWithTag("chat_empty_state")
      .performScrollToNode(hasTestTag("quick_prompt_0"))
    composeRule.onNodeWithTag("quick_prompt_0").assertIsDisplayed()

    composeRule.onNodeWithTag("quick_prompt_0").performClick()
    assertTrue(prompt.orEmpty().contains("sound check"))
    composeRule.onNodeWithTag("chat_empty_state")
      .performScrollToNode(hasTestTag("empty_open_models_button"))
    composeRule.onNodeWithTag("empty_open_models_button").performClick()
    assertTrue(navigated)
  }

  @Test
  fun `hot engines hide setup card`() {
    setScreen(state = baseState())

    composeRule.onNodeWithText("TTS HOT").assertIsDisplayed()
    composeRule.onNodeWithText("STT HOT").assertIsDisplayed()
    composeRule.onNodeWithTag("empty_open_models_button").assertDoesNotExist()
    composeRule.onNodeWithTag("quick_prompt_0").assertIsDisplayed()
  }

  @Test
  fun `typed input sends nonblank text and clears`() {
    var sent: String? = null
    setScreen(state = baseState(), onSendTyped = { sent = it })

    composeRule.onNodeWithTag("send_typed_button").assertIsNotEnabled()
    composeRule.onNodeWithTag("chat_text_input").performTextInput("Hello Phonon")
    composeRule.onNodeWithTag("send_typed_button").assertIsEnabled().performClick()
    assertEquals("Hello Phonon", sent)
    composeRule.onNodeWithTag("send_typed_button").assertIsNotEnabled()
  }

  @Test
  fun `ptt and active turn cancel invoke callbacks`() {
    var pushed = 0
    var cancelled = 0
    setScreen(
      state = baseState(turnPhase = VoiceTurnPhase.RECORDING),
      onPushToTalk = { pushed++ },
      onCancelTurn = { cancelled++ },
    )

    composeRule.onNodeWithTag("ptt_button").performClick()
    composeRule.onNodeWithTag("cancel_turn_button").performClick()
    assertEquals(1, pushed)
    assertEquals(1, cancelled)
    composeRule.onNodeWithText("Listening… Tap to Send").assertIsDisplayed()
  }

  @Test
  fun `idle state hides cancel action and shows tap hint`() {
    setScreen(state = baseState())

    composeRule.onNodeWithTag("cancel_turn_button").assertDoesNotExist()
    composeRule.onNodeWithText("Tap to Talk · Voice: Tilly").assertIsDisplayed()
  }

  @Test
  fun `transcript shows clear action and reasoning stays collapsed until expanded`() {
    var cleared = false
    setScreen(
      state = baseState(
        messages = listOf(
          ChatBubble(id = "u1", isUser = true, text = "Hello", timestampMs = 0L),
          ChatBubble(
            id = "a1",
            isUser = false,
            text = "Hi there",
            reasoning = "secret chain of thought",
            timestampMs = 60_000L,
          ),
        ),
      ),
      onClearChat = { cleared = true },
    )

    composeRule.onNodeWithTag("chat_transcript_list").assertIsDisplayed()
    composeRule.onNodeWithText("Hello").assertIsDisplayed()
    composeRule.onNodeWithText("Hi there").assertIsDisplayed()
    composeRule.onNodeWithText("Thinking").assertIsDisplayed()
    composeRule.onNodeWithText("secret chain of thought").assertDoesNotExist()

    composeRule.onNodeWithTag("reasoning_toggle_a1").performClick()
    composeRule.onNodeWithText("secret chain of thought").assertIsDisplayed()
    composeRule.onNodeWithText("Hide thinking").assertIsDisplayed()

    composeRule.onNodeWithTag("clear_chat_button").performClick()
    assertTrue(cleared)
  }

  @Test
  fun `mic permission banner requests permission`() {
    var requested = false
    setScreen(
      state = baseState(micPermissionGranted = false),
      onRequestMicPermission = { requested = true },
    )

    composeRule.onNodeWithTag("grant_mic_button").assertIsDisplayed().performClick()
    assertTrue(requested)
  }

  @Test
  fun `status banner dismisses manually`() {
    var dismissed = false
    setScreen(
      state = baseState(statusBanner = "Temporary notice"),
      onDismissBanner = { dismissed = true },
    )

    composeRule.onNodeWithText("Temporary notice").assertIsDisplayed()
    composeRule.onNodeWithTag("dismiss_banner_button").performClick()
    assertTrue(dismissed)
  }

  @Test
  fun `status banner auto dismisses after five seconds`() {
    var uiState by mutableStateOf(baseState(statusBanner = "Temporary notice"))
    composeRule.setContent {
      PhononPocketTheme(darkTheme = true) {
        VoiceChatScreen(
          state = uiState,
          onPushToTalk = {},
          onCancelTurn = {},
          onSendTyped = {},
          onClearChat = {},
          onRequestMicPermission = {},
          onNavigateToModels = {},
          onDismissBanner = { uiState = uiState.copy(statusBanner = null) },
        )
      }
    }

    composeRule.onNodeWithText("Temporary notice").assertIsDisplayed()
    composeRule.mainClock.advanceTimeBy(5_000L)
    composeRule.waitForIdle()
    composeRule.onNodeWithText("Temporary notice").assertDoesNotExist()
  }
}
