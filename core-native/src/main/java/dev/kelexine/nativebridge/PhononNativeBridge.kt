// Author: kelexine <https://github.com/kelexine>
// Purpose: Panic-safe JNI bridge to libphonon_pocket_jni.so (phonon-core + Oboe).

package dev.kelexine.nativebridge

import android.util.Log

/** Callback invoked from native Rust TTS streaming for each mono 16-bit LE PCM chunk. */
fun interface NativeAudioChunkCallback {
  /** Returns true to continue streaming, or false to abort synthesis immediately (barge-in/stop). */
  fun onAudioChunk(pcm16LeBytes: ByteArray, sampleRateHz: Int): Boolean
}

/** Built-in Phonon voice descriptor returned from core weights metadata. */
data class VoiceProfile(
  val name: String,
  val checkpointId: String,
  val gender: String,
)

/** Real on-device benchmark measurements returned by nativeRunBenchmark. */
data class BenchmarkMetrics(
  val ttsLoadMs: Long? = null,
  val sttLoadMs: Long? = null,
  val timeToFirstAudioMs: Long? = null,
  val ttsSynthMs: Long? = null,
  val ttsAudioDurationSec: Double? = null,
  val ttsRtf: Double? = null,
  val sttTranscribeMs: Long? = null,
  val sttAudioDurationSec: Double? = null,
  val sttRtf: Double? = null,
  val transcript: String? = null,
  val peakRssKb: Long? = null,
  val currentRssKb: Long? = null,
  val peakRssReset: Boolean = false,
  val baselineRssKb: Long? = null,
  val error: String? = null,
)

/** Low-level JNI interface to libphonon_pocket_jni.so. */
object PhononNativeBridge {
  private const val TAG = "PhononNativeBridge"

  @Volatile
  var isLibraryLoaded: Boolean = false
    private set

  @Volatile
  var loadError: String? = null
    private set

  init {
    try {
      System.loadLibrary("c++_shared")
    } catch (_: UnsatisfiedLinkError) {
      // Optional on JVM Robolectric unit tests or static STL builds.
    }
    try {
      System.loadLibrary("phonon_pocket_jni")
      isLibraryLoaded = true
      nativeInitLogging()
    } catch (t: Throwable) {
      isLibraryLoaded = false
      loadError = t.message ?: t.javaClass.simpleName
      Log.w(TAG, "Native library phonon_pocket_jni not loaded in this runtime: $loadError")
    }
  }

  /** Static built-in voices mirroring phonon_core::BUILTIN_VOICES when native library is offline (e.g. JVM tests). */
  val fallbackVoices: List<VoiceProfile> = listOf(
    VoiceProfile("Tilly", "4rdlkbxRv4m3UQTW.ba7a5a45@300", "female"),
    VoiceProfile("Reuben", "CF0NgaMwHMMrHZn0.ba7a5a45@300", "male"),
    VoiceProfile("Sterling", "6MFfc37kq0sBjBjy.ba7a5a45@300", "male"),
    VoiceProfile("Russell", "_6Aslh2DxfmnRLmP.ba7a5a45@300", "male"),
    VoiceProfile("Toby", "dME3IWyZBvmh1n1q.ba7a5a45@300", "male"),
    VoiceProfile("Harper", "4SZHfMpw-p46Ywgs.ba7a5a45@300", "female"),
    VoiceProfile("Marlowe", "Bla6SbVMczYnOhfK.ba7a5a45@300", "female"),
    VoiceProfile("Brooklyn", "D6COLz20Hw7uh3UK.ba7a5a45@300", "female"),
    VoiceProfile("Freya", "GgfEkEJtxZR7gnpy.ba7a5a45@300", "female"),
  )

  external fun nativeInitLogging()

  external fun nativeLoadTts(modelDir: String, quant: String, defaultVoice: String): Long
  external fun nativeUnloadTts()
  external fun nativeIsTtsLoaded(): Boolean
  external fun nativeTtsSampleRate(): Int
  external fun nativeGetBuiltinVoicesJson(): String

  external fun nativeCreateTtsSession(): Long
  external fun nativeCloseTtsSession(sessionId: Long)

  external fun nativeSynthesizePcm16(
    sessionId: Long,
    text: String,
    voice: String,
    temperature: Float,
    seed: Long,
  ): ShortArray

  external fun nativeSynthesizeStream(
    sessionId: Long,
    text: String,
    voice: String,
    temperature: Float,
    seed: Long,
    callback: NativeAudioChunkCallback,
  ): Int

  external fun nativeCancelTts(sessionId: Long)

  external fun nativeLoadStt(modelDir: String, quant: String): Long
  external fun nativeUnloadStt()
  external fun nativeIsSttLoaded(): Boolean
  external fun nativeTranscribePcm16k(samples: FloatArray): String

  external fun nativeValidateGgufHeader(path: String): Int
  external fun nativeChunkText(text: String, maxChars: Int): Array<String>
  external fun nativeRewriteForSpeech(text: String): String
  external fun nativeVadPush(samples: FloatArray, minThreshold: Float): FloatArray?
  external fun nativeVadReset()

  external fun nativeOboeStartPlayback(sessionId: Long, sampleRate: Int): Boolean
  external fun nativeOboePushSamples(sessionId: Long, samples: FloatArray): Boolean
  external fun nativeOboeFlushPlayback(sessionId: Long): Boolean
  external fun nativeOboeDrainPlayback(sessionId: Long)
  external fun nativeOboeStopPlayback(sessionId: Long)

  external fun nativeOboeStartCapture(sampleRate: Int): Boolean
  external fun nativeOboePollCapture(maxChunks: Int): FloatArray
  external fun nativeOboeDrainCapture(): Int
  external fun nativeOboeStopCapture()

  external fun nativeTrimMemory(level: Int)

  external fun nativeRunBenchmark(
    ttsDir: String,
    sttDir: String,
    voice: String,
    sampleText: String,
  ): String
}
