// Author: kelexine <https://github.com/kelexine>
// Purpose: Dedicated Settings tab with subpages for LLM configuration, open-source licenses, and About/updates.

package dev.kelexine.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import dev.kelexine.llm.LlmEndpointConfig
import dev.kelexine.llm.LlmEndpointValidator
import dev.kelexine.llm.LlmProviderType
import dev.kelexine.models.LicenseAttribution
import dev.kelexine.models.ModelCatalog
import dev.kelexine.viewmodel.PhononUiState

/** Subpages available inside the Settings destination. */
enum class SettingsPage(val title: String) {
  HOME("Settings"),
  LLM_CONFIG("LLM Configuration"),
  LICENSES("Open-Source Licenses"),
  ABOUT("About"),
}

@Composable
fun SettingsScreen(
  state: PhononUiState,
  page: SettingsPage,
  onOpenPage: (SettingsPage) -> Unit,
  onBack: () -> Unit,
  onSaveLlmConfig: (LlmEndpointConfig) -> Unit,
  onSaveApiKey: (LlmProviderType, String) -> Unit,
  onDeleteApiKey: (LlmProviderType) -> Unit,
  aboutUpdateSection: @Composable () -> Unit,
  modifier: Modifier = Modifier,
) {
  when (page) {
    SettingsPage.HOME -> SettingsHomePage(onOpenPage = onOpenPage, modifier = modifier)
    SettingsPage.LLM_CONFIG -> LlmConfigPage(
      state = state,
      onBack = onBack,
      onSaveLlmConfig = onSaveLlmConfig,
      onSaveApiKey = onSaveApiKey,
      onDeleteApiKey = onDeleteApiKey,
      modifier = modifier,
    )
    SettingsPage.LICENSES -> LicensesPage(onBack = onBack, modifier = modifier)
    SettingsPage.ABOUT -> AboutPage(
      onBack = onBack,
      updateSection = aboutUpdateSection,
      modifier = modifier,
    )
  }
}

@Composable
private fun SettingsHomePage(
  onOpenPage: (SettingsPage) -> Unit,
  modifier: Modifier = Modifier,
) {
  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag("settings_screen_list"),
  ) {
    item {
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = SettingsPage.HOME.title,
          style = MaterialTheme.typography.headlineMedium,
        )
        Text(
          text = "LLM configuration, open-source licenses, and app updates.",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
    item {
      SettingsNavCard(
        icon = Icons.Default.Hub,
        title = SettingsPage.LLM_CONFIG.title,
        subtitle = "OpenAI, Anthropic, Gemini, NVIDIA NIM, and loopback-only Local.",
        testTag = "settings_llm_config_row",
        onClick = { onOpenPage(SettingsPage.LLM_CONFIG) },
      )
    }
    item {
      SettingsNavCard(
        icon = Icons.Default.Gavel,
        title = SettingsPage.LICENSES.title,
        subtitle = "Phonon 4.5M, 13.3M, 31M, Moonshine weights, runtime crates, and dependencies.",
        testTag = "settings_licenses_row",
        onClick = { onOpenPage(SettingsPage.LICENSES) },
      )
    }
    item {
      SettingsNavCard(
        icon = Icons.Default.Info,
        title = SettingsPage.ABOUT.title,
        subtitle = "Version, manual update check, and automatic update preference.",
        testTag = "settings_about_row",
        onClick = { onOpenPage(SettingsPage.ABOUT) },
      )
    }
  }
}

