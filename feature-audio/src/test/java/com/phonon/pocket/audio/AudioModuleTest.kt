// Author: kelexine <https://github.com/kelexine>
// Purpose: Unit and Robolectric tests for :feature-audio (AudioSessionManager focus/noisy interruptions, PCM conversion, RMS metering).

package com.phonon.pocket.audio

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AudioModuleTest {

  @Test
  fun `pcm16LeToFloatArray converts little-endian 16-bit PCM accurately`() {
    val buf = ByteBuffer.allocate(6).order(ByteOrder.LITTLE_ENDIAN)
    buf.putShort(0)
    buf.putShort(Short.MAX_VALUE)
    buf.putShort((-16384).toShort())

    val floats = pcm16LeToFloatArray(buf.array())
    assertEquals(3, floats.size)
    assertEquals(0f, floats[0], 0.0001f)
    assertEquals(1f, floats[1], 0.0001f)
    assertEquals(-0.5f, floats[2], 0.001f)
  }

  @Test
  fun `computeAudioRms handles empty, silent, non-finite, and active audio safely`() {
    assertEquals(0f, computeAudioRms(FloatArray(0)), 0.0001f)
    assertEquals(0f, computeAudioRms(floatArrayOf(0f, 0f, Float.NaN, Float.POSITIVE_INFINITY)), 0.0001f)
    assertEquals(0.5f, computeAudioRms(floatArrayOf(0.5f, -0.5f, 0.5f, -0.5f)), 0.0001f)
  }

  @Test
  fun `AudioSessionManager notifies interruption on ACTION_AUDIO_BECOMING_NOISY and releases cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val reasons = mutableListOf<AudioInterruptionReason>()
    val session = AudioSessionManager(context) { reason ->
      reasons.add(reason)
    }

    session.startMonitoring()
    assertEquals(AudioRouteType.SPEAKER, session.activeRoute.value)

    context.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()

    assertTrue(
      "Expected BECOMING_NOISY interruption when headphones unplug",
      reasons.contains(AudioInterruptionReason.BECOMING_NOISY),
    )

    session.requestVoiceFocus()
    session.stopMonitoring()
    assertEquals(false, session.hasAudioFocus.value)
  }
}
