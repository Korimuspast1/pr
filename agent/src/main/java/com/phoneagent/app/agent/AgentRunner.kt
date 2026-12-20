package com.phoneagent.app.agent

import android.content.Context
import com.phoneagent.app.data.AgentSettings
import com.phoneagent.app.data.SettingsRepository
import com.phoneagent.app.data.db.AgentDatabase
import com.phoneagent.app.data.db.ConversationEntity
import com.phoneagent.app.data.db.MessageEntity
import com.phoneagent.app.fs.AgentFs
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Drives one user turn: sends history + tool schemas to the model, streams the
 * reply, executes any tool calls, feeds the results back and repeats until the
 * model stops asking for tools.
 */
class AgentRunner(
    private val context: Context,
    private val settingsRepository: SettingsRepository,
    private val llmClient: LlmClient,
    private val toolExecutor: ToolExecutor,
    private val database: AgentDatabase,
    private val fs: AgentFs,
) {

    private val messageDao get() = database.messageDao()
    private val conversationDao get() = database.conversationDao()

    suspend fun run(conversationId: String, userText: String, onEvent: (AgentEvent) -> Unit) {
        val settings = settingsRepository.settings.first()
        val provider = settings.activeProvider
        if (provider == null || provider.baseUrl.isBlank()) {
            onEvent(AgentEvent.Failed("Провайдер не настроен. Откройте «Настройки», добавьте провайдера и выберите модель."))
            return
        }
        if (provider.model.isBlank()) {
            onEvent(AgentEvent.Failed("Модель не выбрана для провайдера «${provider.name}». Нажмите «Определить модели» в настройках."))
            return
        }

        ensureConversation(conversationId, userText)
        fs.setWorkingDirectory(fs.javaBackend.rootPath)

        val now = System.currentTimeMillis()
        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            conversationId = conversationId,
            role = Role.USER,
            content = userText,
            createdAt = now,
        )
        messageDao.insert(userMessage.toEntity(conversationId))
        conversationDao.touch(conversationId, now)
        onEvent(AgentEvent.Saved(userMessage))

        try {
            var iterations = 0
            while (true) {
                if (iterations >= settings.maxIterations) {
                    onEvent(AgentEvent.Failed("Достигнут лимит итераций (${settings.maxIterations}). Агент остановлен."))
                    break
                }
                iterations++

                val history = messageDao.forConversation(conversationId).takeLast(MAX_HISTORY)
                val request = buildRequest(settings, provider.model, history)

                val outcome = llmClient.streamChat(
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    body = request,
                    listener = object : LlmClient.Listener {
                        override fun onContentDelta(text: String) {
                            onEvent(AgentEvent.ContentDelta(text))
                        }
                    },
                ).getOrElse { e ->
                    onEvent(AgentEvent.Failed("Ошибка запроса к ${provider.name}: ${e.message}"))
                    return
                }

                if (outcome.toolCalls.isEmpty()) {
                    if (outcome.content.isNotBlank()) {
                        val assistant = ChatMessage(
                            id = UUID.randomUUID().toString(),
                            conversationId = conversationId,
                            role = Role.ASSISTANT,
                            content = outcome.content,
                            createdAt = System.currentTimeMillis(),
                        )
                        messageDao.insert(assistant.toEntity(conversationId))
                        conversationDao.touch(conversationId, assistant.createdAt)
                        onEvent(AgentEvent.Saved(assistant))
                    }
                    break
                }

                val assistant = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    conversationId = conversationId,
                    role = Role.ASSISTANT,
                    content = outcome.content,
                    toolCalls = outcome.toolCalls,
                    createdAt = System.currentTimeMillis(),
                )
                messageDao.insert(assistant.toEntity(conversationId))
                onEvent(AgentEvent.Saved(assistant))

                for (call in outcome.toolCalls) {
                    onEvent(AgentEvent.ToolStarted(call.name, call.arguments))
                    val result = toolExecutor.execute(call.name, call.arguments)
                    onEvent(AgentEvent.ToolFinished(call.name, result.text, result.isError))
                    val toolMessage = ChatMessage(
                        id = UUID.randomUUID().toString(),
                        conversationId = conversationId,
                        role = Role.TOOL,
                        content = result.text,
                        toolCallId = call.id,
                        toolName = call.name,
                        createdAt = System.currentTimeMillis(),
                    )
                    messageDao.insert(toolMessage.toEntity(conversationId))
                    onEvent(AgentEvent.Saved(toolMessage))
                }
                conversationDao.touch(conversationId, System.currentTimeMillis())
            }
        } catch (e: Exception) {
            onEvent(AgentEvent.Failed("Сбой агента: ${e.message ?: e::class.java.simpleName}"))
        } finally {
            onEvent(AgentEvent.Completed)
        }
    }

    private suspend fun ensureConversation(conversationId: String, firstUserText: String) {
        if (conversationDao.byId(conversationId) != null) return
        val now = System.currentTimeMillis()
        conversationDao.insert(
            ConversationEntity(
                id = conversationId,
                title = firstUserText.take(60).ifBlank { "Новый диалог" },
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    private fun buildRequest(settings: AgentSettings, model: String, history: List<MessageEntity>): JSONObject {
        val messages = JSONArray()
        messages.put(JSONObject().apply {
            put("role", "system")
            put("content", systemPrompt(settings))
        })
        history.forEach { messages.put(ChatMessage.fromEntity(it).toLlmJson()) }

        return JSONObject().apply {
            put("model", model)
            put("messages", messages)
            put("tools", JSONArray(ToolSpecs.all()))
            put("stream", true)
            put("temperature", settings.temperature.toDouble())
        }
    }

    private fun systemPrompt(settings: AgentSettings): String {
        val base = settings.systemPrompt.ifBlank { DEFAULT_SYSTEM_PROMPT }
        val roots = fs.roots().joinToString(", ") { "${it.label}: ${it.rootPath}" }
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        return buildString {
            append(base)
            append("\n\n--- Контекст устройства ---\n")
            append("Время: $time\n")
            append("Рабочая папка: ${fs.javaBackend.rootPath}\n")
            append("Доступные корни: $roots\n")
            append("Правила: отвечай на языке пользователя. Перед удалением или перемещением важных файлов согласуй действие. ")
            append("Пути указывай абсолютными или относительно рабочей папки. Не выдумывай содержимое файлов — всегда читай их инструментом read_file.")
        }
    }

    private companion object {
        const val MAX_HISTORY = 80
        const val DEFAULT_SYSTEM_PROMPT =
            "Ты — PhoneAgent, автономный ИИ-агент, работающий на телефоне пользователя. " +
                "У тебя есть инструменты для работы с файлами, терминалом и приложениями. " +
                "Ты можешь читать, создавать и править файлы, искать по содержимому, сортировать папки, " +
                "выполнять shell-команды, запускать и устанавливать приложения. " +
                "Действуй по шагам: сначала изучи проблему инструментами, потом вноси изменения. " +
                "Будь кратким, но по делу. Никогда не выдумывай результаты — только то, что вернули инструменты."
    }
}
