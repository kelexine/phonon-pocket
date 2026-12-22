// Author: kelexine <https://github.com/kelexine>
// Purpose: Low-latency Oboe playback & capture controller with Android AudioTrack/AudioRecord fallback and barge-in.

package dev.kelexine.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Log
import dev.kelexine.nativebridge.PhononNativeBridge
import dev.kelexine.nativebridge.TtsSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Active low-level audio engine backend currently driving playback/capture. */
enum class AudioBackendKind(val label: String) {
  OBOE_NATIVE("Oboe (AAudio)"),
  ANDROID_FALLBACK("AudioTrack / AudioRecord"),
}

/** Streaming audio playback sink supporting instant barge-in flush. */
class PhononAudioPlayer {
  companion object {
    private const val TAG = "PhononAudioPlayer"
  }

  private var useOboe = false
  private var audioTrack: AudioTrack? = null
  private var sessionId: Long = 0L
  private val lock = Any()

  @Volatile
  var activeBackend: AudioBackendKind = AudioBackendKind.OBOE_NATIVE
    private set

  fun start(sampleRateHz: Int = 24_000, session: TtsSession? = null): AudioBackendKind = synchronized(lock) {
    stopLocked()
    sessionId = session?.id ?: 0L
    if (PhononNativeBridge.isLibraryLoaded) {
      val opened = runCatching {
        PhononNativeBridge.nativeOboeStartPlayback(sessionId, sampleRateHz)
      }.getOrDefault(false)
      if (opened) {
        useOboe = true
        activeBackend = AudioBackendKind.OBOE_NATIVE
        return activeBackend
      }
      Log.w(TAG, "Oboe output unavailable, falling back to AudioTrack")
    }

    useOboe = false
    activeBackend = AudioBackendKind.ANDROID_FALLBACK
    val minBuf = AudioTrack.getMinBufferSize(
      sampleRateHz,
      AudioFormat.CHANNEL_OUT_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
    ).coerceAtLeast(4096)

    val track = AudioTrack.Builder()
      .setAudioAttributes(
        AudioAttributes.Builder()
          .setUsage(AudioAttributes.USAGE_ASSISTANT)
          .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
          .build(),
      )
      .setAudioFormat(
        AudioFormat.Builder()
          .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
          .setSampleRate(sampleRateHz)
          .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
          .build(),
      )
      .setBufferSizeInBytes(minBuf * 2)
      .setTransferMode(AudioTrack.MODE_STREAM)
      .build()
    track.play()
    audioTrack = track
    activeBackend
  }

  /** Write 16-bit little-endian mono PCM bytes (directly from native TTS stream callback). */
  fun writePcm16Le(bytes: ByteArray, session: TtsSession? = null) {
    if (bytes.isEmpty()) return
    val oboeSessionId = synchronized(lock) {
      when {
        !matches(session) -> null
        useOboe -> sessionId
        else -> {
          audioTrack?.write(bytes, 0, bytes.size, AudioTrack.WRITE_BLOCKING)
          null
        }
      }
    }
    if (oboeSessionId == null) return
    val floats = pcm16LeToFloatArray(bytes)
    runCatching { PhononNativeBridge.nativeOboePushSamples(oboeSessionId, floats) }
  }

  /** Instantly discard buffered playback audio for low-latency barge-in interruption. */
  fun flushImmediate(session: TtsSession? = null) {
    synchronized(lock) {
      if (!matches(session)) return
      if (useOboe) {
        runCatching { PhononNativeBridge.nativeOboeFlushPlayback(sessionId) }
      } else {
        audioTrack?.let { track ->
          runCatching {
            track.pause()
            track.flush()
            track.play()
          }
        }
      }
    }
  }

  fun drain(session: TtsSession? = null) {
    synchronized(lock) {
      if (!matches(session) || !useOboe) return
      runCatching { PhononNativeBridge.nativeOboeDrainPlayback(sessionId) }
    }
  }

  fun stop(session: TtsSession? = null) {
    synchronized(lock) {
      if (!matches(session)) return
      stopLocked()
    }
  }

  private fun stopLocked() {
    if (useOboe) {
      runCatching { PhononNativeBridge.nativeOboeStopPlayback(sessionId) }
      useOboe = false
    }
    audioTrack?.let { track ->
      runCatching {
        track.pause()
        track.flush()
        track.stop()
        track.release()
      }
    }
    audioTrack = null
    sessionId = 0L
  }

  private fun matches(session: TtsSession?): Boolean = session == null || session.id == sessionId
}

/**
 * Push-to-talk 16 kHz mono float microphone recorder backed by Rust Oboe with Android AudioRecord fallback.
 *
 * Computes live RMS audio amplitude for UI waveform visualization and guards against empty/clipped buffers.
 */
