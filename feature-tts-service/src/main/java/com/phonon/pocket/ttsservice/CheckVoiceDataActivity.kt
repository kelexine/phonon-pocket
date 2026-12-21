// Author: kelexine <https://github.com/kelexine>
// Purpose: Handles ACTION_CHECK_TTS_DATA so Android system TTS settings discover Phonon Pocket voices.

package com.phonon.pocket.ttsservice

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import com.phonon.pocket.models.ModelCatalog
import com.phonon.pocket.models.ModelIntegrityResult
import com.phonon.pocket.models.ModelIntegrityValidator

class CheckVoiceDataActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)

    val dir = TtsServicePreferences.ttsModelDir(this)
    val installed = ModelIntegrityValidator.validateBundle(
      ModelCatalog.phononTts,
      dir,
    ) is ModelIntegrityResult.Valid

    val available = ArrayList<String>()
    val unavailable = ArrayList<String>()
    if (installed) {
      available.add("eng-USA")
    } else {
      unavailable.add("eng-USA")
    }

    val returnData = Intent().apply {
      putStringArrayListExtra(TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES, available)
      putStringArrayListExtra(TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES, unavailable)
    }
    setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, returnData)
    finish()
  }
}
