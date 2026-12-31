// Author: kelexine <https://github.com/kelexine>
// Purpose: Floating Voice Chat control dock with compact typed input, PTT pulse ring, cancel pill, and live acoustic waveform.

package dev.kelexine.ui.screens

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kelexine.R
import dev.kelexine.viewmodel.PhononUiState
import dev.kelexine.viewmodel.VoiceTurnPhase
import kotlin.math.abs
import kotlin.math.sin

@Composable
internal fun VoiceControlDock(
  state: PhononUiState,
  typedText: String,
  onTypedTextChange: (String) -> Unit,
  onSendTyped: () -> Unit,
  onPushToTalk: () -> Unit,
  onCancelTurn: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(24.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    shadowElevation = 8.dp,
    tonalElevation = 2.dp,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 12.dp, vertical = 8.dp),
  ) {
    Column(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        AcousticWaveformStrip(
          phase = state.turnPhase,
          liveRms = state.liveRms,
          modifier = Modifier
            .weight(1f)
            .height(20.dp),
        )
        if (state.turnPhase != VoiceTurnPhase.IDLE) {
          CancelTurnPill(onClick = onCancelTurn)
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        CompactTypedInput(
          value = typedText,
          onValueChange = onTypedTextChange,
          onSend = onSendTyped,
          modifier = Modifier.weight(1f),
        )
        PushToTalkButton(
          phase = state.turnPhase,
          onClick = onPushToTalk,
        )
      }

      Text(
        text = turnPhaseHint(state),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }
}

@Composable
private fun turnPhaseHint(state: PhononUiState): String = when (state.turnPhase) {
  VoiceTurnPhase.IDLE -> "${stringResource(R.string.ptt_hold_hint)} · Voice: ${state.effectiveVoiceLabel}"
  VoiceTurnPhase.RECORDING -> stringResource(R.string.ptt_listening_hint)
  VoiceTurnPhase.TRANSCRIBING -> "Transcribing with Moonshine Q8…"
  VoiceTurnPhase.THINKING -> stringResource(R.string.ptt_thinking_hint)
  VoiceTurnPhase.SPEAKING -> stringResource(R.string.ptt_barge_in_hint)
}

@Composable
private fun CancelTurnPill(onClick: () -> Unit) {
  val shape = RoundedCornerShape(999.dp)
  Row(
    modifier = Modifier
      .clip(shape)
      .background(MaterialTheme.colorScheme.errorContainer)
      .clickable(onClick = onClick)
      .padding(horizontal = 9.dp, vertical = 5.dp)
      .testTag("cancel_turn_button"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Icon(
      imageVector = Icons.Default.Stop,
      contentDescription = "Stop active turn",
      tint = MaterialTheme.colorScheme.onErrorContainer,
      modifier = Modifier.size(12.dp),
    )
    Text(
      text = stringResource(R.string.stop_turn_action),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onErrorContainer,
    )
  }
}

@Composable
private fun CompactTypedInput(
  value: String,
  onValueChange: (String) -> Unit,
  onSend: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var focused by remember { mutableStateOf(false) }
  val canSend = value.isNotBlank()
  val borderColor = if (focused) {
    MaterialTheme.colorScheme.primary
  } else {
    MaterialTheme.colorScheme.outlineVariant
  }

  Surface(
    shape = RoundedCornerShape(22.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    border = BorderStroke(1.dp, borderColor),
    modifier = modifier.height(44.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxSize()
        .padding(start = 14.dp, end = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(
          color = MaterialTheme.colorScheme.onSurface,
        ),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
        keyboardActions = KeyboardActions(onSend = { if (canSend) onSend() }),
        decorationBox = { innerTextField ->
          Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.CenterStart,
          ) {
            if (value.isEmpty()) {
              Text(
                text = stringResource(R.string.chat_input_placeholder),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
            innerTextField()
          }
        },
        modifier = Modifier
          .weight(1f)
          .onFocusChanged { focused = it.isFocused }
          .testTag("chat_text_input"),
      )
      Box(
        modifier = Modifier
          .size(34.dp)
          .clip(CircleShape)
          .background(if (canSend) MaterialTheme.colorScheme.primary else Color.Transparent)
          .clickable(enabled = canSend, onClick = onSend)
          .testTag("send_typed_button"),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.Send,
          contentDescription = "Send typed message",
          tint = if (canSend) {
            MaterialTheme.colorScheme.onPrimary
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
          },
          modifier = Modifier.size(16.dp),
        )
      }
    }
  }
}

@Composable
private fun PushToTalkButton(
  phase: VoiceTurnPhase,
  onClick: () -> Unit,
) {
  val recording = phase == VoiceTurnPhase.RECORDING
  val pulseAlpha = if (recording) {
    val transition = rememberInfiniteTransition(label = "pttPulse")
    val alpha by transition.animateFloat(
      initialValue = 1f,
      targetValue = 0.35f,
      animationSpec = infiniteRepeatable(
        animation = tween(700, easing = FastOutSlowInEasing),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "pttPulseAlpha",
    )
    alpha
  } else {
    1f
  }
  val pttColor = when (phase) {
    VoiceTurnPhase.RECORDING -> MaterialTheme.colorScheme.secondary
    VoiceTurnPhase.SPEAKING -> MaterialTheme.colorScheme.tertiary
    VoiceTurnPhase.THINKING, VoiceTurnPhase.TRANSCRIBING -> MaterialTheme.colorScheme.surfaceContainerHigh
    VoiceTurnPhase.IDLE -> MaterialTheme.colorScheme.primary
  }
  val pttOnColor = when (phase) {
    VoiceTurnPhase.RECORDING -> MaterialTheme.colorScheme.onSecondary
    VoiceTurnPhase.SPEAKING -> MaterialTheme.colorScheme.onTertiary
    VoiceTurnPhase.THINKING, VoiceTurnPhase.TRANSCRIBING -> MaterialTheme.colorScheme.onSurface
    VoiceTurnPhase.IDLE -> MaterialTheme.colorScheme.onPrimary
  }
  val pttIcon = if (recording) Icons.Default.GraphicEq else Icons.Default.Mic
  val contentDescription = when (phase) {
    VoiceTurnPhase.RECORDING -> "Stop recording and send"
    VoiceTurnPhase.SPEAKING -> "Barge in and speak"
    else -> "Push to talk"
  }

  Box(
    modifier = Modifier
      .size(56.dp)
      .then(
        if (recording) {
          Modifier.border(
            width = 2.dp,
            color = MaterialTheme.colorScheme.secondary.copy(alpha = pulseAlpha),
            shape = CircleShape,
          )
        } else {
          Modifier
        },
      ),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      onClick = onClick,
      shape = CircleShape,
      color = pttColor,
      shadowElevation = 4.dp,
      modifier = Modifier
        .size(50.dp)
        .testTag("ptt_button"),
    ) {
      Box(contentAlignment = Alignment.Center) {
        Icon(
          imageVector = pttIcon,
          contentDescription = contentDescription,
          tint = pttOnColor,
          modifier = Modifier.size(22.dp),
        )
      }
    }
  }
}

@Composable
private fun AcousticWaveformStrip(
  phase: VoiceTurnPhase,
  liveRms: Float,
  modifier: Modifier = Modifier,
) {
  if (phase == VoiceTurnPhase.IDLE) {
    val idleColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    Canvas(modifier = modifier) {
      val thickness = 1.5.dp.toPx()
      drawRoundRect(
        color = idleColor,
        topLeft = Offset(0f, (size.height - thickness) / 2f),
        size = Size(size.width, thickness),
        cornerRadius = CornerRadius(thickness / 2f, thickness / 2f),
      )
    }
    return
  }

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
    val barCount = 32
    val gap = 3.dp.toPx()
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
      val wave = (0.35f + 0.65f * abs(sin(animPhase + i * 0.42f))) * energy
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