class PushToTalkRecorder(
  private val sampleRateHz: Int = 16_000,
  private val maxRecordingSeconds: Int = 30,
) {
  companion object {
    private const val TAG = "PushToTalkRecorder"
  }

  private val _rmsLevel = MutableStateFlow(0f)
  val rmsLevel: StateFlow<Float> = _rmsLevel.asStateFlow()

  private val _isRecording = MutableStateFlow(false)
  val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

  @Volatile
  private var stopRequested = false

  @Volatile
  var activeBackend: AudioBackendKind = AudioBackendKind.OBOE_NATIVE
    private set

  fun requestStop() {
    stopRequested = true
  }

  /**
   * Capture 16 kHz mono float PCM until [requestStop] is invoked or [maxRecordingSeconds] elapses.
   * Caller must hold `android.permission.RECORD_AUDIO`.
   */
  @SuppressLint("MissingPermission")
  suspend fun recordUntilStopped(): FloatArray = withContext(Dispatchers.IO) {
    stopRequested = false
    _isRecording.value = true
    _rmsLevel.value = 0f

    val maxSamples = sampleRateHz * maxRecordingSeconds
    val collected = ArrayList<Float>(sampleRateHz * 4)

    try {
      val openedOboe = PhononNativeBridge.isLibraryLoaded &&
        runCatching { PhononNativeBridge.nativeOboeStartCapture(sampleRateHz) }.getOrDefault(false)

      if (openedOboe) {
        activeBackend = AudioBackendKind.OBOE_NATIVE
        try {
          while (isActive && !stopRequested && collected.size < maxSamples) {
            val chunk = runCatching { PhononNativeBridge.nativeOboePollCapture(8) }
              .getOrDefault(FloatArray(0))
            if (chunk.isNotEmpty()) {
              appendAndMeter(chunk, collected, maxSamples)
            } else {
              Thread.sleep(15)
            }
          }
        } finally {
          runCatching { PhononNativeBridge.nativeOboeStopCapture() }
        }
      } else {
        activeBackend = AudioBackendKind.ANDROID_FALLBACK
        recordViaAudioRecord(collected, maxSamples)
      }
    } catch (e: Exception) {
      Log.e(TAG, "Microphone capture failed", e)
      throw e
    } finally {
      _isRecording.value = false
      _rmsLevel.value = 0f
    }

    FloatArray(collected.size) { i -> collected[i] }
  }

  @SuppressLint("MissingPermission")
  private fun recordViaAudioRecord(collected: MutableList<Float>, maxSamples: Int) {
    val minBuf = AudioRecord.getMinBufferSize(
      sampleRateHz,
      AudioFormat.CHANNEL_IN_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
    ).coerceAtLeast(3200)

    val recorder = AudioRecord(
      MediaRecorder.AudioSource.VOICE_RECOGNITION,
      sampleRateHz,
      AudioFormat.CHANNEL_IN_MONO,
      AudioFormat.ENCODING_PCM_16BIT,
      minBuf * 2,
    )
    if (recorder.state != AudioRecord.STATE_INITIALIZED) {
      recorder.release()
      error("AudioRecord failed to initialize (microphone busy or unavailable)")
    }
    val shortBuf = ShortArray(1024)
    try {
      recorder.startRecording()
      while (!stopRequested && collected.size < maxSamples) {
        val read = recorder.read(shortBuf, 0, shortBuf.size)
        if (read > 0) {
          val floats = FloatArray(read) { i -> shortBuf[i].toFloat() / Short.MAX_VALUE.toFloat() }
          appendAndMeter(floats, collected, maxSamples)
        } else if (read < 0) {
          break
        }
      }
    } finally {
      runCatching { recorder.stop() }
      runCatching { recorder.release() }
    }
  }

  private fun appendAndMeter(chunk: FloatArray, dest: MutableList<Float>, maxSamples: Int) {
    var sumSq = 0.0
    val remaining = (maxSamples - dest.size).coerceAtLeast(0)
    val count = minOf(chunk.size, remaining)
    for (i in 0 until count) {
      val s = if (chunk[i].isFinite()) chunk[i].coerceIn(-1f, 1f) else 0f
      dest.add(s)
      sumSq += (s * s).toDouble()
    }
    if (count > 0) {
      val rms = sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
      _rmsLevel.value = rms
    }
  }
}

/** Pure helper converting mono 16-bit LE PCM bytes to normalized `[-1.0, 1.0]` floats. */
fun pcm16LeToFloatArray(bytes: ByteArray): FloatArray {
  val sampleCount = bytes.size / 2
  val out = FloatArray(sampleCount)
  val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
  for (i in 0 until sampleCount) {
    out[i] = buf.short.toFloat() / Short.MAX_VALUE.toFloat()
  }
  return out
}

/** Compute RMS amplitude of mono float audio, ignoring non-finite samples. */
fun computeAudioRms(samples: FloatArray): Float {
  if (samples.isEmpty()) return 0f
  var sumSq = 0.0
  var valid = 0
  for (s in samples) {
    if (s.isFinite()) {
      sumSq += (s * s).toDouble()
      valid++
    }
  }
  if (valid == 0) return 0f
  return sqrt(sumSq / valid).toFloat()
}
