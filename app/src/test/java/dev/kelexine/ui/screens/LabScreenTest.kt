// Author: kelexine <https://github.com/kelexine>
// Purpose: Robolectric UI tests for Lab history cards, regression badges, share action, and A/B matrix states.

package dev.kelexine.ui.screens

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dev.kelexine.benchmark.BenchmarkMatrixResult
import dev.kelexine.benchmark.BenchmarkMatrixState
import dev.kelexine.benchmark.BenchmarkRecord
import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelStatus
import dev.kelexine.nativebridge.BenchmarkMetrics
import dev.kelexine.ui.theme.PhononPocketTheme
import dev.kelexine.viewmodel.PhononUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LabScreenTest {

  @get:Rule
  val composeRule = createComposeRule()

  @Test
  fun `empty history disables share and shows hint`() {
    setScreen(PhononUiState())

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("share_benchmark_history_button"))
    composeRule.onNodeWithTag("share_benchmark_history_button").assertIsNotEnabled()
    composeRule.onNodeWithTag("benchmark_history_empty").assertIsDisplayed()
  }

  @Test
  fun `history items show runs deltas and share invokes callback`() {
    var shared = false
    val base = record(
      id = "base",
      timestampMs = 100L,
      metrics = metrics(ttfa = 1000L, ttsRtf = 0.5, sttRtf = 0.25, peakRssKb = 100_000L),
    )
    val latest = record(
      id = "latest",
      timestampMs = 200L,
      metrics = metrics(ttfa = 900L, ttsRtf = 0.4, sttRtf = 0.25, peakRssKb = 90_000L),
    )
    setScreen(
      state = PhononUiState(benchmarkHistory = listOf(latest, base)),
      onShareHistory = { shared = true },
    )

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("benchmark_history_item_0"))
    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("share_benchmark_history_button"))
    composeRule.onNodeWithTag("share_benchmark_history_button").assertIsEnabled().performClick()
    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("benchmark_history_item_0"))
    composeRule.onNodeWithTag("benchmark_history_item_0").assertIsDisplayed()
    assertTrue(
      composeRule.onAllNodesWithText("Phonon 4.5M EN (9 Voices, Q8)").fetchSemanticsNodes().isNotEmpty(),
    )
    assertTrue(composeRule.onAllNodesWithText("prev -10.0%").fetchSemanticsNodes().isNotEmpty())
    assertTrue(composeRule.onAllNodesWithText("base -10.0%").fetchSemanticsNodes().isNotEmpty())
    assertTrue(composeRule.onAllNodesWithText("prev -20.0%").fetchSemanticsNodes().isNotEmpty())
    assertEquals(2, composeRule.onAllNodesWithText("prev -10.0%").fetchSemanticsNodes().size)
    assertTrue(shared)
  }

  @Test
  fun `matrix requires two installed TTS checkpoints`() {
    setScreen(
      state = PhononUiState(
        modelStatuses = mapOf(
          ModelBundleId.PHONON_TTS_4_5M_Q8 to ModelStatus.Installed(1L, emptyMap()),
        ),
      ),
    )

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("run_matrix_button"))
    composeRule.onNodeWithTag("run_matrix_button").assertIsNotEnabled()
    composeRule.onNodeWithTag("matrix_requires_two_models").assertIsDisplayed()
  }

  @Test
  fun `matrix run passes benchmark phrase when two checkpoints are installed`() {
    var launchedPhrase: String? = null
    setScreen(
      state = PhononUiState(
        modelStatuses = mapOf(
          ModelBundleId.PHONON_TTS_4_5M_Q8 to ModelStatus.Installed(1L, emptyMap()),
          ModelBundleId.PHONON_TTS_13_3M_Q8 to ModelStatus.Installed(1L, emptyMap()),
        ),
      ),
      onRunMatrix = { launchedPhrase = it },
    )

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("run_matrix_button"))
    composeRule.onNodeWithTag("run_matrix_button").assertIsEnabled().performClick()
    assertFalse(launchedPhrase.isNullOrBlank())
    assertTrue(launchedPhrase.orEmpty().contains("Phonon Pocket"))
  }

  @Test
  fun `running matrix shows progress and cancel callback`() {
    var cancelled = false
    val firstResult = BenchmarkMatrixResult(
      modelId = ModelBundleId.PHONON_TTS_4_5M_Q8,
      voice = "Tilly",
      metrics = metrics(ttfa = 700L, ttsRtf = 0.4, sttRtf = 0.25, peakRssKb = 100_000L),
    )
    setScreen(
      state = PhononUiState(
        modelStatuses = mapOf(
          ModelBundleId.PHONON_TTS_4_5M_Q8 to ModelStatus.Installed(1L, emptyMap()),
          ModelBundleId.PHONON_TTS_13_3M_Q8 to ModelStatus.Installed(1L, emptyMap()),
        ),
        benchmarkMatrix = BenchmarkMatrixState(
          isRunning = true,
          currentModelId = ModelBundleId.PHONON_TTS_13_3M_Q8,
          totalModels = 2,
          results = listOf(firstResult),
        ),
      ),
      onCancelMatrix = { cancelled = true },
    )

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("matrix_progress"))
    composeRule.onNodeWithTag("matrix_progress").assertIsDisplayed()
    composeRule.onNodeWithText("Benchmarking: Phonon 13.3M EN (Q8) (1/2)").assertIsDisplayed()
    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("cancel_matrix_button"))
    composeRule.onNodeWithTag("cancel_matrix_button").assertIsEnabled().performClick()
    assertTrue(cancelled)
  }

  @Test
  fun `matrix table highlights best metrics and shows transcripts`() {
    val result45 = BenchmarkMatrixResult(
      modelId = ModelBundleId.PHONON_TTS_4_5M_Q8,
      voice = "Tilly",
      metrics = metrics(
        ttfa = 700L,
        ttsRtf = 0.4,
        sttRtf = 0.25,
        peakRssKb = 100_000L,
        transcript = "four point five transcript",
      ),
    )
    val result13 = BenchmarkMatrixResult(
      modelId = ModelBundleId.PHONON_TTS_13_3M_Q8,
      voice = "default",
      metrics = metrics(
        ttfa = 900L,
        ttsRtf = 0.5,
        sttRtf = 0.2,
        peakRssKb = 120_000L,
        transcript = "thirteen point three transcript",
      ),
    )
    setScreen(
      state = PhononUiState(
        modelStatuses = mapOf(
          ModelBundleId.PHONON_TTS_4_5M_Q8 to ModelStatus.Installed(1L, emptyMap()),
          ModelBundleId.PHONON_TTS_13_3M_Q8 to ModelStatus.Installed(1L, emptyMap()),
        ),
        benchmarkMatrix = BenchmarkMatrixState(
          totalModels = 2,
          results = listOf(result45, result13),
          statusMessage = "Matrix completed 2 of 2 models. Active warm engine state restored.",
        ),
      ),
    )

    composeRule.onNodeWithTag("lab_screen_list")
      .performScrollToNode(hasTestTag("matrix_table"))
    composeRule.onNodeWithTag("matrix_table").assertExists()
    composeRule.onNodeWithTag("matrix_best_ttfa_PHONON_TTS_4_5M_Q8").assertExists()
    composeRule.onNodeWithTag("matrix_best_stt_rtf_PHONON_TTS_13_3M_Q8").assertExists()
    composeRule.onNodeWithTag("matrix_best_ttfa_PHONON_TTS_13_3M_Q8").assertDoesNotExist()
    assertTrue(
      composeRule.onAllNodesWithText("thirteen point three transcript").fetchSemanticsNodes().isNotEmpty(),
    )
    composeRule.onNodeWithText("Matrix completed 2 of 2 models. Active warm engine state restored.")
      .assertExists()
  }

  private fun setScreen(
    state: PhononUiState,
    onShareHistory: () -> Unit = {},
    onRunMatrix: (String) -> Unit = {},
    onCancelMatrix: () -> Unit = {},
  ) {
    composeRule.setContent {
      PhononPocketTheme(darkTheme = true) {
        LabScreen(
          state = state,
          onRunBenchmark = {},
          onRunMatrix = onRunMatrix,
          onCancelMatrix = onCancelMatrix,
          onShareHistory = onShareHistory,
        )
      }
    }
  }

  private fun record(
    id: String,
    timestampMs: Long,
    metrics: BenchmarkMetrics,
  ): BenchmarkRecord = BenchmarkRecord(
    id = id,
    timestampMs = timestampMs,
    modelId = ModelBundleId.PHONON_TTS_4_5M_Q8,
    voice = "Tilly",
    phrase = "Hello Phonon",
    metrics = metrics,
  )

  private fun metrics(
    ttfa: Long,
    ttsRtf: Double,
    sttRtf: Double,
    peakRssKb: Long,
    transcript: String = "hello",
  ): BenchmarkMetrics = BenchmarkMetrics(
    timeToFirstAudioMs = ttfa,
    ttsRtf = ttsRtf,
    sttRtf = sttRtf,
    peakRssKb = peakRssKb,
    transcript = transcript,
  )
}
