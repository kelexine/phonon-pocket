// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit tests for benchmark environment formatting and cold/warm run-mode detection.

package dev.kelexine.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BenchmarkEnvironmentTest {

  @Test
  fun `device model combines manufacturer and model without duplication`() {
    assertEquals("CUBOT P50", formatDeviceModel("CUBOT", "CUBOT P50"))
    assertEquals("Google Pixel 9", formatDeviceModel("Google", "Pixel 9"))
    assertEquals("Google Pixel 9", formatDeviceModel("  Google ", " Pixel   9 "))
    assertEquals("Google", formatDeviceModel("Google", ""))
    assertEquals("Pixel 9", formatDeviceModel(null, "Pixel 9"))
    assertEquals(UNKNOWN_BENCHMARK_ENVIRONMENT, formatDeviceModel(" ", "\t"))
  }

  @Test
  fun `run mode is warm only when every engine in use is already ready`() {
    assertEquals(
      BenchmarkRunMode.WARM,
      detectBenchmarkRunMode(ttsInUse = true, ttsWarm = true, sttInUse = true, sttWarm = true),
    )
    assertEquals(
      BenchmarkRunMode.COLD,
      detectBenchmarkRunMode(ttsInUse = true, ttsWarm = true, sttInUse = true, sttWarm = false),
    )
    assertEquals(
      BenchmarkRunMode.COLD,
      detectBenchmarkRunMode(ttsInUse = true, ttsWarm = false, sttInUse = true, sttWarm = true),
    )
    assertEquals(
      BenchmarkRunMode.WARM,
      detectBenchmarkRunMode(ttsInUse = true, ttsWarm = true, sttInUse = false, sttWarm = false),
    )
    assertEquals(
      BenchmarkRunMode.WARM,
      detectBenchmarkRunMode(ttsInUse = false, ttsWarm = false, sttInUse = true, sttWarm = true),
    )
    assertEquals(
      BenchmarkRunMode.COLD,
      detectBenchmarkRunMode(ttsInUse = false, ttsWarm = false, sttInUse = false, sttWarm = false),
    )
  }

  @Test
  fun `run mode wire values parse case-insensitively and reject invalid labels`() {
    assertEquals(BenchmarkRunMode.COLD, BenchmarkRunMode.fromWire("cold"))
    assertEquals(BenchmarkRunMode.WARM, BenchmarkRunMode.fromWire(" WARM "))
    assertEquals(BenchmarkRunMode.UNKNOWN, BenchmarkRunMode.fromWire("unknown"))
    assertNull(BenchmarkRunMode.fromWire("lukewarm"))
    assertEquals(UNKNOWN_BENCHMARK_ENVIRONMENT, normalizeBenchmarkEnvironmentField("  "))
    assertEquals("v3.1.0+844baaf", normalizeBenchmarkEnvironmentField(" v3.1.0+844baaf "))
  }
}
