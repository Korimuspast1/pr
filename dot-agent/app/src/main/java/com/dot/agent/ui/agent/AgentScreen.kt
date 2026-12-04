package com.dot.agent.ui.agent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dot.agent.agent.DotRuntime
import com.dot.agent.agent.DotService
import com.dot.agent.data.AgentPhase
import com.dot.agent.data.AgentRunState
import com.dot.agent.data.AgentStep
import com.dot.agent.ui.components.Badge
import com.dot.agent.ui.components.DotCard
import com.dot.agent.ui.components.Hint
import com.dot.agent.ui.components.PillButton
import com.dot.agent.ui.theme.GeminiPink
import com.dot.agent.ui.theme.GeminiPurple
import com.dot.agent.ui.theme.Ink
import com.dot.agent.ui.theme.SurfaceStroke
import com.dot.agent.ui.theme.TextMuted
import com.dot.agent.ui.theme.TextPrimary

/** Live journal of the current (or last) agent task. */
@Composable
fun AgentScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val run by DotRuntime.run.collectAsState()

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
                Text("Агент", color = TextPrimary, style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.weight(1f))
                Badge(text = phaseLabel(run))
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    DotCard {
                        Text(
                            text = run.task.ifBlank { "Задача не ставилась" },
                            color = TextPrimary,
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (run.busy) {
                            Spacer(Modifier.height(12.dp))
                            LinearProgressIndicator(
                                progress = { run.progress },
                                modifier = Modifier.fillMaxWidth(),
                                color = GeminiPurple,
                                trackColor = SurfaceStroke,
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "Шаг ${run.step} из ${run.maxSteps}",
                                color = TextMuted,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        if (!run.error.isNullOrBlank()) {
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = run.error!!,
                                color = GeminiPink,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (run.busy) {
                                PillButton(text = "Остановить", onClick = { DotRuntime.cancel() }, filled = false)
                            } else {
                                PillButton(
                                    text = "Показать кружок",
                                    onClick = { DotService.start(context) },
                                )
                            }
                        }
                    }
                }

                if (run.steps.isEmpty()) {
                    item {
                        Hint(
                            "Здесь появится каждый шаг: какое действие выбрала модель, куда нажала " +
                                "и что увидела на экране после этого.",
                        )
                    }
                }

                items(run.steps) { step ->
                    StepRow(step)
                }

                if (run.answer.isNotBlank()) {
                    item {
                        DotCard {
                            Text("Результат", color = TextMuted, style = MaterialTheme.typography.labelMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(run.answer, color = TextPrimary, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                item { Spacer(Modifier.height(20.dp)) }
            }
        }
    }
}

@Composable
private fun StepRow(step: AgentStep) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Badge(
            text = "${step.index}",
            color = if (step.ok) GeminiPurple.copy(alpha = 0.18f) else GeminiPink.copy(alpha = 0.18f),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(step.title, color = TextPrimary, style = MaterialTheme.typography.titleMedium)
            if (step.detail.isNotBlank()) {
                Text(step.detail, color = TextMuted, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun phaseLabel(run: AgentRunState): String = when (run.phase) {
    AgentPhase.IDLE -> "ожидает"
    AgentPhase.THINKING -> "думает"
    AgentPhase.ACTING -> "действует"
    AgentPhase.OBSERVING -> "смотрит"
    AgentPhase.DONE -> "готово"
    AgentPhase.FAILED -> "ошибка"
    AgentPhase.CANCELLED -> "остановлено"
}