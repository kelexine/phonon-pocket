// Author: kelexine <https://github.com/kelexine>
// Purpose: DataStore-backed non-sensitive preferences; secrets are encrypted in SecureSecretStore and never held in UI state.

package dev.kelexine.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.kelexine.llm.LlmEndpointConfig
import dev.kelexine.llm.LlmProviderType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.phononDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "phonon_pocket_settings",
)

data class AppSettings(
  val selectedVoice: String = "Tilly",
  val hasHfToken: Boolean = false,
  val savedApiKeyProviders: Set<LlmProviderType> = emptySet(),
  val llmConfig: LlmEndpointConfig = LlmEndpointConfig(),
  val keepEnginesHotInRam: Boolean = true,
) {
  val hasActiveApiKey: Boolean
    get() = llmConfig.providerType in savedApiKeyProviders
}

class AppSettingsStore(private val context: Context) {
  companion object {
    private val KEY_VOICE = stringPreferencesKey("selected_voice")
    private val KEY_PROVIDER_TYPE = stringPreferencesKey("llm_provider_type")
    private val KEY_LLM_URL = stringPreferencesKey("llm_url")
    private val KEY_LLM_MODEL = stringPreferencesKey("llm_model")
    private val KEY_SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    private val KEY_MAX_HISTORY = intPreferencesKey("max_history")
    private val KEY_IDLE_TIMEOUT = longPreferencesKey("idle_timeout_ms")
    private val KEY_KEEP_HOT = booleanPreferencesKey("keep_engines_hot")

    // Legacy plaintext keys scrubbed on migration.
    private val LEGACY_HF_TOKEN = stringPreferencesKey("hf_token")
    private val LEGACY_LLM_API_KEY = stringPreferencesKey("llm_api_key")

    private const val SECRET_HF_TOKEN = "hf_token"
    private fun providerKeyName(provider: LlmProviderType): String = "llm_api_key_${provider.id}"
  }

  private val secretStore = SecureSecretStore(context)

  val settings: Flow<AppSettings> = context.phononDataStore.data.map { prefs ->
    val provider = LlmProviderType.fromId(prefs[KEY_PROVIDER_TYPE])
    val defaults = LlmEndpointConfig(providerType = provider)
    val baseUrl = if (provider == LlmProviderType.LOCAL) {
      prefs[KEY_LLM_URL] ?: provider.defaultEndpoint
    } else {
      provider.defaultEndpoint
    }
    AppSettings(
      selectedVoice = prefs[KEY_VOICE] ?: "Tilly",
      hasHfToken = secretStore.exists(SECRET_HF_TOKEN),
      savedApiKeyProviders = currentSavedKeyProviders(),
      keepEnginesHotInRam = prefs[KEY_KEEP_HOT] ?: true,
      llmConfig = LlmEndpointConfig(
        providerType = provider,
        baseUrl = baseUrl,
        model = prefs[KEY_LLM_MODEL] ?: defaults.model,
        apiKey = "",
        systemPrompt = prefs[KEY_SYSTEM_PROMPT] ?: defaults.systemPrompt,
        maxHistoryMessages = prefs[KEY_MAX_HISTORY] ?: defaults.maxHistoryMessages,
        idleTimeoutMs = prefs[KEY_IDLE_TIMEOUT] ?: defaults.idleTimeoutMs,
      ),
    )
  }

  /** Migrates and removes any legacy plaintext tokens from DataStore into Keystore storage. */
  suspend fun migrateLegacySecretsIfNeeded() {
    context.phononDataStore.edit { prefs ->
      val legacyHf = prefs[LEGACY_HF_TOKEN]
      if (!legacyHf.isNullOrBlank()) {
        secretStore.save(SECRET_HF_TOKEN, legacyHf)
      }
      prefs.remove(LEGACY_HF_TOKEN)

      val legacyApiKey = prefs[LEGACY_LLM_API_KEY]
      if (!legacyApiKey.isNullOrBlank()) {
        val provider = LlmProviderType.fromId(prefs[KEY_PROVIDER_TYPE])
        secretStore.save(providerKeyName(provider), legacyApiKey)
      }
      prefs.remove(LEGACY_LLM_API_KEY)
    }
  }

  fun loadHfToken(): String = secretStore.load(SECRET_HF_TOKEN)

  fun loadProviderApiKey(provider: LlmProviderType): String =
    secretStore.load(providerKeyName(provider))

  suspend fun saveVoice(voice: String) {
    context.phononDataStore.edit { it[KEY_VOICE] = voice }
  }

  suspend fun saveHfToken(token: String) {
    secretStore.save(SECRET_HF_TOKEN, token)
    bumpSecretRevision()
  }

  suspend fun deleteHfToken() {
    secretStore.delete(SECRET_HF_TOKEN)
    bumpSecretRevision()
  }

  suspend fun saveProviderApiKey(provider: LlmProviderType, apiKey: String) {
    secretStore.save(providerKeyName(provider), apiKey)
    bumpSecretRevision()
  }

  suspend fun deleteProviderApiKey(provider: LlmProviderType) {
    secretStore.delete(providerKeyName(provider))
    bumpSecretRevision()
  }

  suspend fun saveKeepEnginesHot(keepHot: Boolean) {
    context.phononDataStore.edit { it[KEY_KEEP_HOT] = keepHot }
  }

  suspend fun saveLlmConfig(config: LlmEndpointConfig) {
    context.phononDataStore.edit { prefs ->
      prefs[KEY_PROVIDER_TYPE] = config.providerType.id
      prefs[KEY_LLM_URL] = if (config.providerType == LlmProviderType.LOCAL) {
        config.baseUrl.trim()
      } else {
        config.providerType.defaultEndpoint
      }
      prefs[KEY_LLM_MODEL] = config.model.trim().ifEmpty { config.providerType.defaultModel }
      prefs[KEY_SYSTEM_PROMPT] = config.systemPrompt.trim()
      prefs[KEY_MAX_HISTORY] = config.maxHistoryMessages.coerceIn(0, 100)
      prefs[KEY_IDLE_TIMEOUT] = config.idleTimeoutMs.coerceIn(5_000L, 120_000L)
      prefs.remove(LEGACY_LLM_API_KEY)
    }
  }

  private fun currentSavedKeyProviders(): Set<LlmProviderType> =
    LlmProviderType.entries.filterTo(mutableSetOf()) { secretStore.exists(providerKeyName(it)) }

  private suspend fun bumpSecretRevision() {
    val revKey = longPreferencesKey("secret_state_rev")
    context.phononDataStore.edit { prefs ->
      prefs[revKey] = (prefs[revKey] ?: 0L) + 1L
    }
  }
}
