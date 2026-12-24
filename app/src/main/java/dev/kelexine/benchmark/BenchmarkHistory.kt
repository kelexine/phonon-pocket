// Author: kelexine <https://github.com/kelexine>
// Purpose: Benchmark history records and pure regression-diff calculations for comparable runs.

package dev.kelexine.benchmark

import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelCatalog
import dev.kelexine.nativebridge.BenchmarkMetrics
import java.util.Locale

/** Maximum saved benchmark runs retained on disk. */
const val MAX_BENCHMARK_HISTORY_RECORDS = 50

/** One persisted successful on-device benchmark run. */
data class BenchmarkRecord(
  val id: String,
  val timestampMs: Long,
  val modelId: ModelBundleId,
  val voice: String,
  val phrase: String,
  val metrics: BenchmarkMetrics,
  val environment: BenchmarkEnvironment = BenchmarkEnvironment(),
) {
  /** Human-readable checkpoint name derived from the catalog. */
  val modelDisplayName: String
    get() = ModelCatalog.findById(modelId).displayName
}

/** Percentage deltas for one benchmark run against a reference run; negative means lower/better. */
data class BenchmarkMetricDelta(
  val ttfaPercent: Double? = null,
  val ttsRtfPercent: Double? = null,
  val sttRtfPercent: Double? = null,
  val peakRssPercent: Double? = null,
) {
  /** True when no comparable metric had both a current and reference value. */
  val hasAnyValue: Boolean
    get() = ttfaPercent != null || ttsRtfPercent != null || sttRtfPercent != null || peakRssPercent != null
}

/** Deltas against the previous comparable run and the earliest comparable baseline run. */
data class BenchmarkComparison(
  val previous: BenchmarkMetricDelta? = null,
  val baseline: BenchmarkMetricDelta? = null,
)

/** True when the native benchmark produced measurements that belong in history. */
fun BenchmarkMetrics.isSuccessfulBenchmarkRun(): Boolean {
  if (!error.isNullOrBlank()) return false
  return ttsLoadMs != null ||
    sttLoadMs != null ||
    timeToFirstAudioMs != null ||
    ttsRtf != null ||
    sttRtf != null ||
    peakRssKb != null
}

/**
 * Computes previous and baseline deltas for every run, matching only runs with the same
 * TTS checkpoint, voice, and utterance so mixed workloads never produce misleading regressions.
 */
fun computeBenchmarkComparisons(
  recordsNewestFirst: List<BenchmarkRecord>,
): Map<String, BenchmarkComparison> {
  val chronological = recordsNewestFirst.sortedBy { it.timestampMs }
  val previousByKey = mutableMapOf<BenchmarkComparableKey, BenchmarkMetrics>()
  val baselineByKey = mutableMapOf<BenchmarkComparableKey, BenchmarkMetrics>()
  val comparisons = LinkedHashMap<String, BenchmarkComparison>(chronological.size)
  for (record in chronological) {
    val key = record.comparableKey()
    val previousMetrics = previousByKey[key]
    val baselineMetrics = baselineByKey[key]
    val previousDelta = previousMetrics
      ?.let { computeMetricDelta(record.metrics, it) }
      ?.takeIf { it.hasAnyValue }
    val baselineDelta = baselineMetrics
      ?.let { computeMetricDelta(record.metrics, it) }
      ?.takeIf { it.hasAnyValue }
    comparisons[record.id] = BenchmarkComparison(
      previous = previousDelta,
      baseline = baselineDelta,
    )
    previousByKey[key] = record.metrics
    if (baselineMetrics == null) baselineByKey[key] = record.metrics
  }
  return comparisons
}

private data class BenchmarkComparableKey(
  val modelId: ModelBundleId,
  val voice: String,
  val phrase: String,
)

private fun BenchmarkRecord.comparableKey(): BenchmarkComparableKey = BenchmarkComparableKey(
  modelId = modelId,
  voice = voice.trim().lowercase(Locale.US),
  phrase = phrase.trim(),
)

private fun computeMetricDelta(
  current: BenchmarkMetrics,
  reference: BenchmarkMetrics,
): BenchmarkMetricDelta = BenchmarkMetricDelta(
  ttfaPercent = percentDelta(
    current.timeToFirstAudioMs?.toDouble(),
    reference.timeToFirstAudioMs?.toDouble(),
  ),
  ttsRtfPercent = percentDelta(current.ttsRtf, reference.ttsRtf),
  sttRtfPercent = percentDelta(current.sttRtf, reference.sttRtf),
  peakRssPercent = percentDelta(
    current.peakRssKb?.toDouble(),
    reference.peakRssKb?.toDouble(),
  ),
)

private fun percentDelta(current: Double?, reference: Double?): Double? {
  if (current == null || reference == null) return null
  if (!current.isFinite() || !reference.isFinite() || reference <= 0.0) return null
  return ((current - reference) / reference) * 100.0
}
