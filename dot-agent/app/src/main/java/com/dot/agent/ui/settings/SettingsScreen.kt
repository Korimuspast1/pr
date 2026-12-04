package com.dot.agent.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dot.agent.R
import com.dot.agent.agent.DotAccessibilityService
import com.dot.agent.agent.DotRuntime
import com.dot.agent.agent.DotService
import com.dot.agent.data.AgentSettings
import com.dot.agent.data.DotState
import com.dot.agent.data.ProviderConfig
import com.dot.agent.data.ProviderKind
import com.dot.agent.data.SettingsRepository
import com.dot.agent.ui.components.Badge
import com.dot.agent.ui.components.DotCard
import com.dot.agent.ui.components.Hint
import com.dot.agent.ui.components.PillButton
import com.dot.agent.ui.components.SectionLabel
import com.dot.agent.ui.components.SettingsRow
import com.dot.agent.ui.components.StatusDot
import com.dot.agent.ui.theme.AccentBlue
import com.dot.agent.ui.theme.GeminiPink
import com.dot.agent.ui.theme.Ink
import com.dot.agent.ui.theme.Surface
import com.dot.agent.ui.theme.SurfaceStroke
import com.dot.agent.ui.theme.TextMuted
import com.dot.agent.ui.theme.TextPrimary
import com.dot.agent.util.Permissions
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

