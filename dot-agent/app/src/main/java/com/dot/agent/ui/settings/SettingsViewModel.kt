package com.dot.agent.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.dot.agent.ai.Providers
import com.dot.agent.data.ModelInfo
import com.dot.agent.data.ProviderConfig
import com.dot.agent.data.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Provider/model plumbing for the Settings screen. */
class SettingsViewModel : ViewModel() {

    private val _toast = MutableStateFlow<String?>(null)
    val toast: StateFlow<String?> = _toast.asStateFlow()

    private val _busyProviderId = MutableStateFlow<String?>(null)
    val busyProviderId: StateFlow<String?> = _busyProviderId.asStateFlow()

    private val _deletingModels = MutableStateFlow(false)
    val deletingModels: StateFlow<Boolean> = _deletingModels.asStateFlow()

    fun say(message: String) {
        _toast.value = message
    }

    fun clearToast() {
        _toast.value = null
    }

    /**
     * Ask the provider for its model list and cache it. Called right after a
     * provider is saved, and whenever the active provider has nothing cached.
     */
    fun refreshModels(provider: ProviderConfig, selectFirstIfEmpty: Boolean = false) {
        if (_busyProviderId.value != null) return
        _busyProviderId.value = provider.id
        viewModelScope.launch {
            val result = runCatching { Providers.listModels(provider) }
            result.onSuccess { models ->
                SettingsRepository.cacheModels(provider.id, models)
                if (selectFirstIfEmpty && models.isNotEmpty()) {
                    val current = SettingsRepository.state.value.settings.activeModelId
                    if (current.isNullOrBlank() || models.none { it.id == current }) {
                        SettingsRepository.setActiveModel(models.first().id)
                    }
                }
                say("Моделей загружено: ${models.size}")
            }.onFailure { error ->
                say("Не получилось получить список моделей: ${error.message}")
            }
            _busyProviderId.value = null
        }
    }

    /** Fetch models for every configured provider that has none yet. */
    fun refreshMissing() {
        viewModelScope.launch {
            val state = SettingsRepository.state.value
            state.providers.forEach { provider ->
                val cached = state.models[provider.id].orEmpty()
                val age = System.currentTimeMillis() - (state.modelsFetchedAt[provider.id] ?: 0L)
                if (cached.isEmpty() || age > DAY_MS) refreshModels(provider)
            }
        }
    }

    fun testProvider(provider: ProviderConfig) {
        _busyProviderId.value = provider.id
        viewModelScope.launch {
            val result = runCatching { Providers.listModels(provider) }
            say(
                result.fold(
                    onSuccess = { "Подключение есть, моделей: ${it.size}" },
                    onFailure = { "Не подключилось: ${it.message}" },
                ),
            )
            _busyProviderId.value = null
        }
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}

/** Cache helpers reused by the picker. */
internal fun modelsOf(state: com.dot.agent.data.DotState, providerId: String?): List<ModelInfo> =
    providerId?.let { state.models[it].orEmpty() } ?: emptyList()