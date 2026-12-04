package com.dot.agent.ui.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.dot.agent.ai.ChatService
import com.dot.agent.ai.Msg
import com.dot.agent.ai.MsgRole
import com.dot.agent.data.ChatMessage
import com.dot.agent.data.SettingsRepository
import com.dot.agent.ui.components.Badge
import com.dot.agent.ui.components.DotCard
import com.dot.agent.ui.components.Hint
import com.dot.agent.ui.theme.AccentBlue
import com.dot.agent.ui.theme.GeminiPurple
import com.dot.agent.ui.theme.Ink
import com.dot.agent.ui.theme.Surface
import com.dot.agent.ui.theme.SurfaceHigh
import com.dot.agent.ui.theme.SurfaceStroke
import com.dot.agent.ui.theme.TextMuted
import com.dot.agent.ui.theme.TextPrimary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Ordinary conversation with the selected model — no phone control.
 * Handy for questions, and it keeps working when the accessibility service is off.
 */
@Composable
fun ChatScreen(onBack: () -> Unit) {
    val vm: ChatViewModel = viewModel()
    val messages by vm.messages.collectAsStateWithLifecycle()
    val streaming by vm.streaming.collectAsStateWithLifecycle()
    val state by SettingsRepository.state.collectAsState()
    var draft by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.animateScrollToItem(messages.size - 1)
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
                Text("Чат", color = TextPrimary, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                Badge(text = state.activeModel?.substringAfterLast('/') ?: "модель не выбрана")
            }

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    DotCard {
                        Text("Свободный разговор", color = TextPrimary, style = MaterialTheme.typography.titleMedium)
                        Hint(
                            "Здесь модель просто отвечает и не трогает телефон. " +
                                "Чтобы она нажимала кнопки — вернись на главную и поставь задачу.",
                        )
                    }
                }
                items(messages, key = { it.id }) { message ->
                    MessageBubble(message)
                }
                if (streaming) {
                    item { Badge(text = "печатает…") }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                shape = RoundedCornerShape(28.dp),
                color = Surface,
                border = BorderStroke(1.dp, SurfaceStroke),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    TextField(
                        value = draft,
                        onValueChange = { draft = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Спроси что-нибудь…", color = TextMuted) },
                        maxLines = 4,
                        shape = RoundedCornerShape(20.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { vm.submit(draft); draft = "" }),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            cursorColor = AccentBlue,
                        ),
                    )
                    IconButton(
                        onClick = { vm.submit(draft); draft = "" },
                        enabled = !streaming,
                    ) {
                        Icon(Icons.Default.Send, contentDescription = "Отправить", tint = GeminiPurple)
                    }
                }
            }
        }
    }
}

@Composable
private fun MessageBubble(message: ChatMessage) {
    val isUser = message.role == ChatMessage.Role.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (isUser) AccentBlue.copy(alpha = 0.16f) else SurfaceHigh,
            modifier = Modifier.widthIn(max = 320.dp),
        ) {
            Text(
                text = message.text,
                color = TextPrimary,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

class ChatViewModel : ViewModel() {

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _streaming = MutableStateFlow(false)
    val streaming: StateFlow<Boolean> = _streaming.asStateFlow()

    fun submit(raw: String) {
        val text = raw.trim()
        if (text.isEmpty() || _streaming.value) return
        val state = SettingsRepository.state.value
        val provider = state.activeProvider
        val model = state.activeModel

        _messages.value = _messages.value + ChatMessage(role = ChatMessage.Role.USER, text = text)
        if (provider == null || model.isNullOrBlank()) {
            _messages.value = _messages.value + ChatMessage(
                role = ChatMessage.Role.ASSISTANT,
                text = "Нет провайдера или модели. Открой Настройки и добавь провайдера — список моделей подтянется сам.",
            )
            return
        }

        _streaming.value = true
        viewModelScope.launch {
            val history = _messages.value
                .filter { it.role != ChatMessage.Role.SYSTEM }
                .map {
                    Msg(
                        role = if (it.role == ChatMessage.Role.USER) MsgRole.USER else MsgRole.ASSISTANT,
                        text = it.text,
                    )
                }
            val answer = runCatching {
                ChatService.ask(provider, model, history, state.settings.temperature)
            }.getOrElse { "Ошибка: ${it.message}" }
            _messages.value = _messages.value + ChatMessage(role = ChatMessage.Role.ASSISTANT, text = answer)
            _streaming.value = false
        }
    }
}