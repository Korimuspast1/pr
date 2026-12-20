package com.phoneagent.app.ui.settings

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phoneagent.app.AgentApplication
import com.phoneagent.app.agent.LlmClient
import com.phoneagent.app.data.AgentSettings
import com.phoneagent.app.data.Provider
import com.phoneagent.app.data.SettingsRepository
import com.phoneagent.app.fs.AgentFs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SettingsUiState(
    val providers: List<Provider> = emptyList(),
    val activeProviderId: String = "",
    val systemPrompt: String = "",
    val temperature: Float = 0.2f,
    val maxIterations: Int = 12,
    val shellTimeoutMs: Long = 20_000L,
    val safRootLabel: String = "",
    val allFilesGranted: Boolean = false,
    val busyProviderId: String? = null,
    val message: String? = null,
    val error: String? = null,
)

class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val application = AgentApplication.get(app)
    private val settingsRepository: SettingsRepository = application.settingsRepository
    private val llmClient: LlmClient = application.llmClient
    private val fs: AgentFs = application.agentFs

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    init {
        refreshStorage()
        viewModelScope.launch {
            settingsRepository.settings.collect { settings -> apply(settings) }
        }
    }

    private fun apply(settings: AgentSettings) {
        _state.update {
            it.copy(
                providers = settings.providers,
                activeProviderId = settings.activeProviderId,
                systemPrompt = settings.systemPrompt,
                temperature = settings.temperature,
                maxIterations = settings.maxIterations,
                shellTimeoutMs = settings.shellTimeoutMs,
                safRootLabel = if (settings.safRootUri.isBlank()) "" else fs.safBackend()?.label ?: "Общая папка",
            )
        }
    }

    fun refreshStorage() {
        _state.update { it.copy(allFilesGranted = fs.hasAllFilesAccess()) }
    }

    fun upsertProvider(provider: Provider) {
        viewModelScope.launch {
            settingsRepository.upsertProvider(provider)
            _state.update { it.copy(message = "Провайдер «${provider.name}» сохранён") }
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch { settingsRepository.deleteProvider(id) }
    }

    fun setActiveProvider(id: String) {
        viewModelScope.launch { settingsRepository.setActiveProvider(id) }
    }

    /** GET /v1/models — подхватывает доступные модели провайдера. */
    fun detectModels(id: String) {
        val provider = _state.value.providers.firstOrNull { it.id == id } ?: return
        if (provider.baseUrl.isBlank()) {
            _state.update { it.copy(error = "Укажите адрес API провайдера") }
            return
        }
        viewModelScope.launch {
            _state.update { it.copy(busyProviderId = id, error = null, message = null) }
            val result = llmClient.fetchModels(provider.baseUrl, provider.apiKey)
            result.onSuccess { models ->
                val keep = provider.model.takeIf { m -> m.isNotBlank() && models.contains(m) }
                val chosen = keep ?: models.firstOrNull() ?: provider.model
                settingsRepository.upsertProvider(provider.copy(models = models, model = chosen))
                _state.update {
                    it.copy(
                        busyProviderId = null,
                        message = if (models.isEmpty()) "Модели не найдены" else "Найдено моделей: ${models.size}. Выбрана: $chosen",
                    )
                }
            }.onFailure { e ->
                _state.update {
                    it.copy(busyProviderId = null, error = "Не удалось получить список моделей: ${e.message}")
                }
            }
        }
    }

    fun setSystemPrompt(text: String) {
        viewModelScope.launch { settingsRepository.setSystemPrompt(text) }
    }

    fun setTemperature(value: Float) {
        viewModelScope.launch { settingsRepository.setTemperature(value) }
    }

    fun setMaxIterations(value: Int) {
        viewModelScope.launch { settingsRepository.setMaxIterations(value) }
    }

    fun setShellTimeout(ms: Long) {
        viewModelScope.launch { settingsRepository.setShellTimeout(ms) }
    }

    fun attachSaf(uri: Uri) {
        try {
            getApplication<Application>().contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        } catch (_: SecurityException) {
            // Не все деревья разрешают постоянный доступ — работаем без него.
        }
        val result = runCatching { fs.attachSaf(uri) }
        viewModelScope.launch {
            settingsRepository.setSafRootUri(uri.toString())
            apply(settingsRepository.current())
            _state.update {
                it.copy(message = result.getOrNull()?.let { "Папка подключена: ${it.label}" } ?: "Не удалось открыть папку")
            }
        }
    }

    fun detachSaf() {
        fs.detachSaf()
        viewModelScope.launch {
            settingsRepository.setSafRootUri("")
            apply(settingsRepository.current())
        }
    }

    fun clearMessage() = _state.update { it.copy(message = null, error = null) }
}
