package com.scanner.app.ui.gallery

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.scanner.app.data.ScanEntity
import com.scanner.app.data.ScanRepository
import com.scanner.app.data.ScanStatus
import com.scanner.app.data.SettingsDataStore
import com.scanner.app.domain.ExportModelUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Gallery list + settings state (Module D). */
class GalleryViewModel(application: Application) : AndroidViewModel(application) {

    enum class Sort { NEWEST, OLDEST, LARGEST, NAME }

    data class UiState(
        val scans: List<ScanEntity> = emptyList(),
        val loading: Boolean = true,
        val query: String = "",
        val sort: Sort = Sort.NEWEST,
        val favoritesOnly: Boolean = false,
        val totalBytes: Long = 0,
        val message: String? = null,
    )

    private val repository = ScanRepository(application)
    private val settingsDataStore = SettingsDataStore(application)
    private val exportUseCase = ExportModelUseCase(application, repository)

    private val query = MutableStateFlow("")
    private val sort = MutableStateFlow(Sort.NEWEST)
    private val favoritesOnly = MutableStateFlow(false)
    private val message = MutableStateFlow<String?>(null)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    val settings: StateFlow<SettingsDataStore.Settings> = settingsDataStore.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsDataStore.Settings())

    init {
        viewModelScope.launch {
            combine(
                repository.observeScans(),
                query,
                sort,
                favoritesOnly,
                message,
            ) { scans, q, s, favOnly, msg ->
                val filtered = scans
                    .filter { scan ->
                        (q.isBlank() || scan.name.contains(q, ignoreCase = true)) &&
                            (!favOnly || scan.favorite)
                    }
                    .let { list ->
                        when (s) {
                            Sort.NEWEST -> list.sortedByDescending { it.createdAt }
                            Sort.OLDEST -> list.sortedBy { it.createdAt }
                            Sort.LARGEST -> list.sortedByDescending { it.sizeBytes }
                            Sort.NAME -> list.sortedBy { it.name.lowercase() }
                        }
                    }
                UiState(
                    scans = filtered,
                    loading = false,
                    query = q,
                    sort = s,
                    favoritesOnly = favOnly,
                    totalBytes = scans.sumOf { it.sizeBytes },
                    message = msg,
                )
            }.collect { state -> _ui.value = state }
        }
    }

    fun setQuery(value: String) { query.value = value }

    fun setSort(value: Sort) { sort.value = value }

    fun toggleFavoritesOnly() { favoritesOnly.value = !favoritesOnly.value }

    fun setFavorite(scan: ScanEntity, favorite: Boolean) {
        viewModelScope.launch { repository.setFavorite(scan.id, favorite) }
    }

    fun rename(scan: ScanEntity, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { repository.rename(scan.id, name.trim()) }
    }

    fun delete(scan: ScanEntity) {
        viewModelScope.launch {
            repository.deleteScan(scan.id)
            message.value = "Deleted “${scan.name}”"
        }
    }

    fun share(scan: ScanEntity) {
        viewModelScope.launch {
            val targets = exportUseCase.artifacts(scan.id)
            if (targets.isEmpty()) {
                message.value = "Nothing exported yet for this scan"
                return@launch
            }
            val intent = if (targets.size == 1) {
                exportUseCase.shareIntent(targets.first().artifact)
            } else {
                exportUseCase.shareAllIntent(targets.map { it.artifact })
            } ?: return@launch
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            getApplication<Application>().startActivity(intent)
        }
    }

    fun consumeMessage() { message.value = null }

    fun setQuality(preset: SettingsDataStore.QualityPreset) {
        viewModelScope.launch { settingsDataStore.setQuality(preset) }
    }

    fun setShowRadar(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setShowRadar(enabled) }
    }

    fun setShowHud(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setShowHud(enabled) }
    }

    fun setExportGlb(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setExportGlb(enabled) }
    }

    fun setExportObj(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setExportObj(enabled) }
    }

    fun setExportPly(enabled: Boolean) {
        viewModelScope.launch { settingsDataStore.setExportPly(enabled) }
    }

    fun countsByStatus(): Map<ScanStatus, Int> =
        _ui.value.scans.groupingBy { it.status }.eachCount()
}
