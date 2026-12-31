// Author: kelexine <https://github.com/kelexine>
// Purpose: Conversation-first push-to-talk Voice Chat screen with compact telemetry, floating control dock, and collapsed reasoning chips.

package dev.kelexine.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BluetoothAudio
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kelexine.R
import dev.kelexine.audio.AudioRouteType
import dev.kelexine.nativebridge.EngineLoadState
import dev.kelexine.viewmodel.ChatBubble
import dev.kelexine.viewmodel.PhononUiState
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val STATUS_BANNER_AUTO_DISMISS_MS = 5_000L

private val CHAT_TIMESTAMP_FORMATTER: DateTimeFormatter =
  DateTimeFormatter.ofPattern("HH:mm", Locale.US).withZone(ZoneId.systemDefault())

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

  LaunchedEffect(state.statusBanner) {
    if (state.statusBanner != null) {
      delay(STATUS_BANNER_AUTO_DISMISS_MS)
      onDismissBanner()
    }
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp),
  ) {
    VoiceChatTopBar(
      state = state,
      onClearChat = onClearChat,
    )

    MicPermissionBanner(
      visible = !state.micPermissionGranted,
      onRequestMicPermission = onRequestMicPermission,
    )

    StatusBanner(
      banner = state.statusBanner,
      onDismissBanner = onDismissBanner,
    )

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
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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

    VoiceControlDock(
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
private fun VoiceChatTopBar(
  state: PhononUiState,
  onClearChat: () -> Unit,
) {
  val ttsReady = state.ttsEngineState is EngineLoadState.Ready
  val ttsLoading = state.ttsEngineState is EngineLoadState.Loading
  val sttReady = state.sttEngineState is EngineLoadState.Ready
  val sttLoading = state.sttEngineState is EngineLoadState.Loading

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
  ) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = stringResource(R.string.nav_voice_chat),
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.weight(1f),
      )
      if (state.messages.isNotEmpty()) {
        IconButton(
          onClick = onClearChat,
          modifier = Modifier
            .size(36.dp)
            .testTag("clear_chat_button"),
        ) {
          Icon(
            imageVector = Icons.Default.DeleteSweep,
            contentDescription = "Clear conversation",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      modifier = Modifier.padding(top = 2.dp),
    ) {
      EngineStatusIndicator(
        label = when {
          ttsReady -> "TTS HOT"
          ttsLoading -> "TTS LOAD"
          else -> "TTS COLD"
        },
        active = ttsReady,
        loading = ttsLoading,
      )
      EngineStatusIndicator(
        label = when {
          sttReady -> "STT HOT"
          sttLoading -> "STT LOAD"
          else -> "STT COLD"
        },
        active = sttReady,
        loading = sttLoading,
      )
      RouteChip(route = state.audioRoute)
    }
  }
}

@Composable
private fun EngineStatusIndicator(
  label: String,
  active: Boolean,
  loading: Boolean,
) {
  val dotColor = when {
    active -> MaterialTheme.colorScheme.tertiary
    loading -> MaterialTheme.colorScheme.secondary
    else -> MaterialTheme.colorScheme.outline
  }
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Box(
      modifier = Modifier
        .size(6.dp)
        .background(dotColor, CircleShape),
    )
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = if (active) {
        MaterialTheme.colorScheme.onSurface
      } else {
        MaterialTheme.colorScheme.onSurfaceVariant
      },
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
    color = MaterialTheme.colorScheme.surfaceContainer,
    shape = RoundedCornerShape(999.dp),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = "Audio route ${route.label}",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(11.dp),
      )
      Text(
        text = route.label.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun MicPermissionBanner(
  visible: Boolean,
  onRequestMicPermission: () -> Unit,
) {
  AnimatedVisibility(visible = visible) {
    Surface(
      color = MaterialTheme.colorScheme.secondaryContainer,
      shape = RoundedCornerShape(12.dp),
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 3.dp),
    ) {
      Row(
        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.MicOff,
          contentDescription = "Microphone denied",
          tint = MaterialTheme.colorScheme.secondary,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = stringResource(R.string.mic_permission_denied_banner),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSecondaryContainer,
          modifier = Modifier.weight(1f),
        )
        TextButton(
          onClick = onRequestMicPermission,
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
          modifier = Modifier.testTag("grant_mic_button"),
        ) {
          Text(
            text = stringResource(R.string.grant_mic_action),
            style = MaterialTheme.typography.labelLarge,
          )
        }
      }
    }
  }
}

