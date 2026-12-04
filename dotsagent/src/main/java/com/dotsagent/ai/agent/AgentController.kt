package com.dotsagent.ai.agent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.model.AgentActionDecision
import com.dotsagent.ai.model.AgentRunState
import com.dotsagent.ai.model.AgentStepLog
import com.dotsagent.ai.model.ChatTurn
import com.dotsagent.ai.model.TaskSession
import com.dotsagent.ai.model.VisionMode
import com.dotsagent.ai.network.AiApiClient
import com.dotsagent.ai.service.AgentForegroundService
import com.dotsagent.ai.service.DotsAccessibilityService
import com.dotsagent.ai.service.VoiceInputController
import com.dotsagent.ai.util.AppLauncherHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AgentUiState(
    val runState: AgentRunState = AgentRunState.IDLE,
    val currentSession: TaskSession? = null,
    val liveStatusLine: String = "Готов к поручению",
    val currentStep: Int = 0,
    val maxSteps: Int = 25,
    val lastTouchPoint: Pair<Float, Float>? = null,
)

class AgentController(
    private val appContext: Context,
    private val repository: SettingsRepository,
    val voiceController: VoiceInputController,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null
    private var userReplyDeferred: CompletableDeferred<String>? = null

    var onCloakOverlay: ((Boolean) -> Unit)? = null
    var onCollapseOverlayForExecution: (() -> Unit)? = null
    var onMinimizeMainAppForExecution: (() -> Unit)? = null

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    fun startNewSessionView() {
        if (_uiState.value.runState.isBusy) return
        _uiState.update {
            it.copy(
                runState = AgentRunState.IDLE,
                currentSession = null,
                liveStatusLine = "Готов к поручению",
                currentStep = 0,
            )
        }
    }

    fun loadHistoricalSession(session: TaskSession) {
        if (_uiState.value.runState.isBusy) return
        _uiState.update {
            it.copy(
                runState = session.state,
                currentSession = session,
                liveStatusLine = session.finalSummary.ifBlank { session.userGoal },
                currentStep = session.steps.size,
            )
        }
    }

    fun submitTask(goalText: String, fromOverlay: Boolean = false) {
        val cleanGoal = goalText.trim()
        if (cleanGoal.isBlank()) return

        // If waiting for user answer in ask_user state, treat input as answer inside the SAME turn!
        val waiting = userReplyDeferred
        if (_uiState.value.runState == AgentRunState.PAUSED_FOR_USER && waiting != null && !waiting.isCompleted) {
            waiting.complete(cleanGoal)
            return
        }

        // Capture any currently open chat BEFORE stopping previous job so 2nd+ messages stay in the SAME chat!
        val existingChat = _uiState.value.currentSession
        stopTaskInternal(updateUi = false)

        val provider = repository.getActiveProvider()
        if (provider == null || provider.selectedModel.isBlank()) {
            val errMsg = "Сначала добавьте ИИ-провайдера и выберите модель в Настройках."
            val errTurn = ChatTurn(
                userMessage = cleanGoal,
                assistantSummary = errMsg,
                state = AgentRunState.ERROR,
            )
            val errSession = existingChat?.appendTurn(errTurn) ?: TaskSession(
                userGoal = cleanGoal,
                providerModelLabel = "Не настроен провайдер",
                state = AgentRunState.ERROR,
                finalSummary = errMsg,
                turns = listOf(errTurn),
            )
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    currentSession = errSession,
                    liveStatusLine = errMsg,
                )
            }
            return
        }

        val providerLabel = "${provider.name} • ${provider.displayModelShort}"
        val accService = DotsAccessibilityService.instance
        if (accService == null) {
            val errMsg = "Включите службу «Dots AI» в Специальных возможностях, чтобы агент мог нажимать на экран."
            val errTurn = ChatTurn(
                userMessage = cleanGoal,
                assistantSummary = errMsg,
                state = AgentRunState.ERROR,
            )
            val errSession = existingChat?.appendTurn(errTurn, providerLabel) ?: TaskSession(
                userGoal = cleanGoal,
                providerModelLabel = providerLabel,
                state = AgentRunState.ERROR,
                finalSummary = errMsg,
                turns = listOf(errTurn),
            )
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    currentSession = errSession,
                    liveStatusLine = errMsg,
                )
            }
            return
        }

        val settings = repository.settings.value
        val newTurn = ChatTurn(
            userMessage = cleanGoal,
            state = AgentRunState.THINKING,
        )

        // Stay in the SAME chat if one is already open; only start a new chat when existingChat == null!
        val targetSession = if (existingChat != null) {
            existingChat.appendTurn(newTurn, providerLabel)
        } else {
            TaskSession(
                userGoal = cleanGoal,
                providerModelLabel = providerLabel,
                state = AgentRunState.THINKING,
                turns = listOf(newTurn),
            )
        }

        _uiState.update {
            it.copy(
                runState = AgentRunState.THINKING,
                currentSession = targetSession,
                liveStatusLine = "Анализирую задачу…",
                currentStep = 0,
                maxSteps = settings.maxSteps,
            )
        }

        scope.launch {
            repository.saveSession(targetSession)
        }

        if (fromOverlay || settings.autoCollapseToBubbleOnStart) {
            onCollapseOverlayForExecution?.invoke()
        }

        AgentForegroundService.startOrUpdate(
            appContext,
            "Выполняю: ${cleanGoal.take(50)}"
        )

        activeJob = scope.launch {
            if (!fromOverlay) {
                onMinimizeMainAppForExecution?.invoke()
                delay(700L)
            }
            runAutonomousLoop(targetSession)
        }
    }

    fun retryLastTurn() {
        val existingChat = _uiState.value.currentSession ?: return
        if (_uiState.value.runState.isBusy) return
        val lastTurn = existingChat.turns.lastOrNull() ?: return
        val goal = lastTurn.userMessage.trim()
        if (goal.isBlank()) return

        stopTaskInternal(updateUi = false)

        val provider = repository.getActiveProvider() ?: return
        if (provider.selectedModel.isBlank()) return
        if (DotsAccessibilityService.instance == null) return

        val providerLabel = "${provider.name} • ${provider.displayModelShort}"
        val settings = repository.settings.value

        val resetSession = existingChat.updateLastTurn {
            it.copy(
                steps = emptyList(),
                assistantSummary = "",
                pendingQuestion = "",
                state = AgentRunState.THINKING,
            )
        }.copy(providerModelLabel = providerLabel)

        _uiState.update {
            it.copy(
                runState = AgentRunState.THINKING,
                currentSession = resetSession,
                liveStatusLine = "Повторяю выполнение…",
                currentStep = 0,
                maxSteps = settings.maxSteps,
            )
        }

        scope.launch { repository.saveSession(resetSession) }
        if (settings.autoCollapseToBubbleOnStart) {
            onCollapseOverlayForExecution?.invoke()
        }
        AgentForegroundService.startOrUpdate(appContext, "Выполняю: ${goal.take(50)}")

        activeJob = scope.launch {
            onMinimizeMainAppForExecution?.invoke()
            delay(700L)
            runAutonomousLoop(resetSession)
        }
    }

    fun stopTask(reason: String = "Остановлено пользователем") {
        stopTaskInternal(updateUi = true, reason = reason)
    }

    private fun stopTaskInternal(updateUi: Boolean, reason: String = "Остановлено") {
        userReplyDeferred?.cancel()
        userReplyDeferred = null
        activeJob?.cancel()
        activeJob = null
        onCloakOverlay?.invoke(false)

        if (updateUi) {
            val cur = _uiState.value.currentSession
            val updatedSession = cur?.updateLastTurn { last ->
                last.copy(
                    state = AgentRunState.STOPPED,
                    assistantSummary = reason,
                )
            }
            _uiState.update {
                it.copy(
                    runState = AgentRunState.STOPPED,
                    currentSession = updatedSession,
                    liveStatusLine = reason,
                    lastTouchPoint = null,
                )
            }
            if (updatedSession != null) {
                scope.launch { repository.saveSession(updatedSession) }
            }
            AgentForegroundService.updateIdleOrStop(appContext)
        }
    }

    private suspend fun runAutonomousLoop(startSession: TaskSession) {
        var session = startSession
        val recentActionFingerprints = mutableListOf<String>()
        var extraUserContext = ""

        try {
            val installedAppsSample = runCatching {
                AppLauncherHelper.listLaunchableApps(appContext)
                    .joinToString(", ") { it.label }
                    .take(900)
            }.getOrDefault("")

            val maxSteps = repository.settings.value.maxSteps

            for (step in 1..maxSteps) {
                val acc = DotsAccessibilityService.instance
                    ?: throw IllegalStateException("Служба Специальных возможностей отключилась")
                val provider = repository.getActiveProvider()
                    ?: throw IllegalStateException("Провайдер ИИ не найден")
                val settings = repository.settings.value

                _uiState.update {
                    it.copy(
                        runState = AgentRunState.THINKING,
                        currentStep = step,
                        maxSteps = maxSteps,
                        liveStatusLine = "Шаг $step/$maxSteps • Смотрю на экран…",
                    )
                }
                AgentForegroundService.startOrUpdate(
                    appContext,
                    "Шаг $step/$maxSteps • Читаю экран…"
                )

                val modelVision = provider.activeModelInfo?.supportsVision
                    ?: AiApiClient.inferVisionSupport(provider.selectedModel, null)

                // Temporarily cloak floating overlay so screenshot & UI tree see 100% clean underlying app
                onCloakOverlay?.invoke(true)
                delay(115L)
                val snapshot = try {
                    val quickTree = acc.captureScreenSnapshot(includeScreenshot = false)
                    val isGameOrCanvas = quickTree.elements.size < 5 &&
                        quickTree.packageName != appContext.packageName
                    val wantScreenshot = when (settings.visionMode) {
                        VisionMode.ALWAYS -> true
                        VisionMode.TREE_ONLY -> false
                        VisionMode.AUTO -> modelVision || isGameOrCanvas
                    }
                    if (wantScreenshot) {
                        acc.captureScreenSnapshot(includeScreenshot = true)
                    } else {
                        quickTree
                    }
                } finally {
                    onCloakOverlay?.invoke(false)
                }

                val loopWarning = if (recentActionFingerprints.size >= 2 &&
                    recentActionFingerprints.takeLast(2).distinct().size == 1
                ) {
                    "\nВНИМАНИЕ: Предыдущее действие повторилось дважды! Если экран не изменился, выбери другой элемент, прокрути экран (scroll), используй координаты tap_xy или открой приложение через open_app."
                } else {
                    ""
                }

                val currentTurn = session.activeTurn
                val earlierTurns = session.turns.dropLast(1)

                val userPrompt = buildStepUserPrompt(
                    goal = currentTurn.userMessage,
                    earlierTurns = earlierTurns,
                    step = step,
                    maxSteps = maxSteps,
                    foregroundPkg = snapshot.packageName,
                    elementsText = snapshot.elements.joinToString("\n") {
                        it.toPromptLine(snapshot.screenWidth, snapshot.screenHeight)
                    }.ifBlank {
                        "(Текстовых узлов нет — скорее всего открыта 3D/2D ИГРА или графический холст! Ориентируйся по СКРИНШОТУ и жёлтой координатной линейке 100..900 по краям 0..1000, используй tap_xy и swipe!)"
                    },
                    previousSteps = currentTurn.steps.takeLast(8),
                    installedAppsHint = if (step <= 2) installedAppsSample else "",
                    extraUserContext = extraUserContext,
                    loopWarning = loopWarning,
                )

                _uiState.update {
                    it.copy(liveStatusLine = "Шаг $step/$maxSteps • Думает ${provider.displayModelShort}…")
                }

                val decision = AiApiClient.requestNextAction(
                    provider = provider,
                    systemPrompt = SYSTEM_AGENT_PROMPT,
                    userPrompt = userPrompt,
                    screenshotBase64Jpeg = snapshot.screenshotBase64Jpeg,
                ).getOrElse { err ->
                    throw IllegalStateException(AiApiClient.humanizeThrowable(err))
                }

                // Handle completion
                if (decision.action == "done" || decision.action == "finish" || decision.action == "complete") {
                    val doneText = decision.summary.ifBlank {
                        decision.statusText.ifBlank { "Поручение выполнено!" }
                    }
                    val finalStep = AgentStepLog(
                        stepNumber = step,
                        statusText = "Готово",
                        thought = decision.thought,
                        actionLabel = "Завершено: $doneText",
                    )
                    session = session.updateLastTurn { turn ->
                        turn.copy(
                            state = AgentRunState.COMPLETED,
                            assistantSummary = doneText,
                            steps = turn.steps + finalStep,
                        )
                    }
                    repository.saveSession(session)
                    _uiState.update {
                        it.copy(
                            runState = AgentRunState.COMPLETED,
                            currentSession = session,
                            liveStatusLine = doneText,
                            lastTouchPoint = null,
                        )
                    }
                    voiceController.speakIfEnabled(settings.ttsVoiceReply, doneText)
                    AgentForegroundService.updateIdleOrStop(appContext)
                    return
                }

                // Handle ask_user pause (for confirmations, 2FA, ambiguity)
                if (decision.action == "ask_user") {
                    val question = decision.summary.ifBlank {
                        decision.statusText.ifBlank { "Уточните, пожалуйста, дальнейшее действие" }
                    }
                    val askLog = AgentStepLog(
                        stepNumber = step,
                        statusText = "Жду ответа",
                        thought = decision.thought,
                        actionLabel = "Вопрос: $question",
                    )
                    session = session.updateLastTurn { turn ->
                        turn.copy(
                            state = AgentRunState.PAUSED_FOR_USER,
                            pendingQuestion = question,
                            steps = turn.steps + askLog,
                        )
                    }
                    repository.saveSession(session)
                    _uiState.update {
                        it.copy(
                            runState = AgentRunState.PAUSED_FOR_USER,
                            currentSession = session,
                            liveStatusLine = question,
                        )
                    }
                    voiceController.speakIfEnabled(settings.ttsVoiceReply, question)
                    AgentForegroundService.startOrUpdate(appContext, "Жду вашего ответа: $question")

                    val deferred = CompletableDeferred<String>()
                    userReplyDeferred = deferred
                    val reply = deferred.await()
                    userReplyDeferred = null
                    extraUserContext += "\nОтвет пользователя на шаг $step: $reply"
                    val replyStep = AgentStepLog(
                        stepNumber = step,
                        statusText = "Ответ получен",
                        thought = "Пользователь ответил: $reply",
                        actionLabel = "Вы ответили: $reply",
                    )
                    session = session.updateLastTurn { turn ->
                        turn.copy(
                            state = AgentRunState.THINKING,
                            pendingQuestion = "",
                            steps = turn.steps + replyStep,
                        )
                    }
                    _uiState.update { it.copy(currentSession = session, runState = AgentRunState.THINKING) }
                    continue
                }

                // Execute action on screen
                _uiState.update {
                    it.copy(
                        runState = AgentRunState.ACTING,
                        liveStatusLine = "Шаг $step • ${decision.statusText}",
                    )
                }
                AgentForegroundService.startOrUpdate(
                    appContext,
                    "Шаг $step • ${decision.statusText}"
                )

                val actionDescription = executeDecision(
                    acc = acc,
                    d = decision,
                    foregroundPkg = snapshot.packageName,
                    showRipple = settings.showTouchRipple,
                )
                val fingerprint = "${decision.action}:${decision.elementId}:${decision.x},${decision.y}:${decision.text}:${decision.appName}"
                recentActionFingerprints.add(fingerprint)

                val stepLog = AgentStepLog(
                    stepNumber = step,
                    statusText = decision.statusText,
                    thought = decision.thought,
                    actionLabel = actionDescription,
                )
                session = session.updateLastTurn { turn ->
                    turn.copy(steps = turn.steps + stepLog)
                }
                _uiState.update { it.copy(currentSession = session) }

                val settleWait = if (decision.action == "wait") {
                    decision.waitMs
                } else {
                    settings.stepDelayMs
                }
                delay(settleWait)
                _uiState.update { it.copy(lastTouchPoint = null) }
            }

            // Reached maxSteps
            val limitMsg = "Достигнут лимит в $maxSteps шагов. Проверьте результат или продолжите задачу в этом же чате."
            session = session.updateLastTurn { turn ->
                turn.copy(
                    state = AgentRunState.COMPLETED,
                    assistantSummary = limitMsg,
                )
            }
            repository.saveSession(session)
            _uiState.update {
                it.copy(
                    runState = AgentRunState.COMPLETED,
                    currentSession = session,
                    liveStatusLine = limitMsg,
                )
            }
            AgentForegroundService.updateIdleOrStop(appContext)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Throwable) {
            val msg = AiApiClient.humanizeThrowable(e)
            // Single clean error summary — no duplicate red step card!
            session = session.updateLastTurn { turn ->
                turn.copy(
                    state = AgentRunState.ERROR,
                    assistantSummary = msg,
                )
            }
            repository.saveSession(session)
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    currentSession = session,
                    liveStatusLine = msg,
                    lastTouchPoint = null,
                )
            }
            AgentForegroundService.updateIdleOrStop(appContext)
        }
    }

    private suspend fun executeDecision(
        acc: DotsAccessibilityService,
        d: AgentActionDecision,
        foregroundPkg: String,
        showRipple: Boolean,
    ): String {
        return when (d.action) {
            "open_app" -> {
                val res = AppLauncherHelper.launchAppByNameOrPackage(
                    context = appContext,
                    query = d.appName,
                    currentForegroundPackage = foregroundPkg,
                )
                res.fold(
                    onSuccess = { "Открыто приложение «${it.label}»" },
                    onFailure = {
                        acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                        "Не найдено «${d.appName}», перехожу на главный экран"
                    }
                )
            }

            "tap_element", "click", "tap" -> {
                val pt = if (d.elementId > 0) {
                    acc.resolveElementCenter(d.elementId)
                } else if (d.x >= 0 && d.y >= 0) {
                    acc.resolveNormalizedPoint(d.x, d.y)
                } else null

                if (showRipple && pt != null) {
                    _uiState.update { it.copy(lastTouchPoint = pt) }
                }

                onCloakOverlay?.invoke(true)
                val ok = try {
                    delay(50L)
                    if (d.elementId > 0) {
                        acc.tapElement(d.elementId)
                    } else if (d.x >= 0 && d.y >= 0) {
                        acc.tapNormalized(d.x, d.y)
                    } else false
                } finally {
                    onCloakOverlay?.invoke(false)
                }
                if (d.elementId > 0) {
                    "Нажатие на элемент [${d.elementId}]" + if (!ok) " (попытка)" else ""
                } else {
                    "Нажатие в точку (${d.x}, ${d.y})"
                }
            }

            "tap_xy" -> {
                val pt = acc.resolveNormalizedPoint(d.x.coerceAtLeast(0), d.y.coerceAtLeast(0))
                if (showRipple) _uiState.update { it.copy(lastTouchPoint = pt) }
                onCloakOverlay?.invoke(true)
                try {
                    delay(50L)
                    acc.tapNormalized(d.x.coerceAtLeast(0), d.y.coerceAtLeast(0))
                } finally {
                    onCloakOverlay?.invoke(false)
                }
                "Нажатие по координатам (${d.x}, ${d.y})"
            }

            "long_press" -> {
                onCloakOverlay?.invoke(true)
                try {
                    delay(50L)
                    acc.longPressElementOrNormalized(d.elementId, d.x, d.y)
                } finally {
                    onCloakOverlay?.invoke(false)
                }
                "Долгое нажатие" + if (d.elementId > 0) " [${d.elementId}]" else " (${d.x}, ${d.y})"
            }

            "type_text", "input_text", "type" -> {
                onCloakOverlay?.invoke(true)
                val ok = try {
                    delay(50L)
                    acc.typeTextIntoField(
                        elementId = d.elementId,
                        text = d.text,
                        clearFirst = d.clearFirst,
                        pressEnter = d.pressEnter,
                    )
                } finally {
                    onCloakOverlay?.invoke(false)
                }
                "Ввод текста «${d.text.take(40)}»" +
                    (if (d.pressEnter) " + Enter" else "") +
                    (if (!ok) " (ожидание фокуса)" else "")
            }

            "scroll" -> {
                onCloakOverlay?.invoke(true)
                try {
                    delay(50L)
                    acc.scrollDirection(d.direction)
                } finally {
                    onCloakOverlay?.invoke(false)
                }
                "Прокрутка экрана (${d.direction})"
            }

            "swipe" -> {
                onCloakOverlay?.invoke(true)
                try {
                    delay(50L)
                    acc.swipeNormalized(
                        d.x.coerceAtLeast(0),
                        d.y.coerceAtLeast(0),
                        d.x2.coerceAtLeast(0),
                        d.y2.coerceAtLeast(0),
                    )
                } finally {
                    onCloakOverlay?.invoke(false)
                }
                "Свайп (${d.x},${d.y}) → (${d.x2},${d.y2})"
            }

            "back" -> {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                "Системная кнопка «Назад»"
            }

            "home" -> {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                "Переход на главный экран"
            }

            "recents" -> {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS)
                "Недавние приложения"
            }

            "notifications" -> {
                acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
                "Шторка уведомлений"
            }

            else -> {
                "Ожидание (${d.waitMs} мс)"
            }
        }
    }

    private fun buildStepUserPrompt(
        goal: String,
        earlierTurns: List<ChatTurn>,
        step: Int,
        maxSteps: Int,
        foregroundPkg: String,
        elementsText: String,
        previousSteps: List<AgentStepLog>,
        installedAppsHint: String,
        extraUserContext: String,
        loopWarning: String,
    ): String = buildString {
        if (earlierTurns.isNotEmpty()) {
            appendLine("ПРЕДЫДУЩИЕ СООБЩЕНИЯ В ЭТОМ ЖЕ ЧАТЕ:")
            earlierTurns.takeLast(6).forEachIndexed { idx, t ->
                appendLine("${idx + 1}) Пользователь: ${t.userMessage}")
                if (t.assistantSummary.isNotBlank()) {
                    appendLine("   Итог агента: ${t.assistantSummary}")
                }
            }
            appendLine()
        }

        appendLine("ТЕКУЩЕЕ НОВОЕ СООБЩЕНИЕ ПОЛЬЗОВАТЕЛЯ (продолжение этого же диалога): $goal")
        if (extraUserContext.isNotBlank()) {
            appendLine(extraUserContext.trim())
        }
        appendLine("ШАГ: $step из $maxSteps")
        appendLine("ТЕКУЩЕЕ ПРИЛОЖЕНИЕ (package): ${foregroundPkg.ifBlank { "неизвестно / рабочий стол" }}")

        if (installedAppsHint.isNotBlank()) {
            appendLine("УСТАНОВЛЕННЫЕ ПРИЛОЖЕНИЯ (можно открыть через open_app, если приложение ещё НЕ открыто): $installedAppsHint")
        }

        if (previousSteps.isNotEmpty()) {
            appendLine("\nШАГИ ВЫПОЛНЕНИЯ ТЕКУЩЕГО СООБЩЕНИЯ:")
            previousSteps.forEach { s ->
                appendLine("- Шаг ${s.stepNumber}: ${s.actionLabel} | мысль: ${s.thought.take(100)}")
            }
        }

        if (loopWarning.isNotBlank()) {
            appendLine(loopWarning)
        }

        appendLine("\nЭЛЕМЕНТЫ ТЕКУЩЕГО ЭКРАНА (координаты @(x,y) нормализованы 0..1000):")
        appendLine(elementsText)
        appendLine("\nВерни ТОЛЬКО один JSON-объект со следующим действием.")
    }

    companion object {
        private val SYSTEM_AGENT_PROMPT = """
Ты — автономный мобильный ИИ-агент Dots AI для Android (Samsung One UI и OnePlus OxygenOS).
Твоя задача — точно, аккуратно и безопасно выполнить поручение пользователя на экране смартфона.

ПРАВИЛА РАБОТЫ:
1. На каждом шаге анализируй текущее открытое приложение, список элементов экрана [1..N] и (если приложен) скриншот с пронумерованными метками.
2. ВАЖНО ПРО ПРОДОЛЖЕНИЕ ЧАТА: если нужное приложение или нужный диалог в мессенджере (Telegram, WhatsApp и т.д.) УЖЕ открыт на экране (видно переписку и поле ввода сообщения внизу), НЕ нажимай "back", НЕ вызывай "open_app" заново и НЕ открывай другой/второй чат в списке — вводи текст прямо в поле ввода текущего открытого чата и отправляй туда!
3. Действие "open_app" используй ТОЛЬКО тогда, когда нужное приложение сейчас ещё НЕ открыто на экране.
4. Чтобы нажать на элемент из списка [N], используй "tap_element" с "element_id": N.
5. РЕЖИМ ИГР (3D/2D игры вроде Drone Flames и любые приложения на холсте): В играх нет стандартных текстовых элементов в списке. Внимательно смотри на СКРИНШОТ и жёлтые деления координатной линейки (100..900 из 0..1000 по верхнему и левому краю)! Нажимай кнопки меню игры («Play», «Новый мир», строительство, улучшения, диалоги) через "tap_xy" с точными координатами "x" и "y" (0..1000), а камеру по карте/городу двигай через "swipe" ("x","y" -> "x2","y2"). Если нужная игра УЖЕ открыта на экране — НЕ вызывай "open_app"!
6. Чтобы ввести текст в поле ввода, используй "type_text" с ТОЧНЫМ "element_id" нижнего поля ввода сообщения (в мессенджерах не путай его со строкой «Поиск» сверху!), "text" (что напечатать) и "press_enter": false, если рядом есть отдельная кнопка отправки (на следующем шаге нажми кнопку отправки).
7. Чтобы пролистать список или переписку, используй "scroll" с "direction": "down" (ниже) или "up" (выше к старым сообщениям), либо "left"/"right".
8. БЕЗОПАСНОСТЬ: перед оплатой денег, переводом средств, удалением аккаунта или вводом пароля/кода 2FA ОБЯЗАТЕЛЬНО используй "ask_user" и спроси подтверждение у пользователя в поле "summary".
9. Как только текущее сообщение пользователя выполнено, сразу вызови "done" и кратко опиши итог на русском языке в поле "summary".

ФОРМАТ ОТВЕТА — СТРОГО ОДИН JSON-ОБЪЕКТ (без текста вокруг):
{
  "thought": "Краткое рассуждение на русском, что сейчас на экране и почему выбран этот шаг",
  "status_text": "Короткий статус 2-5 слов (например: Пишу в открытый чат / Ввожу сообщение)",
  "action": "open_app | tap_element | tap_xy | long_press | type_text | scroll | swipe | back | home | recents | notifications | wait | ask_user | done",
  "element_id": -1,
  "x": -1,
  "y": -1,
  "x2": -1,
  "y2": -1,
  "text": "",
  "clear_first": true,
  "press_enter": false,
  "direction": "down",
  "app_name": "",
  "wait_ms": 1500,
  "summary": ""
}
""".trimIndent()
    }
}
