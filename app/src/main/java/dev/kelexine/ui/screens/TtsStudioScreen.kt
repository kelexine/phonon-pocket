// Author: kelexine <https://github.com/kelexine>
// Purpose: Android System TextToSpeechService control screen, model-aware Phonon voice selector, and speech sandbox.

package dev.kelexine.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import dev.kelexine.R
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.nativebridge.VoiceProfile
import dev.kelexine.viewmodel.PhononUiState

private const val DEFAULT_SANDBOX_TEXT =
  "Hello from Phonon Pocket. Running GGUF Q8_0 TTS and STT locally on aarch64."
private const val FALLBACK_MODEL_VOICE_AUDITION =
  "Hello, I am the built-in model voice speaking locally on Phonon Pocket."

/** Uses the sandbox text for auditions when speakable, otherwise the per-voice fallback line. */
internal fun previewUtteranceFor(sandboxText: String, fallback: String): String =
  sandboxText.trim().takeIf { phrase -> phrase.any(Char::isLetterOrDigit) } ?: fallback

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
  onDismissBanner: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var sandboxText by remember { mutableStateOf(DEFAULT_SANDBOX_TEXT) }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag("tts_studio_list"),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
        TtsStatusBanner(state = state, onDismissBanner = onDismissBanner)
      }
    }

    item {
      SystemTtsEngineCard(
        state = state,
        onOpenAndroidTtsSettings = onOpenAndroidTtsSettings,
      )
    }

    item {
      MemoryResidencyCard(
        state = state,
        onPreloadTts = onPreloadTts,
        onUnloadEngines = onUnloadEngines,
        onToggleKeepHot = onToggleKeepHot,
      )
    }

    // Active model voices: 9 built-in voices for 4.5M, single default voice for 13.3M / 31M.
    item {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = if (state.supportsBuiltinVoices) {
            "Built-In Phonon Voices (${state.voices.size} · ${state.activeTtsModel.licenseName})"
          } else {
            "Model Default Voice (${state.activeTtsModel.licenseName})"
          },
          style = MaterialTheme.typography.titleMedium,
        )
        Text(
          text = if (state.supportsBuiltinVoices) {
            "Active model: ${state.activeTtsModel.displayName}. Pick a voice for previews, chat speech, and system TTS. Auditions use the sandbox text when speakable."
          } else {
            "Active model: ${state.activeTtsModel.displayName}. This checkpoint has one built-in default voice; switch to Phonon 4.5M EN for 9 selectable voices."
          },
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.isPreviewSpeaking) {
          ActivePreviewRow(onCancelPreview = onCancelPreview)
        }
      }
    }

    if (state.supportsBuiltinVoices) {
      item {
        VoiceGrid(
          state = state,
          sandboxText = sandboxText,
          onSelectVoice = onSelectVoice,
          onSpeakPreview = onSpeakPreview,
        )
      }
    } else {
      item {
        ModelDefaultVoiceCard(
          enabled = !state.isPreviewSpeaking,
          onAudition = {
            onSpeakPreview(
              previewUtteranceFor(sandboxText, FALLBACK_MODEL_VOICE_AUDITION),
              state.effectiveVoice,
            )
          },
        )
      }
    }

    item {
      SandboxCard(
        state = state,
        sandboxText = sandboxText,
        onSandboxTextChange = { sandboxText = it },
        onRewritePreview = onRewritePreview,
        onSpeakPreview = { onSpeakPreview(sandboxText, state.effectiveVoice) },
        onCancelPreview = onCancelPreview,
      )
    }
  }
}

