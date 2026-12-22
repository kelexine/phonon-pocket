// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit and Robolectric tests for :core-native (PhononEngineManager, chunking, benchmark parsing, trimMemory).

package dev.kelexine.nativebridge

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PhononEngineManagerTest {

  @Test
  fun `fallback voices expose all 9 Phonon voices with valid metadata`() {
    val voices = PhononNativeBridge.fallbackVoices
    assertEquals(9, voices.size)
    assertTrue(voices.any { it.name == "Tilly" && it.gender == "female" })
    assertTrue(voices.any { it.name == "Reuben" && it.gender == "male" })
    assertTrue(voices.all { it.checkpointId.isNotBlank() })
  }

  @Test
  fun `fallbackChunkText strips think tags, code fences, and empty text`() {
    assertTrue(PhononEngineManager.fallbackChunkText("   ... !!! ", 100).isEmpty())

    val input = "<think>internal reasoning</think> Hello world. ```rust\nfn main() {}\n``` Ready to speak!"
    val chunks = PhononEngineManager.fallbackChunkText(input, 120)
    assertEquals(1, chunks.size)
    assertEquals("Hello world. Ready to speak!", chunks.first())
  }

  @Test
  fun `fallbackChunkText splits long input along sentence boundaries`() {
    val longText = buildString {
      repeat(8) { idx ->
        append("Sentence number $idx tests bounded streaming chunk lengths cleanly. ")
      }
    }
    val chunks = PhononEngineManager.fallbackChunkText(longText, 90)
    assertTrue("Expected multiple chunks for long input", chunks.size >= 4)
    assertTrue(chunks.all { it.length <= 91 })
    assertTrue(chunks.all { it.any(Char::isLetterOrDigit) })
  }

  @Test
  fun `parseBenchmarkJson parses real device telemetry fields accurately`() {
    val json = """
      {
        "tts_load_ms": 1720,
        "stt_load_ms": 640,
        "time_to_first_audio_ms": 185,
        "tts_synth_ms": 420,
        "tts_audio_duration_sec": 2.4,
        "tts_rtf": 0.175,
        "stt_transcribe_ms": 210,
        "stt_audio_duration_sec": 2.4,
        "stt_rtf": 0.0875,
        "transcript": "hello world",
        "peak_rss_kb": 198656,
        "current_rss_kb": 142336,
        "peak_rss_reset": true,
        "baseline_rss_kb": 98304
      }
    """.trimIndent()

    val metrics = PhononEngineManager.parseBenchmarkJson(json)
    assertEquals(1720L, metrics.ttsLoadMs)
    assertEquals(640L, metrics.sttLoadMs)
    assertEquals(185L, metrics.timeToFirstAudioMs)
    assertEquals(0.175, metrics.ttsRtf!!, 0.0001)
    assertEquals(0.0875, metrics.sttRtf!!, 0.0001)
    assertEquals("hello world", metrics.transcript)
    assertEquals(198656L, metrics.peakRssKb)
    assertEquals(true, metrics.peakRssReset)
    assertEquals(98304L, metrics.baselineRssKb)
    assertNull(metrics.error)
  }

  @Test
  fun `trimMemory unloads engines cleanly on low memory pressure`() = runTest {
    PhononEngineManager.trimMemory(80)
    assertEquals(EngineLoadState.Unloaded, PhononEngineManager.ttsState.value)
    assertEquals(EngineLoadState.Unloaded, PhononEngineManager.sttState.value)
  }

  @Test
  fun `empty audio and blank text short-circuit safely without native library`() = runTest {
    val emptyStt = PhononEngineManager.transcribePcm16k(FloatArray(0))
    assertTrue(emptyStt.isSuccess)
    assertEquals("", emptyStt.getOrNull())

    val session = PhononEngineManager.createTtsSession()
    val emptyTts = PhononEngineManager.synthesizeStream(session, "   !!!  ", "Tilly") { _, _ -> true }
    PhononEngineManager.closeTtsSession(session)
    assertTrue(emptyTts.isSuccess)
    assertEquals(0, emptyTts.getOrNull())
  }
}
