package com.example.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.negmDataStore by preferencesDataStore(name = "negm_ai_settings")

enum class ApiEngineMode(val label: String) {
    AUTO_NEGM("NEGM Built-in Engine"),
    OPENAI_COMPAT("OpenAI-Compatible API"),
    GEMINI_DIRECT("Gemini Direct API"),
    NEGM_FASTAPI("NEGM FastAPI Server")
}

data class NegmSettings(
    val selectedModelId: String = "gemini-4-hydrogen",
    val ragEnabled: Boolean = true,
    val darkTheme: Boolean = true,
    val customBackendUrl: String = "",
    val customBackendToken: String = "",
    val activeModelVersion: String = "2026.12-prod",
    val datasetVersion: String = "v1.0.0",
    // Custom Owned API Model Config
    val apiEngineMode: String = ApiEngineMode.AUTO_NEGM.name,
    val customModelAlias: String = "negm-owner-v1",
    val upstreamBaseUrl: String = "https://api.openai.com/v1",
    val upstreamModelId: String = "gpt-4o-mini",
    val upstreamApiKey: String = "",
    val customSystemPrompt: String = "أنا نجم AI (NEGM AI)، نموذج ذكاء اصطناعي مخصص ومملوك لمشروع NEGM AI.",
    val ownerDisplayName: String = "NEGM Owner"
)

class NegmPreferences(private val context: Context) {
    private object Keys {
        val SELECTED_MODEL = stringPreferencesKey("selected_model")
        val RAG_ENABLED = booleanPreferencesKey("rag_enabled")
        val DARK_THEME = booleanPreferencesKey("dark_theme")
        val CUSTOM_BACKEND_URL = stringPreferencesKey("custom_backend_url")
        val CUSTOM_BACKEND_TOKEN = stringPreferencesKey("custom_backend_token")
        val ACTIVE_MODEL_VERSION = stringPreferencesKey("active_model_version")
        val DATASET_VERSION = stringPreferencesKey("dataset_version")
        val API_ENGINE_MODE = stringPreferencesKey("api_engine_mode")
        val CUSTOM_MODEL_ALIAS = stringPreferencesKey("custom_model_alias")
        val UPSTREAM_BASE_URL = stringPreferencesKey("upstream_base_url")
        val UPSTREAM_MODEL_ID = stringPreferencesKey("upstream_model_id")
        val UPSTREAM_API_KEY = stringPreferencesKey("upstream_api_key")
        val CUSTOM_SYSTEM_PROMPT = stringPreferencesKey("custom_system_prompt")
        val OWNER_DISPLAY_NAME = stringPreferencesKey("owner_display_name")
    }

    val settingsFlow: Flow<NegmSettings> = context.negmDataStore.data.map { prefs ->
        NegmSettings(
            selectedModelId = prefs[Keys.SELECTED_MODEL] ?: "gemini-4-hydrogen",
            ragEnabled = prefs[Keys.RAG_ENABLED] ?: true,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            customBackendUrl = prefs[Keys.CUSTOM_BACKEND_URL] ?: "",
            customBackendToken = prefs[Keys.CUSTOM_BACKEND_TOKEN] ?: "",
            activeModelVersion = prefs[Keys.ACTIVE_MODEL_VERSION] ?: "2026.12-prod",
            datasetVersion = prefs[Keys.DATASET_VERSION] ?: "v1.0.0",
            apiEngineMode = prefs[Keys.API_ENGINE_MODE] ?: ApiEngineMode.AUTO_NEGM.name,
            customModelAlias = prefs[Keys.CUSTOM_MODEL_ALIAS] ?: "negm-owner-v1",
            upstreamBaseUrl = prefs[Keys.UPSTREAM_BASE_URL] ?: "https://api.openai.com/v1",
            upstreamModelId = prefs[Keys.UPSTREAM_MODEL_ID] ?: "gpt-4o-mini",
            upstreamApiKey = prefs[Keys.UPSTREAM_API_KEY] ?: "",
            customSystemPrompt = prefs[Keys.CUSTOM_SYSTEM_PROMPT]
                ?: "أنا نجم AI (NEGM AI)، نموذج ذكاء اصطناعي مخصص ومملوك لمشروع NEGM AI.",
            ownerDisplayName = prefs[Keys.OWNER_DISPLAY_NAME] ?: "NEGM Owner"
        )
    }

    suspend fun setSelectedModel(modelId: String) {
        context.negmDataStore.edit { it[Keys.SELECTED_MODEL] = modelId }
    }

    suspend fun setRagEnabled(enabled: Boolean) {
        context.negmDataStore.edit { it[Keys.RAG_ENABLED] = enabled }
    }

    suspend fun setDarkTheme(dark: Boolean) {
        context.negmDataStore.edit { it[Keys.DARK_THEME] = dark }
    }

    suspend fun setCustomBackend(url: String, token: String) {
        context.negmDataStore.edit {
            it[Keys.CUSTOM_BACKEND_URL] = url.trim().trimEnd('/')
            it[Keys.CUSTOM_BACKEND_TOKEN] = token.trim()
        }
    }

    suspend fun setCustomApiModelConfig(
        engineMode: String,
        modelAlias: String,
        upstreamBaseUrl: String,
        upstreamModelId: String,
        upstreamApiKey: String,
        customSystemPrompt: String,
        ownerDisplayName: String
    ) {
        context.negmDataStore.edit {
            it[Keys.API_ENGINE_MODE] = engineMode
            it[Keys.CUSTOM_MODEL_ALIAS] = modelAlias.trim().ifBlank { "negm-owner-v1" }
            it[Keys.UPSTREAM_BASE_URL] = upstreamBaseUrl.trim().trimEnd('/')
            it[Keys.UPSTREAM_MODEL_ID] = upstreamModelId.trim()
            it[Keys.UPSTREAM_API_KEY] = upstreamApiKey.trim()
            it[Keys.CUSTOM_SYSTEM_PROMPT] = customSystemPrompt.trim()
            it[Keys.OWNER_DISPLAY_NAME] = ownerDisplayName.trim().ifBlank { "NEGM Owner" }
        }
    }

    suspend fun setActiveModelVersion(version: String) {
        context.negmDataStore.edit { it[Keys.ACTIVE_MODEL_VERSION] = version }
    }

    suspend fun setDatasetVersion(version: String) {
        context.negmDataStore.edit { it[Keys.DATASET_VERSION] = version }
    }
}