@Composable
private fun TtsStatusBanner(
  state: PhononUiState,
  onDismissBanner: () -> Unit,
) {
  val statusMessage = state.statusBanner
  val nativeError = state.nativeLoadError?.takeIf { it.isNotBlank() }
  val message = statusMessage
    ?: nativeError?.let { "Native speech runtime unavailable: $it" }
    ?: return
  val isNativeError = statusMessage == null
  val containerColor = if (isNativeError) {
    MaterialTheme.colorScheme.errorContainer
  } else {
    MaterialTheme.colorScheme.surfaceContainer
  }
  val contentColor = if (isNativeError) {
    MaterialTheme.colorScheme.onErrorContainer
  } else {
    MaterialTheme.colorScheme.onSurface
  }
  val borderColor = if (isNativeError) {
    MaterialTheme.colorScheme.error
  } else {
    MaterialTheme.colorScheme.outline
  }

  Surface(
    color = containerColor,
    border = BorderStroke(1.dp, borderColor),
    shape = RoundedCornerShape(12.dp),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("tts_status_banner"),
  ) {
    Row(
      modifier = Modifier.padding(
        start = 12.dp,
        end = if (isNativeError) 12.dp else 4.dp,
        top = 4.dp,
        bottom = 4.dp,
      ),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = contentColor,
        modifier = Modifier.weight(1f),
      )
      if (!isNativeError) {
        IconButton(
          onClick = onDismissBanner,
          modifier = Modifier.testTag("tts_dismiss_banner_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Dismiss notification",
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun SystemTtsEngineCard(
  state: PhononUiState,
  onOpenAndroidTtsSettings: () -> Unit,
) {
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
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Text(
              text = "Android System TTS Engine",
              style = MaterialTheme.typography.titleMedium,
              modifier = Modifier.weight(1f),
            )
            EngineStateBadge(
              engineState = state.ttsEngineState,
              nativeAvailable = state.isNativeAvailable,
            )
          }
          val serviceState = if (state.isNativeAvailable) "Service active" else "Native runtime unavailable"
          Text(
            text = "$serviceState · 24 kHz mono PCM streaming · ${state.activeTtsModel.displayName} · Voice: ${state.effectiveVoiceLabel}",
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

@Composable
private fun EngineStateBadge(
  engineState: EngineLoadState,
  nativeAvailable: Boolean,
  modifier: Modifier = Modifier,
) {
  val isError = !nativeAvailable || engineState is EngineLoadState.Error
  val label = when {
    !nativeAvailable -> "Unavailable"
    engineState is EngineLoadState.Ready -> "Ready"
    engineState is EngineLoadState.Loading -> "Loading"
    engineState is EngineLoadState.Error -> "Error"
    else -> "Unloaded"
  }
  val containerColor = when {
    isError -> MaterialTheme.colorScheme.errorContainer
    engineState is EngineLoadState.Ready -> MaterialTheme.colorScheme.tertiaryContainer
    engineState is EngineLoadState.Loading -> MaterialTheme.colorScheme.secondaryContainer
    else -> MaterialTheme.colorScheme.surfaceVariant
  }
  val contentColor = when {
    isError -> MaterialTheme.colorScheme.onErrorContainer
    engineState is EngineLoadState.Ready -> MaterialTheme.colorScheme.onTertiaryContainer
    engineState is EngineLoadState.Loading -> MaterialTheme.colorScheme.onSecondaryContainer
    else -> MaterialTheme.colorScheme.onSurfaceVariant
  }
  Surface(
    color = containerColor,
    shape = MaterialTheme.shapes.small,
    modifier = modifier.testTag("tts_engine_state_badge"),
  ) {
    Text(
      text = "TTS $label",
      style = MaterialTheme.typography.labelSmall,
      color = contentColor,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
    )
  }
}

@Composable
private fun MemoryResidencyCard(
  state: PhononUiState,
  onPreloadTts: () -> Unit,
  onUnloadEngines: () -> Unit,
  onToggleKeepHot: (Boolean) -> Unit,
) {
  val warmDisabled = state.ttsEngineState is EngineLoadState.Ready ||
    state.ttsEngineState is EngineLoadState.Loading
  val enginesUnloaded = state.ttsEngineState == EngineLoadState.Unloaded &&
    state.sttEngineState == EngineLoadState.Unloaded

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
            Text(
              text = engineResidencyDetail(state.ttsEngineState),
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
          enabled = !warmDisabled,
          modifier = Modifier.testTag("preload_tts_button"),
        ) {
          Text("Warm TTS")
        }
        OutlinedButton(
          onClick = onUnloadEngines,
          enabled = !enginesUnloaded,
          modifier = Modifier.testTag("unload_engines_button"),
        ) {
          Text("Unload RAM")
        }
      }
    }
  }
}

private fun engineResidencyDetail(ttsState: EngineLoadState): String =
  when (ttsState) {
    is EngineLoadState.Ready -> "TTS hot in memory (loaded in ${ttsState.loadTimeMs} ms)"
    is EngineLoadState.Loading -> "Loading Phonon TTS checkpoint…"
    is EngineLoadState.Error -> ttsState.message
    EngineLoadState.Unloaded -> "Cold (~1.7 s load avoided when kept resident)"
  }

@Composable
private fun ActivePreviewRow(onCancelPreview: () -> Unit) {
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.secondaryContainer,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("tts_preview_active_row"),
  ) {
    Row(
      modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      CircularProgressIndicator(
        strokeWidth = 2.dp,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = "Preview playing…",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.weight(1f),
      )
      StopPreviewButton(
        onClick = onCancelPreview,
        testTag = "tts_stop_preview_button",
      )
    }
  }
}

@Composable
private fun StopPreviewButton(
  onClick: () -> Unit,
  testTag: String,
  modifier: Modifier = Modifier,
) {
  OutlinedButton(
    onClick = onClick,
    modifier = modifier.testTag(testTag),
  ) {
    Icon(Icons.Default.Stop, contentDescription = null)
    Spacer(Modifier.width(6.dp))
    Text("Stop")
  }
}

@Composable
private fun VoiceGrid(
  state: PhononUiState,
  sandboxText: String,
  onSelectVoice: (String) -> Unit,
  onSpeakPreview: (String, String) -> Unit,
) {
  val auditionEnabled = !state.isPreviewSpeaking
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
            auditionEnabled = auditionEnabled,
            onSelect = { onSelectVoice(voice.name) },
            onQuickAudition = {
              onSelectVoice(voice.name)
              onSpeakPreview(
                previewUtteranceFor(
                  sandboxText,
                  "Hello, I am ${voice.name} speaking locally on Phonon Pocket.",
                ),
                voice.name,
              )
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

@Composable
private fun ModelDefaultVoiceCard(
  enabled: Boolean,
  onAudition: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.primaryContainer,
    border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary),
    modifier = modifier
      .fillMaxWidth()
      .testTag("voice_card_default"),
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
          text = "Default (model voice)",
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        Icon(
          imageVector = Icons.Default.CheckCircle,
          contentDescription = "Active model voice",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(16.dp),
        )
      }
      Text(
        text = "Uses this checkpoint's built-in default voice embedding.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )
      FilledTonalButton(
        onClick = onAudition,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
        modifier = Modifier.testTag("voice_audition_default"),
      ) {
        Icon(Icons.Default.PlayArrow, contentDescription = "Audition default voice", modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(2.dp))
        Text("Test", style = MaterialTheme.typography.labelSmall)
      }
    }
  }
}

@Composable
private fun VoiceOptionCard(
  voice: VoiceProfile,
  selected: Boolean,
  auditionEnabled: Boolean,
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
          enabled = auditionEnabled,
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

@Composable
private fun SandboxCard(
  state: PhononUiState,
  sandboxText: String,
  onSandboxTextChange: (String) -> Unit,
  onRewritePreview: (String) -> String,
  onSpeakPreview: () -> Unit,
  onCancelPreview: () -> Unit,
) {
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
        onValueChange = onSandboxTextChange,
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
          onClick = onSpeakPreview,
          enabled = !state.isPreviewSpeaking,
          modifier = Modifier.testTag("tts_speak_button"),
        ) {
          Icon(Icons.Default.PlayArrow, contentDescription = null)
          Spacer(Modifier.width(6.dp))
          Text("Speak as ${state.effectiveVoiceLabel}")
        }
        if (state.isPreviewSpeaking) {
          StopPreviewButton(
            onClick = onCancelPreview,
            testTag = "tts_stop_button",
          )
        }
      }
    }
  }
}
