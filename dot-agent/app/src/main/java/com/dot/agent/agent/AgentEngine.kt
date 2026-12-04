package com.dot.agent.agent

import android.content.Context
import com.dot.agent.ai.AiException
import com.dot.agent.ai.ChatRequest
import com.dot.agent.ai.Msg
import com.dot.agent.ai.MsgRole
import com.dot.agent.ai.Providers
import com.dot.agent.ai.Screenshot
import com.dot.agent.ai.ToolCall
import com.dot.agent.ai.ToolSchema
import com.dot.agent.ai.ToolSpec
import com.dot.agent.data.AgentPhase
import com.dot.agent.data.AgentRunState
import com.dot.agent.data.AgentSettings
import com.dot.agent.data.AgentStep
import com.dot.agent.data.ProviderConfig
import com.dot.agent.util.AppLauncher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The agent loop: think → act → look at the screen again → repeat.
 *
 * The model never touches the phone itself; it only picks a tool from a small,
 * fixed vocabulary, and this class performs it through the accessibility
 * service. Everything the model sees is a text digest of the UI tree (plus an
 * optional screenshot), which keeps token usage sane and behaviour debuggable.
 */
class AgentEngine(
    private val context: Context,
    private val provider: ProviderConfig,
    private val model: String,
    private val settings: AgentSettings,
) {

    private var state = AgentRunState(maxSteps = settings.maxSteps)
    private val messages = mutableListOf<Msg>()
    private val recentActions = ArrayDeque<String>()

    suspend fun run(task: String, publish: (AgentRunState) -> Unit): AgentRunState {
        state = AgentRunState(task = task, maxSteps = settings.maxSteps)
        emit(publish)
        messages.clear()
        recentActions.clear()
        messages += Msg(MsgRole.SYSTEM, systemPrompt())
        messages += Msg(MsgRole.USER, "Задача от пользователя: $task")

        val tools = activeTools()
        var step = 0
        try {
            while (step < settings.maxSteps && state.phase != AgentPhase.CANCELLED) {
                step++
                state = state.copy(step = step, phase = AgentPhase.THINKING)
                emit(publish)

                val completion = Providers.complete(
                    provider,
                    ChatRequest(
                        model = model,
                        messages = messages.toList(),
                        tools = tools,
                        temperature = settings.temperature,
                    ),
                )

                if (completion.toolCalls.isEmpty()) {
                    val text = completion.text.trim()
                    if (text.isNotEmpty()) {
                        // Model answered without a tool call — treat it as the result.
                        state = state.copy(phase = AgentPhase.DONE, answer = text)
                        log(publish, "Ответ без действий", text, ok = true)
                        break
                    }
                    messages += Msg(MsgRole.USER, "Продолжай: используй инструменты или вызови done/fail.")
                    continue
                }

                messages += Msg(
                    role = MsgRole.ASSISTANT,
                    text = completion.text,
                    toolCalls = completion.toolCalls,
                )
                state = state.copy(phase = AgentPhase.ACTING)
                emit(publish)

                var terminal: Terminal? = null
                var screenshot: Screenshot? = null
                for (call in completion.toolCalls) {
                    if (state.phase == AgentPhase.CANCELLED) break
                    val outcome = execute(call)
                    val repeats = recentActions.count { it == outcome.signature } + 1
                    if (repeats >= 3) {
                        terminal = Terminal.Fail("Три раза подряд одно и то же действие — останавливаюсь, чтобы не зациклиться.")
                        break
                    }
                    recentActions.addLast(outcome.signature)
                    while (recentActions.size > 4) recentActions.removeFirst()
                    screenshot = outcome.screenshot ?: screenshot
                    log(publish, titleOf(call), outcome.observation, ok = outcome.ok)
                    messages += Msg(
                        role = MsgRole.TOOL,
                        text = outcome.observation,
                        toolCallId = call.id,
                        toolName = call.name,
                    )
                    if (outcome.terminal != null) {
                        terminal = outcome.terminal
                        break
                    }
                }

                val finished = terminal
                if (finished != null) {
                    val result = when (finished) {
                        is Terminal.Done -> finished.result
                        is Terminal.Fail -> finished.reason
                    }
                    state = state.copy(
                        phase = if (finished is Terminal.Done) AgentPhase.DONE else AgentPhase.FAILED,
                        answer = result,
                        error = if (finished is Terminal.Fail) result else null,
                    )
                    emit(publish)
                    break
                }

                state = state.copy(phase = AgentPhase.OBSERVING)
                emit(publish)
                val observation = observe(screenshot)
                screenshot = null
                if (observation != null) messages += observation
                delay(SETTLE_MS)
            }
            if (state.phase == AgentPhase.THINKING || state.phase == AgentPhase.ACTING || state.phase == AgentPhase.OBSERVING) {
                state = state.copy(
                    phase = AgentPhase.FAILED,
                    error = "Не удалось завершить задачу за ${settings.maxSteps} шагов",
                )
            }
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            state = state.copy(phase = AgentPhase.CANCELLED)
            throw cancel
        } catch (t: Throwable) {
            val message = if (t is AiException) t.message ?: "Ошибка провайдера" else com.dot.agent.ai.Http.readableThrow(t)
            state = state.copy(phase = AgentPhase.FAILED, error = message)
            log(publish, "Сбой", message, ok = false)
        }
        emit(publish)
        return state
    }

    fun cancel() {
        state = state.copy(phase = AgentPhase.CANCELLED)
    }

    // ------------------------------------------------------------------ tools

    private sealed interface Terminal {
        data class Done(val result: String) : Terminal
        data class Fail(val reason: String) : Terminal
    }

    private data class Outcome(
        val ok: Boolean,
        val observation: String,
        val signature: String,
        val screenshot: Screenshot? = null,
        val terminal: Terminal? = null,
    )

    private fun activeTools(): List<ToolSpec> {
        val tools = ToolSchema.AGENT_TOOLS.filterNot { it.name == "screenshot" }
        return if (settings.sendScreenshots) ToolSchema.AGENT_TOOLS else tools
    }

    private suspend fun execute(call: ToolCall): Outcome {
        val args = call.args
        val service = DotAccessibilityService.current()
        val signature = "${call.name}:${args}"

        fun missing(): Outcome = Outcome(
            ok = false,
            observation = "Ошибка: сервис специальных возможностей не включён. Включи его в настройках приложения.",
            signature = signature,
        )

        return when (call.name) {
            "done" -> Outcome(
                ok = true,
                observation = "Задача закрыта: ${args.optString("result")}",
                signature = signature,
                terminal = Terminal.Done(args.optString("result", "готово")),
            )

            "fail" -> Outcome(
                ok = false,
                observation = "Остановлено: ${args.optString("reason")}",
                signature = signature,
                terminal = Terminal.Fail(args.optString("reason", "не получилось")),
            )

            "notify_user" -> {
                val text = args.optString("text")
                DotRuntime.notify(text)
                Outcome(ok = true, observation = "Пользователю показано: $text", signature = signature)
            }

            "wait" -> {
                val ms = args.optInt("ms", 1200).coerceIn(200, 8000)
                delay(ms.toLong())
                Outcome(ok = true, observation = "Подошёл $ms мс", signature = signature)
            }

            "list_apps" -> {
                val apps = withContext(Dispatchers.IO) { AppLauncher.installed(context) }
                val lines = apps.take(80).joinToString("; ") { "${it.label}=${it.packageName}" }
                Outcome(ok = true, observation = "Установленные приложения: $lines", signature = signature)
            }

            "open_app" -> {
                if (service == null) return missing()
                val pkg = args.optString("package").ifBlank {
                    args.optString("name").let { name -> AppLauncher.resolveByName(context, name).orEmpty() }
                }
                if (pkg.isBlank()) {
                    Outcome(ok = false, observation = "Не понял, какое приложение открыть. Вызови list_apps.", signature = signature)
                } else if (!isAllowed(pkg)) {
                    Outcome(ok = false, observation = "Приложение $pkg вне разрешённого списка. Остановись и сообщи пользователю.", signature = signature)
                } else {
                    val launched = withContext(Dispatchers.IO) { AppLauncher.launch(context, pkg) }
                    delay(1400)
                    Outcome(
                        ok = launched,
                        observation = if (launched) "Открыл $pkg. Жду загрузки и смотри экран." else "Не смог открыть $pkg (нет приложения или запрет)",
                        signature = signature,
                    )
                }
            }

            "press_key" -> {
                if (service == null) return missing()
                val key = args.optString("key")
                val done = withContext(Dispatchers.Main) { service.pressKey(key) }
                delay(700)
                Outcome(ok = done, observation = if (done) "Нажал $key" else "Кнопка $key не сработала", signature = signature)
            }

            "swipe" -> {
                if (service == null) return missing()
                val direction = args.optString("direction", "down")
                val percent = args.optInt("percent", 60)
                val done = withContext(Dispatchers.Main) { service.swipe(direction, percent) }
                delay(500)
                Outcome(ok = done, observation = if (done) "Свайп $direction выполнен" else "Свайп не выполнен", signature = signature)
            }

            "scroll_to_text" -> {
                if (service == null) return missing()
                val needle = args.optString("text")
                val direction = args.optString("direction", "down")
                val maxSwipes = args.optInt("max_swipes", 4).coerceIn(1, 8)
                var found = false
                var swipes = 0
                while (swipes < maxSwipes) {
                    val node = withContext(Dispatchers.Main) { service.findNodeByText(needle) }
                    if (node != null) { found = true; break }
                    withContext(Dispatchers.Main) { service.swipe(direction, 55) }
                    swipes++
                    delay(650)
                }
                val node = if (found) withContext(Dispatchers.Main) { service.findNodeByText(needle) } else null
                Outcome(
                    ok = found,
                    observation = if (found && node != null) {
                        val rect = withContext(Dispatchers.Main) { service.rectOf(node) }
                        "Нашёл «$needle» после $swipes листаний, центр=(${rect.centerX()},${rect.centerY()})"
                    } else {
                        "Не нашёл «$needle» за $swipes листаний"
                    },
                    signature = signature,
                )
            }

            "tap_text" -> {
                if (service == null) return missing()
                val needle = args.optString("text")
                val node = withContext(Dispatchers.Main) { service.findNodeByText(needle) }
                if (node == null) {
                    Outcome(ok = false, observation = "Не нашёл элемент «$needle» на экране. Посмотри список элементов и выбери другой.", signature = signature)
                } else {
                    val rect = withContext(Dispatchers.Main) { service.rectOf(node) }
                    val tapped = withContext(Dispatchers.Main) { service.tap(rect.centerX(), rect.centerY()) }
                    delay(600)
                    Outcome(
                        ok = tapped,
                        observation = if (tapped) "Нажал «$needle»" else "Нажатие по «$needle» не сработало",
                        signature = signature,
                    )
                }
            }

            "tap" -> {
                if (service == null) return missing()
                val x = args.optInt("x", -1)
                val y = args.optInt("y", -1)
                if (x < 0 || y < 0) {
                    Outcome(ok = false, observation = "Не передал координаты x,y", signature = signature)
                } else {
                    val tapped = withContext(Dispatchers.Main) { service.tap(x, y) }
                    delay(500)
                    Outcome(ok = tapped, observation = if (tapped) "Нажал ($x,$y)" else "Нажатие по ($x,$y) не сработало", signature = signature)
                }
            }

            "long_press" -> {
                if (service == null) return missing()
                val text = args.optString("text")
                val node = if (text.isNotBlank()) withContext(Dispatchers.Main) { service.findNodeByText(text) } else null
                val rect = node?.let { withContext(Dispatchers.Main) { service.rectOf(it) } }
                val x = args.optInt("x", rect?.centerX() ?: -1)
                val y = args.optInt("y", rect?.centerY() ?: -1)
                if (x < 0 || y < 0) {
                    Outcome(ok = false, observation = "Не нашёл, куда нажать Долго", signature = signature)
                } else {
                    val done = withContext(Dispatchers.Main) { service.longPress(x, y) }
                    delay(600)
                    Outcome(ok = done, observation = if (done) "Долгое нажатие ($x,$y)" else "Долгое нажатие не сработало", signature = signature)
                }
            }

            "type_text" -> {
                if (service == null) return missing()
                val text = args.optString("text")
                val typed = withContext(Dispatchers.Main) { service.typeText(text) }
                delay(350)
                Outcome(
                    ok = typed,
                    observation = if (typed) "Напечатал: $text" else "Не нашёл поле ввода. Сначала нажми на поле, потом печатай.",
                    signature = signature,
                )
            }

            "screenshot" -> {
                if (service == null) return missing()
                val shot = service.captureScreenshot()
                if (shot == null) {
                    Outcome(ok = false, observation = "Скриншот не получился", signature = signature)
                } else {
                    Outcome(ok = true, observation = "Скриншот отправлен модели (${shot.width}x${shot.height})", signature = signature, screenshot = shot)
                }
            }

            else -> Outcome(ok = false, observation = "Неизвестный инструмент ${call.name}", signature = signature)
        }
    }

    private suspend fun observe(screenshot: Screenshot?): Msg? {
        val service = DotAccessibilityService.current() ?: return null
        val digest = withContext(Dispatchers.Main) { service.screenDigest() }
        val shot = screenshot ?: if (settings.sendScreenshots) service.captureScreenshot() else null
        return if (shot != null) {
            Msg(MsgRole.USER, "Экран после действий:\n$digest", images = listOf(shot))
        } else {
            Msg(MsgRole.USER, "Экран после действий:\n$digest")
        }
    }

    private fun isAllowed(packageName: String): Boolean {
        val allowed = settings.allowedPackages
        if (allowed.isEmpty()) return true
        return allowed.any { packageName == it } ||
            packageName == context.packageName
    }

    private fun titleOf(call: ToolCall): String = when (call.name) {
        "tap_text" -> "Нажать «${call.args.optString("text")}»"
        "tap" -> "Нажать (${call.args.optInt("x")}, ${call.args.optInt("y")})"
        "long_press" -> "Долгое нажатие"
        "swipe" -> "Свайп ${call.args.optString("direction")}"
        "scroll_to_text" -> "Искать «${call.args.optString("text")}»"
        "type_text" -> "Ввести текст"
        "open_app" -> "Открыть ${call.args.optString("package").ifBlank { call.args.optString("name") }}"
        "list_apps" -> "Список приложений"
        "press_key" -> "Кнопка ${call.args.optString("key")}"
        "screenshot" -> "Скриншот"
        "wait" -> "Пауза"
        "notify_user" -> "Сообщение"
        "done" -> "Готово"
        "fail" -> "Останов"
        else -> call.name
    }

    private fun systemPrompt(): String {
        val scope = if (settings.allowedPackages.isEmpty()) "любые приложения" else settings.allowedPackages.joinToString(", ")
        return buildString {
            appendLine("Ты — Dot, агент, который управляет телефоном пользователя по его задаче.")
            appendLine()
            appendLine("Как работать:")
            appendLine("1. За один шаг — ровно один вызов инструмента. Сначала посмотри экран, потом действуй.")
            appendLine("2. После каждого действия ты получаешь новое описание экрана. Ориентируйся только по нему.")
            appendLine("3. Предпочитай tap_text (по надписи), а не tap по координатам.")
            appendLine("4. После открытия приложения или перехода вызови wait, затем снова смотри экран.")
            appendLine("5. Никогда не выдумывай элементы, которых нет в описании экрана.")
            appendLine("6. Если нужно действие пользователя (вход в аккаунт, оплата, подтверждение, код из СМС) — вызови fail и коротко объясни.")
            appendLine("7. Когда задача реально выполнена — вызови done с одной короткой фразой результата.")
            appendLine("8. Пользователю пиши только через notify_user, коротко и по-русски.")
            appendLine()
            appendLine("Запрещено без явной просьбы в задаче: покупки и переводы денег, удаление данных, смена паролей, отправка сообщений другим людям.")
            appendLine("Разрешённые приложения: $scope.")
            appendLine("Текущая модель: $model. Если действий не хватает — вызови fail, а не придумывай результат.")
        }.trim()
    }

    private fun log(publish: (AgentRunState) -> Unit, title: String, detail: String, ok: Boolean) {
        val step = AgentStep(index = state.step + 1, title = title, detail = detail.take(400), ok = ok)
        state = state.copy(steps = state.steps + step)
        emit(publish)
    }

    private fun emit(publish: (AgentRunState) -> Unit) = publish(state)

    private companion object {
        const val SETTLE_MS = 450L
    }
}