/**
 * Where you plug in your own AI provider.
 *
 * Adding a provider immediately fetches its model list (`GET /models`), so the
 * model picker fills itself — no typing model ids by hand.
 */
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val vm: SettingsViewModel = viewModel()
    val state by SettingsRepository.state.collectAsState()
    val toast by vm.toast.collectAsStateWithLifecycle()
    val busyProvider by vm.busyProviderId.collectAsStateWithLifecycle()

    var editor by remember { mutableStateOf<ProviderEditor?>(null) }
    var showModelPicker by remember { mutableStateOf(false) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { vm.refreshMissing() }

    LaunchedEffect(toast) {
        val text = toast ?: return@LaunchedEffect
        message = text
        vm.clearToast()
        delay(4000)
        message = null
    }

    Scaffold(containerColor = Ink) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Назад", tint = TextPrimary)
                }
                Text("Настройки", color = TextPrimary, style = MaterialTheme.typography.titleLarge)
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item { SectionLabel("Провайдер ИИ") }
                if (state.providers.isEmpty()) {
                    item {
                        DotCard {
                            Text("Провайдеров пока нет", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                            Hint(
                                "Добавь свой ключ: OpenAI, OpenRouter, Groq, Anthropic, Google Gemini " +
                                    "или любой OpenAI-совместимый сервер. Список моделей подтянется сам.",
                            )
                        }
                    }
                }
                items(state.providers, key = { it.id }) { provider ->
                    ProviderRow(
                        provider = provider,
                        state = state,
                        busy = busyProvider == provider.id,
                        onSelect = {
                            SettingsRepository.setActiveProvider(provider.id)
                            vm.say("Активный провайдер: ${provider.name}")
                        },
                        onEdit = { editor = ProviderEditor.Edit(provider) },
                        onDelete = { SettingsRepository.removeProvider(provider.id) },
                        onRefresh = { vm.refreshModels(provider, selectFirstIfEmpty = true) },
                    )
                }
                item {
                    PillButton(
                        text = "+ Добавить провайдера",
                        onClick = { editor = ProviderEditor.New },
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                item { SectionLabel("Модель") }
                item {
                    ModelRow(
                        state = state,
                        onPick = { showModelPicker = true },
                        onRefresh = {
                            state.activeProvider?.let { vm.refreshModels(it, selectFirstIfEmpty = true) }
                                ?: vm.say("Сначала добавь провайдера")
                        },
                        busy = busyProvider != null,
                    )
                }

                item { SectionLabel("Поведение агента") }
                item {
                    NumberSetting(
                        title = "Максимум шагов на задачу",
                        subtitle = "Сколько действий агент может сделать, прежде чем остановиться",
                        value = state.settings.maxSteps,
                        range = 3..40,
                        onChange = { value -> SettingsRepository.updateSettings { it.copy(maxSteps = value) } },
                    )
                }
                item {
                    ToggleRow(
                        title = "Присылать модели скриншоты",
                        subtitle = "Точнее на сложных экранах, но дороже по токенам. Нужна vision-модель.",
                        checked = state.settings.sendScreenshots,
                        onChange = { value -> SettingsRepository.updateSettings { it.copy(sendScreenshots = value) } },
                    )
                }
                item {
                    ToggleRow(
                        title = "Голосовой ввод",
                        subtitle = "Микрофон в кружке и на главном экране",
                        checked = state.settings.voiceInput,
                        onChange = { value -> SettingsRepository.updateSettings { it.copy(voiceInput = value) } },
                    )
                }
                item {
                    LanguageRow(
                        locale = state.settings.speechLocale,
                        onChange = { value -> SettingsRepository.updateSettings { it.copy(speechLocale = value) } },
                    )
                }
                item {
                    ToggleRow(
                        title = "Озвучивать результат",
                        subtitle = "Короткая речь вслух, когда задача закончилась",
                        checked = state.settings.speakReplies,
                        onChange = { value -> SettingsRepository.updateSettings { it.copy(speakReplies = value) } },
                    )
                }
                item {
                    ToggleRow(
                        title = "Кружок на экране",
                        subtitle = "Плавающий значок поверх других приложений",
                        checked = state.settings.showBubble,
                        onChange = { value ->
                            SettingsRepository.updateSettings { it.copy(showBubble = value) }
                            DotRuntime.showBubble(value)
                        },
                    )
                }
                item {
                    ToggleRow(
                        title = "Включать после перезагрузки",
                        subtitle = "На OxygenOS / One UI может попросить разрешить автозапуск",
                        checked = state.settings.autoStartOnBoot,
                        onChange = { value -> SettingsRepository.updateSettings { it.copy(autoStartOnBoot = value) } },
                    )
                }

                item { SectionLabel("Разрешения") }
                item { PermissionsCard(context = context, state = state) }

                item { SectionLabel("Разрешённые приложения") }
                item { AllowlistCard(state = state) }

                item { SectionLabel("Данные") }
                item {
                    SettingsRow(
                        title = "Запустить сервис сейчас",
                        subtitle = "Поднимает уведомление и кружок, если ты его скрыл",
                        onClick = { DotService.start(context) },
                        trailing = { Badge(text = if (DotRuntime.isReady) "работает" else "выключен") },
                    )
                }
                item {
                    SettingsRow(
                        title = "Удалить провайдеров и ключи",
                        subtitle = "Полностью очистить настройки приложения",
                        onClick = {
                            SettingsRepository.update { it.copy(providers = emptyList(), models = emptyMap(), settings = AgentSettings()) }
                            vm.say("Настройки очищены")
                        },
                    )
                }
                item { Spacer(Modifier.height(24.dp)) }
            }

            val text = message
            if (text != null) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    shape = MaterialTheme.shapes.small,
                    color = Surface,
                ) {
                    Text(
                        text = text,
                        color = TextPrimary,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
        }
    }

    when (val target = editor) {
        ProviderEditor.New -> ProviderEditorDialog(
            provider = null,
            onDismiss = { editor = null },
            onSave = { saved ->
                editor = null
                vm.say("Провайдер «${saved.name}» сохранён, тяну список моделей…")
                SettingsRepository.upsertProvider(saved)
                vm.refreshModels(saved, selectFirstIfEmpty = true)
            },
        )

        is ProviderEditor.Edit -> ProviderEditorDialog(
            provider = target.provider,
            onDismiss = { editor = null },
            onSave = { saved ->
                editor = null
                SettingsRepository.upsertProvider(saved)
                vm.refreshModels(saved, selectFirstIfEmpty = false)
            },
        )

        null -> Unit
    }

    if (showModelPicker) {
        ModelPickerDialog(
            state = state,
            onDismiss = { showModelPicker = false },
            onPick = { id ->
                showModelPicker = false
                SettingsRepository.setActiveModel(id)
            },
            onRefresh = { state.activeProvider?.let { vm.refreshModels(it, selectFirstIfEmpty = false) } },
        )
    }
}

private sealed interface ProviderEditor {
    data object New : ProviderEditor
    data class Edit(val provider: ProviderConfig) : ProviderEditor
}

// ---------------------------------------------------------------- rows

