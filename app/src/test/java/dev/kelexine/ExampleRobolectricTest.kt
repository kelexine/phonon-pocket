// Author: kelexine <https://github.com/kelexine>
// Purpose: Robolectric UI and integration tests for Phonon Pocket MainActivity and navigation flows.

package dev.kelexine

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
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
  fun `user can navigate across Voice Chat, Voices & TTS, Models, and Lab & Config`() {
    composeRule.onNodeWithTag("nav_voice_chat").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_tts_studio").performClick()
    composeRule.onNodeWithTag("tts_studio_list").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_models").performClick()
    composeRule.onNodeWithTag("models_screen_list").assertIsDisplayed()

    composeRule.onNodeWithTag("nav_settings").performClick()
    composeRule.onNodeWithTag("settings_lab_list").assertIsDisplayed()
  }
}
