package com.dotsagent.ai.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dotsagent.ai.agent.AgentController
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.model.AgentRunState
import com.dotsagent.ai.model.VisionMode
import com.dotsagent.ai.ui.components.Gemini2026ComposerPill
import com.dotsagent.ai.ui.components.GeminiSparkleLogo
import com.dotsagent.ai.ui.components.GeminiStarMatrixBackdrop
import com.dotsagent.ai.ui.components.MenuTwoLineIcon
import com.dotsagent.ai.ui.components.NewTaskDashedIcon
import com.dotsagent.ai.ui.theme.Gemini2026Colors
import com.dotsagent.ai.util.OemCompatibilityHelper
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    repository: SettingsRepository,
    agentController: AgentController,
    isOverlayShowing: Boolean,
    onToggleFloatingBubble: (Boolean, Boolean) -> Unit,
    onOpenSettings: (openAddProvider: Boolean) -> Unit,
    onRequestMicPermissionIfNeeded: (() -> Boolean),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)

    val providers by repository.providers.collectAsState()
    val settings by repository.settings.collectAsState()
    val history by repository.history.collectAsState()
    val agentUi by agentController.uiState.collectAsState()
    val isListening by agentController.voiceController.isListening.collectAsState()
    val partialSpeech by agentController.voiceController.partialText.collectAsState()
    val voiceError by agentController.voiceController.voiceError.collectAsState()

    var permTick by remember { mutableIntStateOf(0) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) permTick++
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val perms = remember(permTick) { OemCompatibilityHelper.checkPermissions(context) }

    val activeProvider = remember(providers, settings.activeProviderId) {
        providers.firstOrNull { it.id == settings.activeProviderId } ?: providers.firstOrNull()
    }

    var promptInput by remember { mutableStateOf("") }
    var showPlusToolsSheet by remember { mutableStateOf(false) }
    var showModelSwitcherSheet by remember { mutableStateOf(false) }

    LaunchedEffect(partialSpeech) {
        if (partialSpeech.isNotBlank()) {
            promptInput = partialSpeech
        }
    }

    val goToHomeDesktop: () -> Unit = {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(homeIntent) }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Gemini2026Colors.BgPureBlack,
                modifier = Modifier
                    .width(315.dp)
                    .fillMaxHeight()
            ) {
                // 2026 Gemini Side Panel Design (Pure Black, clean typography, bottom settings gear)
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = "Dots AI",
                            color = Gemini2026Colors.TextPrimary,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(36.dp)
                                .clip(CircleShape)
                                .clickable { scope.launch { drawerState.close() } }
                        ) {
                            Text("✕", color = Gemini2026Colors.TextPrimary, fontSize = 18.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    // "New chat" stadium pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(28.dp))
                            .background(Gemini2026Colors.DrawerActivePill)
                            .clickable {
                                agentController.startNewSessionView()
                                scope.launch { drawerState.close() }
                            }
                            .padding(horizontal = 18.dp, vertical = 14.dp)
                    ) {
                        Text("✎", color = Gemini2026Colors.TextPrimary, fontSize = 17.sp)
                        Spacer(modifier = Modifier.width(14.dp))
                        Text(
                            text = "Новая задача",
                            color = Gemini2026Colors.TextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    DrawerMenuItem(
                        icon = "❖",
                        label = "Провайдеры ИИ и модели",
                        onClick = {
                            scope.launch { drawerState.close() }
                            onOpenSettings(providers.isEmpty())
                        }
                    )

                    DrawerMenuItem(
                        icon = "◎",
                        label = if (isOverlayShowing) "Кружок активен (на рабочий стол)"
                        else "Запустить кружок на экран",
                        onClick = {
                            scope.launch { drawerState.close() }
                            if (!perms.overlayEnabled) {
                                OemCompatibilityHelper.openOverlayPermissionSettings(context)
                            } else {
                                onToggleFloatingBubble(true, true)
                            }
                        }
                    )

                    DrawerMenuItem(
                        icon = "🛡",
                        label = "Настройка ${perms.oemSkin.displayTitle}",
                        onClick = {
                            scope.launch { drawerState.close() }
                            onOpenSettings(false)
                        }
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp)
                    ) {
                        Text(
                            text = "История поручений  ›",
                            color = Gemini2026Colors.TextSecondary,
                            fontSize = 13.sp,
                        )
                        if (history.isNotEmpty()) {
                            Text(
                                text = "Очистить",
                                color = Gemini2026Colors.TextMuted,
                                fontSize = 12.sp,
                                modifier = Modifier.clickable {
                                    scope.launch { repository.clearHistory() }
                                }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        items(history, key = { it.id }) { item ->
                            val isCurrentChat = agentUi.currentSession?.id == item.id
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(
                                        if (isCurrentChat) Gemini2026Colors.DrawerActivePill
                                        else Color.Transparent
                                    )
                                    .clickable {
                                        agentController.loadHistoricalSession(item)
                                        scope.launch { drawerState.close() }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = item.userGoal,
                                    color = Gemini2026Colors.TextPrimary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (item.turns.size > 1) {
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "×${item.turns.size}",
                                        color = Gemini2026Colors.MicIconBlue,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }

                    // Bottom bar matching October 2026 Gemini Drawer (Profile/Provider left + Gear right)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp, start = 4.dp, end = 4.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.linearGradient(
                                        listOf(Gemini2026Colors.SparkleBlue, Gemini2026Colors.SparkleViolet)
                                    )
                                )
                        ) {
                            Text(
                                text = activeProvider?.name?.take(1)?.uppercase() ?: "D",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = activeProvider?.name ?: "Добавьте провайдера",
                                color = Gemini2026Colors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = activeProvider?.displayModelShort ?: "AUTO-MODELS 2026",
                                color = Gemini2026Colors.TextSecondary,
                                fontSize = 11.sp,
                                letterSpacing = 0.6.sp,
                            )
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(Gemini2026Colors.DrawerActivePill)
                                .clickable {
                                    scope.launch { drawerState.close() }
                                    onOpenSettings(false)
                                }
                        ) {
                            Text("⚙", color = Gemini2026Colors.TextPrimary, fontSize = 20.sp)
                        }
                    }
                }
            }
        }
    ) {
        // MAIN 2026 GEMINI CANVAS
        Box(modifier = Modifier.fillMaxSize()) {
            GeminiStarMatrixBackdrop(
                isBusyOrListening = agentUi.runState.isBusy || isListening,
                incognitoMode = settings.incognitoMode,
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
            ) {
                // TOP BAR: `=` menu + `Dots <Model> ▾` + Bubble Pill + New Task icon
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { scope.launch { drawerState.open() } }
                    ) {
                        MenuTwoLineIcon()
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Model selector ("Dots Flash ▾" matching 2026 "Gemini Flash ▾")
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .clickable {
                                if (providers.isEmpty()) onOpenSettings(true)
                                else showModelSwitcherSheet = true
                            }
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = buildAnnotatedString {
                                withStyle(SpanStyle(color = Gemini2026Colors.TextPrimary, fontWeight = FontWeight.Medium)) {
                                    append("Dots ")
                                }
                                withStyle(SpanStyle(color = Gemini2026Colors.TextSecondary, fontWeight = FontWeight.Normal)) {
                                    append(activeProvider?.displayModelShort ?: "Настроить ИИ")
                                }
                            },
                            fontSize = 18.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("▾", color = Gemini2026Colors.TextSecondary, fontSize = 14.sp)
                    }

                    // Quick Floating Circle Toggle Pill
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(20.dp))
                            .background(
                                if (isOverlayShowing) Gemini2026Colors.LiveButtonContainer
                                else Gemini2026Colors.PillSurface
                            )
                            .border(
                                1.dp,
                                if (isOverlayShowing) Gemini2026Colors.MicIconBlue
                                else Gemini2026Colors.CardBorder,
                                RoundedCornerShape(20.dp)
                            )
                            .clickable {
                                if (!perms.overlayEnabled) {
                                    OemCompatibilityHelper.openOverlayPermissionSettings(context)
                                } else {
                                    onToggleFloatingBubble(!isOverlayShowing, false)
                                }
                            }
                            .padding(horizontal = 11.dp, vertical = 6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isOverlayShowing) Gemini2026Colors.SuccessMint
                                    else Gemini2026Colors.TextMuted
                                )
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Кружок",
                            color = Gemini2026Colors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Top-right Settings / New Task buttons
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable { agentController.startNewSessionView() }
                    ) {
                        NewTaskDashedIcon()
                    }
                }

                // BODY AREA
                val currentSession = agentUi.currentSession
                if (currentSession == null) {
                    // 2026 GEMINI HERO GREETING STATE
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp)
                    ) {
                        GeminiSparkleLogo(
                            size = 46.dp,
                            animateSpin = isListening
                        )
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = if (settings.incognitoMode) "Приватный режим" else "Когда скажешь",
                            color = Gemini2026Colors.TextPrimary,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Normal,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "Напишите или скажите задачу — я сам нажму кнопки, введу текст и выполню её в фоне",
                            color = Gemini2026Colors.TextSecondary,
                            fontSize = 14.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 20.sp,
                        )

                        Spacer(modifier = Modifier.height(22.dp))

                        // Onboarding / Quick-Setup Card if needed
                        if (activeProvider == null || !perms.readyForAutonomousControl) {
                            Column(
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(Gemini2026Colors.CardSurface.copy(alpha = 0.90f))
                                    .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(24.dp))
                                    .padding(16.dp)
                            ) {
                                Text(
                                    text = "Быстрый старт (${perms.oemSkin.displayTitle})",
                                    color = Gemini2026Colors.TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )

                                if (activeProvider == null) {
                                    SetupStepButton(
                                        done = false,
                                        label = "1. Добавить провайдера ИИ (автоподхват моделей)",
                                        onClick = { onOpenSettings(true) }
                                    )
                                } else {
                                    SetupStepButton(
                                        done = true,
                                        label = "1. ИИ подключён: ${activeProvider.name} (${activeProvider.displayModelShort})",
                                        onClick = { onOpenSettings(false) }
                                    )
                                }

                                SetupStepButton(
                                    done = perms.accessibilityEnabled,
                                    label = if (perms.accessibilityEnabled) "2. Специальные возможности включены"
                                    else "2. Включить управление экраном (Спец. возможности)",
                                    onClick = { onOpenSettings(false) }
                                )

                                SetupStepButton(
                                    done = perms.overlayEnabled,
                                    label = if (perms.overlayEnabled) "3. Кружок поверх других окон разрешён"
                                    else "3. Разрешить плавающий кружок поверх экрана",
                                    onClick = { OemCompatibilityHelper.openOverlayPermissionSettings(context) }
                                )
                            }
                        } else {
                            // Quick Action Pills when everything is ready!
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                QuickSuggestionPill("◎ Выйти на рабочий стол с кружком") {
                                    onToggleFloatingBubble(true, true)
                                }
                                QuickSuggestionPill("Открой Настройки и включи Wi-Fi") {
                                    promptInput = "Открой Настройки и проверь Wi-Fi"
                                }
                                QuickSuggestionPill("Открой YouTube и найди музыку для фокуса") {
                                    promptInput = "Открой YouTube и найди lo-fi музыку для работы"
                                }
                                QuickSuggestionPill("⚙ Настройки и модели") {
                                    onOpenSettings(false)
                                }
                            }
                        }
                    }
                } else {
                    // ACTIVE / HISTORICAL MULTI-TURN CHAT TIMELINE (all messages stay in this same chat!)
                    val chatListState = rememberLazyListState()
                    val turns = currentSession.turns
                    val totalScrollTrigger = remember(
                        turns.size,
                        currentSession.activeTurn.steps.size,
                        currentSession.activeTurn.assistantSummary,
                        agentUi.runState,
                    ) {
                        turns.sumOf { 2 + it.steps.size } + (if (agentUi.runState.isBusy) 1 else 0)
                    }

                    LaunchedEffect(currentSession.id, totalScrollTrigger) {
                        val count = chatListState.layoutInfo.totalItemsCount
                        if (count > 0) {
                            chatListState.animateScrollToItem(count - 1)
                        }
                    }

                    LazyColumn(
                        state = chatListState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) {
                        turns.forEachIndexed { turnIdx, turn ->
                            val isLastTurn = turnIdx == turns.lastIndex

                            // User Message Bubble in this chat
                            item(key = "user_${turn.id}") {
                                Row(
                                    horizontalArrangement = Arrangement.End,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = if (turnIdx > 0) 6.dp else 0.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(
                                                RoundedCornerShape(
                                                    topStart = 22.dp,
                                                    topEnd = 6.dp,
                                                    bottomStart = 22.dp,
                                                    bottomEnd = 22.dp
                                                )
                                            )
                                            .background(Color(0xFF232631))
                                            .padding(horizontal = 16.dp, vertical = 12.dp)
                                    ) {
                                        Text(
                                            text = turn.userMessage,
                                            color = Gemini2026Colors.TextPrimary,
                                            fontSize = 15.sp,
                                        )
                                    }
                                }
                            }

                            // Step-by-step cards for this turn
                            items(
                                items = turn.steps,
                                key = { s -> "step_${turn.id}_${s.stepNumber}_${s.timestampMs}" }
                            ) { step ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Gemini2026Colors.CardSurface.copy(alpha = 0.88f))
                                        .border(
                                            1.dp,
                                            if (step.isError) Gemini2026Colors.DangerStop.copy(alpha = 0.5f)
                                            else Gemini2026Colors.CardBorder,
                                            RoundedCornerShape(18.dp)
                                        )
                                        .padding(13.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = "ШАГ ${step.stepNumber}",
                                            color = Gemini2026Colors.MicIconBlue,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = step.actionLabel,
                                            color = Gemini2026Colors.TextPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    if (step.thought.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = step.thought,
                                            color = Gemini2026Colors.TextSecondary,
                                            fontSize = 13.sp,
                                        )
                                    }
                                }
                            }

                            // Live Progress Banner while the latest turn is actively running
                            if (isLastTurn && agentUi.runState.isBusy) {
                                item(key = "busy_${turn.id}") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(Gemini2026Colors.LiveButtonContainer.copy(alpha = 0.65f))
                                            .border(1.dp, Gemini2026Colors.MicIconBlue, RoundedCornerShape(22.dp))
                                            .padding(14.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            GeminiSparkleLogo(size = 22.dp, animateSpin = true)
                                            Spacer(modifier = Modifier.width(10.dp))
                                            Text(
                                                text = agentUi.liveStatusLine,
                                                color = Color.White,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(10.dp))
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Color.White.copy(alpha = 0.14f))
                                                    .clickable {
                                                        if (perms.overlayEnabled) {
                                                            onToggleFloatingBubble(true, true)
                                                        } else {
                                                            goToHomeDesktop()
                                                        }
                                                    }
                                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                                            ) {
                                                Text(
                                                    text = "↗ Свернуть на рабочий стол",
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                )
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(14.dp))
                                                    .background(Gemini2026Colors.DangerStop)
                                                    .clickable { agentController.stopTask() }
                                                    .padding(horizontal = 12.dp, vertical = 7.dp)
                                            ) {
                                                Text(
                                                    text = "■ Стоп",
                                                    color = Color.White,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            // Turn Summary / Question Card
                            val effectiveTurnState = if (isLastTurn) agentUi.runState else turn.state
                            if (turn.assistantSummary.isNotBlank() ||
                                (isLastTurn && effectiveTurnState == AgentRunState.PAUSED_FOR_USER) ||
                                turn.pendingQuestion.isNotBlank()
                            ) {
                                item(key = "summary_${turn.id}") {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(22.dp))
                                            .background(Gemini2026Colors.PillSurface)
                                            .border(
                                                1.dp,
                                                when (effectiveTurnState) {
                                                    AgentRunState.ERROR -> Gemini2026Colors.SparkleCoral
                                                    AgentRunState.PAUSED_FOR_USER -> Gemini2026Colors.SparkleGold
                                                    else -> Gemini2026Colors.SuccessMint.copy(alpha = 0.6f)
                                                },
                                                RoundedCornerShape(22.dp)
                                            )
                                            .padding(16.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            GeminiSparkleLogo(size = 20.dp)
                                            Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = when (effectiveTurnState) {
                                                    AgentRunState.PAUSED_FOR_USER -> "Вопрос от агента"
                                                    AgentRunState.ERROR -> "Не удалось завершить"
                                                    AgentRunState.STOPPED -> "Остановлено"
                                                    else -> "Готово"
                                                },
                                                color = Gemini2026Colors.TextPrimary,
                                                fontWeight = FontWeight.SemiBold,
                                                fontSize = 15.sp,
                                            )
                                        }
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = if (effectiveTurnState == AgentRunState.PAUSED_FOR_USER) {
                                                turn.pendingQuestion.ifBlank { currentSession.pendingQuestion }
                                            } else {
                                                turn.assistantSummary
                                            },
                                            color = Gemini2026Colors.TextPrimary,
                                            fontSize = 14.sp,
                                            lineHeight = 20.sp,
                                        )
                                        if (isLastTurn &&
                                            (effectiveTurnState == AgentRunState.ERROR ||
                                                effectiveTurnState == AgentRunState.STOPPED) &&
                                            !agentUi.runState.isBusy
                                        ) {
                                            Spacer(modifier = Modifier.height(12.dp))
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(16.dp))
                                                        .background(Gemini2026Colors.LiveButtonActive)
                                                        .clickable { agentController.retryLastTurn() }
                                                        .padding(horizontal = 14.dp, vertical = 8.dp)
                                                ) {
                                                    Text(
                                                        text = "↻ Повторить шаг",
                                                        color = Color.White,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                if (!voiceError.isNullOrBlank()) {
                    Text(
                        text = voiceError.orEmpty(),
                        color = Gemini2026Colors.SparkleCoral,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
                    )
                }

                // BOTTOM 2026 GEMINI COMPOSER PILL
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Gemini2026ComposerPill(
                        value = promptInput,
                        onValueChange = { promptInput = it },
                        placeholder = if (agentUi.runState == AgentRunState.PAUSED_FOR_USER) {
                            "Ответьте агенту…"
                        } else {
                            "Поручите задачу Dots AI"
                        },
                        isListening = isListening,
                        isBusy = agentUi.runState.isBusy,
                        onPlusClick = { showPlusToolsSheet = true },
                        onTuneClick = { onOpenSettings(false) },
                        onMicClick = {
                            if (isListening) {
                                agentController.voiceController.stopListening()
                            } else if (onRequestMicPermissionIfNeeded()) {
                                agentController.voiceController.startListening(
                                    localeTag = settings.voiceLocale,
                                    onFinalResult = { spoken ->
                                        promptInput = spoken
                                        if (settings.autoSubmitVoice && spoken.isNotBlank()) {
                                            val cmd = spoken
                                            promptInput = ""
                                            agentController.submitTask(cmd, fromOverlay = false)
                                        }
                                    }
                                )
                            }
                        },
                        onSubmitOrStopClick = {
                            val clean = promptInput.trim()
                            if (clean.isNotEmpty()) {
                                promptInput = ""
                                agentController.submitTask(clean, fromOverlay = false)
                            } else if (agentUi.runState.isBusy) {
                                agentController.stopTask()
                            } else if (onRequestMicPermissionIfNeeded()) {
                                agentController.voiceController.startListening(
                                    localeTag = settings.voiceLocale,
                                    onFinalResult = { spoken ->
                                        if (spoken.isNotBlank()) {
                                            agentController.submitTask(spoken, fromOverlay = false)
                                        }
                                    }
                                )
                            }
                        }
                    )
                }
            }
        }
    }

    // MAY 2026 GEMINI "+" TOOLS BOTTOM SHEET
    if (showPlusToolsSheet) {
        ModalBottomSheet(
            onDismissRequest = { showPlusToolsSheet = false },
            containerColor = Gemini2026Colors.BgSheet,
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Top 3 Rounded Square Cards (matching Photos / Camera / Files in May 2026 Gemini UI!)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    PlusSquareTile(
                        icon = "◎",
                        title = "Кружок",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlusToolsSheet = false
                            if (!perms.overlayEnabled) {
                                OemCompatibilityHelper.openOverlayPermissionSettings(context)
                            } else {
                                onToggleFloatingBubble(true, true)
                            }
                        }
                    )
                    PlusSquareTile(
                        icon = "❖",
                        title = "Провайдеры",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlusToolsSheet = false
                            onOpenSettings(providers.isEmpty())
                        }
                    )
                    PlusSquareTile(
                        icon = "🛡",
                        title = "Разрешения",
                        modifier = Modifier.weight(1f),
                        onClick = {
                            showPlusToolsSheet = false
                            onOpenSettings(false)
                        }
                    )
                }

                SheetFeatureRow(
                    icon = "👁",
                    title = "Зрение экрана (Vision)",
                    subtitle = "Режим: ${settings.visionMode.title}",
                    badge = "2026",
                    onClick = {
                        val next = when (settings.visionMode) {
                            VisionMode.AUTO -> VisionMode.ALWAYS
                            VisionMode.ALWAYS -> VisionMode.TREE_ONLY
                            VisionMode.TREE_ONLY -> VisionMode.AUTO
                        }
                        scope.launch { repository.updateSettings { it.copy(visionMode = next) } }
                    }
                )

                SheetFeatureRow(
                    icon = "⚙",
                    title = "Все настройки и автоподхват моделей",
                    subtitle = "Ключи API, URL сервера, лимит шагов и скорость",
                    badge = null,
                    onClick = {
                        showPlusToolsSheet = false
                        onOpenSettings(false)
                    }
                )

                // Exact May 2026 "Personal Intelligence / Incognito" toggle row at bottom of sheet
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                ) {
                    Text("✦", color = Gemini2026Colors.MicIconBlue, fontSize = 20.sp)
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Приватный режим",
                            color = Gemini2026Colors.TextPrimary,
                            fontSize = 16.sp,
                        )
                        Text(
                            text = "Не сохранять историю поручений на устройстве",
                            color = Gemini2026Colors.TextSecondary,
                            fontSize = 13.sp,
                        )
                    }
                    Switch(
                        checked = settings.incognitoMode,
                        onCheckedChange = { v ->
                            scope.launch { repository.updateSettings { it.copy(incognitoMode = v) } }
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = Color.White,
                        )
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    // QUICK TOP-BAR MODEL & PROVIDER SWITCHER SHEET
    if (showModelSwitcherSheet) {
        ModalBottomSheet(
            onDismissRequest = { showModelSwitcherSheet = false },
            containerColor = Gemini2026Colors.BgSheet,
            shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 18.dp, vertical = 8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Выбор провайдера и модели",
                        color = Gemini2026Colors.TextPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = "+ Добавить",
                        color = Gemini2026Colors.MicIconBlue,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clickable {
                                showModelSwitcherSheet = false
                                onOpenSettings(true)
                            }
                            .padding(8.dp)
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.height(340.dp)
                ) {
                    providers.forEach { prov ->
                        item(key = "header_${prov.id}") {
                            Text(
                                text = prov.name.uppercase(),
                                color = Gemini2026Colors.MicIconBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                            )
                        }
                        val modelItems = if (prov.cachedModels.isNotEmpty()) {
                            prov.cachedModels.take(30)
                        } else if (prov.selectedModel.isNotBlank()) {
                            listOf(com.dotsagent.ai.model.ModelInfo(prov.selectedModel))
                        } else emptyList()

                        items(modelItems, key = { "${prov.id}_${it.id}" }) { m ->
                            val isSelected = activeProvider?.id == prov.id && prov.selectedModel == m.id
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(
                                        if (isSelected) Gemini2026Colors.LiveButtonContainer
                                        else Gemini2026Colors.CardSurface
                                    )
                                    .clickable {
                                        scope.launch {
                                            repository.selectProviderAndModel(prov.id, m.id)
                                            showModelSwitcherSheet = false
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = m.id,
                                    color = Gemini2026Colors.TextPrimary,
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (m.supportsVision) {
                                    Text(
                                        text = "👁",
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp)
                                    )
                                }
                                if (isSelected) {
                                    Text("✓", color = Gemini2026Colors.SuccessMint, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerMenuItem(
    icon: String,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Text(text = icon, color = Gemini2026Colors.TextPrimary, fontSize = 17.sp)
        Spacer(modifier = Modifier.width(16.dp))
        Text(
            text = label,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 15.sp,
        )
    }
}

@Composable
private fun SetupStepButton(
    done: Boolean,
    label: String,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(
                if (done) Gemini2026Colors.PillSurface
                else Gemini2026Colors.LiveButtonContainer.copy(alpha = 0.72f)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Text(
            text = if (done) "✓" else "→",
            color = if (done) Gemini2026Colors.SuccessMint else Color.White,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = label,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun QuickSuggestionPill(
    label: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Gemini2026Colors.PillSurface.copy(alpha = 0.88f))
            .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 13.sp,
        )
    }
}

@Composable
private fun PlusSquareTile(
    icon: String,
    title: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier
            .height(92.dp)
            .clip(RoundedCornerShape(26.dp))
            .background(Color(0xFF0B0C10))
            .border(1.dp, Gemini2026Colors.CardBorder, RoundedCornerShape(26.dp))
            .clickable(onClick = onClick)
            .padding(10.dp)
    ) {
        Text(text = icon, color = Gemini2026Colors.TextPrimary, fontSize = 22.sp)
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = title,
            color = Gemini2026Colors.TextPrimary,
            fontSize = 13.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun SheetFeatureRow(
    icon: String,
    title: String,
    subtitle: String,
    badge: String?,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 4.dp)
    ) {
        Text(text = icon, color = Gemini2026Colors.TextPrimary, fontSize = 20.sp)
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, color = Gemini2026Colors.TextPrimary, fontSize = 16.sp)
            Text(text = subtitle, color = Gemini2026Colors.TextSecondary, fontSize = 13.sp)
        }
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Gemini2026Colors.CardBorder)
                    .padding(horizontal = 10.dp, vertical = 4.dp)
            ) {
                Text(text = badge, color = Gemini2026Colors.TextPrimary, fontSize = 12.sp)
            }
        }
    }
}
