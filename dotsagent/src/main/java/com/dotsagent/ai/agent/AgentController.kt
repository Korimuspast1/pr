package com.dotsagent.ai.agent

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.model.AgentActionDecision
import com.dotsagent.ai.model.AgentRunState
import com.dotsagent.ai.model.AgentStepLog
import com.dotsagent.ai.model.ChatTurn
import com.dotsagent.ai.model.ProviderConfig
import com.dotsagent.ai.model.TaskSession
import com.dotsagent.ai.model.VisionMode
import com.dotsagent.ai.network.AiApiClient
import com.dotsagent.ai.service.AgentForegroundService
import com.dotsagent.ai.service.DotsAccessibilityService
import com.dotsagent.ai.service.ScreenSnapshot
import com.dotsagent.ai.service.VoiceInputController
import com.dotsagent.ai.util.AppLauncherHelper
import kotlinx.coroutines.CancellationException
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
    val liveStatusLine: String = "Готов к выполнению задач",
    val pendingQuestion: String? = null,
    val lastError: String? = null,
)

class AgentController(
    private val appContext: Context,
    private val repository: SettingsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var activeJob: Job? = null

    val voiceController = VoiceInputController(appContext)

    var onCloakOverlay: ((Boolean) -> Unit)? = null
    var onCollapseOverlayForExecution: (() -> Unit)? = null
    var onMinimizeMainAppForExecution: (() -> Unit)? = null

    private val _uiState = MutableStateFlow(AgentUiState())
    val uiState: StateFlow<AgentUiState> = _uiState.asStateFlow()

    fun submitTask(goalText: String, fromOverlay: Boolean = false) {
        val cleanGoal = goalText.trim()
        if (cleanGoal.isEmpty()) return

        activeJob?.cancel()

        val provider = resolveActiveProvider()
        val existingChat = _uiState.value.currentSession

        val newTurn = ChatTurn(
            userMessage = cleanGoal,
            state = AgentRunState.THINKING,
        )

        val updatedSession = if (existingChat != null) {
            existingChat.appendTurn(newTurn).copy(
                providerModelLabel = provider?.let { "${it.name} • ${it.displayModelShort}" }
                    ?: existingChat.providerModelLabel
            )
        } else {
            TaskSession(
                userGoal = cleanGoal,
                providerModelLabel = provider?.let { "${it.name} • ${it.displayModelShort}" }
                    ?: "Провайдер не настроен",
                state = AgentRunState.THINKING,
                turns = listOf(newTurn),
            )
        }

        _uiState.update {
            it.copy(
                runState = AgentRunState.THINKING,
                currentSession = updatedSession,
                liveStatusLine = "Анализирую задачу…",
                pendingQuestion = null,
                lastError = null,
            )
        }

        if (fromOverlay) {
            onCollapseOverlayForExecution?.invoke()
        }

        activeJob = scope.launch {
            repository.saveSession(updatedSession)
            runAutonomousLoop(userGoal = cleanGoal, launchedFromOverlay = fromOverlay)
        }
    }

    fun retryLastTurn() {
        val session = _uiState.value.currentSession ?: return
        if (_uiState.value.runState.isBusy) return
        val lastTurn = session.turns.lastOrNull() ?: return
        val goalToRetry = lastTurn.userMessage.trim()
        if (goalToRetry.isEmpty()) return

        activeJob?.cancel()
        val provider = resolveActiveProvider()

        val resetSession = session.updateLastTurn {
            it.copy(
                steps = emptyList(),
                assistantSummary = "",
                state = AgentRunState.THINKING,
            )
        }.copy(
            providerModelLabel = provider?.let { "${it.name} • ${it.displayModelShort}" }
                ?: session.providerModelLabel
        )

        _uiState.update {
            it.copy(
                runState = AgentRunState.THINKING,
                currentSession = resetSession,
                liveStatusLine = "Повторяю выполнение…",
                pendingQuestion = null,
                lastError = null,
            )
        }

        activeJob = scope.launch {
            repository.saveSession(resetSession)
            runAutonomousLoop(userGoal = goalToRetry, launchedFromOverlay = false)
        }
    }

    fun resumeAfterUserConfirmation(extraInstruction: String = "") {
        val current = _uiState.value.currentSession ?: return
        if (_uiState.value.runState != AgentRunState.PAUSED_FOR_USER) return

        val baseGoal = current.activeTurn.userMessage
        val addendum = extraInstruction.trim()
        val updatedGoal = if (addendum.isNotBlank()) {
            "$baseGoal\nУточнение пользователя: $addendum"
        } else {
            baseGoal
        }

        val resumed = current.updateLastTurn {
            it.copy(
                userMessage = updatedGoal,
                state = AgentRunState.THINKING,
            )
        }

        _uiState.update {
            it.copy(
                runState = AgentRunState.THINKING,
                currentSession = resumed,
                liveStatusLine = "Продолжаю выполнение…",
                pendingQuestion = null,
                lastError = null,
            )
        }
        onCollapseOverlayForExecution?.invoke()

        activeJob?.cancel()
        activeJob = scope.launch {
            repository.saveSession(resumed)
            runAutonomousLoop(userGoal = updatedGoal, launchedFromOverlay = true)
        }
    }

    fun stopTask(reason: String = "Остановлено пользователем") {
        activeJob?.cancel()
        activeJob = null
        onCloakOverlay?.invoke(false)

        val current = _uiState.value.currentSession
        if (current != null) {
            val stopped = current.updateLastTurn {
                it.copy(
                    state = AgentRunState.STOPPED,
                    assistantSummary = reason,
                )
            }
            _uiState.update {
                it.copy(
                    runState = AgentRunState.STOPPED,
                    currentSession = stopped,
                    liveStatusLine = reason,
                    pendingQuestion = null,
                )
            }
            scope.launch { repository.saveSession(stopped) }
        } else {
            _uiState.update {
                it.copy(
                    runState = AgentRunState.IDLE,
                    liveStatusLine = "Готов к выполнению задач",
                    pendingQuestion = null,
                )
            }
        }
        AgentForegroundService.updateIdleOrStop(appContext)
    }

    fun loadHistoricalSession(session: TaskSession) {
        if (_uiState.value.runState.isBusy) return
        _uiState.update {
            it.copy(
                currentSession = session,
                runState = AgentRunState.IDLE,
                liveStatusLine = "Открыт диалог (${session.turns.size} сообщ.)",
                pendingQuestion = null,
                lastError = null,
            )
        }
    }

    fun startNewSessionView() {
        if (_uiState.value.runState.isBusy) return
        _uiState.update {
            it.copy(
                currentSession = null,
                runState = AgentRunState.IDLE,
                liveStatusLine = "Готов к выполнению задач",
                pendingQuestion = null,
                lastError = null,
            )
        }
    }

    private fun resolveActiveProvider(): ProviderConfig? {
        val list = repository.providers.value
        val activeId = repository.settings.value.activeProviderId
        return list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }

    private suspend fun runAutonomousLoop(userGoal: String, launchedFromOverlay: Boolean) {
        val provider = resolveActiveProvider()
        if (provider == null || provider.selectedModel.isBlank()) {
            failSession(
                "Сначала добавьте провайдера ИИ в Настройках: укажите API-ключ, модели подтянутся автоматически."
            )
            return
        }

        val a11y = DotsAccessibilityService.instance
        if (a11y == null) {
            failSession(
                "Включите спецвозможности для «Dots AI» (Настройки → Спецвозможности → Установленные сервисы → Dots AI), чтобы агент видел экран и нажимал кнопки."
            )
            return
        }

        val settings = repository.settings.value
        val maxSteps = settings.maxStepsPerTask.coerceIn(5, 60)

        AgentForegroundService.startOrUpdate(
            appContext,
            "Выполняю: ${userGoal.take(48)}"
        )

        // When user typed their task inside Dots AI (MainActivity) while a game/app (like Drone Flames)
        // was open underneath, smoothly step Dots AI into the background so Step 1 sees the real game/app!
        if (!launchedFromOverlay) {
            onMinimizeMainAppForExecution?.invoke()
            delay(720L)
        } else {
            delay(320L)
        }

        val installedAppsSummary = AppLauncherHelper.listLaunchableAppsSummary(appContext)
        val modelSupportsVision = provider.models
            .firstOrNull { it.id == provider.selectedModel }
            ?.supportsVision
            ?: AiApiClient.inferVisionSupport(provider.selectedModel, null)

        var stepNum = (_uiState.value.currentSession?.activeTurn?.steps?.size ?: 0) + 1

        try {
            while (stepNum <= maxSteps) {
                val service = DotsAccessibilityService.instance
                    ?: throw IllegalStateException("Сервис спецвозможностей был отключён во время работы")

                updateLiveState(AgentRunState.THINKING, "Шаг $stepNum: смотрю на экран…")

                // Cloak floating overlay briefly so screenshots & tree never see our own overlay
                onCloakOverlay?.invoke(true)
                delay(140L)

                // Probe tree first: if it's a game/canvas (< 5 UI nodes), force Vision screenshot unless explicitly OFF!
                val initialTree = service.captureScreenSnapshot(includeScreenshot = false)
                val isGameOrCanvasScreen = initialTree.elements.size < 5 &&
                    initialTree.foregroundPackage != appContext.packageName
                val shouldSendVision = when (settings.visionMode) {
                    VisionMode.ALWAYS -> true
                    VisionMode.OFF -> false
                    VisionMode.AUTO -> modelSupportsVision || isGameOrCanvasScreen
                }

                val snapshot = if (shouldSendVision) {
                    service.captureScreenSnapshot(includeScreenshot = true)
                } else {
                    initialTree
                }
                onCloakOverlay?.invoke(false)

                val currentSess = _uiState.value.currentSession
                val earlierTurns = currentSess?.turns?.dropLast(1).orEmpty()
                val currentTurnSteps = currentSess?.activeTurn?.steps.orEmpty()

                val userStepPrompt = buildStepUserPrompt(
                    goal = userGoal,
                    stepNum = stepNum,
                    maxSteps = maxSteps,
                    snapshot = snapshot,
                    earlierTurns = earlierTurns,
                    recentSteps = currentTurnSteps.takeLast(8),
                    installedApps = installedAppsSummary,
                    confirmSensitive = settings.confirmSensitiveActions,
                )

                val decisionResult = AiApiClient.requestNextAction(
                    provider = provider,
                    systemPrompt = SYSTEM_AGENT_PROMPT,
                    userPrompt = userStepPrompt,
                    screenshotBase64Jpeg = snapshot.screenshotBase64Jpeg,
                )

                val decision = decisionResult.getOrElse { err ->
                    throw IllegalStateException(AiApiClient.humanizeThrowable(err))
                }

                // Terminal actions: complete or ask_user
                if (decision.action == "complete" || decision.action == "done" || decision.action == "finish") {
                    val finalText = decision.summary
                        .ifBlank { decision.statusText }
                        .ifBlank { "Задача успешно выполнена!" }
                    appendStepAndPersist(
                        stepNum = stepNum,
                        thought = decision.thought,
                        actionLabel = "✓ Готово: $finalText",
                        ok = true,
                    )
                    completeSession(finalText, speakOut = settings.speakCompletion)
                    return
                }

                if (decision.action == "ask_user") {
                    val question = decision.summary
                        .ifBlank { decision.text }
                        .ifBlank { decision.statusText }
                        .ifBlank { "Требуется ваше подтверждение для продолжения" }
                    appendStepAndPersist(
                        stepNum = stepNum,
                        thought = decision.thought,
                        actionLabel = "Вопрос: $question",
                        ok = true,
                    )
                    pauseForUser(question, speakOut = settings.speakCompletion)
                    return
                }

                // Execute physical UI action
                val statusMsg = decision.statusText.ifBlank { "Шаг $stepNum: ${decision.action}" }
                updateLiveState(AgentRunState.ACTING, statusMsg)
                AgentForegroundService.startOrUpdate(appContext, statusMsg)

                if (settings.hapticOnStep) {
                    pulseGentleHaptic()
                }

                onCloakOverlay?.invoke(true)
                delay(90L)
                val outcome = executeDecisionOnDevice(service, decision)
                onCloakOverlay?.invoke(false)

                appendStepAndPersist(
                    stepNum = stepNum,
                    thought = decision.thought,
                    actionLabel = outcome.first,
                    ok = outcome.second,
                )

                // Settle delay so animations / game menus / app transitions finish cleanly
                val settleMs = when (decision.action) {
                    "open_app" -> 2100L
                    "type_text" -> 1100L
                    "wait" -> decision.waitMs
                    else -> 1200L
                }
                delay(settleMs)
                stepNum++
            }

            completeSession(
                "Достигнут лимит шагов ($maxSteps). Проверьте текущий результат на экране или напишите продолжение в этом же чате.",
                speakOut = settings.speakCompletion
            )
        } catch (ce: CancellationException) {
            onCloakOverlay?.invoke(false)
            throw ce
        } catch (e: Throwable) {
            onCloakOverlay?.invoke(false)
            val cleanMsg = AiApiClient.humanizeThrowable(e)
            failSession(cleanMsg)
        }
    }

    private suspend fun executeDecisionOnDevice(
        service: DotsAccessibilityService,
        d: AgentActionDecision,
    ): Pair<String, Boolean> {
        return when (d.action) {
            "open_app" -> {
                val target = d.appName.ifBlank { d.text }
                val res = AppLauncherHelper.launchAppByNameOrPackage(
                    context = appContext,
                    query = target,
                    currentForegroundPackage = service.lastForegroundPackageName(),
                )
                if (res.launched) {
                    "Прил. «${res.matchedLabel}»" to true
                } else {
                    "Не найдено приложение «$target» — ищу на экране" to false
                }
            }

            "tap" -> {
                if (d.elementId > 0) {
                    val ok = service.tapElement(d.elementId)
                    "Нажатие на элемент [${d.elementId}]" to ok
                } else if (d.x >= 0 && d.y >= 0) {
                    val ok = service.tapNormalized(d.x, d.y)
                    "Нажатие (${d.x}, ${d.y})" to ok
                } else {
                    "Пропуск нажатия (нет координат)" to false
                }
            }

            "tap_xy" -> {
                val cx = d.x.coerceIn(0, 1000)
                val cy = d.y.coerceIn(0, 1000)
                val ok = service.tapNormalized(cx, cy)
                "Касание экрана ($cx, $cy)" to ok
            }

            "long_press" -> {
                val ok = service.longPressElementOrPoint(d.elementId, d.x, d.y)
                "Долгое нажатие" to ok
            }

            "type_text", "input_text", "type" -> {
                val ok = service.typeTextIntoField(
                    elementId = d.elementId,
                    text = d.text,
                    clearFirst = d.clearFirst,
                    pressEnter = d.pressEnter,
                )
                val preview = d.text.take(28) + if (d.text.length > 28) "…" else ""
                "Ввод текста «$preview»" to ok
            }

            "scroll" -> {
                val dir = d.direction.ifBlank { "down" }
                val ok = service.scrollDirection(dir)
                val dirRu = when (dir) {
                    "up" -> "вверх"
                    "left" -> "влево"
                    "right" -> "вправо"
                    else -> "вниз"
                }
                "Прокрутка $dirRu" to ok
            }

            "swipe" -> {
                val ok = service.swipeNormalized(
                    d.x.coerceIn(0, 1000),
                    d.y.coerceIn(0, 1000),
                    d.x2.coerceIn(0, 1000),
                    d.y2.coerceIn(0, 1000),
                )
                "Жест перетаскивания (${d.x},${d.y} → ${d.x2},${d.y2})" to ok
            }

            "back" -> {
                val ok = service.pressBack()
                "Системная кнопка Назад" to ok
            }

            "home" -> {
                val ok = service.pressHome()
                "Переход на рабочий стол" to ok
            }

            "recents" -> {
                val ok = service.pressRecents()
                "Открытие недавних приложений" to ok
            }

            "notifications" -> {
                val ok = service.openNotifications()
                "Открытие шторки уведомлений" to ok
            }

            "wait" -> {
                "Ожидание загрузки (${d.waitMs} мс)" to true
            }

            else -> {
                "Ожидание (${d.action})" to false
            }
        }
    }

    private fun buildStepUserPrompt(
        goal: String,
        stepNum: Int,
        maxSteps: Int,
        snapshot: ScreenSnapshot,
        earlierTurns: List<ChatTurn>,
        recentSteps: List<AgentStepLog>,
        installedApps: String,
        confirmSensitive: Boolean,
    ): String = buildString {
        if (earlierTurns.isNotEmpty()) {
            appendLine("ПРЕДЫДУЩИЕ СООБЩЕНИЯ В ЭТОМ ЖЕ ДИАЛОГЕ С ПОЛЬЗОВАТЕЛЕМ:")
            earlierTurns.takeLast(5).forEachIndexed { idx, turn ->
                appendLine("• Сообщение #${idx + 1} пользователя: ${turn.userMessage}")
                if (turn.assistantSummary.isNotBlank()) {
                    appendLine("  Ответ/итог агента: ${turn.assistantSummary}")
                }
            }
            appendLine("ВАЖНО: Текущее задание продолжает ЭТОТ ЖЕ открытый диалог/экран/игру!")
            appendLine("Если нужное приложение, игра или чат уже открыты на экране — работай ПРЯМО в нём и НЕ перезапускай приложение заново!")
            appendLine()
        }

        appendLine("ТЕКУЩАЯ ЗАДАЧА ПОЛЬЗОВАТЕЛЯ: $goal")
        appendLine("ТЕКУЩИЙ ШАГ: $stepNum из $maxSteps")
        appendLine("АКТИВНОЕ ПРИЛОЖЕНИЕ НА ЭКРАНЕ: ${snapshot.foregroundPackage.ifBlank { "неизвестно" }}")
        appendLine("РАЗРЕШЕНИЕ ЭКРАНА: ${snapshot.screenWidth}x${snapshot.screenHeight} (${if (snapshot.screenWidth > snapshot.screenHeight) "горизонтальная ориентация / альбомная" else "вертикальная ориентация"})")
        if (confirmSensitive) {
            appendLine("БЕЗОПАСНОСТЬ: перед списанием реальных денег или удалением аккаунта используй ask_user.")
        }
        appendLine()

        if (recentSteps.isNotEmpty()) {
            appendLine("ИСТОРИЯ ПОСЛЕДНИХ ШАГОВ ЭТОГО СООБЩЕНИЯ:")
            recentSteps.forEach { s ->
                val mark = if (s.succeeded) "OK" else "FAIL"
                appendLine("- Шаг ${s.stepNumber} [$mark]: ${s.actionLabel} | Мысль: ${s.thought}")
            }
            appendLine()
        }

        if (stepNum <= 2) {
            appendLine("УСТАНОВЛЕННЫЕ ПРИЛОЖЕНИЯ (для быстрого запуска через open_app только если нужного приложения ещё нет на экране):")
            appendLine(installedApps)
            appendLine()
        }

        appendLine("ИНТЕРАКТИВНЫЕ ЭЛЕМЕНТЫ НА ЭКРАНЕ:")
        if (snapshot.elements.isEmpty()) {
            appendLine("(Текстовых Accessibility-узлов нет — скорее всего на экране 3D/2D ИГРА или графический холст! Обязательно ориентируйся по СКРИНШОТУ и координатной сетке 0..1000 по краям, используй tap_xy и swipe!)")
        } else {
            appendLine(snapshot.treeSummaryText)
            if (snapshot.elements.size < 5) {
                appendLine("(Узлов мало — если это игра или кастомный интерфейс, смело используй tap_xy / swipe по координатам 0..1000 со скриншота!)")
            }
        }
    }

    private fun updateLiveState(state: AgentRunState, status: String) {
        _uiState.update {
            it.copy(
                runState = state,
                liveStatusLine = status,
            )
        }
    }

    private suspend fun appendStepAndPersist(
        stepNum: Int,
        thought: String,
        actionLabel: String,
        ok: Boolean,
    ) {
        val cur = _uiState.value.currentSession ?: return
        val log = AgentStepLog(
            stepNumber = stepNum,
            thought = thought,
            actionLabel = actionLabel,
            succeeded = ok,
        )
        val updated = cur.updateLastTurn {
            it.copy(steps = it.steps + log)
        }
        _uiState.update { it.copy(currentSession = updated) }
        repository.saveSession(updated)
    }

    private suspend fun completeSession(summary: String, speakOut: Boolean) {
        val cur = _uiState.value.currentSession ?: return
        val done = cur.updateLastTurn {
            it.copy(
                state = AgentRunState.COMPLETED,
                assistantSummary = summary,
            )
        }
        _uiState.update {
            it.copy(
                runState = AgentRunState.COMPLETED,
                currentSession = done,
                liveStatusLine = summary,
                pendingQuestion = null,
            )
        }
        repository.saveSession(done)
        AgentForegroundService.updateIdleOrStop(appContext)
        if (speakOut) {
            voiceController.speak(summary)
        }
    }

    private suspend fun pauseForUser(question: String, speakOut: Boolean) {
        val cur = _uiState.value.currentSession ?: return
        val paused = cur.updateLastTurn {
            it.copy(
                state = AgentRunState.PAUSED_FOR_USER,
                assistantSummary = question,
            )
        }
        _uiState.update {
            it.copy(
                runState = AgentRunState.PAUSED_FOR_USER,
                currentSession = paused,
                liveStatusLine = question,
                pendingQuestion = question,
            )
        }
        repository.saveSession(paused)
        AgentForegroundService.startOrUpdate(appContext, "Жду ответа: ${question.take(45)}")
        if (speakOut) {
            voiceController.speak(question)
        }
    }

    private suspend fun failSession(errorMessage: String) {
        val cur = _uiState.value.currentSession
        if (cur != null) {
            // Only update the turn summary once — never add a duplicate error step card!
            val failed = cur.updateLastTurn {
                it.copy(
                    state = AgentRunState.ERROR,
                    assistantSummary = errorMessage,
                )
            }
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    currentSession = failed,
                    liveStatusLine = errorMessage,
                    lastError = errorMessage,
                )
            }
            repository.saveSession(failed)
        } else {
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    liveStatusLine = errorMessage,
                    lastError = errorMessage,
                )
            }
        }
        AgentForegroundService.updateIdleOrStop(appContext)
    }

    private fun pulseGentleHaptic() {
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = appContext.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                appContext.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            vib?.vibrate(VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    companion object {
        private val SYSTEM_AGENT_PROMPT = """
Ты — автономный ИИ-агент управления Android-смартфоном «Dots AI» (адаптирован под Samsung One UI и OnePlus OxygenOS).
Твоя задача — реально выполнить поручение пользователя на экране смартфона (в приложениях, мессенджерах и в играх) за минимальное число точных шагов.

ОТВЕЧАЙ СТРОГО ОДНИМ ВАЛИДНЫМ JSON-ОБЪЕКТОМ БЕЗ MARKDOWN-ОБЁРТОК:
{
  "thought": "краткое рассуждение на русском (1 предложение: что вижу на экране и какой следующий шаг)",
  "status_text": "короткий статус для плашки (до 40 символов, например: Нажимаю Новый мир)",
  "action": "одно из: open_app | tap | tap_xy | long_press | type_text | scroll | swipe | back | home | recents | notifications | wait | ask_user | complete",
  "element_id": 5,
  "x": 500,
  "y": 500,
  "x2": 500,
  "y2": 220,
  "text": "текст для ввода",
  "clear_first": true,
  "press_enter": true,
  "direction": "down | up | left | right",
  "app_name": "название или пакет приложения для open_app",
  "wait_ms": 1500,
  "summary": "итоговый отчёт при complete или вопрос при ask_user"
}

ЗОЛОТЫЕ ПРАВИЛА ТОЧНОСТИ:
1. Если на экране УЖЕ открыта нужная ИГРА (например, Drone Flames и любые 3D/2D игры) или нужный мессенджер/приложение — КАТЕГОРИЧЕСКИ НЕ вызывай open_app и НЕ выходи назад без причины! Сразу работай с текущим экраном.
2. РЕЖИМ ИГР И ГРАФИЧЕСКИХ ЭКРАНОВ: В играх нет стандартных текстовых кнопок Android. Внимательно изучай СКРИНШОТ и жёлтые деления координатной линейки (100..900 из 0..1000 по верхнему и левому краю)! Нажимай кнопки меню игры («Play», «Новый мир / Create World», иконки строительства, улучшения, подтверждения, закрытия окон) через `tap_xy` с точными координатами `x` и `y` (0..1000). Для перемещения камеры по городу/миру используй `swipe` (`x`, `y` -> `x2`, `y2`).
3. РЕЖИМ МЕССЕНДЖЕРОВ И НЕПРЕРЫВНОГО ЧАТА: Если пользователь присылает 2-е или следующее сообщение, а нужный чат уже открыт на экране — сразу печатай в нижнее поле сообщения (`type_text`) и нажимай кнопку отправки, НЕ открывай другой/2-й чат и НЕ печатай в верхний поиск.
4. Для обычных приложений предпочитай `tap` по `element_id` из списка элементов `[ID]`, а если элемента нет в списке — используй `tap_xy` (0..1000).
5. Не зацикливайся: если клик в одну точку не изменил экран, уточни координаты по скриншоту, закрой всплывающее окно или сдвинь камеру (`swipe`).
6. Когда поручение пользователя выполнено — сразу верни `"action": "complete"` с понятным отчётом в `"summary"`.
        """.trimIndent()
    }
}