@Composable
private fun ProviderRow(
    provider: ProviderConfig,
    state: DotState,
    busy: Boolean,
    onSelect: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRefresh: () -> Unit,
) {
    val active = state.settings.activeProviderId == provider.id
    val models = state.models[provider.id].orEmpty()
    val fetchedAt = state.modelsFetchedAt[provider.id]
    val shape = RoundedCornerShape(20.dp)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Surface, shape)
            .clickable(onClick = onSelect)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(ok = active)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(provider.name, color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${provider.kind.label} · ${provider.normalizedBaseUrl().ifBlank { "адрес не задан" }}",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onEdit) {
                Icon(painter = painterResource(R.drawable.ic_edit), contentDescription = "Изменить", tint = TextMuted)
            }
            IconButton(onClick = onDelete) {
                Icon(painter = painterResource(R.drawable.ic_delete), contentDescription = "Удалить", tint = GeminiPink)
            }
        }

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Badge(text = "моделей: ${models.size}")
            if (fetchedAt != null) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(fetchedAt)),
                    color = TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onRefresh, enabled = !busy) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = "Обновить список моделей",
                    tint = if (busy) TextMuted else AccentBlue,
                )
            }
        }
        if (busy) {
            Hint("Запрашиваю список моделей…")
        }
        if (active) {
            Spacer(Modifier.height(4.dp))
            Text("активный провайдер", color = AccentBlue, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ModelRow(state: DotState, onPick: () -> Unit, onRefresh: () -> Unit, busy: Boolean) {
    val provider = state.activeProvider
    val models = provider?.let { state.models[it.id].orEmpty() }.orEmpty()
    SettingsRow(
        title = state.activeModel?.substringAfterLast('/') ?: "Модель не выбрана",
        subtitle = when {
            provider == null -> "Сначала добавь провайдера"
            models.isEmpty() -> "Список ещё не загружен — нажми обновить"
            else -> "${provider.name} · ${models.size} моделей в списке"
        },
        onClick = if (provider == null || models.isEmpty()) null else onPick,
        trailing = {
            IconButton(onClick = onRefresh, enabled = !busy) {
                Icon(Icons.Default.Refresh, contentDescription = "Обновить модели", tint = AccentBlue)
            }
        },
    )
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        trailing = { Switch(checked = checked, onCheckedChange = onChange) },
    )
}

@Composable
private fun NumberSetting(
    title: String,
    subtitle: String,
    value: Int,
    range: IntRange,
    onChange: (Int) -> Unit,
) {
    DotCard {
        Text(title, color = TextPrimary, style = MaterialTheme.typography.titleMedium)
        Hint(subtitle)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Slider(
                value = value.toFloat().coerceIn(range.first.toFloat(), range.last.toFloat()),
                onValueChange = { onChange(it.toInt()) },
                valueRange = range.first.toFloat()..range.last.toFloat(),
                steps = (range.last - range.first).coerceAtLeast(0),
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Text("$value", color = AccentBlue, style = MaterialTheme.typography.titleMedium)
        }
    }
}

private val speechLanguages = listOf(
    "ru-RU" to "Русский",
    "en-US" to "English",
    "uk-UA" to "Українська",
    "fi-FI" to "Suomi",
    "tr-TR" to "Türkçe",
)

@Composable
private fun LanguageRow(locale: String, onChange: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val current = speechLanguages.firstOrNull { it.first == locale }?.second ?: locale
    SettingsRow(
        title = "Язык распознавания речи",
        subtitle = current,
        onClick = { expanded = true },
    )
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text("Язык речи") },
            text = {
                Column {
                    speechLanguages.forEach { (code, label) ->
                        Text(
                            text = label,
                            color = if (code == locale) AccentBlue else TextPrimary,
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onChange(code)
                                    expanded = false
                                }
                                .padding(vertical = 12.dp),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { expanded = false }) { Text("Закрыть") }
            },
        )
    }
}

@Composable
private fun PermissionsCard(context: android.content.Context, state: DotState) {
    val status = remember(state.providers, state.settings) { Permissions.status(context) }
    val overlayGranted = status.overlay
    val accessibilityGranted = DotAccessibilityService.isConnected
    val micGranted = status.microphone
    val batteryOk = status.batteryUnrestricted
    val oem = Permissions.isOemKnown(context)

    DotCard {
        Text("Готовность", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
        Hint("Dot работает только с этими разрешениями включёнными. На $oem они прячутся в своих разделах.")
        Spacer(Modifier.height(8.dp))
        PermissionLine(
            title = "Поверх других приложений",
            granted = overlayGranted,
            hint = Permissions.hint(context, Permissions.Kind.OVERLAY),
            onOpen = { launch(context, Permissions.overlayIntent(context)) },
        )
        PermissionLine(
            title = "Специальные возможности",
            granted = accessibilityGranted,
            hint = Permissions.hint(context, Permissions.Kind.ACCESSIBILITY),
            onOpen = { launch(context, Permissions.accessibilityIntent(context)) },
        )
        PermissionLine(
            title = "Микрофон",
            granted = micGranted,
            hint = Permissions.hint(context, Permissions.Kind.MICROPHONE),
            onOpen = null,
        )
        PermissionLine(
            title = "Батарея без ограничений",
            granted = batteryOk,
            hint = Permissions.hint(context, Permissions.Kind.BATTERY),
            onOpen = { Permissions.requestBatteryExemption(context) },
        )
        PermissionLine(
            title = "Автозапуск ($oem)",
            granted = true,
            hint = Permissions.hint(context, Permissions.Kind.AUTOSTART),
            onOpen = { Permissions.openOemAutostart(context) },
        )
    }
}

@Composable
private fun PermissionLine(title: String, granted: Boolean, hint: String, onOpen: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(ok = granted)
                Spacer(Modifier.width(8.dp))
                Text(title, color = TextPrimary, style = MaterialTheme.typography.bodyLarge)
            }
            Text(hint, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
        }
        if (onOpen != null && !granted) {
            PillButton(text = "Включить", onClick = onOpen, filled = false)
        }
    }
}

