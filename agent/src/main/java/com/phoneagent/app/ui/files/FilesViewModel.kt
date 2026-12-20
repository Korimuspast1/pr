package com.phoneagent.app.ui.files

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phoneagent.app.AgentApplication
import com.phoneagent.app.fs.AgentFs
import com.phoneagent.app.fs.FsBackend
import com.phoneagent.app.fs.FsEntry
import com.phoneagent.app.fs.SafFsBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class FilesUiState(
    val path: String = "",
    val roots: List<FsBackend> = emptyList(),
    val entries: List<FsEntry> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val preview: Pair<String, String>? = null,
    val selected: Set<String> = emptySet(),
)

class FilesViewModel(app: Application) : AndroidViewModel(app) {

    private val fs: AgentFs = AgentApplication.get(app).agentFs

    private val _state = MutableStateFlow(FilesUiState())
    val state: StateFlow<FilesUiState> = _state.asStateFlow()

    init {
        refresh(fs.javaBackend.rootPath)
    }

    fun refresh(path: String = _state.value.path) {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, path = fs.expand(path)) }
            val result = withContext(Dispatchers.IO) {
                runCatching { fs.list(path) }
            }
            result.onSuccess { entries ->
                _state.update { it.copy(entries = entries, loading = false, roots = fs.roots()) }
            }.onFailure { e ->
                _state.update { it.copy(loading = false, error = e.message ?: "Ошибка чтения папки") }
            }
        }
    }

    fun navigate(path: String) {
        refresh(path)
    }

    fun navigateUp() {
        val current = fs.expand(_state.value.path)
        if (current == SafFsBackend.SAF_PREFIX) {
            refresh(fs.javaBackend.rootPath)
            return
        }
        val parent = current.substringBeforeLast('/', missingDelimiterValue = "")
        val target = when {
            parent.isBlank() -> "/"
            current.startsWith(SafFsBackend.SAF_PREFIX) -> parent
            else -> parent
        }
        refresh(target.ifBlank { "/" })
    }

    fun open(entry: FsEntry) {
        if (entry.isDirectory) {
            navigate(entry.path)
        } else {
            viewModelScope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching { fs.readText(entry.path) }.getOrNull()
                } ?: return@launch
                _state.update { it.copy(preview = entry.path to text) }
            }
        }
    }

    fun closePreview() = _state.update { it.copy(preview = null) }

    fun toggleSelection(path: String) {
        _state.update {
            val next = it.selected.toMutableSet()
            if (!next.add(path)) next.remove(path)
            it.copy(selected = next)
        }
    }

    fun clearSelection() = _state.update { it.copy(selected = emptySet()) }

    fun createFolder(name: String) {
        val target = join(_state.value.path, name)
        mutate("create_folder") { fs.mkdir(target) }
    }

    fun createFile(name: String, content: String = "") {
        val target = join(_state.value.path, name)
        mutate("write_file") { fs.writeText(target, content) }
    }

    fun delete(path: String) {
        mutate("delete") { fs.delete(path) }
    }

    fun rename(path: String, newName: String) {
        val newPath = join(path.substringBeforeLast('/', missingDelimiterValue = ""), newName)
        mutate("rename") { fs.move(path, newPath) }
    }

    fun moveEntries(targetFolder: String) {
        val selected = _state.value.selected.toList()
        if (selected.isEmpty()) return
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) {
                selected.count { path ->
                    runCatching { fs.move(path, join(targetFolder, path.substringAfterLast('/'))); true }.getOrDefault(false)
                }
            }
            _state.update { it.copy(selected = emptySet()) }
            refresh()
        }
    }

    fun organize(mode: String, dryRun: Boolean, onDone: (String) -> Unit) {
        viewModelScope.launch {
            val executor = AgentApplication.get(getApplication()).toolExecutor
            val args = org.json.JSONObject().apply {
                put("path", _state.value.path)
                put("mode", mode)
                put("dry_run", dryRun)
            }.toString()
            val result = executor.execute("organize_folder", args)
            refresh()
            onDone(result.text)
        }
    }

    private fun mutate(label: String, block: () -> Unit) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { block() } }
            result.onFailure { e ->
                _state.update { it.copy(error = "${label}: ${e.message}") }
            }
            refresh()
        }
    }

    private fun join(base: String, name: String): String = base.trimEnd('/') + "/" + name.trim('/')
}
