package com.dot.agent.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.dot.agent.ai.ToolSchema
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

private val Context.dotDataStore: DataStore<Preferences> by preferencesDataStore(name = "dot_state")

/**
 * Everything the app remembers, in one JSON blob inside a DataStore file.
 *
 * One blob keeps providers, cached model lists and agent settings consistent —
 * no half-written state when the process is killed mid-save (OxygenOS and
 * One UI do that aggressively).
 */
data class DotState(
    val providers: List<ProviderConfig> = emptyList(),
    /** providerId → model ids fetched from that provider. */
    val models: Map<String, List<ModelInfo>> = emptyMap(),
    val modelsFetchedAt: Map<String, Long> = emptyMap(),
    val settings: AgentSettings = AgentSettings(),
) {
    val activeProvider: ProviderConfig?
        get() = providers.firstOrNull { it.id == settings.activeProviderId } ?: providers.firstOrNull()

    val activeModel: String?
        get() = settings.activeModelId
            ?: activeProvider?.let { models[it.id]?.firstOrNull()?.id }
}

object SettingsRepository {

    private val KEY = stringPreferencesKey("state_v1")
    private val mutex = Mutex()
    private val writeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow(DotState())
    val state: StateFlow<DotState> = _state.asStateFlow()

    @Volatile
    private var initialised = false

    fun init(context: Context, scope: CoroutineScope) {
        if (initialised) return
        initialised = true
        val store = context.applicationContext.dotDataStore
        scope.launch {
            store.data
                .catch { emit(androidx.datastore.preferences.core.emptyPreferences()) }
                .collect { prefs ->
                    val raw = prefs[KEY]
                    if (!raw.isNullOrBlank()) {
                        _state.value = runCatching { decode(raw) }.getOrDefault(DotState())
                    }
                }
        }
    }

    /**
     * Applies [transform] to the in-memory state immediately (so the UI updates
     * on the same frame) and persists it on a background scope.
     */
    private fun apply(transform: (DotState) -> DotState) {
        val next = transform(_state.value)
        _state.value = next
        writeScope.launch { persist(next) }
    }

    private suspend fun persist(state: DotState) = mutex.withLock {
        val context = appContext ?: return@withLock
        context.dotDataStore.edit { prefs -> prefs[KEY] = encode(state) }
    }

    @Volatile
    private var appContext: Context? = null

    /** Called once from [com.dot.agent.DotApplication] so writes can hit disk. */
    fun attach(context: Context) {
        appContext = context.applicationContext
    }

    suspend fun update(transform: (DotState) -> DotState) = mutex.withLock {
        val context = appContext
            ?: throw IllegalStateException("SettingsRepository не инициализирован")
        val next = transform(_state.value)
        _state.value = next
        context.dotDataStore.edit { prefs -> prefs[KEY] = encode(next) }
    }

    // ---------- providers (non-suspend: callable straight from the UI) ----------

    fun upsertProvider(provider: ProviderConfig) = apply { state ->
        val providers = state.providers.filterNot { it.id == provider.id } + provider
        val settings = if (state.settings.activeProviderId == null) {
            state.settings.copy(activeProviderId = provider.id, activeModelId = null)
        } else {
            state.settings
        }
        state.copy(providers = providers, settings = settings)
    }

    fun removeProvider(id: String) = apply { state ->
        val providers = state.providers.filterNot { it.id == id }
        val losesActive = state.settings.activeProviderId == id
        state.copy(
            providers = providers,
            models = state.models - id,
            modelsFetchedAt = state.modelsFetchedAt - id,
            settings = state.settings.copy(
                activeProviderId = if (losesActive) providers.firstOrNull()?.id else state.settings.activeProviderId,
                activeModelId = if (losesActive) null else state.settings.activeModelId,
            ),
        )
    }

    fun setActiveProvider(id: String) = apply { state ->
        state.copy(settings = state.settings.copy(activeProviderId = id, activeModelId = null))
    }

    fun setActiveModel(id: String) = apply { state ->
        state.copy(settings = state.settings.copy(activeModelId = id))
    }

    fun cacheModels(providerId: String, models: List<ModelInfo>) = apply { state ->
        state.copy(
            models = state.models + (providerId to models),
            modelsFetchedAt = state.modelsFetchedAt + (providerId to System.currentTimeMillis()),
        )
    }

    fun updateSettings(transform: (AgentSettings) -> AgentSettings) = apply { state ->
        state.copy(settings = transform(state.settings))
    }

    fun clearAll() = apply { state ->
        state.copy(providers = emptyList(), models = emptyMap(), modelsFetchedAt = emptyMap(), settings = AgentSettings())
    }

