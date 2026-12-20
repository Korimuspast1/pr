package com.phoneagent.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phoneagent.app.data.Provider
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: SettingsViewModel, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    var draft by remember { mutableStateOf<Provider?>(null) }

    val safPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) viewModel.attachSaf(uri)
    }

    val allFilesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        viewModel.refreshStorage()
    }

    val legacyStorageLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.refreshStorage()
    }

    LaunchedEffect(state.message, state.error) {
        val text = state.error ?: state.message
        if (text != null) {
            snackbar.showSnackbar(text)
            viewModel.clearMessage()
        }
    }

    LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        viewModel.refreshStorage()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
                title = { Text("Настройки") },
                actions = {
                    IconButton(onClick = {
                        draft = Provider(
                            id = UUID.randomUUID().toString(),
                            name = "",
                            baseUrl = "",
                            apiKey = "",
                            model = "",
                        )
                    }) {
                        Icon(Icons.Filled.Add, contentDescription = "Добавить провайдера")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            SectionTitle("Провайдеры")
            if (state.providers.isEmpty()) {
                Text(
                    "Добавьте свой OpenAI-совместимый провайдер: OpenAI, OpenRouter, Groq, " +
                        "LM Studio, Ollama, vLLM — подойдёт любой адрес с /v1/chat/completions.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.providers.forEach { provider ->
                ProviderCard(
                    provider = provider,
                    active = provider.id == state.activeProviderId,
                    busy = state.busyProviderId == provider.id,
                    onActivate = { viewModel.setActiveProvider(provider.id) },
                    onEdit = { draft = provider },
                    onDetect = { viewModel.detectModels(provider.id) },
                    onDelete = { viewModel.deleteProvider(provider.id) },
                )
            }

            SectionTitle("Агент")
            OutlinedTextField(
                value = state.systemPrompt,
                onValueChange = { viewModel.setSystemPrompt(it) },
                label = { Text("Системная инструкция") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                maxLines = 8,
            )
            LabeledValue("Температура: %.2f".format(state.temperature))
            Slider(
                value = state.temperature,
                onValueChange = { viewModel.setTemperature(it) },
                valueRange = 0f..2f,
            )
            LabeledValue("Максимум итераций инструментов: ${state.maxIterations}")
            Slider(
                value = state.maxIterations.toFloat(),
                onValueChange = { viewModel.setMaxIterations(it.toInt()) },
                valueRange = 1f..30f,
                steps = 28,
            )
            LabeledValue("Таймаут терминала: ${state.shellTimeoutMs / 1000} с")
            Slider(
                value = (state.shellTimeoutMs / 1000f),
                onValueChange = { viewModel.setShellTimeout((it.toLong()) * 1000L) },
                valueRange = 1f..60f,
            )

            SectionTitle("Хранилище")
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (state.allFilesGranted) "Доступ ко всем файлам разрешён"
                        else "Доступ ко всем файлам не разрешён — агент работает в папке приложения",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                allFilesLauncher.launch(
                                    Intent(
                                        Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:${context.packageName}"),
                                    ),
                                )
                            } else {
                                legacyStorageLauncher.launch(
                                    arrayOf(
                                        android.Manifest.permission.READ_EXTERNAL_STORAGE,
                                        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                                    ),
                                )
                            }
                        }) {
                            Text("Весь доступ")
                        }
                        OutlinedButton(onClick = { safPicker.launch(null) }) {
                            Text("Выбрать папку")
                        }
                    }
                    if (state.safRootLabel.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "Общая папка: ${state.safRootLabel}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { viewModel.detachSaf() }) { Text("Отключить") }
                        }
                    }
                }
            }

            SectionTitle("Приложение")
            Text(
                "PhoneAgent · версия 1.0.0\n" +
                    "ИИ-агент на Android: файлы, терминал, приложения, любой OpenAI-совместимый провайдер.",
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
        }
    }

    draft?.let { draftProvider ->
        // Пока диалог открыт, провайдер мог обновиться (например, после
        // «Определить модели») — берём живую версию из состояния.
        val provider = state.providers.firstOrNull { it.id == draftProvider.id } ?: draftProvider
        ProviderEditorDialog(
            provider = provider,
            busy = state.busyProviderId == provider.id,
            onDismiss = { draft = null },
            onSave = {
                viewModel.upsertProvider(it)
                draft = null
            },
            onDetect = {
                viewModel.detectModels(provider.id)
                draft = state.providers.firstOrNull { p -> p.id == provider.id } ?: provider
            },
            onDelete = {
                viewModel.deleteProvider(provider.id)
                draft = null
            },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun LabeledValue(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium)
}

@Composable
private fun ProviderCard(
    provider: Provider,
    active: Boolean,
    busy: Boolean,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onDetect: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onEdit),
        colors = CardDefaults.cardColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = active, onClick = onActivate)
                Column(modifier = Modifier.weight(1f)) {
                    Text(provider.name.ifBlank { "Без названия" }, style = MaterialTheme.typography.titleSmall)
                    Text(provider.baseUrl, style = MaterialTheme.typography.labelSmall)
                }
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.width(18.dp), strokeWidth = 2.dp)
                }
            }
            Text(
                "Модель: ${provider.model.ifBlank { "не выбрана" }} · доступно: ${provider.models.size}",
                style = MaterialTheme.typography.labelSmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDetect) { Text("Определить модели") }
                TextButton(onClick = onDelete) { Text("Удалить") }
            }
        }
    }
}

@Composable
private fun ProviderEditorDialog(
    provider: Provider,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSave: (Provider) -> Unit,
    onDetect: () -> Unit,
    onDelete: () -> Unit,
) {
    var name by remember(provider.id) { mutableStateOf(provider.name) }
    var baseUrl by remember(provider.id) { mutableStateOf(provider.baseUrl) }
    var apiKey by remember(provider.id) { mutableStateOf(provider.apiKey) }
    var model by remember(provider.id, provider.model) { mutableStateOf(provider.model) }
    val models = provider.models
    var pickerOpen by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (provider.name.isBlank()) "Новый провайдер" else "Провайдер ${provider.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Адрес API") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("Ключ API") },
                    singleLine = true,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("Модель") },
                        placeholder = { Text("например, gpt-4o-mini") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    Box {
                        OutlinedButton(onClick = { pickerOpen = true }, enabled = models.isNotEmpty()) {
                            Text("Список")
                        }
                        DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                            models.forEach { candidate ->
                                DropdownMenuItem(
                                    text = { Text(candidate) },
                                    onClick = {
                                        model = candidate
                                        pickerOpen = false
                                    },
                                )
                            }
                        }
                    }
                }
                if (busy) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(modifier = Modifier.width(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("Запрашиваю /v1/models…", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (models.isNotEmpty()) {
                    Text(
                        "Найдено моделей: ${models.size}",
                        style = MaterialTheme.typography.labelSmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        provider.copy(
                            name = name.trim().ifBlank { "Провайдер" },
                            baseUrl = baseUrl.trim(),
                            apiKey = apiKey.trim(),
                            model = model.trim(),
                            models = models,
                        ),
                    )
                },
            ) { Text("Сохранить") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onDetect, enabled = !busy) { Text("Определить") }
                TextButton(onClick = onDelete) { Text("Удалить") }
                TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        },
    )
}
