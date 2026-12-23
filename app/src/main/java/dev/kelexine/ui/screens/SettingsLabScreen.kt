// Author: kelexine <https://github.com/kelexine>
// Purpose: OpenAI-compatible LLM provider configuration, on-device performance benchmark lab, and CC BY-NC 4.0 / open-source license attributions.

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
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import dev.kelexine.viewmodel.PhononUiState
import dev.kelexine.llm.LlmEndpointConfig
import dev.kelexine.llm.LlmEndpointValidator
import dev.kelexine.llm.LlmProviderType
import dev.kelexine.models.ModelCatalog
import dev.kelexine.nativebridge.BenchmarkMetrics
import java.util.Locale

@Composable
fun SettingsLabScreen(
  state: PhononUiState,
  onSaveLlmConfig: (LlmEndpointConfig) -> Unit,
  onSaveApiKey: (LlmProviderType, String) -> Unit,
  onDeleteApiKey: (LlmProviderType) -> Unit,
  onRunBenchmark: (String) -> Unit,
  modifier: Modifier = Modifier,
  updateSection: @Composable () -> Unit = {},
) {
  val currentCfg = state.settings.llmConfig
  var selectedProvider by remember(currentCfg.providerType) { mutableStateOf(currentCfg.providerType) }
  var baseUrl by remember(currentCfg.providerType, currentCfg.baseUrl) {
    mutableStateOf(
      if (currentCfg.providerType == LlmProviderType.LOCAL) currentCfg.baseUrl
      else currentCfg.providerType.defaultEndpoint,
    )
  }
  var model by remember(currentCfg.providerType, currentCfg.model) { mutableStateOf(currentCfg.model) }
  var apiKeyDraft by remember(selectedProvider) { mutableStateOf("") }
  var editingApiKey by remember(selectedProvider) { mutableStateOf(false) }
  var showApiKey by remember { mutableStateOf(false) }
  val hasKeyForSelected = selectedProvider in state.settings.savedApiKeyProviders
  val urlValidationError = remember(selectedProvider, baseUrl) {
    if (selectedProvider == LlmProviderType.LOCAL) {
      LlmEndpointValidator.validate(selectedProvider, baseUrl).exceptionOrNull()?.message
    } else {
      null
    }
  }
  var systemPrompt by remember(currentCfg.systemPrompt) { mutableStateOf(currentCfg.systemPrompt) }
  var maxHistory by remember(currentCfg.maxHistoryMessages) {
    mutableStateOf(currentCfg.maxHistoryMessages.toString())
  }
  var timeoutSec by remember(currentCfg.idleTimeoutMs) {
    mutableStateOf((currentCfg.idleTimeoutMs / 1000L).toString())
  }
  var benchmarkPhrase by remember {
    mutableStateOf("Phonon Pocket measures on-device speech load time, real-time factor, and peak RSS.")
  }

  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag("settings_lab_list"),
  ) {
    item { updateSection() }

    item {
      Text(
        text = "Lab & Configuration",
        style = MaterialTheme.typography.headlineMedium,
      )
      Text(
        text = "Internal LLM providers (OpenAI, Anthropic, Gemini, NVIDIA NIM, loopback-only Local), benchmarks, and licenses.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }

    // 1. Internal LLM Provider Configuration
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
              imageVector = Icons.Default.Hub,
              contentDescription = "LLM provider settings",
              tint = MaterialTheme.colorScheme.primary,
            )
            Text(
              text = "LLM Provider",
              style = MaterialTheme.typography.titleMedium,
            )
          }

          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            LlmProviderType.entries.forEach { provider ->
              FilterChip(
                selected = selectedProvider == provider,
                onClick = {
                  selectedProvider = provider
                  baseUrl = provider.defaultEndpoint
                  model = if (provider == currentCfg.providerType) currentCfg.model else provider.defaultModel
                  apiKeyDraft = ""
                  editingApiKey = false
                  showApiKey = false
                },
                label = { Text(provider.displayName) },
                modifier = Modifier.testTag("provider_chip_${provider.id}"),
              )
            }
          }

          if (selectedProvider == LlmProviderType.LOCAL) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
              OutlinedButton(
                onClick = {
                  baseUrl = "http://127.0.0.1:8080/v1/chat/completions"
                  model = "local-model"
                },
                modifier = Modifier.testTag("preset_llama_server_button"),
              ) {
                Text("llama-server")
              }
              OutlinedButton(
                onClick = {
                  baseUrl = "http://127.0.0.1:11434/v1/chat/completions"
                  model = "qwen2.5:1.5b"
                },
                modifier = Modifier.testTag("preset_ollama_button"),
              ) {
                Text("Ollama Local")
              }
            }

            OutlinedTextField(
              value = baseUrl,
              onValueChange = { baseUrl = it },
              label = { Text("Loopback URL (127.0.0.1 / localhost / ::1 only)") },
              isError = urlValidationError != null,
              supportingText = urlValidationError?.let { err -> { Text(err) } },
              singleLine = true,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("llm_base_url_input"),
            )
          } else {
            Text(
              text = "Locked host: ${selectedProvider.defaultEndpoint}",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }

          OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            label = { Text("Model ID") },
            singleLine = true,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("llm_model_input"),
          )

          if (hasKeyForSelected && !editingApiKey) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Icon(
                imageVector = Icons.Default.CheckCircle,
                contentDescription = "API key saved",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = "${selectedProvider.displayName} key saved securely",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
              )
              OutlinedButton(
                onClick = {
                  apiKeyDraft = ""
                  showApiKey = false
                  editingApiKey = true
                },
                modifier = Modifier.testTag("change_llm_key_button"),
              ) {
                Text("Change")
              }
              OutlinedButton(
                onClick = {
                  apiKeyDraft = ""
                  editingApiKey = false
                  onDeleteApiKey(selectedProvider)
                },
                modifier = Modifier.testTag("delete_llm_key_button"),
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
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = {
                  Text(
                    when {
                      hasKeyForSelected -> "New ${selectedProvider.displayName} API key"
                      selectedProvider.requiresApiKey -> "${selectedProvider.displayName} API key"
                      else -> "API key (optional for loopback)"
                    },
                  )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                  keyboardType = KeyboardType.Password,
                  autoCorrectEnabled = false,
                ),
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                  IconButton(
                    onClick = { showApiKey = !showApiKey },
                    modifier = Modifier.testTag("toggle_llm_key_visibility"),
                  ) {
                    Icon(
                      imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                      contentDescription = if (showApiKey) "Hide API key" else "Show API key",
                    )
                  }
                },
                modifier = Modifier
                  .weight(1f)
                  .testTag("llm_api_key_input"),
              )
              FilledTonalButton(
                onClick = {
                  val trimmed = apiKeyDraft.trim()
                  if (trimmed.isNotEmpty()) {
                    onSaveApiKey(selectedProvider, trimmed)
                    apiKeyDraft = ""
                    showApiKey = false
                    editingApiKey = false
                  }
                },
                modifier = Modifier.testTag("save_llm_key_button"),
              ) {
                Text("Save Key")
              }
            }
            if (editingApiKey) {
              OutlinedButton(
                onClick = {
                  apiKeyDraft = ""
                  showApiKey = false
                  editingApiKey = false
                },
              ) {
                Text("Cancel")
              }
            }
          }

          OutlinedTextField(
            value = systemPrompt,
            onValueChange = { systemPrompt = it },
            label = { Text("Voice Assistant System Prompt") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("llm_system_prompt_input"),
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            OutlinedTextField(
              value = maxHistory,
              onValueChange = { maxHistory = it.filter(Char::isDigit).take(3) },
              label = { Text("Max History") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier
                .weight(1f)
                .testTag("llm_max_history_input"),
            )
            OutlinedTextField(
              value = timeoutSec,
              onValueChange = { timeoutSec = it.filter(Char::isDigit).take(3) },
              label = { Text("Timeout (sec)") },
              singleLine = true,
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              modifier = Modifier
                .weight(1f)
                .testTag("llm_timeout_input"),
            )
          }

          Button(
            onClick = {
              val parsedHistory = maxHistory.toIntOrNull() ?: currentCfg.maxHistoryMessages
              val parsedTimeoutMs = (timeoutSec.toLongOrNull() ?: 30L) * 1000L
              val keyToSave = apiKeyDraft.trim()
              if (keyToSave.isNotEmpty()) {
                onSaveApiKey(selectedProvider, keyToSave)
                apiKeyDraft = ""
                showApiKey = false
                editingApiKey = false
              }
              onSaveLlmConfig(
                LlmEndpointConfig(
                  providerType = selectedProvider,
                  baseUrl = if (selectedProvider == LlmProviderType.LOCAL) baseUrl else selectedProvider.defaultEndpoint,
                  model = model,
                  apiKey = "",
                  systemPrompt = systemPrompt,
                  maxHistoryMessages = parsedHistory,
                  idleTimeoutMs = parsedTimeoutMs,
                ),
              )
            },
            enabled = urlValidationError == null,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("save_llm_config_button"),
          ) {
            Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("Save Provider Configuration")
          }
        }
      }
    }

    // 2. Real-Device Benchmark Lab
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("benchmark_card"),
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
              imageVector = Icons.Default.Speed,
              contentDescription = "On-device benchmark",
              tint = MaterialTheme.colorScheme.secondary,
            )
            Text(
              text = "On-Device Performance Benchmark",
              style = MaterialTheme.typography.titleMedium,
            )
          }
          Text(
            text = "Measures cold/warm load time, TTS & STT real-time factor (RTF < 1.0 = faster than real time), Time-To-First-Audio (TTFA), and Linux VmHWM peak memory directly on this device.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )

          OutlinedTextField(
            value = benchmarkPhrase,
            onValueChange = { benchmarkPhrase = it },
            label = { Text("Benchmark Utterance") },
            minLines = 2,
            maxLines = 3,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("benchmark_text_input"),
          )

          FilledTonalButton(
            onClick = { onRunBenchmark(benchmarkPhrase) },
            enabled = !state.isBenchmarkRunning,
            modifier = Modifier
              .fillMaxWidth()
              .testTag("run_benchmark_button"),
          ) {
            if (state.isBenchmarkRunning) {
              CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier = Modifier.size(18.dp),
              )
              Spacer(Modifier.width(10.dp))
              Text("Running Rust Benchmark…")
            } else {
              Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
              Spacer(Modifier.width(8.dp))
              Text("Run Device Benchmark")
            }
          }

          state.benchmarkMetrics?.let { metrics ->
            BenchmarkMetricsSummary(metrics)
          }
        }
      }
    }

    // 3. Non-Commercial Attribution & Audited Licenses
    item {
      Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("cc_by_nc_attribution_card"),
      ) {
        Column(
          modifier = Modifier.padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Gavel,
              contentDescription = "Non-commercial license attribution",
              tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Text(
              text = "CC BY-NC 4.0 Non-Commercial Notice",
              style = MaterialTheme.typography.titleMedium,
              color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
          }
          Text(
            text = "Phonon 4.5M EN 9-Voices weights (gradium/phonon-4.5m-en-9voices) are created by Gradium AI and licensed under Creative Commons Attribution-NonCommercial 4.0 International (CC BY-NC 4.0). Phonon Pocket is strictly non-commercial and contains no ads or paid monetization.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
          )
          Text(
            text = "Author: kelexine (https://github.com/kelexine) · Source: https://github.com/kelexine/phonon-tts",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
          )
        }
      }
    }

    item {
      Text(
        text = "Audited Model & Dependency Licenses",
        style = MaterialTheme.typography.titleMedium,
      )
    }

    items(ModelCatalog.licenseAttributions, key = { it.component }) { entry ->
      Surface(
        color = MaterialTheme.colorScheme.surface,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = entry.component,
              style = MaterialTheme.typography.titleSmall,
              modifier = Modifier.weight(1f),
            )
            Text(
              text = entry.license,
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.primary,
            )
          }
          Text(
            text = "${entry.author} · ${entry.url}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Text(
            text = entry.notes,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }
    }

    item { Spacer(Modifier.height(12.dp)) }
  }
}

