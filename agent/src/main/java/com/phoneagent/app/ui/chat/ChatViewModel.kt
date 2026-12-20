package com.phoneagent.app.ui.chat

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.phoneagent.app.AgentApplication
import com.phoneagent.app.agent.AgentEvent
import com.phoneagent.app.agent.AgentRunner
import com.phoneagent.app.agent.Role
import com.phoneagent.app.agent.ChatMessage
import com.phoneagent.app.data.Provider
import com.phoneagent.app.data.SettingsRepository
import com.phoneagent.app.data.db.AgentDatabase
import com.phoneagent.app.data.db.ConversationEntity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

data class ChatUiState(
    val conversationId: String = "",
    val conversations: List<ConversationEntity> = emptyList(),
    val messages: List<ChatMessage> = emptyList(),
    val streamingText: String = "",
    val isRunning: Boolean = false,
    val activeTool: String? = null,
    val error: String? = null,
    val providers: List<Provider> = emptyList(),
    val activeProvider: Provider? = null,
)

class ChatViewModel(app: Application) : AndroidViewModel(app) {

    private val application = AgentApplication.get(app)
    private val runner: AgentRunner = application.agentRunner
    private val database: AgentDatabase = application.database
    private val settingsRepository: SettingsRepository = application.settingsRepository

    private val _state = MutableStateFlow(ChatUiState())
    val state: StateFlow<ChatUiState> = _state.asStateFlow()

    private var messagesJob: Job? = null

    init {
        viewModelScope.launch {
            database.conversationDao().observeAll().collect { list ->
                val current = _state.value
                when {
                    current.conversationId.isBlank() && list.isNotEmpty() -> selectConversation(list.first().id)
                    current.conversationId.isBlank() -> createConversation()
                }
                _state.update { it.copy(conversations = list) }
            }
        }
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                _state.update {
                    it.copy(providers = settings.providers, activeProvider = settings.activeProvider)
                }
            }
        }
    }

    fun createConversation() {
        val id = UUID.randomUUID().toString()
        messagesJob?.cancel()
        _state.update { it.copy(conversationId = id, messages = emptyList(), streamingText = "", error = null) }
        messagesJob = viewModelScope.launch {
            // Новая пустая переписка: сообщений пока нет, но подписка нужна,
            // чтобы появлялись при отправке.
            database.messageDao().observeForConversation(id).collect { entities ->
                _state.update { it.copy(messages = entities.map { e -> ChatMessage.fromEntity(e) }) }
            }
        }
    }

    fun selectConversation(id: String) {
        if (_state.value.conversationId == id) return
        messagesJob?.cancel()
        _state.update { it.copy(conversationId = id, messages = emptyList(), streamingText = "", error = null) }
        messagesJob = viewModelScope.launch {
            database.messageDao().observeForConversation(id).collect { entities ->
                _state.update { it.copy(messages = entities.map { e -> ChatMessage.fromEntity(e) }) }
            }
        }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            database.conversationDao().delete(id)
            if (_state.value.conversationId == id) createConversation()
        }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _state.value.isRunning) return
        viewModelScope.launch {
            _state.update { it.copy(isRunning = true, error = null, streamingText = "", activeTool = null) }
            val id = _state.value.conversationId.ifBlank { UUID.randomUUID().toString() }
            if (_state.value.conversationId.isBlank()) {
                messagesJob?.cancel()
                messagesJob = viewModelScope.launch {
                    database.messageDao().observeForConversation(id).collect { entities ->
                        _state.update { it.copy(messages = entities.map { e -> ChatMessage.fromEntity(e) }) }
                    }
                }
            }
            runner.run(id, trimmed, ::handleEvent)
            _state.update { it.copy(isRunning = false, streamingText = "", activeTool = null) }
        }
    }

    fun dismissError() {
        _state.update { it.copy(error = null) }
    }

    private fun handleEvent(event: AgentEvent) {
        when (event) {
            is AgentEvent.ContentDelta -> _state.update { it.copy(streamingText = it.streamingText + event.text) }
            is AgentEvent.Saved -> {
                if (event.message.role == Role.ASSISTANT && event.message.toolCalls.isEmpty() &&
                    event.message.content.isNotBlank()
                ) {
                    _state.update { it.copy(streamingText = "") }
                }
            }
            is AgentEvent.ToolStarted -> _state.update { it.copy(activeTool = event.name) }
            is AgentEvent.ToolFinished -> _state.update { it.copy(activeTool = null) }
            is AgentEvent.Failed -> _state.update {
                it.copy(error = event.message, isRunning = false, streamingText = "", activeTool = null)
            }
            AgentEvent.Completed -> Unit
        }
    }
}
