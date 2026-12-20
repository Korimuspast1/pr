package com.phoneagent.app.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.phoneagent.app.agent.ChatMessage
import com.phoneagent.app.agent.Role
import com.phoneagent.app.agent.ToolCall
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    onOpenFiles: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    var menuOpen by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            viewModel.dismissError()
        }
    }

    LaunchedEffect(state.messages.size, state.streamingText) {
        val last = state.messages.size - 1
        if (last >= 0) listState.animateScrollToItem(last)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("PhoneAgent", style = MaterialTheme.typography.titleMedium)
                        val subtitle = state.activeProvider?.let { p ->
                            "${p.name} · ${p.model.ifBlank { "модель не выбрана" }}"
                        } ?: "провайдер не настроен"
                        Text(subtitle, style = MaterialTheme.typography.labelSmall)
                    }
                },
                actions = {
                    IconButton(onClick = onOpenFiles) {
                        Icon(Icons.Filled.Folder, contentDescription = "Файлы")
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Filled.Settings, contentDescription = "Настройки")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Filled.Add, contentDescription = "Диалоги")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Новый диалог") },
                                onClick = {
                                    menuOpen = false
                                    viewModel.createConversation()
                                },
                            )
                            if (state.conversations.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("— История —") },
                                    enabled = false,
                                    onClick = {},
                                )
                                state.conversations.forEach { conversation ->
                                    DropdownMenuItem(
                                        text = { Text(conversation.title, maxLines = 1) },
                                        onClick = {
                                            menuOpen = false
                                            viewModel.selectConversation(conversation.id)
                                        },
                                        trailingIcon = {
                                            IconButton(
                                                onClick = { viewModel.deleteConversation(conversation.id) },
                                            ) {
                                                Icon(
                                                    Icons.Filled.Delete,
                                                    contentDescription = "Удалить диалог",
                                                    modifier = Modifier.width(18.dp),
                                                )
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
        bottomBar = {
            Column {
                if (state.activeTool != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.width(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Выполняю: ${state.activeTool}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = input,
                        onValueChange = { input = it },
                        modifier = Modifier.weight(1f),
                        placeholder = { Text("Спросите что-нибудь…") },
                        maxLines = 5,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    )
                    Spacer(Modifier.width(8.dp))
                    IconButton(
                        onClick = {
                            val text = input
                            input = ""
                            viewModel.send(text)
                        },
                        enabled = !state.isRunning,
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Отправить")
                    }
                }
            }
        },
    ) { padding ->
        if (state.messages.isEmpty() && state.streamingText.isBlank()) {
            EmptyState(
                hasProvider = state.activeProvider != null,
                onOpenSettings = onOpenSettings,
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(state.messages, key = { it.id }) { message ->
                    MessageRow(message)
                }
                if (state.streamingText.isNotBlank()) {
                    item(key = "streaming") {
                        AssistantBubble(text = state.streamingText, streaming = true)
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState(hasProvider: Boolean, onOpenSettings: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("PhoneAgent", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(8.dp))
        Text(
            if (hasProvider) {
                "Я могу читать и править файлы на телефоне, запускать команды в терминале, " +
                    "сортировать папки, запускать и устанавливать приложения.\n\n" +
                    "Например: «разбери файлы в папке Downloads» или «покажи, сколько места занято»."
            } else {
                "Сначала добавьте своего провайдера: адрес API, ключ и модель. " +
                    "Модели можно подхватить автоматически."
            },
            style = MaterialTheme.typography.bodyMedium,
        )
        if (!hasProvider) {
            Spacer(Modifier.height(16.dp))
            androidx.compose.material3.Button(onClick = onOpenSettings) {
                Text("Открыть настройки")
            }
        }
    }
}

@Composable
private fun MessageRow(message: ChatMessage) {
    when (message.role) {
        Role.USER -> Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 300.dp)
                    .background(
                        MaterialTheme.colorScheme.primaryContainer,
                        RoundedCornerShape(16.dp),
                    )
                    .padding(12.dp),
            ) {
                Text(message.content, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }

        Role.ASSISTANT -> Column(modifier = Modifier.fillMaxWidth()) {
            if (message.content.isNotBlank()) AssistantBubble(message.content)
            message.toolCalls.forEach { call -> ToolCallCard(call) }
        }

        Role.TOOL -> ToolResultCard(message)

        Role.SYSTEM -> Text(
            message.content,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.fillMaxWidth(),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
    }
}

@Composable
private fun AssistantBubble(text: String, streaming: Boolean = false) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(16.dp))
            .padding(12.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium)
        if (streaming) {
            Spacer(Modifier.height(4.dp))
            Text("▍", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun ToolCallCard(call: ToolCall) {
    var expanded by remember { mutableStateOf(false) }
    val pretty = remember(call.arguments) {
        runCatching { JSONObject(call.arguments).toString(2) }.getOrDefault(call.arguments)
    }
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("⚙ ${call.name}", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.weight(1f))
                androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "скрыть" else "аргументы")
                }
            }
            if (expanded) {
                Text(
                    pretty,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        }
    }
}

@Composable
private fun ToolResultCard(message: ChatMessage) {
    var expanded by remember { mutableStateOf(false) }
    val clipped = if (message.content.length > 600 && !expanded) message.content.take(600) + "…" else message.content
    Card(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(modifier = Modifier.padding(10.dp)) {
            Text(
                "→ ${message.toolName ?: "инструмент"}",
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                clipped,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            )
            if (message.content.length > 600) {
                androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "свернуть" else "показать всё")
                }
            }
        }
    }
}
