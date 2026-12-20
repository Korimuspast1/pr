package com.phoneagent.app.ui.files

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.RadioButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sort
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phoneagent.app.fs.FsEntry
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilesScreen(viewModel: FilesViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var showCreateFolder by remember { mutableStateOf(false) }
    var showCreateFile by remember { mutableStateOf(false) }
    var showOrganize by remember { mutableStateOf(false) }
    var showRoots by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<FsEntry?>(null) }
    var deleteTarget by remember { mutableStateOf<FsEntry?>(null) }
    var organizeResult by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = { if (state.path != "/") viewModel.navigateUp() else onBack() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = {
                    Column {
                        Text("Файлы", style = MaterialTheme.typography.titleMedium)
                        Text(
                            state.path,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showRoots = true }) {
                        Icon(Icons.Filled.Folder, contentDescription = "Корни")
                    }
                    DropdownMenu(expanded = showRoots, onDismissRequest = { showRoots = false }) {
                        state.roots.forEach { root ->
                            DropdownMenuItem(
                                text = { Text("${root.label} — ${root.rootPath}", maxLines = 1) },
                                onClick = {
                                    showRoots = false
                                    viewModel.navigate(root.rootPath)
                                },
                            )
                        }
                    }
                    IconButton(onClick = { showCreateFolder = true }) {
                        Icon(Icons.Filled.CreateNewFolder, contentDescription = "Новая папка")
                    }
                    IconButton(onClick = { showCreateFile = true }) {
                        Icon(Icons.Filled.NoteAdd, contentDescription = "Новый файл")
                    }
                    IconButton(onClick = { showOrganize = true }) {
                        Icon(Icons.Filled.Sort, contentDescription = "Сортировать")
                    }
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Обновить")
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (state.loading) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else if (state.error != null) {
                Column(
                    modifier = Modifier.align(Alignment.Center).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(state.error ?: "", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                    TextButton(onClick = { viewModel.refresh() }) { Text("Повторить") }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                ) {
                    items(state.entries, key = { it.path }) { entry ->
                        EntryRow(
                            entry = entry,
                            selected = state.selected.contains(entry.path),
                            onClick = {
                                if (state.selected.isNotEmpty()) viewModel.toggleSelection(entry.path)
                                else viewModel.open(entry)
                            },
                            onLongClick = { viewModel.toggleSelection(entry.path) },
                            onRename = { renameTarget = entry },
                            onDelete = { deleteTarget = entry },
                        )
                    }
                }
            }
            if (state.selected.isNotEmpty()) {
                androidx.compose.material3.Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    tonalElevation = 6.dp,
                    shape = MaterialTheme.shapes.large,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Выбрано: ${state.selected.size}")
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = { viewModel.clearSelection() }) { Text("Отмена") }
                    }
                }
            }
        }
    }

    state.preview?.let { (path, content) ->
        AlertDialog(
            onDismissRequest = { viewModel.closePreview() },
            title = { Text(path.substringAfterLast('/')) },
            text = {
                Text(
                    content.take(20_000),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            },
            confirmButton = {
                TextButton(onClick = { viewModel.closePreview() }) { Text("Закрыть") }
            },
        )
    }

    if (showCreateFolder) {
        NameDialog(
            title = "Новая папка",
            label = "Имя папки",
            onDismiss = { showCreateFolder = false },
            onConfirm = { name ->
                showCreateFolder = false
                viewModel.createFolder(name)
            },
        )
    }

    if (showCreateFile) {
        NameDialog(
            title = "Новый файл",
            label = "Имя файла",
            onDismiss = { showCreateFile = false },
            onConfirm = { name ->
                showCreateFile = false
                viewModel.createFile(name)
            },
        )
    }

    if (showOrganize) {
        OrganizeDialog(
            onDismiss = { showOrganize = false },
            onRun = { mode, dryRun ->
                showOrganize = false
                viewModel.organize(mode, dryRun) { organizeResult = it }
            },
        )
    }

    renameTarget?.let { target ->
        NameDialog(
            title = "Переименовать",
            label = "Новое имя",
            initial = target.name,
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                viewModel.rename(target.path, name)
            },
        )
    }

    deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Удалить?") },
            text = { Text("${target.name} будет удалено безвозвратно.") },
            confirmButton = {
                TextButton(onClick = {
                    val t = target
                    deleteTarget = null
                    viewModel.delete(t.path)
                }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("Отмена") }
            },
        )
    }

    organizeResult?.let { text ->
        AlertDialog(
            onDismissRequest = { organizeResult = null },
            title = { Text("Сортировка") },
            text = {
                Text(
                    text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            },
            confirmButton = {
                TextButton(onClick = { organizeResult = null }) { Text("Ок") }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: FsEntry,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    ListItem(
        leadingContent = {
            Icon(
                imageVector = if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.InsertDriveFile,
                contentDescription = null,
                tint = if (entry.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        headlineContent = { Text(entry.name) },
        supportingContent = {
            Text(
                if (entry.isDirectory) "папка" else formatSize(entry.size),
                style = MaterialTheme.typography.labelSmall,
            )
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.Description, contentDescription = "Ещё", modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Переименовать") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Удалить") }, onClick = { menu = false; onDelete() })
                }
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick,
            )
            .then(
                if (selected) {
                    Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.3f))
                } else {
                    Modifier
                },
            ),
    )
}

@Composable
private fun NameDialog(
    title: String,
    label: String,
    initial: String = "",
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(value = value, onValueChange = { value = it }, label = { Text(label) })
        },
        confirmButton = {
            TextButton(onClick = { if (value.isNotBlank()) onConfirm(value.trim()) }) { Text("Создать") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun OrganizeDialog(onDismiss: () -> Unit, onRun: (String, Boolean) -> Unit) {
    var mode by remember { mutableStateOf("by_type") }
    var dryRun by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Разобрать папку") },
        text = {
            Column {
                listOf(
                    "by_type" to "По типу (картинки, видео, документы…)",
                    "by_extension" to "По расширению",
                    "by_date" to "По месяцу изменения",
                ).forEach { (value, label) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().clickable { mode = value },
                    ) {
                        androidx.compose.material3.RadioButton(selected = mode == value, onClick = { mode = value })
                        Text(label)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = dryRun, onCheckedChange = { dryRun = it })
                    Text("Только показать план")
                }
            }
        },
        confirmButton = { TextButton(onClick = { onRun(mode, dryRun) }) { Text("Запустить") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

private fun formatSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes Б"
    bytes < 1024 * 1024 -> "%.1f КБ".format(Locale.ROOT, bytes / 1024.0)
    bytes < 1024L * 1024 * 1024 -> "%.1f МБ".format(Locale.ROOT, bytes / (1024.0 * 1024))
    else -> "%.2f ГБ".format(Locale.ROOT, bytes / (1024.0 * 1024 * 1024))
}
