// Author: kelexine <https://github.com/kelexine>
// Purpose: DataStore-backed local preferences for LLM endpoint, voice selection, and optional HF token.

package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.phonon.pocket.llm.LlmEndpointConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.phononDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "phonon_pocket_settings",
)

data class AppSettings(
  val selectedVoice: String = "Tilly",
  val hfToken: String = "",
  val llmConfig: LlmEndpointConfig = LlmEndpointConfig(),
  val keepEnginesHotInRam: Boolean = true,
)

class AppSettingsStore(private val context: Context) {
  companion object {
    private val KEY_VOICE = stringPreferencesKey("selected_voice")
    private val KEY_HF_TOKEN = stringPreferencesKey("hf_token")
    private val KEY_LLM_URL = stringPreferencesKey("llm_url")
    private val KEY_LLM_MODEL = stringPreferencesKey("llm_model")
    private val KEY_LLM_API_KEY = stringPreferencesKey("llm_api_key")
    private val KEY_SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
    private val KEY_MAX_HISTORY = intPreferencesKey("max_history")
    private val KEY_IDLE_TIMEOUT = longPreferencesKey("idle_timeout_ms")
    private val KEY_KEEP_HOT = booleanPreferencesKey("keep_engines_hot")
  }

  val settings: Flow<AppSettings> = context.phononDataStore.data.map { prefs ->
    val defaults = LlmEndpointConfig()
    AppSettings(
      selectedVoice = prefs[KEY_VOICE] ?: "Tilly",
      hfToken = prefs[KEY_HF_TOKEN] ?: "",
      keepEnginesHotInRam = prefs[KEY_KEEP_HOT] ?: true,
      llmConfig = LlmEndpointConfig(
        baseUrl = prefs[KEY_LLM_URL] ?: defaults.baseUrl,
        model = prefs[KEY_LLM_MODEL] ?: defaults.model,
        apiKey = prefs[KEY_LLM_API_KEY] ?: "",
        systemPrompt = prefs[KEY_SYSTEM_PROMPT] ?: defaults.systemPrompt,
        maxHistoryMessages = prefs[KEY_MAX_HISTORY] ?: defaults.maxHistoryMessages,
        idleTimeoutMs = prefs[KEY_IDLE_TIMEOUT] ?: defaults.idleTimeoutMs,
      ),
    )
  }

  suspend fun saveVoice(voice: String) {
    context.phononDataStore.edit { it[KEY_VOICE] = voice }
  }

  suspend fun saveHfToken(token: String) {
    context.phononDataStore.edit { it[KEY_HF_TOKEN] = token.trim() }
  }

  suspend fun saveKeepEnginesHot(keepHot: Boolean) {
    context.phononDataStore.edit { it[KEY_KEEP_HOT] = keepHot }
  }

  suspend fun saveLlmConfig(config: LlmEndpointConfig) {
    context.phononDataStore.edit { prefs ->
      prefs[KEY_LLM_URL] = config.baseUrl.trim()
      prefs[KEY_LLM_MODEL] = config.model.trim()
      prefs[KEY_LLM_API_KEY] = config.apiKey.trim()
      prefs[KEY_SYSTEM_PROMPT] = config.systemPrompt.trim()
      prefs[KEY_MAX_HISTORY] = config.maxHistoryMessages.coerceIn(0, 100)
      prefs[KEY_IDLE_TIMEOUT] = config.idleTimeoutMs.coerceIn(5_000L, 120_000L)
    }
  }
}