@Composable
private fun StatusBanner(
  banner: String?,
  onDismissBanner: () -> Unit,
) {
  AnimatedVisibility(visible = banner != null) {
    Surface(
      color = MaterialTheme.colorScheme.surfaceContainerHigh,
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      shape = RoundedCornerShape(12.dp),
      shadowElevation = 2.dp,
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 3.dp)
        .testTag("status_banner"),
    ) {
      Row(
        modifier = Modifier.padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = banner.orEmpty(),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurface,
          modifier = Modifier.weight(1f),
        )
        IconButton(
          onClick = onDismissBanner,
          modifier = Modifier
            .size(32.dp)
            .testTag("dismiss_banner_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Dismiss notification",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(15.dp),
          )
        }
      }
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
  val needsSetup =
    state.ttsEngineState !is EngineLoadState.Ready || state.sttEngineState !is EngineLoadState.Ready
  val quickPrompts = listOf(
    stringResource(R.string.quick_prompt_sound_check),
    stringResource(R.string.quick_prompt_explain_synthesis),
  )

  LazyColumn(
    contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
    modifier = modifier.testTag("chat_empty_state"),
  ) {
    item { HeroCard(state = state) }
    if (needsSetup) {
      item { SetupModelsCard(onNavigateToModels = onNavigateToModels) }
    }
    item {
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = stringResource(R.string.quick_prompts_title),
          style = MaterialTheme.typography.labelLarge,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(start = 2.dp, top = 2.dp),
        )
        quickPrompts.forEachIndexed { index, prompt ->
          QuickPromptRow(
            prompt = prompt,
            index = index,
            onClick = { onQuickPrompt(prompt) },
          )
        }
      }
    }
  }
}

@Composable
private fun HeroCard(state: PhononUiState) {
  Surface(
    shape = MaterialTheme.shapes.large,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    color = MaterialTheme.colorScheme.surface,
    modifier = Modifier.fillMaxWidth(),
  ) {
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(108.dp),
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
                MaterialTheme.colorScheme.background.copy(alpha = 0.94f),
                MaterialTheme.colorScheme.background.copy(alpha = 0.6f),
                Color.Transparent,
              ),
            ),
          ),
      )
      Column(
        modifier = Modifier
          .align(Alignment.CenterStart)
          .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(
          text = stringResource(R.string.voice_chat_hero_title),
          style = MaterialTheme.typography.titleMedium,
          color = MaterialTheme.colorScheme.onBackground,
        )
        Text(
          text = "Moonshine STT · OpenAI SSE · Phonon ${state.effectiveVoiceLabel} via Oboe",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        Text(
          text = stringResource(R.string.non_commercial_badge),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.secondary,
        )
      }
    }
  }
}

@Composable
private fun SetupModelsCard(onNavigateToModels: () -> Unit) {
  Surface(
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Row(
      modifier = Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = Icons.Default.RecordVoiceOver,
        contentDescription = "Models setup",
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(20.dp),
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(1.dp),
      ) {
        Text(
          text = stringResource(R.string.voice_chat_models_title),
          style = MaterialTheme.typography.titleSmall,
        )
        Text(
          text = stringResource(R.string.voice_chat_models_body),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
      FilledTonalButton(
        onClick = onNavigateToModels,
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.testTag("empty_open_models_button"),
      ) {
        Text(
          text = "Models",
          style = MaterialTheme.typography.labelLarge,
        )
      }
    }
  }
}

@Composable
private fun QuickPromptRow(
  prompt: String,
  index: Int,
  onClick: () -> Unit,
) {
  Surface(
    onClick = onClick,
    shape = RoundedCornerShape(14.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("quick_prompt_$index"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Default.GraphicEq,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = prompt,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.weight(1f),
      )
      Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(16.dp),
      )
    }
  }
}

