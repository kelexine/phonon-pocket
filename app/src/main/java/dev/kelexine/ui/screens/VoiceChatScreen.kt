// Author: kelexine <https://github.com/kelexine>
// Purpose: Push-to-talk Voice Chat screen with live acoustic waveform, barge-in, thinking foldouts, and audio telemetry.

package dev.kelexine.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.kelexine.R
import dev.kelexine.viewmodel.ChatBubble
import dev.kelexine.viewmodel.PhononUiState
import dev.kelexine.viewmodel.VoiceTurnPhase
import dev.kelexine.audio.AudioRouteType
import dev.kelexine.nativebridge.EngineLoadState
import kotlin.math.abs
import kotlin.math.sin

@Composable
fun VoiceChatScreen(
  state: PhononUiState,
  onPushToTalk: () -> Unit,
  onCancelTurn: () -> Unit,
  onSendTyped: (String) -> Unit,
  onClearChat: () -> Unit,
  onRequestMicPermission: () -> Unit,
  onNavigateToModels: () -> Unit,
  onDismissBanner: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var typedText by remember { mutableStateOf("") }
  val listState = rememberLazyListState()

  LaunchedEffect(state.messages.size) {
    if (state.messages.isNotEmpty()) {
      listState.animateScrollToItem(state.messages.lastIndex)
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp),
  ) {
    // Top Acoustic Telemetry Strip
    TelemetryHeaderStrip(
      state = state,
      onClearChat = onClearChat,
    )

    // Denied Mic Permission Banner
    AnimatedVisibility(visible = !state.micPermissionGranted) {
      Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 6.dp),
      ) {
        Row(
          modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Default.MicOff,
            contentDescription = "Microphone denied",
            tint = MaterialTheme.colorScheme.secondary,
          )
          Text(
            text = stringResource(R.string.mic_permission_denied_banner),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.weight(1f),
          )
          TextButton(
            onClick = onRequestMicPermission,
            modifier = Modifier.testTag("grant_mic_button"),
          ) {
            Text(stringResource(R.string.grant_mic_action))
          }
        }
      }
    }

    // Transient Status / Interruption Banner
    AnimatedVisibility(visible = state.statusBanner != null) {
      state.statusBanner?.let { banner ->
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
          Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = banner,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.weight(1f),
            )
            IconButton(
              onClick = onDismissBanner,
              modifier = Modifier.testTag("dismiss_banner_button"),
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

    // Transcript Feed or Acoustic Hero Empty State
    if (state.messages.isEmpty()) {
      EmptyVoiceChatHero(
        state = state,
        onNavigateToModels = onNavigateToModels,
        onQuickPrompt = { prompt -> onSendTyped(prompt) },
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth(),
      )
    } else {
      LazyColumn(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
          .weight(1f)
          .fillMaxWidth()
          .testTag("chat_transcript_list"),
      ) {
        items(state.messages, key = { it.id }) { bubble ->
          ChatBubbleCard(bubble = bubble)
        }
      }
    }

    // Bottom Push-To-Talk, Waveform, Barge-In & Typed Fallback Deck
    VoiceControlDeck(
      state = state,
      typedText = typedText,
      onTypedTextChange = { typedText = it },
      onSendTyped = {
        if (typedText.isNotBlank()) {
          onSendTyped(typedText)
          typedText = ""
        }
      },
      onPushToTalk = onPushToTalk,
      onCancelTurn = onCancelTurn,
    )
  }
}