@Composable
private fun SettingsNavCard(
  icon: ImageVector,
  title: String,
  subtitle: String,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    onClick = onClick,
    shape = MaterialTheme.shapes.medium,
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = modifier
      .fillMaxWidth()
      .testTag(testTag),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
      )
      Column(
        modifier = Modifier.weight(1f),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleMedium,
        )
        Text(
          text = subtitle,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
      Icon(
        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
        contentDescription = "Open $title",
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SettingsSubpage(
  title: String,
  onBack: () -> Unit,
  listTag: String,
  modifier: Modifier = Modifier,
  content: LazyListScope.() -> Unit,
) {
  LazyColumn(
    contentPadding = PaddingValues(16.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp),
    modifier = modifier
      .fillMaxSize()
      .widthIn(max = 720.dp)
      .testTag(listTag),
  ) {
    item {
      SettingsSubpageHeader(title = title, onBack = onBack)
    }
    content()
  }
}

@Composable
private fun SettingsSubpageHeader(
  title: String,
  onBack: () -> Unit,
) {
  Row(
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    IconButton(
      onClick = onBack,
      modifier = Modifier.testTag("settings_back_button"),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
        contentDescription = "Back to Settings",
      )
    }
    Text(
      text = title,
      style = MaterialTheme.typography.headlineMedium,
    )
  }
}

private class LlmConfigFormState(private val currentCfg: LlmEndpointConfig) {
  var selectedProvider by mutableStateOf(currentCfg.providerType)
  var baseUrl by mutableStateOf(
    if (currentCfg.providerType == LlmProviderType.LOCAL) currentCfg.baseUrl
    else currentCfg.providerType.defaultEndpoint,
  )
  var model by mutableStateOf(currentCfg.model)
  var apiKeyDraft by mutableStateOf("")
  var editingApiKey by mutableStateOf(false)
  var showApiKey by mutableStateOf(false)
  var systemPrompt by mutableStateOf(currentCfg.systemPrompt)
  var maxHistory by mutableStateOf(currentCfg.maxHistoryMessages.toString())
  var timeoutSec by mutableStateOf((currentCfg.idleTimeoutMs / 1000L).toString())

  fun selectProvider(provider: LlmProviderType) {
    selectedProvider = provider
    baseUrl = provider.defaultEndpoint
    model = if (provider == currentCfg.providerType) currentCfg.model else provider.defaultModel
    apiKeyDraft = ""
    editingApiKey = false
    showApiKey = false
  }

  fun applyLocalPreset(endpoint: String, presetModel: String) {
    baseUrl = endpoint
    model = presetModel
  }

  fun clearKeyDraft() {
    apiKeyDraft = ""
    showApiKey = false
  }

  fun buildConfig(): LlmEndpointConfig {
    val parsedHistory = maxHistory.toIntOrNull() ?: currentCfg.maxHistoryMessages
    val parsedTimeoutMs = (timeoutSec.toLongOrNull() ?: 30L) * 1000L
    return LlmEndpointConfig(
      providerType = selectedProvider,
      baseUrl = if (selectedProvider == LlmProviderType.LOCAL) baseUrl else selectedProvider.defaultEndpoint,
      model = model,
      apiKey = "",
      systemPrompt = systemPrompt,
      maxHistoryMessages = parsedHistory,
      idleTimeoutMs = parsedTimeoutMs,
    )
  }
}

@Composable
private fun LlmConfigPage(
  state: PhononUiState,
  onBack: () -> Unit,
  onSaveLlmConfig: (LlmEndpointConfig) -> Unit,
  onSaveApiKey: (LlmProviderType, String) -> Unit,
  onDeleteApiKey: (LlmProviderType) -> Unit,
  modifier: Modifier = Modifier,
) {
  val currentCfg = state.settings.llmConfig
  val form = remember(currentCfg) { LlmConfigFormState(currentCfg) }
  val urlValidationError = remember(form.selectedProvider, form.baseUrl) {
    if (form.selectedProvider == LlmProviderType.LOCAL) {
      LlmEndpointValidator.validate(form.selectedProvider, form.baseUrl).exceptionOrNull()?.message
    } else {
      null
    }
  }

  SettingsSubpage(
    title = SettingsPage.LLM_CONFIG.title,
    onBack = onBack,
    listTag = "llm_config_list",
    modifier = modifier,
  ) {
    item {
      LlmProviderCard(
        state = state,
        form = form,
        urlValidationError = urlValidationError,
        onSaveApiKey = onSaveApiKey,
        onDeleteApiKey = onDeleteApiKey,
        onSaveLlmConfig = onSaveLlmConfig,
      )
    }
  }
}

@Composable
private fun LlmProviderCard(
  state: PhononUiState,
  form: LlmConfigFormState,
  urlValidationError: String?,
  onSaveApiKey: (LlmProviderType, String) -> Unit,
  onDeleteApiKey: (LlmProviderType) -> Unit,
  onSaveLlmConfig: (LlmEndpointConfig) -> Unit,
) {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      LlmProviderHeader()
      LlmProviderChips(
        selectedProvider = form.selectedProvider,
        onSelect = form::selectProvider,
      )
      LlmEndpointSection(form = form, urlValidationError = urlValidationError)
      LlmModelField(form = form)
      LlmApiKeySection(
        hasKeyForSelected = form.selectedProvider in state.settings.savedApiKeyProviders,
        form = form,
        onSaveApiKey = onSaveApiKey,
        onDeleteApiKey = onDeleteApiKey,
      )
      LlmPromptAndLimits(form = form)
      SaveLlmConfigButton(
        enabled = urlValidationError == null,
        onClick = {
          val keyToSave = form.apiKeyDraft.trim()
          if (keyToSave.isNotEmpty()) {
            onSaveApiKey(form.selectedProvider, keyToSave)
            form.clearKeyDraft()
            form.editingApiKey = false
          }
          onSaveLlmConfig(form.buildConfig())
        },
      )
    }
  }
}

