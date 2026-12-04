package com.dotsagent.ai.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.dotsagent.ai.model.AgentSettings
import com.dotsagent.ai.model.ProviderConfig
import com.dotsagent.ai.model.TaskSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val Context.dotsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "dots_ai_store_v1"
)

class SettingsRepository(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val keyProviders = stringPreferencesKey("providers_json")
    private val keySettings = stringPreferencesKey("agent_settings_json")
    private val keyHistory = stringPreferencesKey("task_history_json")

    private val _providers = MutableStateFlow<List<ProviderConfig>>(emptyList())
    val providers: StateFlow<List<ProviderConfig>> = _providers.asStateFlow()

    private val _settings = MutableStateFlow(AgentSettings())
    val settings: StateFlow<AgentSettings> = _settings.asStateFlow()

    private val _history = MutableStateFlow<List<TaskSession>>(emptyList())
    val history: StateFlow<List<TaskSession>> = _history.asStateFlow()

    init {
        scope.launch {
            context.dotsDataStore.data.collectLatest { prefs ->
                val provRaw = prefs[keyProviders]
                val parsedProviders = if (!provRaw.isNullOrBlank()) {
                    runCatching {
                        val arr = JSONArray(provRaw)
                        buildList {
                            for (i in 0 until arr.length()) {
                                arr.optJSONObject(i)?.let { add(ProviderConfig.fromJson(it)) }
                            }
                        }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                _providers.value = parsedProviders

                val setRaw = prefs[keySettings]
                var parsedSettings = if (!setRaw.isNullOrBlank()) {
                    runCatching { AgentSettings.fromJson(JSONObject(setRaw)) }
                        .getOrDefault(AgentSettings())
                } else {
                    AgentSettings()
                }

                if (parsedProviders.isNotEmpty() &&
                    parsedProviders.none { it.id == parsedSettings.activeProviderId }
                ) {
                    parsedSettings = parsedSettings.copy(activeProviderId = parsedProviders.first().id)
                }
                _settings.value = parsedSettings

                val histRaw = prefs[keyHistory]
                val parsedHistory = if (!histRaw.isNullOrBlank()) {
                    runCatching {
                        val arr = JSONArray(histRaw)
                        buildList {
                            for (i in 0 until arr.length()) {
                                arr.optJSONObject(i)?.let { add(TaskSession.fromJson(it)) }
                            }
                        }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
                _history.value = parsedHistory
            }
        }
    }

    fun getActiveProvider(): ProviderConfig? {
        val list = _providers.value
        val activeId = _settings.value.activeProviderId
        return list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }

    suspend fun upsertProvider(config: ProviderConfig, makeActive: Boolean = true) {
        context.dotsDataStore.edit { prefs ->
            val current = _providers.value.toMutableList()
            val idx = current.indexOfFirst { it.id == config.id }
            if (idx >= 0) {
                current[idx] = config
            } else {
                current.add(0, config)
            }
            val arr = JSONArray()
            current.forEach { arr.put(it.toJson()) }
            prefs[keyProviders] = arr.toString()

            if (makeActive || _settings.value.activeProviderId.isBlank()) {
                val updatedSettings = _settings.value.copy(activeProviderId = config.id)
                prefs[keySettings] = updatedSettings.toJson().toString()
            }
        }
    }

    suspend fun deleteProvider(providerId: String) {
        context.dotsDataStore.edit { prefs ->
            val remaining = _providers.value.filterNot { it.id == providerId }
            val arr = JSONArray()
            remaining.forEach { arr.put(it.toJson()) }
            prefs[keyProviders] = arr.toString()

            if (_settings.value.activeProviderId == providerId) {
                val nextId = remaining.firstOrNull()?.id.orEmpty()
                prefs[keySettings] = _settings.value.copy(activeProviderId = nextId).toJson().toString()
            }
        }
    }

    suspend fun selectProviderAndModel(providerId: String, modelId: String) {
        context.dotsDataStore.edit { prefs ->
            val updated = _providers.value.map { p ->
                if (p.id == providerId) p.copy(selectedModel = modelId) else p
            }
            val arr = JSONArray()
            updated.forEach { arr.put(it.toJson()) }
            prefs[keyProviders] = arr.toString()
            prefs[keySettings] = _settings.value.copy(activeProviderId = providerId).toJson().toString()
        }
    }

    suspend fun updateSettings(transform: (AgentSettings) -> AgentSettings) {
        context.dotsDataStore.edit { prefs ->
            val next = transform(_settings.value)
            prefs[keySettings] = next.toJson().toString()
        }
    }

    suspend fun saveSession(session: TaskSession) {
        if (_settings.value.incognitoMode) return
        context.dotsDataStore.edit { prefs ->
            val raw = prefs[keyHistory]
            val current = if (!raw.isNullOrBlank()) {
                runCatching {
                    val existingArr = JSONArray(raw)
                    buildList {
                        for (i in 0 until existingArr.length()) {
                            existingArr.optJSONObject(i)?.let { add(TaskSession.fromJson(it)) }
                        }
                    }.toMutableList()
                }.getOrDefault(mutableListOf())
            } else {
                mutableListOf()
            }

            val idx = current.indexOfFirst { it.id == session.id }
            if (idx >= 0) {
                current[idx] = session
            } else {
                current.add(0, session)
            }
            val trimmed = current.sortedByDescending { it.updatedAtMs }.take(35)
            val arr = JSONArray()
            trimmed.forEach { arr.put(it.toJson()) }
            prefs[keyHistory] = arr.toString()
        }
    }

    suspend fun clearHistory() {
        context.dotsDataStore.edit { prefs ->
            prefs.remove(keyHistory)
        }
    }
}