private fun formatBubbleTime(timestampMs: Long): String =
  CHAT_TIMESTAMP_FORMATTER.format(Instant.ofEpochMilli(timestampMs))

@Composable
private fun ChatBubbleCard(bubble: ChatBubble) {
  var showReasoning by remember(bubble.id) { mutableStateOf(false) }
  val timeLabel = remember(bubble.timestampMs) { formatBubbleTime(bubble.timestampMs) }

  Column(
    modifier = Modifier.fillMaxWidth(),
    horizontalAlignment = if (bubble.isUser) Alignment.End else Alignment.Start,
  ) {
    Surface(
      shape = RoundedCornerShape(
        topStart = 16.dp,
        topEnd = 16.dp,
        bottomStart = if (bubble.isUser) 16.dp else 4.dp,
        bottomEnd = if (bubble.isUser) 4.dp else 16.dp,
      ),
      color = when {
        bubble.isError -> MaterialTheme.colorScheme.errorContainer
        bubble.isUser -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainer
      },
      border = BorderStroke(
        1.dp,
        when {
          bubble.isError -> MaterialTheme.colorScheme.error.copy(alpha = 0.45f)
          bubble.isUser -> MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
          else -> MaterialTheme.colorScheme.outlineVariant
        },
      ),
      modifier = Modifier.widthIn(max = 520.dp),
    ) {
      Column(
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = if (bubble.isUser) "YOU" else "PHONON",
            style = MaterialTheme.typography.labelSmall,
            color = if (bubble.isUser) {
              MaterialTheme.colorScheme.primary
            } else {
              MaterialTheme.colorScheme.secondary
            },
          )
          Text(
            text = timeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
          )
        }
        if (bubble.reasoning.isNotBlank()) {
          ReasoningSection(
            bubbleId = bubble.id,
            reasoning = bubble.reasoning,
            expanded = showReasoning,
            onToggle = { showReasoning = !showReasoning },
          )
        }
        val visibleText = bubble.text.ifBlank { if (bubble.isStreaming) "…" else "" }
        if (visibleText.isNotEmpty()) {
          Text(
            text = visibleText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (bubble.isError) {
              MaterialTheme.colorScheme.onErrorContainer
            } else {
              MaterialTheme.colorScheme.onSurface
            },
          )
        }
      }
    }
  }
}

@Composable
private fun ReasoningSection(
  bubbleId: String,
  reasoning: String,
  expanded: Boolean,
  onToggle: () -> Unit,
) {
  val chipShape = RoundedCornerShape(999.dp)
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(
      modifier = Modifier
        .clip(chipShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, chipShape)
        .clickable(onClick = onToggle)
        .padding(start = 8.dp, end = 6.dp, top = 3.dp, bottom = 3.dp)
        .testTag("reasoning_toggle_$bubbleId"),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Psychology,
        contentDescription = "Toggle model thinking",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(12.dp),
      )
      Text(
        text = stringResource(
          if (expanded) R.string.chat_thinking_hide else R.string.chat_thinking_label,
        ),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Icon(
        imageVector = Icons.Default.ExpandMore,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
          .size(14.dp)
          .rotate(if (expanded) 180f else 0f),
      )
    }
    AnimatedVisibility(visible = expanded) {
      Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.background.copy(alpha = 0.55f),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Text(
            text = stringResource(R.string.chat_not_spoken_label).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
          )
          Text(
            text = reasoning,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }
  }
}
