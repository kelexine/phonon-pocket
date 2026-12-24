// Author: kelexine <https://github.com/kelexine>
// Purpose: Versioned JSON codec for persisted and shared benchmark history records.

package dev.kelexine.benchmark

import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelCatalog
import dev.kelexine.nativebridge.BenchmarkMetrics
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Versioned JSON envelope helpers for benchmark history. */
object BenchmarkHistoryJson {
  const val SCHEMA_VERSION = 2
  private const val LEGACY_SCHEMA_VERSION = 1
  private const val KEY_SCHEMA_VERSION = "schema_version"
  private const val KEY_EXPORTED_AT_MS = "exported_at_ms"
  private const val KEY_RUNS = "runs"

  fun encodeHistory(records: List<BenchmarkRecord>): String =
    encodeEnvelope(records, exportedAtMs = null)

  fun encodeExport(records: List<BenchmarkRecord>, exportedAtMs: Long): String =
    encodeEnvelope(records, exportedAtMs = exportedAtMs)

  fun decodeHistory(raw: String): List<BenchmarkRecord> {
    val root = parseObject(raw, "benchmark history")
    val schemaVersion = root.optInt(KEY_SCHEMA_VERSION, -1)
    if (schemaVersion != SCHEMA_VERSION && schemaVersion != LEGACY_SCHEMA_VERSION) {
      throw IllegalArgumentException(
        "Unsupported benchmark history schema version $schemaVersion " +
          "(expected $LEGACY_SCHEMA_VERSION or $SCHEMA_VERSION).",
      )
    }
    val runs = root.optJSONArray(KEY_RUNS)
      ?: throw IllegalArgumentException("Benchmark history JSON is missing the '$KEY_RUNS' array.")
    return buildList(runs.length()) {
      for (index in 0 until runs.length()) {
        val item = runs.optJSONObject(index)
          ?: throw IllegalArgumentException("Benchmark history run $index is not a JSON object.")
        add(decodeRecord(item, index, schemaVersion))
      }
    }
  }

  private fun encodeEnvelope(records: List<BenchmarkRecord>, exportedAtMs: Long?): String {
    val root = JSONObject()
    root.put(KEY_SCHEMA_VERSION, SCHEMA_VERSION)
    if (exportedAtMs != null) root.put(KEY_EXPORTED_AT_MS, exportedAtMs)
    val runs = JSONArray()
    records.forEach { runs.put(encodeRecord(it)) }
    root.put(KEY_RUNS, runs)
    return root.toString(2)
  }

  private fun encodeRecord(record: BenchmarkRecord): JSONObject = JSONObject().apply {
    put("id", record.id)
    put("timestamp_ms", record.timestampMs)
    put("model_id", record.modelId.name)
    put("model_name", record.modelDisplayName)
    put("voice", record.voice)
    put("phrase", record.phrase)
    put("app_version", record.environment.appVersion)
    put("app_commit", record.environment.appCommit)
    put("device_model", record.environment.deviceModel)
    put("run_mode", record.environment.runMode.wireValue)
    put("metrics", encodeMetrics(record.metrics))
  }

  private fun encodeMetrics(metrics: BenchmarkMetrics): JSONObject = JSONObject().apply {
    putNullable("tts_load_ms", metrics.ttsLoadMs)
    putNullable("stt_load_ms", metrics.sttLoadMs)
    putNullable("time_to_first_audio_ms", metrics.timeToFirstAudioMs)
    putNullable("tts_synth_ms", metrics.ttsSynthMs)
    putNullable("tts_audio_duration_sec", finiteOrNull(metrics.ttsAudioDurationSec))
    putNullable("tts_rtf", finiteOrNull(metrics.ttsRtf))
    putNullable("stt_transcribe_ms", metrics.sttTranscribeMs)
    putNullable("stt_audio_duration_sec", finiteOrNull(metrics.sttAudioDurationSec))
    putNullable("stt_rtf", finiteOrNull(metrics.sttRtf))
    putNullable("transcript", metrics.transcript)
    putNullable("peak_rss_kb", metrics.peakRssKb)
    putNullable("current_rss_kb", metrics.currentRssKb)
    put("peak_rss_reset", metrics.peakRssReset)
    putNullable("baseline_rss_kb", metrics.baselineRssKb)
    putNullable("error", metrics.error)
  }

