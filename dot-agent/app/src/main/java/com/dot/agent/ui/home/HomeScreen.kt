package com.dot.agent.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.dot.agent.R
import com.dot.agent.agent.DotRuntime
import com.dot.agent.agent.DotService
import com.dot.agent.data.AgentPhase
import com.dot.agent.data.SettingsRepository
import com.dot.agent.ui.components.AssistantAvatar
import com.dot.agent.ui.components.Badge
import com.dot.agent.ui.components.DotCard
import com.dot.agent.ui.components.Hint
import com.dot.agent.ui.components.PillButton
import com.dot.agent.ui.components.Spark
import com.dot.agent.ui.components.StatusDot
import com.dot.agent.ui.components.SuggestionChip
import com.dot.agent.ui.theme.Ink
import com.dot.agent.ui.theme.Surface
import com.dot.agent.ui.theme.SurfaceStroke
import com.dot.agent.ui.theme.TextMuted
import com.dot.agent.ui.theme.TextPrimary

private val suggestions = listOf(
    "Открой YouTube и включи первое видео" to "▶",
    "Напиши в Telegram «привет, я приду на 10 минут раньше»" to "✉",
    "Поставь таймер на 15 минут" to "⏱",
    "Найди в настройках Punkt и включи его" to "⚙",
)

@Composable
fun HomeScreen(
    onOpenChat: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAgent: () -> Unit,
) {
    val context = LocalContext.current
    val state by SettingsRepository.state.collectAsState()
    val run by DotRuntime.run.collectAsState()
    val bubbleVisible by DotRuntime.bubbleVisible.collectAsState()
    var task by rememberSaveable { mutableStateOf("") }

    val permissions = remember(state, run.phase) { com.dot.agent.util.Permissions.status(context) }
    val model = state.activeModel
    val provider = state.activeProvider

    Scaffold(containerColor = Ink) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
        ) {
            TopBar(onOpenSettings = onOpenSettings, onOpenChat = onOpenChat)

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp),
            ) {
                Spacer(Modifier.height(18.dp))
                Text(
                    text = "Привет",
                    color = TextMuted,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    text = "Что сделаем?",
                    color = TextPrimary,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.SemiBold,
                )

                Spacer(Modifier.height(22.dp))
                suggestions.forEach { (text, glyph) ->
                    SuggestionChip(
                        text = text,
                        leading = glyph,
                        onClick = { task = text },
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                }

                Spacer(Modifier.height(14.dp))
                AgentCard(
                    modelLabel = model?.substringAfterLast('/') ?: "модель не выбрана",
                    providerLabel = provider?.name,
                    run = run,
                    bubbleVisible = bubbleVisible,
                    permissionsReady = permissions.ready,
                    onOpenAgent = onOpenAgent,
                    onOpenSettings = onOpenSettings,
                    onStart = {
                        DotService.start(context)
                        if (task.isNotBlank()) DotRuntime.submit(task) else onOpenAgent()
                    },
                    onStop = { DotRuntime.cancel() },
                )

                if (!permissions.ready) {
                    Spacer(Modifier.height(14.dp))
                    DotCard {
                        Text(
                            "Нужны два разрешения",
                            color = TextPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Hint("Без них Dot не сможет нажимать кнопки и показывать кружок поверх других приложений.")
                        Spacer(Modifier.height(10.dp))
                        PillButton(text = "Выдать разрешения", onClick = onOpenSettings)
                    }
                }
                Spacer(Modifier.height(24.dp))
            }

            Composer(
                value = task,
                onValueChange = { task = it },
                modelLabel = model?.substringAfterLast('/'),
                providerLabel = provider?.name,
                onSubmit = {
                    val text = task.trim()
                    if (text.isNotEmpty()) {
                        task = ""
                        DotService.start(context)
                        DotRuntime.submit(text)
                        onOpenAgent()
                    }
                },
                onMic = { /* handled in the bubble; here we just focus the field */ },
            )
        }
    }
}