@Composable
private fun LlmProviderHeader() {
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
}

@Composable
private fun LlmProviderChips(
  selectedProvider: LlmProviderType,
  onSelect: (LlmProviderType) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .horizontalScroll(rememberScrollState()),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    LlmProviderType.entries.forEach { provider ->
      FilterChip(
        selected = selectedProvider == provider,
        onClick = { onSelect(provider) },
        label = { Text(provider.displayName) },
        modifier = Modifier.testTag("provider_chip_${provider.id}"),
      )
    }
  }
}

@Composable
private fun LlmEndpointSection(
  form: LlmConfigFormState,
  urlValidationError: String?,
) {
  if (form.selectedProvider == LlmProviderType.LOCAL) {
    LocalEndpointPresets(onApplyPreset = form::applyLocalPreset)
    OutlinedTextField(
      value = form.baseUrl,
      onValueChange = { form.baseUrl = it },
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
      text = "Locked host: ${form.selectedProvider.defaultEndpoint}",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }
}

@Composable
private fun LocalEndpointPresets(onApplyPreset: (String, String) -> Unit) {
  Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    OutlinedButton(
      onClick = { onApplyPreset("http://127.0.0.1:8080/v1/chat/completions", "local-model") },
      modifier = Modifier.testTag("preset_llama_server_button"),
    ) {
      Text("llama-server")
    }
    OutlinedButton(
      onClick = { onApplyPreset("http://127.0.0.1:11434/v1/chat/completions", "qwen2.5:1.5b") },
      modifier = Modifier.testTag("preset_ollama_button"),
    ) {
      Text("Ollama Local")
    }
  }
}

@Composable
private fun LlmModelField(form: LlmConfigFormState) {
  OutlinedTextField(
    value = form.model,
    onValueChange = { form.model = it },
    label = { Text("Model ID") },
    singleLine = true,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("llm_model_input"),
  )
}

@Composable
private fun LlmApiKeySection(
  hasKeyForSelected: Boolean,
  form: LlmConfigFormState,
  onSaveApiKey: (LlmProviderType, String) -> Unit,
  onDeleteApiKey: (LlmProviderType) -> Unit,
) {
  if (hasKeyForSelected && !form.editingApiKey) {
    SavedApiKeyRow(
      provider = form.selectedProvider,
      onEdit = {
        form.clearKeyDraft()
        form.editingApiKey = true
      },
      onDelete = {
        form.clearKeyDraft()
        form.editingApiKey = false
        onDeleteApiKey(form.selectedProvider)
      },
    )
  } else {
    ApiKeyInputRow(
      form = form,
      hasKeyForSelected = hasKeyForSelected,
      onSaveApiKey = onSaveApiKey,
    )
    if (form.editingApiKey) {
      OutlinedButton(
        onClick = {
          form.clearKeyDraft()
          form.editingApiKey = false
        },
      ) {
        Text("Cancel")
      }
    }
  }
}

@Composable
private fun SavedApiKeyRow(
  provider: LlmProviderType,
  onEdit: () -> Unit,
  onDelete: () -> Unit,
) {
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
      text = "${provider.displayName} key saved securely",
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f),
    )
    OutlinedButton(
      onClick = onEdit,
      modifier = Modifier.testTag("change_llm_key_button"),
    ) {
      Text("Change")
    }
    OutlinedButton(
      onClick = onDelete,
      modifier = Modifier.testTag("delete_llm_key_button"),
    ) {
      Text("Delete")
    }
  }
}