@Composable
private fun BenchmarkMetricsSummary(metrics: BenchmarkMetrics) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = MaterialTheme.shapes.medium,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("benchmark_results_box"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (!metrics.error.isNullOrBlank()) {
        Text(
          text = metrics.error!!,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.error,
        )
        return@Column
      }

      metrics.ttsLoadMs?.let { MetricRow("TTS Load Time", "$it ms") }
      metrics.sttLoadMs?.let { MetricRow("STT Load Time", "$it ms") }
      metrics.timeToFirstAudioMs?.let { MetricRow("Time to First Audio (TTFA)", "$it ms") }
      metrics.ttsRtf?.let { MetricRow("TTS Real-Time Factor (RTF)", String.format(Locale.US, "%.3fx", it)) }
      metrics.sttRtf?.let { MetricRow("STT Real-Time Factor (RTF)", String.format(Locale.US, "%.3fx", it)) }
      metrics.ttsAudioDurationSec?.let { MetricRow("Synthesized Audio", String.format(Locale.US, "%.2f s", it)) }
      metrics.baselineRssKb?.let { MetricRow("Memory Before Run", String.format(Locale.US, "%.1f MB", it / 1024.0)) }
      metrics.currentRssKb?.let { MetricRow("Memory After Run", String.format(Locale.US, "%.1f MB", it / 1024.0)) }
      metrics.peakRssKb?.let { kb ->
        MetricRow(
          if (metrics.peakRssReset) "Peak Memory (this run)" else "Peak Memory (since app start)",
          String.format(Locale.US, "%.1f MB (%d KB)", kb / 1024.0, kb),
        )
      }
      if (!metrics.transcript.isNullOrBlank()) {
        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
        Text(
          text = "Round-trip STT Transcript:",
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
          text = metrics.transcript!!,
          style = MaterialTheme.typography.bodySmall,
        )
      }
    }
  }
}

@Composable
private fun MetricRow(label: String, value: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
      text = value,
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.primary,
    )
  }
}
