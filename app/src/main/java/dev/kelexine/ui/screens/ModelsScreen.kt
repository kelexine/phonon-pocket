// Author: kelexine <https://github.com/kelexine>
// Purpose: On-device model manager UI with resumable HTTP Range downloads, SHA-256 verification, storage quota, and deletion.

package dev.kelexine.ui.screens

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.kelexine.viewmodel.PhononUiState
import dev.kelexine.models.ModelBundleId
import dev.kelexine.models.ModelBundleSpec
import dev.kelexine.models.ModelCatalog
import dev.kelexine.models.ModelStatus
import dev.kelexine.nativebridge.EngineLoadState
import java.util.Locale

@Composable
fun ModelsScreen(
  state: PhononUiState,
  onStartOrResume: (ModelBundleId, Boolean) -> Unit,
  onPauseDownload: (ModelBundleId) -> Unit,
  onDeleteModel: (ModelBundleId) -> Unit,
  onRefreshModels: () -> Unit,
  onSaveHfToken: (String) -> Unit,
  onDeleteHfToken: () -> Unit,
  onPreloadTts: () -> Unit,
  onPreloadStt: () -> Unit,
  onSelectTtsModel: (ModelBundleId) -> Unit,
  modifier: Modifier = Modifier,
) {
  var tokenDraft by remember { mutableStateOf("") }
  var editingToken by remember { mutableStateOf(false) }
  var showToken by remember { mutableStateOf(false) }
  var pendingDeleteSpec by remember { mutableStateOf<ModelBundleSpec?>(null) }

  pendingDeleteSpec?.let { spec ->
    AlertDialog(
      onDismissRequest = { pendingDeleteSpec = null },
      title = { Text("Delete ${spec.displayName}?") },
      text = {
        Text(
          "This unloads the engine from RAM and deletes all local GGUF weights, tokenizers, and partial files for ${spec.repoId}.",
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteModel(spec.id)
            pendingDeleteSpec = null
          },
          colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.error,
            contentColor = MaterialTheme.colorScheme.onError,
          ),
          modifier = Modifier.testTag("confirm_delete_model_button"),
        ) {
          Text("Delete")
        }
      },
      dismissButton = {
        TextButton(
          onClick = { pendingDeleteSpec = null },
          modifier = Modifier.testTag("cancel_delete_model_button"),
        ) {
          Text("Cancel")
        }
      },
    )
  }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag("models_screen_list"),
  ) {
    item {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "On-Device Models",
            style = MaterialTheme.typography.headlineMedium,
          )
          Text(
            text = "Resumable HTTP Range downloads with SHA-256 & GGUF integrity checks.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onRefreshModels,
          modifier = Modifier.testTag("refresh_models_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Verify installed models and storage",
            tint = MaterialTheme.colorScheme.primary,
          )
        }
      }
    }

    // Storage Quota Card
    item {
      val quota = state.storageQuota
      val availText = formatBytes(quota.availableBytes)
      val needText = formatBytes(quota.requiredBytes)
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
          1.dp,
          if (quota.hasEnoughSpace) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.error,
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("storage_quota_card"),
      ) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(16.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.Storage,
            contentDescription = "Device storage status",
            tint = if (quota.hasEnoughSpace) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(28.dp),
          )
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = if (quota.hasEnoughSpace) "Storage Ready" else "Low Storage Warning",
              style = MaterialTheme.typography.titleMedium,
            )
            Text(
              text = "$availText free · $needText required for full TTS + STT suite (incl. 64 MB buffer)",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      }
    }

    // Hugging Face Token Card (for gated gradium/phonon-4.5m-en-9voices weights)
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Key,
              contentDescription = "Hugging Face token",
              tint = MaterialTheme.colorScheme.secondary,
              modifier = Modifier.size(20.dp),
            )
            Text(
              text = "Hugging Face Access Token",
              style = MaterialTheme.typography.titleMedium,
            )
          }
          Text(
            text = "Required for gated Phonon TTS weights (4.5M and 13.3M). Encrypted in Android Keystore inside the app sandbox; Phonon 31M EN (Apache 2.0) and Moonshine STT require no token.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          if (state.settings.hasHfToken && !editingToken) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "Token saved",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = "Token saved securely",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
              )
              OutlinedButton(
                onClick = {
                  tokenDraft = ""
                  showToken = false
                  editingToken = true
                },
                modifier = Modifier.testTag("change_hf_token_button"),
              ) {
                Text("Change")
              }
              OutlinedButton(
                onClick = {
                  tokenDraft = ""
                  editingToken = false
                  onDeleteHfToken()
                },
                modifier = Modifier.testTag("delete_hf_token_button"),
              ) {
                Text("Delete")
              }
            }
          } else {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              OutlinedTextField(
                value = tokenDraft,
                onValueChange = { tokenDraft = it },
                label = { Text(if (state.settings.hasHfToken) "New hf_… token" else "hf_… token") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Password,
                  autoCorrectEnabled = false,
                ),
                visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                  IconButton(
                    onClick = { showToken = !showToken },
                    modifier = Modifier.testTag("toggle_hf_token_visibility"),
                  ) {
                    Icon(
                      imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                      contentDescription = if (showToken) "Hide token" else "Show token",
                    )
                  }
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("hf_token_input"),
              )
              FilledTonalButton(
                onClick = {
                  val trimmed = tokenDraft.trim()
                  if (trimmed.isNotEmpty()) {
                    onSaveHfToken(trimmed)
                    tokenDraft = ""
                    showToken = false
                    editingToken = false
                  }
                },
                modifier = Modifier.testTag("save_hf_token_button"),
              ) {
                Text("Save")
              }
            }
            if (editingToken) {
              OutlinedButton(
                onClick = {
                  tokenDraft = ""
                  showToken = false
                  editingToken = false
                },
              ) {
                Text("Cancel")
              }
            }
          }
        }
      }
    }

    // Model Bundle Cards
    items(ModelCatalog.allBundles, key = { it.id.name }) { spec ->
      val status = state.modelStatuses[spec.id] ?: ModelStatus.NotInstalled
      val isActiveTts = spec.id.isTts && spec.id == state.activeTtsModelId
      val engineState = when {
        spec.id == ModelBundleId.MOONSHINE_STT_TINY_Q8 -> state.sttEngineState
        isActiveTts -> state.ttsEngineState
        else -> EngineLoadState.Unloaded
      }
      ModelBundleCard(
        spec = spec,
        status = status,
        engineState = engineState,
        isActiveTts = isActiveTts,
        onStartOrResume = { force -> onStartOrResume(spec.id, force) },
        onPause = { onPauseDownload(spec.id) },
        onPreload = {
          if (spec.id == ModelBundleId.MOONSHINE_STT_TINY_Q8) {
            onPreloadStt()
          } else {
            if (!isActiveTts) onSelectTtsModel(spec.id)
            onPreloadTts()
          }
        },
        onSelectActive = { onSelectTtsModel(spec.id) },
        onRequestDelete = { pendingDeleteSpec = spec },
      )
    }
  }
}