  private fun decodeRecord(obj: JSONObject, index: Int, schemaVersion: Int): BenchmarkRecord {
    val id = obj.requireNonBlankString("id", index)
    val timestampMs = obj.requireLong("timestamp_ms", index)
    if (timestampMs < 0L) {
      throw IllegalArgumentException("Benchmark history run $index has a negative timestamp.")
    }
    val modelId = parseModelId(obj.requireNonBlankString("model_id", index), index)
    val voice = obj.requireNonBlankString("voice", index)
    val phrase = if (obj.has("phrase") && !obj.isNull("phrase")) obj.getString("phrase") else ""
    val metricsObj = obj.optJSONObject("metrics")
      ?: throw IllegalArgumentException("Benchmark history run $index is missing metrics.")
    val metrics = decodeMetrics(metricsObj)
    if (!metrics.isSuccessfulBenchmarkRun()) {
      throw IllegalArgumentException("Benchmark history run $index contains a failed or empty benchmark.")
    }
    val environment = if (schemaVersion == LEGACY_SCHEMA_VERSION) {
      BenchmarkEnvironment()
    } else {
      decodeEnvironment(obj, index)
    }
    return BenchmarkRecord(
      id = id,
      timestampMs = timestampMs,
      modelId = modelId,
      voice = voice,
      phrase = phrase,
      metrics = metrics,
      environment = environment,
    )
  }

  private fun decodeEnvironment(obj: JSONObject, index: Int): BenchmarkEnvironment {
    val runModeRaw = obj.requireNonBlankString("run_mode", index)
    val runMode = BenchmarkRunMode.fromWire(runModeRaw)
      ?: throw IllegalArgumentException("Benchmark history run $index has invalid run_mode '$runModeRaw'.")
    return BenchmarkEnvironment(
      appVersion = obj.requireNonBlankString("app_version", index),
      appCommit = obj.requireNonBlankString("app_commit", index),
      deviceModel = obj.requireNonBlankString("device_model", index),
      runMode = runMode,
    )
  }

  private fun decodeMetrics(obj: JSONObject): BenchmarkMetrics = BenchmarkMetrics(
    ttsLoadMs = obj.optLongOrNull("tts_load_ms"),
    sttLoadMs = obj.optLongOrNull("stt_load_ms"),
    timeToFirstAudioMs = obj.optLongOrNull("time_to_first_audio_ms"),
    ttsSynthMs = obj.optLongOrNull("tts_synth_ms"),
    ttsAudioDurationSec = obj.optDoubleOrNull("tts_audio_duration_sec"),
    ttsRtf = obj.optDoubleOrNull("tts_rtf"),
    sttTranscribeMs = obj.optLongOrNull("stt_transcribe_ms"),
    sttAudioDurationSec = obj.optDoubleOrNull("stt_audio_duration_sec"),
    sttRtf = obj.optDoubleOrNull("stt_rtf"),
    transcript = obj.optStringOrNull("transcript"),
    peakRssKb = obj.optLongOrNull("peak_rss_kb"),
    currentRssKb = obj.optLongOrNull("current_rss_kb"),
    peakRssReset = obj.optBoolean("peak_rss_reset", false),
    baselineRssKb = obj.optLongOrNull("baseline_rss_kb"),
    error = obj.optStringOrNull("error"),
  )

  private fun parseObject(raw: String, label: String): JSONObject = try {
    JSONObject(raw)
  } catch (error: JSONException) {
    throw IllegalArgumentException("Invalid $label JSON: ${error.message}", error)
  }

  private fun parseModelId(raw: String, index: Int): ModelBundleId =
    ModelBundleId.entries.firstOrNull { it.name == raw }
      ?: throw IllegalArgumentException("Benchmark history run $index has unknown model_id '$raw'.")

  private fun JSONObject.requireNonBlankString(key: String, index: Int): String {
    if (!has(key) || isNull(key)) {
      throw IllegalArgumentException("Benchmark history run $index is missing '$key'.")
    }
    val value = getString(key).trim()
    if (value.isEmpty()) {
      throw IllegalArgumentException("Benchmark history run $index has an empty '$key'.")
    }
    return value
  }

  private fun JSONObject.requireLong(key: String, index: Int): Long {
    if (!has(key) || isNull(key)) {
      throw IllegalArgumentException("Benchmark history run $index is missing '$key'.")
    }
    return getLong(key)
  }

  private fun JSONObject.optLongOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) getLong(key) else null

  private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) getDouble(key) else null

  private fun JSONObject.optStringOrNull(key: String): String? =
    if (has(key) && !isNull(key)) getString(key) else null

  private fun JSONObject.putNullable(key: String, value: Any?) {
    put(key, value ?: JSONObject.NULL)
  }

  private fun finiteOrNull(value: Double?): Double? =
    value?.takeIf { it.isFinite() }
}