@Composable
private fun ApiKeyInputRow(
  form: LlmConfigFormState,
  hasKeyForSelected: Boolean,
  onSaveApiKey: (LlmProviderType, String) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    OutlinedTextField(
      value = form.apiKeyDraft,
      onValueChange = { form.apiKeyDraft = it },
      label = { Text(apiKeyLabel(form.selectedProvider, hasKeyForSelected)) },
      singleLine = true,
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Password,
        autoCorrectEnabled = false,
      ),
      visualTransformation = if (form.showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
      trailingIcon = {
        IconButton(
          onClick = { form.showApiKey = !form.showApiKey },
          modifier = Modifier.testTag("toggle_llm_key_visibility"),
        ) {
          Icon(
            imageVector = if (form.showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
            contentDescription = if (form.showApiKey) "Hide API key" else "Show API key",
          )
        }
      },
      modifier = Modifier
        .weight(1f)
        .testTag("llm_api_key_input"),
    )
    FilledTonalButton(
      onClick = {
        val trimmed = form.apiKeyDraft.trim()
        if (trimmed.isNotEmpty()) {
          onSaveApiKey(form.selectedProvider, trimmed)
          form.clearKeyDraft()
          form.editingApiKey = false
        }
      },
      modifier = Modifier.testTag("save_llm_key_button"),
    ) {
      Text("Save Key")
    }
  }
}

private fun apiKeyLabel(provider: LlmProviderType, hasKeyForSelected: Boolean): String =
  when {
    hasKeyForSelected -> "New ${provider.displayName} API key"
    provider.requiresApiKey -> "${provider.displayName} API key"
    else -> "API key (optional for loopback)"
  }

@Composable
private fun LlmPromptAndLimits(form: LlmConfigFormState) {
  OutlinedTextField(
    value = form.systemPrompt,
    onValueChange = { form.systemPrompt = it },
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
    NumericLimitField(
      value = form.maxHistory,
      onValueChange = { form.maxHistory = it.filter(Char::isDigit).take(3) },
      label = "Max History",
      testTag = "llm_max_history_input",
      modifier = Modifier.weight(1f),
    )
    NumericLimitField(
      value = form.timeoutSec,
      onValueChange = { form.timeoutSec = it.filter(Char::isDigit).take(3) },
      label = "Timeout (sec)",
      testTag = "llm_timeout_input",
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun NumericLimitField(
  value: String,
  onValueChange: (String) -> Unit,
  label: String,
  testTag: String,
  modifier: Modifier = Modifier,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    modifier = modifier.testTag(testTag),
  )
}

@Composable
private fun SaveLlmConfigButton(
  enabled: Boolean,
  onClick: () -> Unit,
) {
  Button(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier
      .fillMaxWidth()
      .testTag("save_llm_config_button"),
  ) {
    Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
    Spacer(Modifier.width(8.dp))
    Text("Save Provider Configuration")
  }
}

@Composable
private fun LicensesPage(
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  SettingsSubpage(
    title = SettingsPage.LICENSES.title,
    onBack = onBack,
    listTag = "licenses_screen_list",
    modifier = modifier,
  ) {
    item { NonCommercialNoticeCard() }
    item {
      Text(
        text = "Audited Model & Dependency Licenses",
        style = MaterialTheme.typography.titleMedium,
      )
    }
    items(ModelCatalog.licenseAttributions, key = { it.component }) { entry ->
      LicenseAttributionCard(entry)
    }
  }
}

@Composable
private fun NonCommercialNoticeCard() {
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
        text = "Phonon 4.5M EN 9-Voices and Phonon 13.3M EN weights (gradium/phonon-4.5m-en-9voices and gradium/phonon-13.3m-en) are created by Gradium AI and licensed under Creative Commons Attribution-NonCommercial 4.0 International (CC BY-NC 4.0). Phonon 31M EN is Apache 2.0 and Moonshine Streaming Tiny is MIT. Phonon Pocket is strictly non-commercial and contains no ads or paid monetization.",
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

@Composable
private fun LicenseAttributionCard(entry: LicenseAttribution) {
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

@Composable
private fun AboutPage(
  onBack: () -> Unit,
  updateSection: @Composable () -> Unit,
  modifier: Modifier = Modifier,
) {
  SettingsSubpage(
    title = SettingsPage.ABOUT.title,
    onBack = onBack,
    listTag = "about_screen_list",
    modifier = modifier,
  ) {
    item { AboutAppCard() }
    item { updateSection() }
  }
}

@Composable
private fun AboutAppCard() {
  Card(
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = "Phonon Pocket",
        style = MaterialTheme.typography.titleLarge,
      )
      Text(
        text = "On-device Phonon TTS, Moonshine STT, and private voice chat.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = "Author: kelexine (https://github.com/kelexine) · Source: https://github.com/kelexine/phonon-tts",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}