@Composable
private fun ModelBundleCard(
  spec: ModelBundleSpec,
  status: ModelStatus,
  engineState: EngineLoadState,
  isActiveTts: Boolean,
  onStartOrResume: (forceRedownload: Boolean) -> Unit,
  onPause: () -> Unit,
  onPreload: () -> Unit,
  onSelectActive: () -> Unit,
  onRequestDelete: () -> Unit,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(
      width = 1.dp,
      color = when (status) {
        is ModelStatus.Installed -> MaterialTheme.colorScheme.tertiary.copy(alpha = 0.6f)
        is ModelStatus.Corrupt, is ModelStatus.Error -> MaterialTheme.colorScheme.error.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.outline
      },
    ),
    modifier = Modifier
      .fillMaxWidth()
      .testTag("model_card_${spec.id.name.lowercase(Locale.US)}"),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(text = spec.displayName, style = MaterialTheme.typography.titleMedium)
          Text(
            text = spec.repoId,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
          Text(
            text = "${spec.role} · ~${formatBytes(spec.approxSizeBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        Surface(
          color = if (spec.nonCommercialOnly) {
            MaterialTheme.colorScheme.secondaryContainer
          } else {
            MaterialTheme.colorScheme.primaryContainer
          },
          shape = MaterialTheme.shapes.small,
        ) {
          Text(
            text = spec.licenseName,
            style = MaterialTheme.typography.labelSmall,
            color = if (spec.nonCommercialOnly) {
              MaterialTheme.colorScheme.onSecondaryContainer
            } else {
              MaterialTheme.colorScheme.onPrimaryContainer
            },
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
          )
        }
      }

      Text(
        text = spec.attributionNotice,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )

      when (status) {
        is ModelStatus.NotInstalled -> {
          Text(
            text = "Status: Not downloaded",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Button(
            onClick = { onStartOrResume(false) },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("download_model_${spec.id.name.lowercase(Locale.US)}"),
          ) {
            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Download (${formatBytes(spec.approxSizeBytes)})")
          }
        }

        is ModelStatus.Partial -> {
          val fraction = (status.bytesOnDisk.toFloat() / status.approxTotalBytes.coerceAtLeast(1L).toFloat())
            .coerceIn(0f, 1f)
          Text(
            text = "Paused / Partial: ${formatBytes(status.bytesOnDisk)} of ~${formatBytes(status.approxTotalBytes)} saved",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
          )
          LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { onStartOrResume(false) },
              modifier = Modifier
                .weight(1f)
                .testTag("resume_model_${spec.id.name.lowercase(Locale.US)}"),
            ) {
              Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Resume")
            }
            OutlinedButton(
              onClick = onRequestDelete,
              modifier = Modifier.testTag("delete_partial_${spec.id.name.lowercase(Locale.US)}"),
            ) {
              Icon(Icons.Default.DeleteOutline, contentDescription = "Delete partial files", modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(4.dp))
              Text("Discard")
            }
          }
        }

        is ModelStatus.Downloading -> {
          val fraction = (status.bytesDownloaded.toFloat() / status.totalBytes.coerceAtLeast(1L).toFloat())
            .coerceIn(0f, 1f)
          Text(
            text = "Downloading ${status.currentFile} (${status.fileIndex}/${status.totalFiles}) · ${formatBytes(status.bytesDownloaded)} / ${formatBytes(status.totalBytes)}",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
          LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier.fillMaxWidth(),
          )
          OutlinedButton(
            onClick = onPause,
            modifier = Modifier.testTag("pause_model_${spec.id.name.lowercase(Locale.US)}"),
          ) {
            Icon(Icons.Default.Pause, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Pause (Keep Partial)")
          }
        }

        is ModelStatus.Verifying -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.VerifiedUser,
              contentDescription = "Verifying checksum",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "Verifying SHA-256 & GGUF header: ${status.currentFile}…",
              style = MaterialTheme.typography.labelMedium,
            )
          }
          LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        is ModelStatus.Installed -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.CheckCircle,
              contentDescription = "Installed and verified",
              tint = MaterialTheme.colorScheme.tertiary,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "Verified on disk (${formatBytes(status.totalBytes)}) · ${status.checksums.size} SHA-256 digests",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.tertiary,
            )
          }
          val weightsFile = spec.files.firstOrNull { it.isGgufWeights }?.filename
          val weightsDigest = weightsFile?.let { status.checksums[it] }
          if (!weightsDigest.isNullOrBlank()) {
            Text(
              text = "GGUF SHA-256: ${weightsDigest.take(24)}…",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          val ramStatus = when (engineState) {
            is EngineLoadState.Ready -> "Resident in RAM (loaded in ${engineState.loadTimeMs} ms)"
            is EngineLoadState.Loading -> "Loading into RAM…"
            is EngineLoadState.Error -> "Load error: ${engineState.message}"
            EngineLoadState.Unloaded -> "On disk (cold — ~1.7 s to load)"
          }
          Text(
            text = ramStatus,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (spec.id.isTts && !isActiveTts) {
              FilledTonalButton(
                onClick = onSelectActive,
                modifier = Modifier
                  .weight(1f)
                  .testTag("select_model_${spec.id.name.lowercase(Locale.US)}"),
              ) {
                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Use This Model")
              }
            } else {
              FilledTonalButton(
                onClick = onPreload,
                enabled = engineState !is EngineLoadState.Loading,
                modifier = Modifier
                  .weight(1f)
                  .testTag("preload_model_${spec.id.name.lowercase(Locale.US)}"),
              ) {
                Icon(Icons.Default.Memory, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                  when {
                    engineState is EngineLoadState.Ready -> if (isActiveTts) "Active · Hot" else "Hot in RAM"
                    isActiveTts -> "Active · Preload"
                    else -> "Preload to RAM"
                  },
                )
              }
            }
            OutlinedButton(
              onClick = onRequestDelete,
              modifier = Modifier.testTag("delete_model_${spec.id.name.lowercase(Locale.US)}"),
            ) {
              Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(6.dp))
              Text("Delete")
            }
          }
        }

        is ModelStatus.Corrupt -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.WarningAmber,
              contentDescription = "Corrupt weights detected",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = "Corrupt file (${status.filename}): ${status.reason}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              onClick = { onStartOrResume(true) },
              modifier = Modifier
                .weight(1f)
                .testTag("repair_model_${spec.id.name.lowercase(Locale.US)}"),
            ) {
              Text("Re-download Clean Copy")
            }
            OutlinedButton(
              onClick = onRequestDelete,
              modifier = Modifier.testTag("delete_corrupt_${spec.id.name.lowercase(Locale.US)}"),
            ) {
              Text("Delete")
            }
          }
        }

        is ModelStatus.Error -> {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.ErrorOutline,
              contentDescription = "Download error",
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = status.message,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.error,
            )
          }
          Button(
            onClick = { onStartOrResume(false) },
            modifier = Modifier
              .fillMaxWidth()
              .testTag("retry_model_${spec.id.name.lowercase(Locale.US)}"),
          ) {
            Text(if (status.isAuthRequired) "Retry With Saved Token" else "Retry / Resume Download")
          }
        }
      }
    }
  }
}

private fun formatBytes(bytes: Long): String {
  if (bytes < 1024L) return "$bytes B"
  val kb = bytes / 1024.0
  if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
  val mb = kb / 1024.0
  if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
  val gb = mb / 1024.0
  return String.format(Locale.US, "%.2f GB", gb)
}
