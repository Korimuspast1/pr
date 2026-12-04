package com.dotsagent.ai.agent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import com.dotsagent.ai.data.SettingsRepository
import com.dotsagent.ai.model.AgentActionDecision
import com.dotsagent.ai.model.AgentRunState
import com.dotsagent.ai.model.AgentStepLog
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

        // If waiting for user answer in ask_user state, treat input as answer!
        val waiting = userReplyDeferred
        if (_uiState.value.runState == AgentRunState.PAUSED_FOR_USER && waiting != null && !waiting.isCompleted) {
            waiting.complete(cleanGoal)
            return
        }

        stopTaskInternal(updateUi = false)

        val provider = repository.getActiveProvider()
        if (provider == null || provider.selectedModel.isBlank()) {
            val errSession = TaskSession(
                userGoal = cleanGoal,
                providerModelLabel = "Не настроен провайдер",
                state = AgentRunState.ERROR,
                finalSummary = "Сначала добавьте ИИ-провайдера и выберите модель в Настройках.",
            )
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    currentSession = errSession,
                    liveStatusLine = errSession.finalSummary,
                )
            }
            return
        }

        val accService = DotsAccessibilityService.instance
        if (accService == null) {
            val errSession = TaskSession(
                userGoal = cleanGoal,
                providerModelLabel = "${provider.name} • ${provider.displayModelShort}",
                state = AgentRunState.ERROR,
                finalSummary = "Включите службу «Dots AI» в Специальных возможностях, чтобы агент мог нажимать на экран.",
            )
            _uiState.update {
                it.copy(
                    runState = AgentRunState.ERROR,
                    currentSession = errSession,
                    liveStatusLine = errSession.finalSummary,
                )
            }
            return
        }

        val settings = repository.settings.value
        val initialSession = TaskSession(
            userGoal = cleanGoal,
            providerModelLabel = "${provider.name} • ${provider.displayModelShort}",
            state = AgentRunState.THINKING,
        )

        _uiState.update {
            it.copy(
                runState = AgentRunState.THINKING,
                currentSession = initialSession,
                liveStatusLine = "Анализирую задачу…",
                currentStep = 0,
                maxSteps = settings.maxSteps,
            )
        }

        if (fromOverlay || settings.autoCollapseToBubbleOnStart) {
            onCollapseOverlayForExecution?.invoke()
        }

        AgentForegroundService.startOrUpdate(
            appContext,
            "Выполняю: ${cleanGoal.take(50)}"
        )

        activeJob = scope.launch {
            runAutonomousLoop(initialSession)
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
            val updatedSession = cur?.copy(
                state = AgentRunState.STOPPED,
                finalSummary = reason,
            )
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

                val useScreenshot = when (settings.visionMode) {
                    VisionMode.ALWAYS -> true
                    VisionMode.TREE_ONLY -> false
                    VisionMode.AUTO -> provider.activeModelInfo?.supportsVision
                        ?: AiApiClient.inferVisionSupport(provider.selectedModel, null)
                }

                // Temporarily cloak floating overlay so screenshot & UI tree see 100% clean underlying app
                onCloakOverlay?.invoke(true)
                delay(115L)
                val snapshot = try {
                    acc.captureScreenSnapshot(includeScreenshot = useScreenshot)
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

                val userPrompt = buildStepUserPrompt(
                    goal = session.userGoal,
                    step = step,
                    maxSteps = maxSteps,
                    foregroundPkg = snapshot.packageName,
                    elementsText = snapshot.elements.joinToString("\n") {
                        it.toPromptLine(snapshot.screenWidth, snapshot.screenHeight)
                    }.ifBlank { "(Интерактивных узлов не найдено — используй скриншот и tap_xy или open_app / home)" },
                    previousSteps = session.steps.takeLast(8),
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
                    throw IllegalStateException(err.message ?: "Ошибка запроса к модели")
                }

                // Handle completion
                if (decision.action == "done" || decision.action == "finish") {
                    val doneText = decision.summary.ifBlank {
                        decision.statusText.ifBlank { "Поручение выполнено!" }
                    }
                    val finalStep = AgentStepLog(
                        stepNumber = step,
                        statusText = "Готово",
                        thought = decision.thought,
                        actionLabel = "Завершено: $doneText",
                    )
                    session = session.copy(
                        state = AgentRunState.COMPLETED,
                        finalSummary = doneText,
                        steps = session.steps + finalStep,
                    )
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
                    session = session.copy(
                        state = AgentRunState.PAUSED_FOR_USER,
                        pendingQuestion = question,
                        steps = session.steps + askLog,
                    )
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
                    session = session.copy(state = AgentRunState.THINKING, pendingQuestion = "")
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

                val actionDescription = executeDecision(acc, decision, settings.showTouchRipple)
                val fingerprint = "${decision.action}:${decision.elementId}:${decision.x},${decision.y}:${decision.text}:${decision.appName}"
                recentActionFingerprints.add(fingerprint)

                val stepLog = AgentStepLog(
                    stepNumber = step,
                    statusText = decision.statusText,
                    thought = decision.thought,
                    actionLabel = actionDescription,
                )
                session = session.copy(steps = session.steps + stepLog)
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
            val limitMsg = "Достигнут лимит в $maxSteps шагов. Проверьте результат или продолжите задачу."
            session = session.copy(
                state = AgentRunState.COMPLETED,
                finalSummary = limitMsg,
            )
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
            val msg = e.message ?: "Неизвестная ошибка выполнения"
            val errStep = AgentStepLog(
                stepNumber = session.steps.size + 1,
                statusText = "Ошибка",
                thought = msg,
                actionLabel = msg,
                isError = true,
            )
            session = session.copy(
                state = AgentRunState.ERROR,
                finalSummary = msg,
                steps = session.steps + errStep,
            )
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
        showRipple: Boolean,
    ): String {
        return when (d.action) {
            "open_app" -> {
                val res = AppLauncherHelper.launchAppByNameOrPackage(appContext, d.appName)
                res.fold(
                    onSuccess = { "Открыто приложение «${it.label}»" },
                    onFailure = { "Не найдено «${d.appName}», перехожу на главный экран".also {
                        acc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    } }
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
        step: Int,
        maxSteps: Int,
        foregroundPkg: String,
        elementsText: String,
        previousSteps: List<AgentStepLog>,
        installedAppsHint: String,
        extraUserContext: String,
        loopWarning: String,
    ): String = buildString {
        appendLine("ПОРУЧЕНИЕ ПОЛЬЗОВАТЕЛЯ: $goal")
        if (extraUserContext.isNotBlank()) {
            appendLine(extraUserContext.trim())
        }
        appendLine("ШАГ: $step из $maxSteps")
        appendLine("ТЕКУЩЕЕ ПРИЛОЖЕНИЕ (package): ${foregroundPkg.ifBlank { "неизвестно / рабочий стол" }}")

        if (installedAppsHint.isNotBlank()) {
            appendLine("УСТАНОВЛЕННЫЕ ПРИЛОЖЕНИЯ (можно открыть сразу через open_app): $installedAppsHint")
        }

        if (previousSteps.isNotEmpty()) {
            appendLine("\nИСТОРИЯ ПОСЛЕДНИХ ШАГОВ:")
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
2. Если нужно запустить приложение (например, Telegram, YouTube, Настройки, Браузер, Часы, Калькулятор, WhatsApp), ВСЕГДА используй действие "open_app" с полем "app_name" — это намного быстрее и надёжнее поиска иконки на рабочем столе!
3. Чтобы нажать на элемент из списка [N], используй "tap_element" с "element_id": N.
4. Если нужная кнопка видна на скриншоте, но отсутствует в списке элементов, используй "tap_xy" с координатами "x" и "y" от 0 до 1000 (0,0 — левый верхний угол, 1000,1000 — правый нижний).
5. Чтобы ввести текст в поле ввода, используй "type_text" с "element_id" поля ввода, "text" (что напечатать) и "press_enter": true (если это поиск или отправка с клавиатуры). Если кнопка отправки отдельная — сначала введи текст, а на следующем шаге нажми кнопку отправки.
6. Чтобы пролистать список ниже (увидеть контент внизу), используй "scroll" с "direction": "down" (или "up", "left", "right").
7. БЕЗОПАСНОСТЬ: перед оплатой денег, переводом средств, удалением аккаунта или вводом пароля/кода 2FA ОБЯЗАТЕЛЬНО используй "ask_user" и спроси подтверждение у пользователя в поле "summary".
8. Как только цель пользователя полностью достигнута, сразу вызови "done" и кратко опиши итог на русском языке в поле "summary".

ФОРМАТ ОТВЕТА — СТРОГО ОДИН JSON-ОБЪЕКТ (без текста вокруг):
{
  "thought": "Краткое рассуждение на русском, что сейчас на экране и почему выбран этот шаг",
  "status_text": "Короткий статус 2-5 слов (например: Открываю Telegram / Ввожу запрос)",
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