    fun newProviderId(): String = "p_" + UUID.randomUUID().toString().take(8)

    // ---------- (de)serialisation ----------

    private fun encode(state: DotState): String = JSONObject().apply {
        put(
            "providers",
            JSONArray(
                state.providers.map { p ->
                    JSONObject().apply {
                        put("id", p.id)
                        put("name", p.name)
                        put("kind", p.kind.name)
                        put("baseUrl", p.baseUrl)
                        put("apiKey", p.apiKey)
                        put(
                            "headers",
                            JSONObject().apply { p.extraHeaders.forEach { (k, v) -> put(k, v) } },
                        )
                    }
                },
            ),
        )
        put(
            "models",
            JSONObject().apply {
                state.models.forEach { (providerId, list) ->
                    put(providerId, JSONArray(list.map { it.id }))
                }
            },
        )
        put(
            "modelsFetchedAt",
            JSONObject().apply { state.modelsFetchedAt.forEach { (k, v) -> put(k, v) } },
        )
        put("settings", encodeSettings(state.settings))
    }.toString()

    private fun decode(raw: String): DotState {
        val root = JSONObject(raw)
        val providersArray = root.optJSONArray("providers") ?: JSONArray()
        val providers = (0 until providersArray.length()).mapNotNull { i ->
            val item = providersArray.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optString("id").ifBlank { return@mapNotNull null }
            ProviderConfig(
                id = id,
                name = item.optString("name").ifBlank { "Провайдер" },
                kind = ProviderKind.fromName(item.optString("kind")),
                baseUrl = item.optString("baseUrl"),
                apiKey = item.optString("apiKey"),
                extraHeaders = item.optJSONObject("headers")?.let { headers ->
                    buildMap {
                        headers.keys().forEach { key -> put(key, headers.optString(key)) }
                    }
                }.orEmpty(),
            )
        }
        val modelsObject = root.optJSONObject("models") ?: JSONObject()
        val models = buildMap {
            modelsObject.keys().forEach { providerId ->
                val array = modelsObject.optJSONArray(providerId) ?: JSONArray()
                put(providerId, (0 until array.length()).mapNotNull { i -> array.optString(i).ifBlank { null }?.let { ModelInfo(it) } })
            }
        }
        val fetchedObject = root.optJSONObject("modelsFetchedAt") ?: JSONObject()
        val fetchedAt = buildMap {
            fetchedObject.keys().forEach { key -> put(key, fetchedObject.optLong(key)) }
        }
        val settings = root.optJSONObject("settings")?.let { decodeSettings(it) } ?: AgentSettings()
        return DotState(providers = providers, models = models, modelsFetchedAt = fetchedAt, settings = settings)
    }

    private fun encodeSettings(settings: AgentSettings): JSONObject = JSONObject().apply {
        put("activeProviderId", settings.activeProviderId ?: JSONObject.NULL)
        put("activeModelId", settings.activeModelId ?: JSONObject.NULL)
        put("maxSteps", settings.maxSteps)
        put("sendScreenshots", settings.sendScreenshots)
        put("voiceInput", settings.voiceInput)
        put("speechLocale", settings.speechLocale)
        put("speakReplies", settings.speakReplies)
        put("showBubble", settings.showBubble)
        put("autoStartOnBoot", settings.autoStartOnBoot)
        put("allowedPackages", JSONArray(settings.allowedPackages.toList()))
        put("temperature", settings.temperature)
    }

    private fun decodeSettings(json: JSONObject): AgentSettings = AgentSettings(
        activeProviderId = json.optString("activeProviderId").ifBlank { null },
        activeModelId = json.optString("activeModelId").ifBlank { null },
        maxSteps = json.optInt("maxSteps", 14).coerceIn(3, 60),
        sendScreenshots = json.optBoolean("sendScreenshots", false),
        voiceInput = json.optBoolean("voiceInput", true),
        speechLocale = json.optString("speechLocale", "ru-RU").ifBlank { "ru-RU" },
        speakReplies = json.optBoolean("speakReplies", false),
        showBubble = json.optBoolean("showBubble", true),
        autoStartOnBoot = json.optBoolean("autoStartOnBoot", true),
        allowedPackages = json.optJSONArray("allowedPackages")?.let { array ->
            (0 until array.length()).mapNotNull { array.optString(it).ifBlank { null } }.toSet()
        } ?: emptySet(),
        temperature = json.optDouble("temperature", 0.2),
    )

    /** Tools the agent offers; kept here so tests can assert the vocabulary. */
    val toolNames: Set<String> get() = ToolSchema.NAMES
}