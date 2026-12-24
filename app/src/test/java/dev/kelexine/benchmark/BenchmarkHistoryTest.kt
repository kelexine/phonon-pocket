// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit tests for benchmark history diff math, JSON codec, persistence cap, and fail-closed corruption handling.

package dev.kelexine.benchmark

import dev.kelexine.models.ModelBundleId
import dev.kelexine.nativebridge.BenchmarkMetrics
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BenchmarkHistoryTest {

  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun `comparisons use previous and earliest matching run context only`() {
    val oldest = record(
      id = "oldest",
      timestampMs = 100L,
      metrics = metrics(ttfa = 1000L, ttsRtf = 0.5, sttRtf = 0.25, peakRssKb = 100_000L),
    )
    val otherVoice = record(
      id = "other",
      timestampMs = 200L,
      voice = "Ryan",
      metrics = metrics(ttfa = 500L, ttsRtf = 0.2, sttRtf = 0.1, peakRssKb = 50_000L),
    )
    val middle = record(
      id = "middle",
      timestampMs = 300L,
      metrics = metrics(ttfa = 900L, ttsRtf = 0.4, sttRtf = 0.25, peakRssKb = 90_000L),
    )
    val newest = record(
      id = "newest",
      timestampMs = 400L,
      metrics = metrics(ttfa = 800L, ttsRtf = 0.5, sttRtf = 0.2, peakRssKb = 110_000L),
    )
    val history = listOf(newest, middle, otherVoice, oldest)

    val comparisons = computeBenchmarkComparisons(history)

    val newestComparison = comparisons.getValue("newest")
    val newestPrev = newestComparison.previous ?: error("expected previous delta")
    assertEquals(-11.1111, newestPrev.ttfaPercent ?: 0.0, 0.001)
    assertEquals(25.0, newestPrev.ttsRtfPercent ?: 0.0, 0.001)
    assertEquals(-20.0, newestPrev.sttRtfPercent ?: 0.0, 0.001)
    assertEquals(22.2222, newestPrev.peakRssPercent ?: 0.0, 0.001)

    val newestBase = newestComparison.baseline ?: error("expected baseline delta")
    assertEquals(-20.0, newestBase.ttfaPercent ?: 0.0, 0.001)
    assertEquals(0.0, newestBase.ttsRtfPercent ?: 0.0, 0.001)
    assertEquals(-20.0, newestBase.sttRtfPercent ?: 0.0, 0.001)
    assertEquals(10.0, newestBase.peakRssPercent ?: 0.0, 0.001)

    val middleComparison = comparisons.getValue("middle")
    assertEquals(middleComparison.previous, middleComparison.baseline)
    assertEquals(-10.0, middleComparison.previous?.ttfaPercent ?: 0.0, 0.001)

    assertNull(comparisons.getValue("other").previous)
    assertNull(comparisons.getValue("other").baseline)
    assertNull(comparisons.getValue("oldest").previous)
    assertNull(comparisons.getValue("oldest").baseline)
  }

  @Test
  fun `export JSON round trips and includes model name and export timestamp`() {
    val original = record(
      id = "run-1",
      timestampMs = 1_700_000_000_000L,
      phrase = "Hello Phonon",
      metrics = BenchmarkMetrics(
        ttsLoadMs = 1432L,
        sttLoadMs = 876L,
        timeToFirstAudioMs = 812L,
        ttsSynthMs = 2100L,
        ttsAudioDurationSec = 4.25,
        ttsRtf = 0.4941,
        sttTranscribeMs = 640L,
        sttAudioDurationSec = 4.0,
        sttRtf = 0.16,
        transcript = "hello phonon",
        peakRssKb = 412_345L,
        currentRssKb = 355_555L,
        peakRssReset = true,
        baselineRssKb = 320_000L,
      ),
    )

    val encoded = BenchmarkHistoryJson.encodeExport(listOf(original), exportedAtMs = 1_700_000_999_000L)
    val root = JSONObject(encoded)
    assertEquals(BenchmarkHistoryJson.SCHEMA_VERSION, root.getInt("schema_version"))
    assertEquals(1_700_000_999_000L, root.getLong("exported_at_ms"))
    assertEquals(
      "Phonon 4.5M EN (9 Voices, Q8)",
      root.getJSONArray("runs").getJSONObject(0).getString("model_name"),
    )

    val decoded = BenchmarkHistoryJson.decodeHistory(encoded)
    assertEquals(listOf(original), decoded)
  }

  @Test
  fun `decoder rejects malformed unsupported and failed records explicitly`() {
    assertIllegalArgument { BenchmarkHistoryJson.decodeHistory("not json") }

    val unsupported = JSONObject()
      .put("schema_version", 99)
      .put("runs", org.json.JSONArray())
      .toString()
    assertIllegalArgument { BenchmarkHistoryJson.decodeHistory(unsupported) }

    val failedRecord = record(
      id = "failed",
      timestampMs = 100L,
      metrics = BenchmarkMetrics(error = "TTS load failed"),
    )
    val failedJson = BenchmarkHistoryJson.encodeHistory(listOf(failedRecord))
    assertIllegalArgument { BenchmarkHistoryJson.decodeHistory(failedJson) }
  }

  @Test
  fun `store persists newest first caps at max records and refuses corrupt overwrite`() = runTest {
    val historyFile = File(tempFolder.newFolder("history"), "benchmark-history.json")
    val store = BenchmarkHistoryStore(historyFile = historyFile, maxRecords = 2)
    val first = record(id = "first", timestampMs = 100L)
    val second = record(id = "second", timestampMs = 200L)
    val third = record(id = "third", timestampMs = 300L)

    assertEquals(listOf(first), store.append(first).getOrThrow())
    assertEquals(listOf(second, first), store.append(second).getOrThrow())
    assertEquals(listOf(third, second), store.append(third).getOrThrow())
    assertEquals(listOf(third, second), store.load().getOrThrow())
    assertTrue(historyFile.exists())

    historyFile.writeText("{broken", Charsets.UTF_8)
    val appendResult = store.append(record(id = "fourth", timestampMs = 400L))
    assertTrue(appendResult.isFailure)
    assertTrue(appendResult.exceptionOrNull()?.message.orEmpty().contains("Failed to save benchmark history"))
    assertEquals("{broken", historyFile.readText(Charsets.UTF_8))

    val loadResult = store.load()
    assertTrue(loadResult.isFailure)
    val loadError = loadResult.exceptionOrNull()
    assertTrue(loadError?.message.orEmpty().contains("Failed to load benchmark history"))
    assertFalse(historyFile.readText(Charsets.UTF_8).isEmpty())
  }

  private fun record(
    id: String,
    timestampMs: Long,
    modelId: ModelBundleId = ModelBundleId.PHONON_TTS_4_5M_Q8,
    voice: String = "Tilly",
    phrase: String = "Hello",
    metrics: BenchmarkMetrics = metrics(),
  ): BenchmarkRecord = BenchmarkRecord(
    id = id,
    timestampMs = timestampMs,
    modelId = modelId,
    voice = voice,
    phrase = phrase,
    metrics = metrics,
  )

  private fun metrics(
    ttfa: Long? = 100L,
    ttsRtf: Double? = 0.5,
    sttRtf: Double? = 0.25,
    peakRssKb: Long? = 100_000L,
  ): BenchmarkMetrics = BenchmarkMetrics(
    timeToFirstAudioMs = ttfa,
    ttsRtf = ttsRtf,
    sttRtf = sttRtf,
    peakRssKb = peakRssKb,
    transcript = "hello",
  )

  private fun assertIllegalArgument(block: () -> Unit) {
    val error = runCatching(block).exceptionOrNull()
    assertTrue("Expected IllegalArgumentException but got $error", error is IllegalArgumentException)
  }
}