@Composable
private fun TopBar(onOpenSettings: () -> Unit, onOpenChat: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onOpenSettings) {
            Icon(Icons.Default.Menu, contentDescription = "Настройки", tint = TextPrimary)
        }
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spark(size = 18.dp)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Dot",
                    color = TextPrimary,
                    style = MaterialTheme.typography.titleLarge,
                )
            }
        }
        IconButton(onClick = onOpenChat) {
            Icon(
                painter = painterResource(R.drawable.ic_chat),
                contentDescription = "Чат с моделью",
                tint = TextMuted,
            )
        }
    }
}

@Composable
private fun AgentCard(
    modelLabel: String,
    providerLabel: String?,
    run: com.dot.agent.data.AgentRunState,
    bubbleVisible: Boolean,
    permissionsReady: Boolean,
    onOpenAgent: () -> Unit,
    onOpenSettings: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val phaseLabel = when (run.phase) {
        AgentPhase.IDLE -> if (bubbleVisible) "Кружок на экране — жду задачу" else "Агент не запущен"
        AgentPhase.THINKING -> "Думаю…"
        AgentPhase.ACTING -> "Действую: ${run.steps.lastOrNull()?.title.orEmpty()}"
        AgentPhase.OBSERVING -> "Смотрю на экран…"
        AgentPhase.DONE -> "Готово"
        AgentPhase.FAILED -> "Ошибка"
        AgentPhase.CANCELLED -> "Остановлено"
    }

    DotCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AssistantAvatar(size = 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (run.task.isBlank()) "Агент" else run.task,
                    color = TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusDot(ok = permissionsReady)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "$phaseLabel · ${modelLabel}",
                        color = TextMuted,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                    )
                }
            }
        }

        if (run.busy) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { run.progress },
                modifier = Modifier.fillMaxWidth(),
                color = com.dot.agent.ui.theme.GeminiPurple,
                trackColor = SurfaceStroke,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = "Шаг ${run.step} из ${run.maxSteps}",
                color = TextMuted,
                style = MaterialTheme.typography.labelMedium,
            )
        }

        if (run.error != null) {
            Spacer(Modifier.height(10.dp))
            Text(
                text = run.error!!,
                color = com.dot.agent.ui.theme.GeminiPink,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton(
                text = if (run.busy) "Занят" else if (bubbleVisible) "Задача" else "Запустить",
                onClick = onStart,
                enabled = !run.busy,
            )
            PillButton(text = "Журнал", onClick = onOpenAgent, filled = false)
            if (run.busy) PillButton(text = "Стоп", onClick = onStop, filled = false)
        }
        if (providerLabel.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            PillButton(text = "Добавить провайдера", onClick = onOpenSettings, filled = false)
        }
    }
}

@Composable
private fun Composer(
    value: String,
    onValueChange: (String) -> Unit,
    modelLabel: String?,
    providerLabel: String?,
    onSubmit: () -> Unit,
    onMic: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(28.dp),
        color = Surface,
        tonalElevation = 0.dp,
        border = androidx.compose.foundation.BorderStroke(1.dp, SurfaceStroke),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                TextField(
                    value = value,
                    onValueChange = onValueChange,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Скажи, что сделать…", color = TextMuted) },
                    maxLines = 4,
                    shape = RoundedCornerShape(20.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary,
                        cursorColor = com.dot.agent.ui.theme.AccentBlue,
                    ),
                )
                IconButton(onClick = onMic, enabled = false) {
                    Icon(
                        painter = painterResource(R.drawable.ic_mic),
                        contentDescription = "Голосом (в кружке)",
                        tint = TextMuted,
                    )
                }
                IconButton(onClick = onSubmit) {
                    Icon(Icons.Default.Send, contentDescription = "Отправить", tint = com.dot.agent.ui.theme.AccentBlue)
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Badge(text = modelLabel ?: "выбери модель")
                if (!providerLabel.isNullOrBlank()) Badge(text = providerLabel!!)
                Spacer(Modifier.weight(1f))
                Text(
                    text = "агент управляет телефоном",
                    color = TextMuted,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
    }
}