package com.dotsagent.ai.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.model.AgentSettings
import com.dotsagent.ai.model.BuiltInPresets
import com.dotsagent.ai.model.ModelInfo
import com.dotsagent.ai.model.ProviderConfig
import com.dotsagent.ai.model.ProviderProtocol
import com.dotsagent.ai.model.VisionMode
import com.dotsagent.ai.network.AiApiClient
import com.dotsagent.ai.ui.components.GeminiSparkleLogo
import com.dotsagent.ai.ui.theme.Gemini2026Colors
import com.dotsagent.ai.util.OemCompatibilityHelper
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    repository: SettingsRepository,
    openAddProviderInitially: Boolean = false,
    onToggleFloatingBubble: (Boolean) -> Unit,
    onRequestRuntimePermissions: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val providers by repository.providers.collectAsState()
    val settings by repository.settings.collectAsState()

    var permRefreshTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                permRefreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permStatus = remember(permRefreshTick) {
        OemCompatibilityHelper.checkPermissions(context)
    }

    var editingProvider by remember {
        mutableStateOf<ProviderConfig?>(
            if (openAddProviderInitially && providers.isEmpty()) {
                val preset = BuiltInPresets.all.first()
                ProviderConfig(
                    name = preset.title,
                    presetId = preset.id,
                    protocol = preset.protocol,
                    baseUrl = preset.defaultBaseUrl,
                    apiKey = "",
                )
            } else null
        )
    }
    var isCreatingNew by remember { mutableStateOf(openAddProviderInitially && providers.isEmpty()) }

    if (editingProvider != null) {
        ProviderEditorScreen(
            initial = editingProvider!!,
            isNew = isCreatingNew,
            onCancel = { editingProvider = null },
            onSave = { saved ->
                scope.launch {
                    repository.upsertProvider(saved, makeActive = true)
                    editingProvider = null
                }
            },
            onDelete = if (!isCreatingNew) {
                {
                    val idToRemove = editingProvider!!.id
                    scope.launch {
                        repository.deleteProvider(idToRemove)
                        editingProvider = null
                    }
                }
            } else null
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Gemini2026Colors.BgPureBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Gemini2026Colors.PillSurface)
                    .clickable(onClick = onBack)
            ) {
                Text("←", color = Gemini2026Colors.TextPrimary, fontSize = 20.sp)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "Настройки Dots AI",
                color = Gemini2026Colors.TextPrimary,
                fontSize = 21.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // SECTION 1: AI PROVIDERS & AUTO-MODELS
            SectionHeader(
                title = "Провайдеры ИИ и модели",
                subtitle = "Модели автоматически подхватываются с сервера по вашему API-ключу"
            )

            // Add Provider Button
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Gemini2026Colors.LiveButtonContainer)
                    .border(1.dp, Gemini2026Colors.MicIconBlue.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
                    .clickable {
                        val preset = BuiltInPresets.all.first()
                        isCreatingNew = true
                        editingProvider = ProviderConfig(
                            id = UUID.randomUUID().toString(),
                            name = preset.title,
                            presetId = preset.id,
                            protocol = preset.protocol,
                            baseUrl = preset.defaultBaseUrl,
                            apiKey = "",
                        )
                    }
                    .padding(vertical = 15.dp, horizontal = 18.dp)
            ) {
                GeminiSparkleLogo(size = 20.dp)
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "+ Добавить провайдера ИИ",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            if (providers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(Gemini2026Colors.CardSurface)
                        .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(22.dp))
                        .padding(18.dp)
                ) {
                    Text(
                        text = "Пока не добавлено ни одного провайдера. Нажмите «+ Добавить провайдера ИИ», выберите OpenRouter, Google Gemini, OpenAI, DeepSeek, Groq, Claude или свой URL — модели подтянутся сами!",
                        color = Gemini2026Colors.TextSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
            } else {
                providers.forEach { provider ->
                    val isActive = provider.id == settings.activeProviderId ||
                        (settings.activeProviderId.isBlank() && providers.first().id == provider.id)
                    ProviderSummaryCard(
                        provider = provider,
                        isActive = isActive,
                        onSelectActive = {
                            scope.launch {
                                repository.selectProviderAndModel(provider.id, provider.selectedModel)
                            }
                        },
                        onEdit = {
                            isCreatingNew = false
                            editingProvider = provider
                        }
                    )
                }
            }

            // SECTION 2: ONE UI & OXYGENOS PERMISSIONS
            Spacer(modifier = Modifier.height(4.dp))
            SectionHeader(
                title = "Система (${permStatus.oemSkin.displayTitle})",
                subtitle = "Разрешения для фоновой работы, кружка на экране и нажатий"
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Gemini2026Colors.CardSurface)
                    .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(24.dp))
                    .padding(16.dp)
            ) {
                Text(
                    text = OemCompatibilityHelper.getOemRestrictedSettingsHint(permStatus.oemSkin),
                    color = Gemini2026Colors.MicIconBlue,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )

                PermissionActionRow(
                    title = "1. О приложении (Снять ограничение Android 13–16)",
                    subtitle = "Меню ⋮ сверху справа → «Разрешить ограниченные настройки»",
                    granted = permStatus.accessibilityEnabled,
                    buttonLabel = "Открыть",
                    onClick = { OemCompatibilityHelper.openAppDetailsSettings(context) }
                )

                PermissionActionRow(
                    title = "2. Специальные возможности (Dots AI)",
                    subtitle = if (permStatus.accessibilityEnabled) "Активно — агент может нажимать и печатать"
                    else "Нужно включить службу «Dots AI» для управления экраном",
                    granted = permStatus.accessibilityEnabled,
                    buttonLabel = if (permStatus.accessibilityEnabled) "Включено" else "Включить",
                    onClick = { OemCompatibilityHelper.openAccessibilitySettings(context) }
                )

                PermissionActionRow(
                    title = "3. Поверх других окон (Плавающий кружок)",
                    subtitle = if (permStatus.overlayEnabled) "Разрешено — кружок работает поверх экрана"
                    else "Нужно для кружка на рабочем столе и поверх приложений",
                    granted = permStatus.overlayEnabled,
                    buttonLabel = if (permStatus.overlayEnabled) "Готово" else "Разрешить",
                    onClick = { OemCompatibilityHelper.openOverlayPermissionSettings(context) }
                )

                PermissionActionRow(
                    title = "4. Работа в фоне без экономии заряда",
                    subtitle = if (permStatus.batteryUnrestricted) "Без ограничений (${permStatus.oemSkin.displayTitle})"
                    else "Чтобы One UI / OxygenOS не закрывали агента в фоне",
                    granted = permStatus.batteryUnrestricted,
                    buttonLabel = if (permStatus.batteryUnrestricted) "Готово" else "Отключить",
                    onClick = { OemCompatibilityHelper.requestIgnoreBatteryOptimizations(context) }
                )

                PermissionActionRow(
                    title = "5. Микрофон и уведомления",
                    subtitle = if (permStatus.micGranted && permStatus.notificationsGranted) "Голосовой ввод и фоновый статус активны"
                    else "Для голосовых команд и кнопки Стоп в шторке",
                    granted = permStatus.micGranted && permStatus.notificationsGranted,
                    buttonLabel = if (permStatus.micGranted && permStatus.notificationsGranted) "Готово" else "Запросить",
                    onClick = onRequestRuntimePermissions
                )
            }

            // SECTION 3: FLOATING BUBBLE & AGENT SETTINGS
            Spacer(modifier = Modifier.height(4.dp))
            SectionHeader(
                title = "Кружок и поведение агента",
                subtitle = "Точная настройка скорости, зрения и голосового управления"
            )

            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(Gemini2026Colors.CardSurface)
                    .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(24.dp))
                    .padding(16.dp)
            ) {
                SettingsToggleRow(
                    title = "Плавающий кружок на экране",
                    subtitle = "Висит поверх рабочего стола и любых приложений",
                    checked = settings.floatingBubbleEnabled && permStatus.overlayEnabled,
                    onCheckedChange = { wantOn ->
                        if (wantOn && !permStatus.overlayEnabled) {
                            OemCompatibilityHelper.openOverlayPermissionSettings(context)
                        } else {
                            onToggleFloatingBubble(wantOn)
                        }
                    }
                )

                Text(
                    text = "Режим зрения экрана (Vision)",
                    color = Gemini2026Colors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    VisionMode.entries.forEach { vm ->
                        val selected = settings.visionMode == vm
                        SelectableChip(
                            label = vm.title,
                            selected = selected,
                            onClick = {
                                scope.launch {
                                    repository.updateSettings { it.copy(visionMode = vm) }
                                }
                            }
                        )
                    }
                }
                Text(
                    text = settings.visionMode.subtitle,
                    color = Gemini2026Colors.TextSecondary,
                    fontSize = 12.sp,
                )

                Text(
                    text = "Максимум шагов за одно поручение: ${settings.maxSteps}",
                    color = Gemini2026Colors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 25, 40, 60).forEach { stepsCount ->
                        SelectableChip(
                            label = "$stepsCount шагов",
                            selected = settings.maxSteps == stepsCount,
                            onClick = {
                                scope.launch {
                                    repository.updateSettings { it.copy(maxSteps = stepsCount) }
                                }
                            }
                        )
                    }
                }

                Text(
                    text = "Пауза между действиями (под анимации One UI / OxygenOS)",
                    color = Gemini2026Colors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        900L to "Быстро (0.9с)",
                        1350L to "Точно (1.35с)",
                        2100L to "Плавно (2.1с)"
                    ).forEach { (ms, label) ->
                        SelectableChip(
                            label = label,
                            selected = settings.stepDelayMs == ms,
                            onClick = {
                                scope.launch {
                                    repository.updateSettings { it.copy(stepDelayMs = ms) }
                                }
                            }
                        )
                    }
                }

                SettingsToggleRow(
                    title = "Авто-запуск после голосовой фразы",
                    subtitle = "Сказали команду в микрофон — агент сразу начал выполнять",
                    checked = settings.autoSubmitVoice,
                    onCheckedChange = { v ->
                        scope.launch { repository.updateSettings { it.copy(autoSubmitVoice = v) } }
                    }
                )

                SettingsToggleRow(
                    title = "Голосовая озвучка завершения",
                    subtitle = "Произносить короткий отчёт голосом, когда задача выполнена",
                    checked = settings.ttsVoiceReply,
                    onCheckedChange = { v ->
                        scope.launch { repository.updateSettings { it.copy(ttsVoiceReply = v) } }
                    }
                )

                SettingsToggleRow(
                    title = "Экстренный Стоп двойным нажатием «Громкость -»",
                    subtitle = "Мгновенная остановка агента физической кнопкой громкости",
                    checked = settings.volumeDownEmergencyStop,
                    onCheckedChange = { v ->
                        scope.launch { repository.updateSettings { it.copy(volumeDownEmergencyStop = v) } }
                    }
                )

                SettingsToggleRow(
                    title = "Приватный режим (Incognito)",
                    subtitle = "Серая пульсация Gemini 2026 без сохранения истории поручений",
                    checked = settings.incognitoMode,
                    onCheckedChange = { v ->
                        scope.launch { repository.updateSettings { it.copy(incognitoMode = v) } }
                    }
                )
            }

            Spacer(modifier = Modifier.height(28.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProviderEditorScreen(
    initial: ProviderConfig,
    isNew: Boolean,
    onCancel: () -> Unit,
    onSave: (ProviderConfig) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val scope = rememberCoroutineScope()

    var presetId by remember { mutableStateOf(initial.presetId) }
    var name by remember { mutableStateOf(initial.name) }
    var protocol by remember { mutableStateOf(initial.protocol) }
    var baseUrl by remember { mutableStateOf(initial.baseUrl) }
    var apiKey by remember { mutableStateOf(initial.apiKey) }
    var showApiKey by remember { mutableStateOf(false) }

    var models by remember { mutableStateOf(initial.cachedModels) }
    var selectedModel by remember { mutableStateOf(initial.selectedModel) }
    var searchQuery by remember { mutableStateOf("") }
    var onlyVision by remember { mutableStateOf(false) }
    var manualModelInput by remember { mutableStateOf(false) }

    var isFetching by remember { mutableStateOf(false) }
    var fetchStatus by remember {
        mutableStateOf(
            if (initial.cachedModels.isNotEmpty()) {
                "✓ Доступно моделей: ${initial.cachedModels.size}"
            } else ""
        )
    }
    var fetchError by remember { mutableStateOf<String?>(null) }
    var manualRefreshTrigger by remember { mutableIntStateOf(0) }

    val currentPreset = remember(presetId) { BuiltInPresets.byId(presetId) }

    // AUTOMATIC MODEL DISCOVERY: triggers automatically whenever API Key / URL / Protocol changes!
    LaunchedEffect(protocol, baseUrl, apiKey, manualRefreshTrigger) {
        val cleanUrl = baseUrl.trim()
        val cleanKey = apiKey.trim()

        val canAutoFetch = cleanUrl.length >= 8 &&
            (cleanKey.length >= 6 || !currentPreset.requiresApiKey)

        if (!canAutoFetch) {
            isFetching = false
            return@LaunchedEffect
        }

        // Smooth debounce while typing
        delay(620L)
        isFetching = true
        fetchError = null
        fetchStatus = "✦ Автоматически подхватываем модели с сервера…"

        val result = AiApiClient.fetchModels(
            protocol = protocol,
            baseUrl = cleanUrl,
            apiKey = cleanKey,
        )
        isFetching = false

        result.fold(
            onSuccess = { fetched ->
                models = fetched
                if (fetched.isNotEmpty()) {
                    if (selectedModel.isBlank() || fetched.none { it.id == selectedModel }) {
                        selectedModel = AiApiClient.pickRecommendedModel(fetched)
                    }
                    fetchStatus = "✓ Модели подхвачены автоматически: ${fetched.size} шт."
                } else {
                    fetchStatus = "Сервер ответил, но список моделей пуст — можно вписать ID вручную"
                }
            },
            onFailure = { err ->
                fetchError = err.message ?: "Не удалось загрузить список моделей"
                fetchStatus = ""
            }
        )
    }

    val filteredModels = remember(models, searchQuery, onlyVision) {
        val q = searchQuery.trim().lowercase()
        models.filter { m ->
            (!onlyVision || m.supportsVision) &&
                (q.isEmpty() || m.id.lowercase().contains(q) || m.displayName.lowercase().contains(q))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Gemini2026Colors.BgPureBlack)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Gemini2026Colors.PillSurface)
                    .clickable(onClick = onCancel)
            ) {
                Text("✕", color = Gemini2026Colors.TextPrimary, fontSize = 17.sp)
            }
            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = if (isNew) "Новый провайдер ИИ" else "Настройка провайдера",
                color = Gemini2026Colors.TextPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            val canSave = name.isNotBlank() && selectedModel.isNotBlank()
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(20.dp))
                    .background(
                        if (canSave) Gemini2026Colors.LiveButtonActive
                        else Gemini2026Colors.PillSurface
                    )
                    .clickable(enabled = canSave) {
                        onSave(
                            initial.copy(
                                name = name.trim(),
                                presetId = presetId,
                                protocol = protocol,
                                baseUrl = baseUrl.trim(),
                                apiKey = apiKey.trim(),
                                selectedModel = selectedModel.trim(),
                                cachedModels = models,
                                lastSyncedAt = System.currentTimeMillis(),
                            )
                        )
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Text(
                    text = "Сохранить",
                    color = if (canSave) Color.White else Gemini2026Colors.TextMuted,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }

        LazyColumn(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item {
                Text(
                    text = "1. Выберите сервис (или свой сервер)",
                    color = Gemini2026Colors.TextSecondary,
                    fontSize = 13.sp,
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    BuiltInPresets.all.forEach { preset ->
                        SelectableChip(
                            label = preset.title,
                            selected = presetId == preset.id,
                            onClick = {
                                presetId = preset.id
                                name = preset.title
                                protocol = preset.protocol
                                baseUrl = preset.defaultBaseUrl
                            }
                        )
                    }
                }
            }

            item {
                val fieldColors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Gemini2026Colors.MicIconBlue,
                    unfocusedBorderColor = Gemini2026Colors.CardBorder,
                    focusedTextColor = Gemini2026Colors.TextPrimary,
                    unfocusedTextColor = Gemini2026Colors.TextPrimary,
                    focusedContainerColor = Gemini2026Colors.CardSurface,
                    unfocusedContainerColor = Gemini2026Colors.CardSurface,
                    focusedLabelColor = Gemini2026Colors.MicIconBlue,
                    unfocusedLabelColor = Gemini2026Colors.TextSecondary,
                )

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Название провайдера") },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = { Text("API-ключ (${currentPreset.keyPlaceholder})") },
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None
                        else PasswordVisualTransformation(),
                        trailingIcon = {
                            Text(
                                text = if (showApiKey) "Скрыть" else "Показать",
                                color = Gemini2026Colors.MicIconBlue,
                                fontSize = 12.sp,
                                modifier = Modifier
                                    .clickable { showApiKey = !showApiKey }
                                    .padding(horizontal = 10.dp)
                            )
                        },
                        shape = RoundedCornerShape(18.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    OutlinedTextField(
                        value = baseUrl,
                        onValueChange = { baseUrl = it },
                        label = { Text("Base URL API") },
                        singleLine = true,
                        shape = RoundedCornerShape(18.dp),
                        colors = fieldColors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    // Protocol switcher for advanced custom endpoints
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ProviderProtocol.entries.forEach { proto ->
                            SelectableChip(
                                label = proto.label,
                                selected = protocol == proto,
                                onClick = { protocol = proto }
                            )
                        }
                    }
                }
            }

            // AUTO-FETCH STATUS BAR
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(20.dp))
                        .background(Gemini2026Colors.CardSurface)
                        .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(20.dp))
                        .padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (isFetching) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = Gemini2026Colors.MicIconBlue,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                        }
                        Text(
                            text = when {
                                isFetching -> fetchStatus
                                fetchError != null -> "⚠ $fetchError"
                                fetchStatus.isNotBlank() -> fetchStatus
                                else -> "Введите API-ключ — список моделей подтянется автоматически"
                            },
                            color = when {
                                fetchError != null -> Gemini2026Colors.SparkleCoral
                                models.isNotEmpty() -> Gemini2026Colors.SuccessMint
                                else -> Gemini2026Colors.TextSecondary
                            },
                            fontSize = 13.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .background(Gemini2026Colors.PillSurface)
                                .clickable { manualRefreshTrigger++ }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "↻ Обновить",
                                color = Gemini2026Colors.MicIconBlue,
                                fontSize = 12.sp,
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (selectedModel.isNotBlank()) "Выбрана: $selectedModel"
                            else "Модель пока не выбрана",
                            color = Gemini2026Colors.TextPrimary,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = if (manualModelInput) "Список" else "Ввести вручную",
                            color = Gemini2026Colors.MicIconBlue,
                            fontSize = 12.sp,
                            modifier = Modifier
                                .clickable { manualModelInput = !manualModelInput }
                                .padding(start = 8.dp)
                        )
                    }

                    if (manualModelInput) {
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = selectedModel,
                            onValueChange = { selectedModel = it },
                            label = { Text("ID модели вручную (например: gemini-2.5-flash)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (models.isNotEmpty()) {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text("Поиск среди ${models.size} моделей…", fontSize = 14.sp) },
                            singleLine = true,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.weight(1f)
                        )
                        SelectableChip(
                            label = "👁 Vision",
                            selected = onlyVision,
                            onClick = { onlyVision = !onlyVision }
                        )
                    }
                }

                items(filteredModels.take(150), key = { it.id }) { m ->
                    ModelRowItem(
                        model = m,
                        selected = m.id == selectedModel,
                        onClick = { selectedModel = m.id }
                    )
                }
            }

            if (onDelete != null) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(Gemini2026Colors.DangerStop.copy(alpha = 0.14f))
                            .border(
                                1.dp,
                                Gemini2026Colors.DangerStop.copy(alpha = 0.4f),
                                RoundedCornerShape(18.dp)
                            )
                            .clickable(onClick = onDelete)
                            .padding(vertical = 13.dp)
                    ) {
                        Text(
                            text = "Удалить провайдера",
                            color = Gemini2026Colors.DangerStop,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}

@Composable
private fun ProviderSummaryCard(
    provider: ProviderConfig,
    isActive: Boolean,
    onSelectActive: () -> Unit,
    onEdit: () -> Unit,
) {
    val borderColor = if (isActive) Gemini2026Colors.SparkleBlue else Gemini2026Colors.CardBorder
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Gemini2026Colors.CardSurface)
            .border(if (isActive) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(22.dp))
            .clickable(onClick = onSelectActive)
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(
                        if (isActive) Gemini2026Colors.LiveButtonContainer
                        else Gemini2026Colors.PillSurface
                    )
            ) {
                Text(
                    text = provider.name.take(1).uppercase(),
                    color = Gemini2026Colors.MicIconBlue,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = provider.name,
                        color = Gemini2026Colors.TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (isActive) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "АКТИВЕН",
                            color = Gemini2026Colors.SuccessMint,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                Text(
                    text = "Модель: ${provider.selectedModel.ifBlank { "не выбрана" }} • Подхвачено: ${provider.cachedModels.size}",
                    color = Gemini2026Colors.TextSecondary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Gemini2026Colors.PillSurface)
                    .clickable(onClick = onEdit)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text("Модели / Ключ", color = Gemini2026Colors.MicIconBlue, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ModelRowItem(
    model: ModelInfo,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (selected) Gemini2026Colors.LiveButtonContainer.copy(alpha = 0.55f)
                else Gemini2026Colors.CardSurface
            )
            .border(
                width = 1.dp,
                color = if (selected) Gemini2026Colors.MicIconBlue else Gemini2026Colors.CardBorder,
                shape = RoundedCornerShape(16.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = model.id,
                color = Gemini2026Colors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (model.displayName != model.id && model.displayName.isNotBlank()) {
                Text(
                    text = model.displayName,
                    color = Gemini2026Colors.TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (model.supportsVision) {
            Box(
                modifier = Modifier
                    .padding(start = 6.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Gemini2026Colors.MicButtonContainer)
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text("👁 Vision", color = Gemini2026Colors.MicIconBlue, fontSize = 11.sp)
            }
        }
        if (selected) {
            Spacer(modifier = Modifier.width(8.dp))
            Text("✓", color = Gemini2026Colors.SuccessMint, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
    Column {
        Text(
            text = title,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
        )
        Text(
            text = subtitle,
            color = Gemini2026Colors.TextSecondary,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun PermissionActionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    buttonLabel: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(
                    if (granted) Gemini2026Colors.SuccessMint.copy(alpha = 0.2f)
                    else Gemini2026Colors.PillSurface
                )
        ) {
            Text(
                text = if (granted) "✓" else "•",
                color = if (granted) Gemini2026Colors.SuccessMint else Gemini2026Colors.SparkleGold,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = Gemini2026Colors.TextPrimary, fontSize = 14.sp)
            Text(text = subtitle, color = Gemini2026Colors.TextSecondary, fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(
                    if (granted) Gemini2026Colors.PillSurface
                    else Gemini2026Colors.LiveButtonContainer
                )
                .clickable(onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Text(
                text = buttonLabel,
                color = if (granted) Gemini2026Colors.SuccessMint else Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = Gemini2026Colors.TextPrimary, fontSize = 15.sp)
            Text(text = subtitle, color = Gemini2026Colors.TextSecondary, fontSize = 12.sp)
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.Black,
                checkedTrackColor = Color.White,
                uncheckedThumbColor = Gemini2026Colors.TextSecondary,
                uncheckedTrackColor = Gemini2026Colors.PillSurface,
            )
        )
    }
}

@Composable
private fun SelectableChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(18.dp))
            .background(
                if (selected) Gemini2026Colors.LiveButtonContainer
                else Gemini2026Colors.PillSurface
            )
            .border(
                width = 1.dp,
                color = if (selected) Gemini2026Colors.MicIconBlue else Gemini2026Colors.CardBorder,
                shape = RoundedCornerShape(18.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Gemini2026Colors.TextSecondary,
            fontSize = 13.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
    }
}
