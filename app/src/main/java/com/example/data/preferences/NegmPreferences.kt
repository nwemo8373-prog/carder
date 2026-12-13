package com.example.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.negmDataStore by preferencesDataStore(name = "negm_ai_settings")

data class NegmSettings(
    val selectedModelId: String = "gemini-4-hydrogen",
    val ragEnabled: Boolean = true,
    val darkTheme: Boolean = true,
    val customBackendUrl: String = "",
    val customBackendToken: String = "",
    val activeModelVersion: String = "2026.12-prod",
    val datasetVersion: String = "v1.0.0"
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
    }

    val settingsFlow: Flow<NegmSettings> = context.negmDataStore.data.map { prefs ->
        NegmSettings(
            selectedModelId = prefs[Keys.SELECTED_MODEL] ?: "gemini-4-hydrogen",
            ragEnabled = prefs[Keys.RAG_ENABLED] ?: true,
            darkTheme = prefs[Keys.DARK_THEME] ?: true,
            customBackendUrl = prefs[Keys.CUSTOM_BACKEND_URL] ?: "",
            customBackendToken = prefs[Keys.CUSTOM_BACKEND_TOKEN] ?: "",
            activeModelVersion = prefs[Keys.ACTIVE_MODEL_VERSION] ?: "2026.12-prod",
            datasetVersion = prefs[Keys.DATASET_VERSION] ?: "v1.0.0"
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

    suspend fun setActiveModelVersion(version: String) {
        context.negmDataStore.edit { it[Keys.ACTIVE_MODEL_VERSION] = version }
    }

    suspend fun setDatasetVersion(version: String) {
        context.negmDataStore.edit { it[Keys.DATASET_VERSION] = version }
    }
}