private fun launch(context: android.content.Context, intent: android.content.Intent) {
    runCatching {
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }
}

@Composable
private fun AllowlistCard(state: DotState) {
    var text by rememberSaveable { mutableStateOf(state.settings.allowedPackages.joinToString(", ")) }
    val restricted = state.settings.allowedPackages.isNotEmpty()
    DotCard {
        Text(
            text = if (restricted) "Ограничено: ${state.settings.allowedPackages.size} прил." else "Любые приложения",
            color = TextPrimary,
            style = MaterialTheme.typography.titleMedium,
        )
        Hint("Можно ограничить агента списком пакетов через запятую (например com.whatsapp, org.telegram.messenger). Пусто = без ограничений.")
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Пакеты") },
            minLines = 2,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
        )
        Spacer(Modifier.height(8.dp))
        PillButton(
            text = "Сохранить список",
            onClick = {
                val packages = text.split(',', ' ', '\n')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .toSet()
                SettingsRepository.updateSettings { it.copy(allowedPackages = packages) }
            },
        )
    }
}

// ---------------------------------------------------------------- dialogs

@Composable
private fun ProviderEditorDialog(
    provider: ProviderConfig?,
    onDismiss: () -> Unit,
    onSave: (ProviderConfig) -> Unit,
) {
    var name by rememberSaveable(provider?.id) { mutableStateOf(provider?.name.orEmpty()) }
    var baseUrl by rememberSaveable(provider?.id) { mutableStateOf(provider?.baseUrl.orEmpty()) }
    var apiKey by rememberSaveable(provider?.id) { mutableStateOf(provider?.apiKey.orEmpty()) }
    var kind by rememberSaveable(provider?.id) { mutableStateOf(provider?.kind ?: ProviderKind.OPENAI_COMPATIBLE) }
    var headers by rememberSaveable(provider?.id) {
        mutableStateOf(provider?.extraHeaders?.entries?.joinToString("\n") { "${it.key}: ${it.value}" }.orEmpty())
    }

    val preset = when (kind) {
        ProviderKind.OPENAI_COMPATIBLE -> "https://openrouter.ai/api/v1"
        ProviderKind.ANTHROPIC -> "https://api.anthropic.com/v1"
        ProviderKind.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (provider == null) "Новый провайдер" else "Провайдер") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ProviderKind.entries.forEach { option ->
                        FilterChip(
                            selected = kind == option,
                            onClick = { kind = option },
                            label = { Text(option.label, style = MaterialTheme.typography.labelMedium) },
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Название (например OpenRouter)") },
                    singleLine = true,
                )
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Base URL") },
                    placeholder = { Text(preset) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("API-ключ") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Next),
                )
                OutlinedTextField(
                    value = headers,
                    onValueChange = { headers = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Доп. заголовки (по одному в строке, Key: Value)") },
                    minLines = 2,
                )
                Hint("Ключ хранится только на устройстве. Для OpenRouter добавь заголовки HTTP-Referer и X-Title, если провайдер их требует.")
            }
        },
        confirmButton = {
            TextButton(
                enabled = name.isNotBlank() && apiKey.isNotBlank(),
                onClick = {
                    val id = provider?.id ?: SettingsRepository.newProviderId()
                    val extra = headers.split('\n')
                        .mapNotNull { line ->
                            val index = line.indexOf(':')
                            if (index <= 0) null else line.substring(0, index).trim() to line.substring(index + 1).trim()
                        }
                        .toMap()
                    onSave(
                        ProviderConfig(
                            id = id,
                            name = name.trim(),
                            kind = kind,
                            baseUrl = baseUrl.ifBlank { preset },
                            apiKey = apiKey.trim(),
                            extraHeaders = extra,
                        ),
                    )
                },
            ) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun ModelPickerDialog(
    state: DotState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val provider = state.activeProvider
    val models = provider?.let { state.models[it.id].orEmpty() }.orEmpty()
    val filtered = models.filter { it.id.contains(query, ignoreCase = true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Модель") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Поиск") },
                    singleLine = true,
                )
                Spacer(Modifier.height(8.dp))
                if (filtered.isEmpty()) {
                    Hint("Список пуст. Нажми «Обновить», чтобы запросить модели у провайдера.")
                } else {
                    LazyColumn(modifier = Modifier.height(320.dp)) {
                        items(filtered, key = { it.id }) { model ->
                            val selected = model.id == state.settings.activeModelId
                            Text(
                                text = model.label,
                                color = if (selected) AccentBlue else TextPrimary,
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPick(model.id) }
                                    .padding(vertical = 12.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onRefresh) { Text("Обновить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } },
    )
}