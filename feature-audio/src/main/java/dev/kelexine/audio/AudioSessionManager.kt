// Author: kelexine <https://github.com/kelexine>
// Purpose: Audio focus manager and Bluetooth/wired audio route monitor handling calls, focus loss, and noisy unplugs.

package com.phonon.pocket.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Active audio output route displayed in the Voice Chat header and used for route-change handling. */
enum class AudioRouteType(val label: String) {
  SPEAKER("Speaker"),
  BLUETOOTH("Bluetooth"),
  WIRED_HEADSET("Headset"),
  EARPIECE("Earpiece"),
}

/** High-level audio interruption events (calls, focus loss, Bluetooth/headset disconnect). */
enum class AudioInterruptionReason {
  FOCUS_LOST_PERMANENT,
  FOCUS_LOST_TRANSIENT_OR_CALL,
  FOCUS_LOST_DUCK,
  BECOMING_NOISY,
  BLUETOOTH_ROUTE_CHANGED,
}

/**
 * Coordinates Android AudioFocus and device routing without requiring READ_PHONE_STATE or BLUETOOTH_CONNECT.
 *
 * Incoming calls trigger `AUDIOFOCUS_LOSS_TRANSIENT` automatically via Android's telephony audio focus;
 * Bluetooth/wired changes are observed through `AudioDeviceCallback` and `ACTION_AUDIO_BECOMING_NOISY`.
 */
class AudioSessionManager(
  private val context: Context,
  private val onInterruption: (AudioInterruptionReason) -> Unit = {},
) {
  private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

  private val _activeRoute = MutableStateFlow(detectCurrentRoute())
  val activeRoute: StateFlow<AudioRouteType> = _activeRoute.asStateFlow()

  private val _hasAudioFocus = MutableStateFlow(false)
  val hasAudioFocus: StateFlow<Boolean> = _hasAudioFocus.asStateFlow()

  private var focusRequest: AudioFocusRequest? = null
  private var registered = false

  private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
    when (change) {
      AudioManager.AUDIOFOCUS_LOSS -> {
        _hasAudioFocus.value = false
        onInterruption(AudioInterruptionReason.FOCUS_LOST_PERMANENT)
      }
      AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
        _hasAudioFocus.value = false
        onInterruption(AudioInterruptionReason.FOCUS_LOST_TRANSIENT_OR_CALL)
      }
      AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
        onInterruption(AudioInterruptionReason.FOCUS_LOST_DUCK)
      }
      AudioManager.AUDIOFOCUS_GAIN -> {
        _hasAudioFocus.value = true
      }
    }
  }

  private val deviceCallback = object : AudioDeviceCallback() {
    override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
      val next = detectCurrentRoute()
      val prev = _activeRoute.value
      _activeRoute.value = next
      if (next != prev && next == AudioRouteType.BLUETOOTH) {
        onInterruption(AudioInterruptionReason.BLUETOOTH_ROUTE_CHANGED)
      }
    }

    override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
      val next = detectCurrentRoute()
      val prev = _activeRoute.value
      _activeRoute.value = next
      if (prev == AudioRouteType.BLUETOOTH && next != AudioRouteType.BLUETOOTH) {
        onInterruption(AudioInterruptionReason.BLUETOOTH_ROUTE_CHANGED)
      }
    }
  }

  private val noisyReceiver = object : BroadcastReceiver() {
    override fun onReceive(ctx: Context?, intent: Intent?) {
      if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
        _activeRoute.value = detectCurrentRoute()
        onInterruption(AudioInterruptionReason.BECOMING_NOISY)
      }
    }
  }

  fun startMonitoring() {
    if (registered) return
    registered = true
    audioManager.registerAudioDeviceCallback(deviceCallback, null)
    val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      context.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
    } else {
      @Suppress("DEPRECATION")
      context.registerReceiver(noisyReceiver, filter)
    }
    _activeRoute.value = detectCurrentRoute()
  }

  fun stopMonitoring() {
    if (!registered) return
    registered = false
    runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    runCatching { context.unregisterReceiver(noisyReceiver) }
    abandonFocus()
  }

  /** Request transient exclusive audio focus for assistant voice interaction. */
  fun requestVoiceFocus(): Boolean {
    val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
      val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(attrs)
        .setAcceptsDelayedFocusGain(false)
        .setOnAudioFocusChangeListener(focusChangeListener)
        .build()
      focusRequest = req
      audioManager.requestAudioFocus(req)
    } else {
      @Suppress("DEPRECATION")
      audioManager.requestAudioFocus(
        focusChangeListener,
        AudioManager.STREAM_MUSIC,
        AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
      )
    }
    val granted = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    _hasAudioFocus.value = granted
    return granted
  }

  fun abandonFocus() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
      focusRequest = null
    } else {
      @Suppress("DEPRECATION")
      audioManager.abandonAudioFocus(focusChangeListener)
    }
    _hasAudioFocus.value = false
  }

  fun detectCurrentRoute(): AudioRouteType {
    val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
    for (device in outputs) {
      when (device.type) {
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
        AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_BLE_SPEAKER,
        -> return AudioRouteType.BLUETOOTH
      }
    }
    for (device in outputs) {
      when (device.type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        AudioDeviceInfo.TYPE_USB_HEADSET,
        -> return AudioRouteType.WIRED_HEADSET
      }
    }
    return AudioRouteType.SPEAKER
  }
}