@Composable
private fun TelemetryHeaderStrip(
  state: PhononUiState,
  onClearChat: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = stringResource(R.string.app_name),
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onBackground,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 4.dp),
      ) {
        StatusPill(
          label = when (state.ttsEngineState) {
            is EngineLoadState.Ready -> "TTS HOT"
            is EngineLoadState.Loading -> "TTS LOAD"
            else -> "TTS COLD"
          },
          active = state.ttsEngineState is EngineLoadState.Ready,
        )
        StatusPill(
          label = when (state.sttEngineState) {
            is EngineLoadState.Ready -> "STT HOT"
            is EngineLoadState.Loading -> "STT LOAD"
            else -> "STT COLD"
          },
          active = state.sttEngineState is EngineLoadState.Ready,
        )
        RouteChip(route = state.audioRoute)
      }
    }

    if (state.messages.isNotEmpty()) {
      IconButton(
        onClick = onClearChat,
        modifier = Modifier.testTag("clear_chat_button"),
      ) {
        Icon(
          imageVector = Icons.Default.DeleteSweep,
          contentDescription = "Clear conversation",
          tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun StatusPill(label: String, active: Boolean) {
  val bg = if (active) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainer
  val fg = if (active) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
  Surface(color = bg, shape = RoundedCornerShape(999.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = fg,
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
    )
  }
}

@Composable
private fun RouteChip(route: AudioRouteType) {
  val icon = when (route) {
    AudioRouteType.BLUETOOTH -> Icons.Default.BluetoothAudio
    AudioRouteType.WIRED_HEADSET -> Icons.Default.Headphones
    AudioRouteType.SPEAKER, AudioRouteType.EARPIECE -> Icons.AutoMirrored.Filled.VolumeUp
  }
  Surface(
    color = MaterialTheme.colorScheme.primaryContainer,
    shape = RoundedCornerShape(999.dp),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = "Audio route ${route.label}",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(12.dp),
      )
      Text(
        text = route.label.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer,
      )
    }
  }
}

@Composable
private fun EmptyVoiceChatHero(
  state: PhononUiState,
  onNavigateToModels: () -> Unit,
  onQuickPrompt: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(14.dp),
  ) {
    Card(
      shape = MaterialTheme.shapes.large,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(152.dp),
      ) {
        Image(
          painter = painterResource(id = R.drawable.img_phonon_wave_hero_1797875293236),
          contentDescription = "Phonon Pocket studio acoustic waveform",
          contentScale = ContentScale.Crop,
          modifier = Modifier.fillMaxSize(),
        )
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(
              Brush.horizontalGradient(
                colors = listOf(
                  MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                  MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
                  Color.Transparent,
                ),
              ),
            ),
        )
        Column(
          modifier = Modifier
            .align(Alignment.CenterStart)
            .padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "On-Device Speech Loop",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
          )
          Text(
            text = "Moonshine STT · OpenAI SSE · Phonon ${state.settings.selectedVoice} via Oboe",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = stringResource(R.string.non_commercial_badge),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
          )
        }
      }
    }

    if (state.ttsEngineState !is EngineLoadState.Ready || state.sttEngineState !is EngineLoadState.Ready) {
      Card(
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Row(
          modifier = Modifier.padding(14.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          Icon(
            imageVector = Icons.Default.RecordVoiceOver,
            contentDescription = "Models setup",
            tint = MaterialTheme.colorScheme.primary,
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = "Prepare On-Device Weights",
              style = MaterialTheme.typography.titleSmall,
            )
            Text(
              text = "Download Phonon TTS (14 MB) and Moonshine STT (86 MB) once for private offline speech.",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          FilledTonalButton(
            onClick = onNavigateToModels,
            modifier = Modifier.testTag("empty_open_models_button"),
          ) {
            Text("Models")
          }
        }
      }
    }

    Text(
      text = "Quick Voice & Endpoint Checks",
      style = MaterialTheme.typography.labelLarge,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      modifier = Modifier.fillMaxWidth(),
    ) {
      listOf(
        "Give me a 2-sentence sound check.",
        "Explain on-device speech synthesis briefly.",
      ).forEachIndexed { idx, prompt ->
        Surface(
          onClick = { onQuickPrompt(prompt) },
          shape = MaterialTheme.shapes.medium,
          color = MaterialTheme.colorScheme.surfaceContainer,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier = Modifier
            .weight(1f)
            .testTag("quick_prompt_$idx"),
        ) {
          Text(
            text = prompt,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(12.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun ChatBubbleCard(bubble: ChatBubble) {
  var showReasoning by remember(bubble.id) { mutableStateOf(false) }

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = if (bubble.isUser) Alignment.End else Alignment.Start,
  ) {
    Surface(
      shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomStart = if (bubble.isUser) 18.dp else 4.dp,
        bottomEnd = if (bubble.isUser) 4.dp else 18.dp,
      ),
      color = when {
        bubble.isError -> MaterialTheme.colorScheme.errorContainer
        bubble.isUser -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
      },
      border = BorderStroke(
        1.dp,
        if (bubble.isUser) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.outlineVariant,
      ),
      modifier = Modifier.widthIn(max = 520.dp),
    ) {
      Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(
          text = if (bubble.isUser) "YOU" else "PHONON",
          style = MaterialTheme.typography.labelSmall,
          color = if (bubble.isUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
        )
        if (bubble.reasoning.isNotBlank()) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
              .padding(top = 4.dp)
              .clickable { showReasoning = !showReasoning }
              .padding(vertical = 4.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Psychology,
              contentDescription = "Toggle model reasoning",
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
              text = if (showReasoning) "Hide reasoning (not spoken)" else "Show reasoning (not spoken)",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          AnimatedVisibility(visible = showReasoning) {
            Text(
              text = bubble.reasoning,
              style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
              color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
              modifier = Modifier.padding(bottom = 6.dp),
            )
          }
        }
        Spacer(Modifier.height(2.dp))
        Text(
          text = bubble.text.ifBlank { if (bubble.isStreaming) "…" else "" },
          style = MaterialTheme.typography.bodyLarge,
          color = if (bubble.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        )
      }
    }
  }
}

@Composable
private fun VoiceControlDeck(
  state: PhononUiState,
  typedText: String,
  onTypedTextChange: (String) -> Unit,
  onSendTyped: () -> Unit,
  onPushToTalk: () -> Unit,
  onCancelTurn: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    tonalElevation = 4.dp,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp, vertical = 12.dp),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      // Live Acoustic Waveform Strip
      AcousticWaveformStrip(
        phase = state.turnPhase,
        liveRms = state.liveRms,
        modifier = Modifier
          .fillMaxWidth()
          .height(34.dp),
      )

      // Push-to-Talk & Barge-In Row
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        OutlinedTextField(
          value = typedText,
          onValueChange = onTypedTextChange,
          placeholder = { Text("Type or tap mic to speak…") },
          singleLine = true,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
          keyboardActions = KeyboardActions(onSend = { onSendTyped() }),
          shape = RoundedCornerShape(16.dp),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
          ),
          trailingIcon = {
            IconButton(
              onClick = onSendTyped,
              enabled = typedText.isNotBlank(),
              modifier = Modifier.testTag("send_typed_button"),
            ) {
              Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "Send typed message",
              )
            }
          },
          modifier = Modifier
            .weight(1f)
            .testTag("chat_text_input"),
        )

        if (state.turnPhase != VoiceTurnPhase.IDLE) {
          FilledTonalButton(
            onClick = onCancelTurn,
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = MaterialTheme.colorScheme.errorContainer,
              contentColor = MaterialTheme.colorScheme.onErrorContainer,
            ),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
              .size(52.dp)
              .testTag("cancel_turn_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Stop,
              contentDescription = "Stop active turn",
            )
          }
        }

        val pttColor = when (state.turnPhase) {
          VoiceTurnPhase.RECORDING -> MaterialTheme.colorScheme.secondary
          VoiceTurnPhase.SPEAKING -> MaterialTheme.colorScheme.tertiary
          VoiceTurnPhase.THINKING, VoiceTurnPhase.TRANSCRIBING -> MaterialTheme.colorScheme.surfaceContainerHigh
          VoiceTurnPhase.IDLE -> MaterialTheme.colorScheme.primary
        }
        val pttOnColor = when (state.turnPhase) {
          VoiceTurnPhase.RECORDING -> MaterialTheme.colorScheme.onSecondary
          VoiceTurnPhase.SPEAKING -> MaterialTheme.colorScheme.onTertiary
          VoiceTurnPhase.THINKING, VoiceTurnPhase.TRANSCRIBING -> MaterialTheme.colorScheme.onSurface
          VoiceTurnPhase.IDLE -> MaterialTheme.colorScheme.onPrimary
        }
        val pttIcon = when (state.turnPhase) {
          VoiceTurnPhase.RECORDING -> Icons.Default.GraphicEq
          VoiceTurnPhase.SPEAKING -> Icons.Default.Mic
          else -> Icons.Default.Mic
        }

        Surface(
          onClick = onPushToTalk,
          shape = CircleShape,
          color = pttColor,
          shadowElevation = 6.dp,
          modifier = Modifier
            .size(64.dp)
            .testTag("ptt_button"),
        ) {
          Box(contentAlignment = Alignment.Center) {
            Icon(
              imageVector = pttIcon,
              contentDescription = when (state.turnPhase) {
                VoiceTurnPhase.RECORDING -> "Stop recording and send"
                VoiceTurnPhase.SPEAKING -> "Barge in and speak"
                else -> "Push to talk"
              },
              tint = pttOnColor,
              modifier = Modifier.size(28.dp),
            )
          }
        }
      }

      val hint = when (state.turnPhase) {
        VoiceTurnPhase.IDLE -> "${stringResource(R.string.ptt_hold_hint)} · Voice: ${state.settings.selectedVoice}"
        VoiceTurnPhase.RECORDING -> stringResource(R.string.ptt_listening_hint)
        VoiceTurnPhase.TRANSCRIBING -> "Transcribing with Moonshine Q8…"
        VoiceTurnPhase.THINKING -> stringResource(R.string.ptt_thinking_hint)
        VoiceTurnPhase.SPEAKING -> stringResource(R.string.ptt_barge_in_hint)
      }
      Text(
        text = hint,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun AcousticWaveformStrip(
  phase: VoiceTurnPhase,
  liveRms: Float,
  modifier: Modifier = Modifier,
) {
  val transition = rememberInfiniteTransition(label = "wave")
  val animPhase by transition.animateFloat(
    initialValue = 0f,
    targetValue = 6.2831855f,
    animationSpec = infiniteRepeatable(
      animation = tween(1400, easing = FastOutSlowInEasing),
      repeatMode = RepeatMode.Restart,
    ),
    label = "wavePhase",
  )

  val activeColor = when (phase) {
    VoiceTurnPhase.RECORDING -> MaterialTheme.colorScheme.secondary
    VoiceTurnPhase.SPEAKING -> MaterialTheme.colorScheme.primary
    VoiceTurnPhase.THINKING, VoiceTurnPhase.TRANSCRIBING -> MaterialTheme.colorScheme.tertiary
    VoiceTurnPhase.IDLE -> MaterialTheme.colorScheme.outline
  }

  Canvas(modifier = modifier.clip(RoundedCornerShape(8.dp))) {
    val barCount = 36
    val gap = 4.dp.toPx()
    val barWidth = ((size.width - gap * (barCount - 1)) / barCount).coerceAtLeast(2f)
    val midY = size.height / 2f
    val energy = when (phase) {
      VoiceTurnPhase.RECORDING -> (liveRms * 5.5f).coerceIn(0.18f, 1.0f)
      VoiceTurnPhase.SPEAKING -> 0.72f
      VoiceTurnPhase.THINKING, VoiceTurnPhase.TRANSCRIBING -> 0.38f
      VoiceTurnPhase.IDLE -> 0.08f
    }

    for (i in 0 until barCount) {
      val norm = i.toFloat() / (barCount - 1)
      val envelope = 1f - abs(norm * 2f - 1f) * 0.55f
      val wave = if (phase == VoiceTurnPhase.IDLE) {
        0.18f
      } else {
        (0.35f + 0.65f * abs(sin(animPhase + i * 0.42f))) * energy
      }
      val barH = (size.height * wave * envelope).coerceIn(4f, size.height)
      val x = i * (barWidth + gap)
      drawRoundRect(
        color = activeColor.copy(alpha = 0.4f + 0.6f * envelope),
        topLeft = Offset(x, midY - barH / 2f),
        size = Size(barWidth, barH),
        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
      )
    }
  }
}
