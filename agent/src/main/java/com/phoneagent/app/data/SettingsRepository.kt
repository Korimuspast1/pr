package com.phoneagent.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.agentDataStore: DataStore<Preferences> by preferencesDataStore(name = "phoneagent_settings")

/** One OpenAI-compatible endpoint the agent can talk to. */
data class Provider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String,
    val model: String = "",
    val models: List<String> = emptyList(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("baseUrl", baseUrl)
        put("apiKey", apiKey)
        put("model", model)
        put("models", JSONArray(models))
    }

    companion object {
        fun fromJson(o: JSONObject): Provider = Provider(
            id = o.optString("id", UUID.randomUUID().toString()),
            name = o.optString("name", ""),
            baseUrl = o.optString("baseUrl", ""),
            apiKey = o.optString("apiKey", ""),
            model = o.optString("model", ""),
            models = o.optJSONArray("models")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }
            } ?: emptyList(),
        )
    }
}

/** Everything the agent needs to run, persisted in DataStore. */
data class AgentSettings(
    val providers: List<Provider> = emptyList(),
    val activeProviderId: String = "",
    val systemPrompt: String = "",
    val temperature: Float = 0.2f,
    val maxIterations: Int = 12,
    val safRootUri: String = "",
    val shellTimeoutMs: Long = 20_000L,
) {
    val activeProvider: Provider?
        get() = providers.firstOrNull { it.id == activeProviderId } ?: providers.firstOrNull()

    val hasProvider: Boolean get() = activeProvider != null && !activeProvider!!.baseUrl.isBlank()
}

/**
 * DataStore-backed settings store. Providers are kept as a JSON array so an
 * arbitrary number of endpoints can be configured from the UI.
 */
class SettingsRepository(private val context: Context) {

    private object Keys {
        val PROVIDERS = stringPreferencesKey("providers_json")
        val ACTIVE = stringPreferencesKey("active_provider_id")
        val SYSTEM_PROMPT = stringPreferencesKey("system_prompt")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val MAX_ITERATIONS = intPreferencesKey("max_iterations")
        val SAF_ROOT = stringPreferencesKey("saf_root_uri")
        val SHELL_TIMEOUT = longPreferencesKey("shell_timeout_ms")
    }

    val settings: Flow<AgentSettings> = context.agentDataStore.data.map { p ->
        AgentSettings(
            providers = p[Keys.PROVIDERS]?.let(::decodeProviders) ?: emptyList(),
            activeProviderId = p[Keys.ACTIVE] ?: "",
            systemPrompt = p[Keys.SYSTEM_PROMPT] ?: "",
            temperature = p[Keys.TEMPERATURE] ?: 0.2f,
            maxIterations = p[Keys.MAX_ITERATIONS] ?: 12,
            safRootUri = p[Keys.SAF_ROOT] ?: "",
            shellTimeoutMs = p[Keys.SHELL_TIMEOUT] ?: 20_000L,
        )
    }

    private fun decodeProviders(raw: String): List<Provider> = runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).map { Provider.fromJson(arr.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private suspend fun mutate(block: (MutableMap<Preferences.Key<*>, Any>) -> Unit) {
        context.agentDataStore.edit { prefs ->
            val mutable = prefs.toMutablePreferences().mutableMap
            block(mutable)
            prefs.mutableMap.putAll(mutable)
        }
    }

    suspend fun upsertProvider(provider: Provider) {
        mutate { map ->
            val current = (map[Keys.PROVIDERS] as? String)?.let(::decodeProviders) ?: emptyList()
            val next = current.filterNot { it.id == provider.id } + provider
            map[Keys.PROVIDERS] = JSONArray(next.map { it.toJson() }).toString()
            if (current.none { it.id == provider.id } || map[Keys.ACTIVE] == null) {
                // First provider, or newly added one — make it active.
                if (map[Keys.ACTIVE] == null) map[Keys.ACTIVE] = provider.id
            }
        }
        // Ensure an active provider is always selected.
        val s = settings.first()
        if (s.activeProvider == null && s.providers.isNotEmpty()) {
            setActiveProvider(s.providers.first().id)
        }
    }

    suspend fun deleteProvider(id: String) {
        mutate { map ->
            val current = (map[Keys.PROVIDERS] as? String)?.let(::decodeProviders) ?: emptyList()
            val next = current.filterNot { it.id == id }
            map[Keys.PROVIDERS] = JSONArray(next.map { it.toJson() }).toString()
            if (map[Keys.ACTIVE] == id) {
                map[Keys.ACTIVE] = next.firstOrNull()?.id ?: ""
            }
        }
    }

    suspend fun setActiveProvider(id: String) {
        mutate { it[Keys.ACTIVE] = id }
    }

    suspend fun setSystemPrompt(text: String) {
        mutate { it[Keys.SYSTEM_PROMPT] = text }
    }

    suspend fun setTemperature(value: Float) {
        mutate { it[Keys.TEMPERATURE] = value.coerceIn(0f, 2f) }
    }

    suspend fun setMaxIterations(value: Int) {
        mutate { it[Keys.MAX_ITERATIONS] = value.coerceIn(1, 50) }
    }

    suspend fun setSafRootUri(uri: String) {
        mutate { it[Keys.SAF_ROOT] = uri }
    }

    suspend fun setShellTimeout(ms: Long) {
        mutate { it[Keys.SHELL_TIMEOUT] = ms.coerceIn(1_000L, 300_000L) }
    }

    suspend fun current(): AgentSettings = settings.first()
}
