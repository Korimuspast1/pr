package com.korimus.agent

import android.content.Context
import org.json.JSONArray

/** Small dependency-free preference store. API keys never leave the device except to the configured API. */
class AgentPrefs(context: Context) {
    private val preferences = context.getSharedPreferences(LocaleHelper.PREFS_NAME, Context.MODE_PRIVATE)

    var baseUrl: String
        get() = preferences.getString(KEY_BASE_URL, "https://api.openai.com/v1") ?: "https://api.openai.com/v1"
        set(value) = preferences.edit().putString(KEY_BASE_URL, value.trim().trimEnd('/')).apply()

    var apiKey: String
        get() = preferences.getString(KEY_API_KEY, "") ?: ""
        set(value) = preferences.edit().putString(KEY_API_KEY, value.trim()).apply()

    var connectionName: String
        get() = preferences.getString(KEY_CONNECTION_NAME, "My provider") ?: "My provider"
        set(value) = preferences.edit().putString(KEY_CONNECTION_NAME, value.trim()).apply()

    var model: String
        get() = preferences.getString(KEY_MODEL, "") ?: ""
        set(value) = preferences.edit().putString(KEY_MODEL, value).apply()

    var providerConfigured: Boolean
        get() = preferences.getBoolean(KEY_PROVIDER_CONFIGURED, false)
        set(value) = preferences.edit().putBoolean(KEY_PROVIDER_CONFIGURED, value).apply()

    var modelsJson: String
        get() = preferences.getString(KEY_MODELS, "[]") ?: "[]"
        set(value) = preferences.edit().putString(KEY_MODELS, value).apply()

    var models: List<String>
        get() {
            return try {
                val array = JSONArray(modelsJson)
                (0 until array.length()).mapNotNull { array.optString(it, "").takeIf { it.isNotBlank() } }
            } catch (_: Exception) {
                emptyList()
            }
        }
        set(value) {
            modelsJson = JSONArray(value).toString()
            if (model.isBlank() && value.isNotEmpty()) model = value.first()
        }

    var workspacePath: String
        get() = preferences.getString(KEY_WORKSPACE, "") ?: ""
        set(value) = preferences.edit().putString(KEY_WORKSPACE, value).apply()

    var lastSessionId: String
        get() = preferences.getString(KEY_LAST_SESSION, "") ?: ""
        set(value) = preferences.edit().putString(KEY_LAST_SESSION, value).apply()

    var sessionsJson: String
        get() = preferences.getString(KEY_SESSIONS, "[]") ?: "[]"
        set(value) = preferences.edit().putString(KEY_SESSIONS, value).apply()

    var toolMode: String
        get() = preferences.getString(KEY_TOOL_MODE, MODE_AUTO) ?: MODE_AUTO
        set(value) = preferences.edit().putString(KEY_TOOL_MODE, value).apply()

    var darkTheme: Boolean
        get() = preferences.getBoolean(KEY_DARK_THEME, true)
        set(value) = preferences.edit().putBoolean(KEY_DARK_THEME, value).apply()

    var accentIndex: Int
        get() = preferences.getInt(KEY_ACCENT, 0)
        set(value) = preferences.edit().putInt(KEY_ACCENT, value).apply()

    var voiceInput: Boolean
        get() = preferences.getBoolean(KEY_VOICE_INPUT, true)
        set(value) = preferences.edit().putBoolean(KEY_VOICE_INPUT, value).apply()

    var voiceReplies: Boolean
        get() = preferences.getBoolean(KEY_VOICE_REPLIES, false)
        set(value) = preferences.edit().putBoolean(KEY_VOICE_REPLIES, value).apply()

    var notifications: Boolean
        get() = preferences.getBoolean(KEY_NOTIFICATIONS, false)
        set(value) = preferences.edit().putBoolean(KEY_NOTIFICATIONS, value).apply()

    var language: String
        get() = preferences.getString(KEY_LANGUAGE, "ru") ?: "ru"
        set(value) = preferences.edit().putString(KEY_LANGUAGE, value).apply()

    fun hasEndpoint(): Boolean = providerConfigured && baseUrl.isNotBlank()
    fun hasCredentials(): Boolean = hasEndpoint() && apiKey.isNotBlank()
    fun hasProvider(): Boolean = hasEndpoint() && model.isNotBlank()

    companion object {
        const val KEY_BASE_URL = "base_url"
        const val KEY_API_KEY = "api_key"
        const val KEY_CONNECTION_NAME = "connection_name"
        const val KEY_MODEL = "model"
        const val KEY_PROVIDER_CONFIGURED = "provider_configured"
        const val KEY_MODELS = "models_json"
        const val KEY_WORKSPACE = "workspace_path"
        const val KEY_LAST_SESSION = "last_session"
        const val KEY_SESSIONS = "sessions_json"
        const val KEY_TOOL_MODE = "tool_mode"
        const val KEY_DARK_THEME = "dark_theme"
        const val KEY_ACCENT = "accent"
        const val KEY_VOICE_INPUT = "voice_input"
        const val KEY_VOICE_REPLIES = "voice_replies"
        const val KEY_NOTIFICATIONS = "notifications"
        const val KEY_LANGUAGE = "language"
        const val MODE_AUTO = "auto"
        const val MODE_READ_ONLY = "read_only"
        const val MODE_NO_TOOLS = "no_tools"
    }
}
