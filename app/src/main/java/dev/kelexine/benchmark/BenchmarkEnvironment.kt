// Author: kelexine <https://github.com/kelexine>
// Purpose: Per-run benchmark environment metadata (app build, device model, cold/warm engine mode).

package dev.kelexine.benchmark

import android.os.Build
import dev.kelexine.BuildConfig
import java.util.Locale

/** Sentinel used for environment fields that were not captured (legacy history records). */
const val UNKNOWN_BENCHMARK_ENVIRONMENT = "unknown"

/** Whether the app speech engines were warm when the benchmark started. */
enum class BenchmarkRunMode(val wireValue: String) {
  COLD("cold"),
  WARM("warm"),
  UNKNOWN(UNKNOWN_BENCHMARK_ENVIRONMENT),
  ;

  companion object {
    /** Parses a wire value case-insensitively; returns null for invalid values. */
    fun fromWire(value: String): BenchmarkRunMode? {
      val normalized = value.trim().lowercase(Locale.US)
      return entries.firstOrNull { it.wireValue == normalized }
    }
  }
}

/** Environment snapshot attached to a benchmark run and included in shared JSON exports. */
data class BenchmarkEnvironment(
  val appVersion: String = UNKNOWN_BENCHMARK_ENVIRONMENT,
  val appCommit: String = UNKNOWN_BENCHMARK_ENVIRONMENT,
  val deviceModel: String = UNKNOWN_BENCHMARK_ENVIRONMENT,
  val runMode: BenchmarkRunMode = BenchmarkRunMode.UNKNOWN,
)

/** Captures the current app build and device model for a new benchmark run. */
fun captureBenchmarkEnvironment(runMode: BenchmarkRunMode): BenchmarkEnvironment =
  BenchmarkEnvironment(
    appVersion = normalizeBenchmarkEnvironmentField(BuildConfig.VERSION_NAME),
    appCommit = normalizeBenchmarkEnvironmentField(BuildConfig.GIT_COMMIT),
    deviceModel = formatDeviceModel(Build.MANUFACTURER, Build.MODEL),
    runMode = runMode,
  )

/**
 * A run is warm only when every installed engine the benchmark will use was already
 * [dev.kelexine.nativebridge.EngineLoadState.Ready] before the run started.
 */
internal fun detectBenchmarkRunMode(
  ttsInUse: Boolean,
  ttsWarm: Boolean,
  sttInUse: Boolean,
  sttWarm: Boolean,
): BenchmarkRunMode {
  if (!ttsInUse && !sttInUse) return BenchmarkRunMode.COLD
  val ttsReady = !ttsInUse || ttsWarm
  val sttReady = !sttInUse || sttWarm
  return if (ttsReady && sttReady) BenchmarkRunMode.WARM else BenchmarkRunMode.COLD
}

/** Formats manufacturer + model once, avoiding duplicated prefixes and blank values. */
internal fun formatDeviceModel(manufacturer: String?, model: String?): String {
  val normalizedManufacturer = normalizeDevicePart(manufacturer)
  val normalizedModel = normalizeDevicePart(model)
  val combined = when {
    normalizedManufacturer.isEmpty() -> normalizedModel
    normalizedModel.isEmpty() -> normalizedManufacturer
    normalizedModel.equals(normalizedManufacturer, ignoreCase = true) -> normalizedModel
    normalizedModel.startsWith("$normalizedManufacturer ", ignoreCase = true) -> normalizedModel
    else -> "$normalizedManufacturer $normalizedModel"
  }
  return combined.ifBlank { UNKNOWN_BENCHMARK_ENVIRONMENT }
}

internal fun normalizeBenchmarkEnvironmentField(value: String?): String =
  value?.trim()?.takeIf { it.isNotEmpty() } ?: UNKNOWN_BENCHMARK_ENVIRONMENT

private val DEVICE_WHITESPACE = Regex("\\s+")

private fun normalizeDevicePart(value: String?): String =
  value?.trim()?.replace(DEVICE_WHITESPACE, " ").orEmpty()
