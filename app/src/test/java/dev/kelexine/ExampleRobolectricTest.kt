// Author: kelexine <https://github.com/kelexine>
// Purpose: Robolectric UI and integration tests for Phonon Pocket MainActivity and navigation flows.

package dev.kelexine

import android.content.Context
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule
  val composeRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun `app_name matches Phonon Pocket`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("Phonon Pocket", context.getString(R.string.app_name))
  }

  @Test
  fun `user can navigate across Voice Chat, Voices & TTS, Models, Lab, and Settings`() {
    composeRule.onNodeWithTag("nav_voice_chat").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_tts_studio").performClick()
    composeRule.onNodeWithTag("tts_studio_list").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_models").performClick()
    composeRule.onNodeWithTag("models_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_lab").performClick()
    composeRule.onNodeWithTag("lab_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_settings").performClick()
    composeRule.onNodeWithTag("settings_screen_list").assertIsDisplayed()
  }

  @Test
  fun `lab destination hosts the on-device benchmark controls`() {
    composeRule.onNodeWithTag("nav_lab").performClick()
    composeRule.onNodeWithTag("lab_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("run_benchmark_button"))
    composeRule.onNodeWithTag("benchmark_text_input").assertIsDisplayed()
    composeRule.onNodeWithTag("run_benchmark_button").assertIsDisplayed()
    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("run_matrix_button"))
    composeRule.onNodeWithTag("matrix_card").assertIsDisplayed()
    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("share_benchmark_history_button"))
    composeRule.onNodeWithTag("benchmark_history_card").assertIsDisplayed()
  }

  @Test
  fun `settings subpages open for LLM config, licenses, and about`() {
    composeRule.onNodeWithTag("nav_settings").performClick()
    composeRule.onNodeWithTag("settings_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("settings_screen_list")
      .performScrollToNode(hasTestTag("settings_llm_config_row"))
    composeRule.onNodeWithTag("settings_llm_config_row").performClick()
    composeRule.onNodeWithTag("llm_config_list").assertIsDisplayed()
    composeRule.onNodeWithTag("llm_model_input").assertIsDisplayed()
    composeRule.onNodeWithTag("llm_config_list")
      .performScrollToNode(hasTestTag("save_llm_config_button"))
    composeRule.onNodeWithTag("save_llm_config_button").assertIsDisplayed()
    composeRule.onNodeWithTag("llm_config_list")
      .performScrollToNode(hasTestTag("settings_back_button"))
    composeRule.onNodeWithTag("settings_back_button").performClick()
    composeRule.onNodeWithTag("settings_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("settings_screen_list")
      .performScrollToNode(hasTestTag("settings_licenses_row"))
    composeRule.onNodeWithTag("settings_licenses_row").performClick()
    composeRule.onNodeWithTag("licenses_screen_list").assertIsDisplayed()
    composeRule.onNodeWithTag("licenses_screen_list")
      .performScrollToNode(hasTestTag("cc_by_nc_attribution_card"))
    composeRule.onNodeWithTag("cc_by_nc_attribution_card").assertIsDisplayed()

    composeRule.onNodeWithTag("licenses_screen_list")
      .performScrollToNode(hasText("Phonon 13.3M EN Weights"))
    composeRule.onNodeWithText("Phonon 13.3M EN Weights").assertIsDisplayed()
    composeRule.onNodeWithTag("licenses_screen_list")
      .performScrollToNode(hasText("Phonon 31M EN Weights"))
    composeRule.onNodeWithText("Phonon 31M EN Weights").assertIsDisplayed()
    composeRule.onNodeWithTag("licenses_screen_list")
      .performScrollToNode(hasTestTag("settings_back_button"))
    composeRule.onNodeWithTag("settings_back_button").performClick()
    composeRule.onNodeWithTag("settings_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("settings_screen_list")
      .performScrollToNode(hasTestTag("settings_about_row"))
    composeRule.onNodeWithTag("settings_about_row").performClick()
    composeRule.onNodeWithTag("about_screen_list").assertIsDisplayed()
    composeRule.onNodeWithTag("about_screen_list")
      .performScrollToNode(hasTestTag("about_version_button"))
    composeRule.onNodeWithTag("about_version_button").assertIsDisplayed().assertHasClickAction()
    composeRule.onNodeWithTag("about_screen_list")
      .performScrollToNode(hasTestTag("app_update_card"))
    composeRule.onNodeWithTag("app_update_card").assertIsDisplayed()
  }
}
