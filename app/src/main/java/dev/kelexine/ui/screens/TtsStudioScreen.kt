// Author: kelexine <https://github.com/kelexine>
// Purpose: Android System TextToSpeechService control screen, 9-voice Phonon selector, and speech sandbox.

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.viewmodel.PhononUiState
import com.phonon.pocket.nativebridge.EngineLoadState
import com.phonon.pocket.nativebridge.VoiceProfile

@Composable
fun TtsStudioScreen(
  state: PhononUiState,
  onSelectVoice: (String) -> Unit,
  onSpeakPreview: (String, String) -> Unit,
  onCancelPreview: () -> Unit,
  onRewritePreview: (String) -> String,
  onOpenAndroidTtsSettings: () -> Unit,
  onPreloadTts: () -> Unit,
  onUnloadEngines: () -> Unit,
  onToggleKeepHot: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  var sandboxText by remember {
    mutableStateOf("Hello from Phonon Pocket. Running GGUF Q8_0 TTS and STT locally on aarch64.")
  }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag("tts_studio_list"),
  ) {
    item {
      Text(
        text = "System TTS & Voices",
        style = MaterialTheme.typography.headlineMedium,
      )
      Text(
        text = "Phonon Pocket registers as a native Android TextToSpeechService for TalkBack, readers, and navigation.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
      )
    }

    // System TTS Engine Integration Card
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = Icons.Default.SettingsVoice,
              contentDescription = "Android system TTS service",
              tint = MaterialTheme.colorScheme.primary,
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Android System TTS Engine",
                style = MaterialTheme.typography.titleMedium,
              )
              Text(
                text = "Service active · 24 kHz mono PCM streaming · Default: ${state.settings.selectedVoice}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          Button(
            onClick = onOpenAndroidTtsSettings,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("open_android_tts_settings_button"),
          ) {
            Icon(Icons.Default.RecordVoiceOver, contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.open_tts_settings))
          }
        }
      }
    }

    // Memory Residency Card (~1.7 s cold load kept hot)
    item {
      Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier.fillMaxWidth(),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              modifier = Modifier.weight(1f),
            ) {
              Icon(
                imageVector = Icons.Default.Memory,
                contentDescription = "Engine RAM residency",
                tint = MaterialTheme.colorScheme.tertiary,
              )
              Column {
                Text("Keep Engines Loaded in RAM", style = MaterialTheme.typography.titleSmall)
                val detail = when (val st = state.ttsEngineState) {
                  is EngineLoadState.Ready -> "TTS hot in memory (loaded in ${st.loadTimeMs} ms)"
                  is EngineLoadState.Loading -> "Loading Phonon TTS checkpoint…"
                  is EngineLoadState.Error -> st.message
                  EngineLoadState.Unloaded -> "Cold (~1.7 s load avoided when kept resident)"
                }
                Text(
                  text = detail,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
            Switch(
              checked = state.settings.keepEnginesHotInRam,
              onCheckedChange = onToggleKeepHot,
              modifier = Modifier.testTag("keep_hot_switch"),
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilledTonalButton(
              onClick = onPreloadTts,
              modifier = Modifier.testTag("preload_tts_button"),
            ) {
              Text("Warm TTS")
            }
            OutlinedButton(
              onClick = onUnloadEngines,
              modifier = Modifier.testTag("unload_engines_button"),
            ) {
              Text("Unload RAM")
            }
          }
        }
      }
    }

    // 9 Built-In Phonon Voices
    item {
      Text(
        text = "Built-In Phonon Voices (9 · CC BY-NC 4.0)",
        style = MaterialTheme.typography.titleMedium,
      )
    }

    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        state.voices.chunked(2).forEach { pair ->
          Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            pair.forEach { voice ->
              VoiceOptionCard(
                voice = voice,
                selected = voice.name.equals(state.settings.selectedVoice, ignoreCase = true),
                onSelect = { onSelectVoice(voice.name) },
                onQuickAudition = {
                  onSelectVoice(voice.name)
                  onSpeakPreview("Hello, I am ${voice.name} speaking locally on Phonon Pocket.", voice.name)
                },
                modifier = Modifier.weight(1f),
              )
            }
            if (pair.size == 1) {
              Spacer(Modifier.weight(1f))
            }
          }
        }
      }
    }

    // Speech & Tech Pronunciation Sandbox
    item {
      Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text("Oboe Synthesis Sandbox", style = MaterialTheme.typography.titleMedium)
          OutlinedTextField(
            value = sandboxText,
            onValueChange = { sandboxText = it },
            label = { Text("Text to synthesize") },
            minLines = 2,
            maxLines = 5,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("tts_sandbox_input"),
          )
          Text(
            text = "Normalized: ${onRewritePreview(sandboxText)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
              onClick = { onSpeakPreview(sandboxText, state.settings.selectedVoice) },
              enabled = !state.isPreviewSpeaking,
              modifier = Modifier.testTag("tts_speak_button"),
            ) {
              Icon(Icons.Default.PlayArrow, contentDescription = null)
              Spacer(Modifier.width(6.dp))
              Text("Speak as ${state.settings.selectedVoice}")
            }
            if (state.isPreviewSpeaking) {
              OutlinedButton(
                onClick = onCancelPreview,
                modifier = Modifier.testTag("tts_stop_button"),
              ) {
                Icon(Icons.Default.Stop, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Stop")
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun VoiceOptionCard(
  voice: VoiceProfile,
  selected: Boolean,
  onSelect: () -> Unit,
  onQuickAudition: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onSelect,
    shape = MaterialTheme.shapes.medium,
    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(
      width = if (selected) 1.5.dp else 1.dp,
      color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
    ),
    modifier = modifier.testTag("voice_card_${voice.name.lowercase()}"),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = voice.name,
          style = MaterialTheme.typography.titleSmall,
          color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
        )
        if (selected) {
          Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = "Selected voice",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(16.dp),
          )
        }
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = voice.gender.uppercase(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FilledTonalButton(
          onClick = onQuickAudition,
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
          modifier = Modifier.testTag("voice_audition_${voice.name.lowercase()}"),
        ) {
          Icon(Icons.Default.PlayArrow, contentDescription = "Audition ${voice.name}", modifier = Modifier.size(16.dp))
          Spacer(Modifier.width(2.dp))
          Text("Test", style = MaterialTheme.typography.labelSmall)
        }
      }
    }
  }
}
