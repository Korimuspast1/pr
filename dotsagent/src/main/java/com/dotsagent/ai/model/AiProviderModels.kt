package com.dotsagent.ai.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class ProviderProtocol(val label: String) {
    OPENAI_COMPATIBLE("OpenAI-совместимый (/v1)"),
    GEMINI_NATIVE("Google Gemini API (Native)"),
    ANTHROPIC_NATIVE("Anthropic Claude API (Native)")
}

data class ProviderPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val protocol: ProviderProtocol,
    val defaultBaseUrl: String,
    val keyPlaceholder: String,
    val requiresApiKey: Boolean = true,
)

object BuiltInPresets {
    val all: List<ProviderPreset> = listOf(
        ProviderPreset(
            id = "openrouter",
            title = "OpenRouter",
            subtitle = "Сотни моделей (Gemini, Claude, GPT, DeepSeek, Qwen)",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://openrouter.ai/api/v1",
            keyPlaceholder = "sk-or-v1-...",
        ),
        ProviderPreset(
            id = "gemini",
            title = "Google Gemini (AI Studio)",
            subtitle = "Прямой ключ Google AI Studio • Автоподхват всех Gemini",
            protocol = ProviderProtocol.GEMINI_NATIVE,
            defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta",
            keyPlaceholder = "AIzaSy...",
        ),
        ProviderPreset(
            id = "openai",
            title = "OpenAI",
            subtitle = "GPT-4.1, GPT-4o, GPT-5 и все модели аккаунта",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://api.openai.com/v1",
            keyPlaceholder = "sk-proj-...",
        ),
        ProviderPreset(
            id = "deepseek",
            title = "DeepSeek",
            subtitle = "DeepSeek-Chat (V3) и DeepSeek-Reasoner (R1)",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://api.deepseek.com/v1",
            keyPlaceholder = "sk-...",
        ),
        ProviderPreset(
            id = "groq",
            title = "Groq Cloud",
            subtitle = "Сверхбыстрые Llama 4 / Qwen / Vision модели",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://api.groq.com/openai/v1",
            keyPlaceholder = "gsk_...",
        ),
        ProviderPreset(
            id = "anthropic",
            title = "Anthropic Claude",
            subtitle = "Claude Sonnet / Opus / Haiku с поддержкой экрана",
            protocol = ProviderProtocol.ANTHROPIC_NATIVE,
            defaultBaseUrl = "https://api.anthropic.com/v1",
            keyPlaceholder = "sk-ant-...",
        ),
        ProviderPreset(
            id = "xai",
            title = "xAI (Grok)",
            subtitle = "Grok и Vision-модели через API xAI",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://api.x.ai/v1",
            keyPlaceholder = "xai-...",
        ),
        ProviderPreset(
            id = "mistral",
            title = "Mistral AI",
            subtitle = "Mistral Large, Pixtral Vision, Codestral",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://api.mistral.ai/v1",
            keyPlaceholder = "Ключ Mistral API...",
        ),
        ProviderPreset(
            id = "custom",
            title = "Свой провайдер / Прокси / Локальный",
            subtitle = "Любой совместимый URL (LiteLLM, Ollama, vLLM, OneAPI)",
            protocol = ProviderProtocol.OPENAI_COMPATIBLE,
            defaultBaseUrl = "https://",
            keyPlaceholder = "API-ключ (можно оставить пустым для локального)",
            requiresApiKey = false,
        ),
    )

    fun byId(id: String): ProviderPreset =
        all.firstOrNull { it.id == id } ?: all.last()
}

data class ModelInfo(
    val id: String,
    val displayName: String = id,
    val supportsVision: Boolean = false,
    val contextLength: Int = 0,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("displayName", displayName)
        put("supportsVision", supportsVision)
        put("contextLength", contextLength)
    }

    companion object {
        fun fromJson(obj: JSONObject): ModelInfo = ModelInfo(
            id = obj.optString("id"),
            displayName = obj.optString("displayName").ifBlank { obj.optString("id") },
            supportsVision = obj.optBoolean("supportsVision", false),
            contextLength = obj.optInt("contextLength", 0),
        )
    }
}

data class ProviderConfig(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val presetId: String,
    val protocol: ProviderProtocol,
    val baseUrl: String,
    val apiKey: String,
    val selectedModel: String = "",
    val cachedModels: List<ModelInfo> = emptyList(),
    val lastSyncedAt: Long = 0L,
) {
    val activeModelInfo: ModelInfo?
        get() = cachedModels.firstOrNull { it.id == selectedModel }

    val displayModelShort: String
        get() {
            if (selectedModel.isBlank()) return "Выбрать модель"
            val clean = selectedModel.substringAfterLast('/')
            return if (clean.length > 24) clean.take(22) + "…" else clean
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("presetId", presetId)
        put("protocol", protocol.name)
        put("baseUrl", baseUrl)
        put("apiKey", apiKey)
        put("selectedModel", selectedModel)
        put("lastSyncedAt", lastSyncedAt)
        val arr = JSONArray()
        cachedModels.forEach { arr.put(it.toJson()) }
        put("cachedModels", arr)
    }

    companion object {
        fun fromJson(obj: JSONObject): ProviderConfig {
            val modelsArr = obj.optJSONArray("cachedModels") ?: JSONArray()
            val models = buildList {
                for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optJSONObject(i) ?: continue
                    val parsed = ModelInfo.fromJson(m)
                    if (parsed.id.isNotBlank()) add(parsed)
                }
            }
            val protoName = obj.optString("protocol", ProviderProtocol.OPENAI_COMPATIBLE.name)
            val protocol = runCatching { ProviderProtocol.valueOf(protoName) }
                .getOrDefault(ProviderProtocol.OPENAI_COMPATIBLE)

            return ProviderConfig(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                name = obj.optString("name", "AI Provider"),
                presetId = obj.optString("presetId", "custom"),
                protocol = protocol,
                baseUrl = obj.optString("baseUrl"),
                apiKey = obj.optString("apiKey"),
                selectedModel = obj.optString("selectedModel"),
                cachedModels = models,
                lastSyncedAt = obj.optLong("lastSyncedAt", 0L),
            )
        }
    }
}

enum class VisionMode(val title: String, val subtitle: String) {
    AUTO("Автоматически", "Скриншот экрана для Vision-моделей, дерево UI для текстовых"),
    ALWAYS("Всегда со скриншотом", "Отправлять снимок экрана + разметку элементов (Android 11+)"),
    TREE_ONLY("Только UI-дерево", "Максимальная скорость и экономия токенов без скриншотов")
}

data class AgentSettings(
    val activeProviderId: String = "",
    val visionMode: VisionMode = VisionMode.AUTO,
    val maxSteps: Int = 25,
    val stepDelayMs: Long = 1350L,
    val floatingBubbleEnabled: Boolean = false,
    val autoCollapseToBubbleOnStart: Boolean = true,
    val ttsVoiceReply: Boolean = false,
    val autoSubmitVoice: Boolean = true,
    val volumeDownEmergencyStop: Boolean = true,
    val showTouchRipple: Boolean = true,
    val incognitoMode: Boolean = false,
    val voiceLocale: String = "ru-RU",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("activeProviderId", activeProviderId)
        put("visionMode", visionMode.name)
        put("maxSteps", maxSteps)
        put("stepDelayMs", stepDelayMs)
        put("floatingBubbleEnabled", floatingBubbleEnabled)
        put("autoCollapseToBubbleOnStart", autoCollapseToBubbleOnStart)
        put("ttsVoiceReply", ttsVoiceReply)
        put("autoSubmitVoice", autoSubmitVoice)
        put("volumeDownEmergencyStop", volumeDownEmergencyStop)
        put("showTouchRipple", showTouchRipple)
        put("incognitoMode", incognitoMode)
        put("voiceLocale", voiceLocale)
    }

    companion object {
        fun fromJson(obj: JSONObject): AgentSettings {
            val vm = runCatching {
                VisionMode.valueOf(obj.optString("visionMode", VisionMode.AUTO.name))
            }.getOrDefault(VisionMode.AUTO)
            return AgentSettings(
                activeProviderId = obj.optString("activeProviderId", ""),
                visionMode = vm,
                maxSteps = obj.optInt("maxSteps", 25).coerceIn(5, 80),
                stepDelayMs = obj.optLong("stepDelayMs", 1350L).coerceIn(500L, 5000L),
                floatingBubbleEnabled = obj.optBoolean("floatingBubbleEnabled", false),
                autoCollapseToBubbleOnStart = obj.optBoolean("autoCollapseToBubbleOnStart", true),
                ttsVoiceReply = obj.optBoolean("ttsVoiceReply", false),
                autoSubmitVoice = obj.optBoolean("autoSubmitVoice", true),
                volumeDownEmergencyStop = obj.optBoolean("volumeDownEmergencyStop", true),
                showTouchRipple = obj.optBoolean("showTouchRipple", true),
                incognitoMode = obj.optBoolean("incognitoMode", false),
                voiceLocale = obj.optString("voiceLocale", "ru-RU"),
            )
        }
    }
}

enum class AgentRunState {
    IDLE,
    LISTENING,
    THINKING,
    ACTING,
    PAUSED_FOR_USER,
    COMPLETED,
    ERROR,
    STOPPED;

    val isBusy: Boolean
        get() = this == THINKING || this == ACTING
}

data class AgentStepLog(
    val stepNumber: Int,
    val statusText: String,
    val thought: String,
    val actionLabel: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val isError: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("stepNumber", stepNumber)
        put("statusText", statusText)
        put("thought", thought)
        put("actionLabel", actionLabel)
        put("timestampMs", timestampMs)
        put("isError", isError)
    }

    companion object {
        fun fromJson(obj: JSONObject): AgentStepLog = AgentStepLog(
            stepNumber = obj.optInt("stepNumber", 1),
            statusText = obj.optString("statusText"),
            thought = obj.optString("thought"),
            actionLabel = obj.optString("actionLabel"),
            timestampMs = obj.optLong("timestampMs", 0L),
            isError = obj.optBoolean("isError", false),
        )
    }
}

data class ChatTurn(
    val id: String = UUID.randomUUID().toString(),
    val userMessage: String,
    val steps: List<AgentStepLog> = emptyList(),
    val assistantSummary: String = "",
    val pendingQuestion: String = "",
    val state: AgentRunState = AgentRunState.IDLE,
    val createdAtMs: Long = System.currentTimeMillis(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("userMessage", userMessage)
        put("assistantSummary", assistantSummary)
        put("pendingQuestion", pendingQuestion)
        put("state", state.name)
        put("createdAtMs", createdAtMs)
        val arr = JSONArray()
        steps.takeLast(35).forEach { arr.put(it.toJson()) }
        put("steps", arr)
    }

    companion object {
        fun fromJson(obj: JSONObject): ChatTurn {
            val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
            val parsedSteps = buildList {
                for (i in 0 until stepsArr.length()) {
                    stepsArr.optJSONObject(i)?.let { add(AgentStepLog.fromJson(it)) }
                }
            }
            val rawState = runCatching {
                AgentRunState.valueOf(obj.optString("state", AgentRunState.COMPLETED.name))
            }.getOrDefault(AgentRunState.COMPLETED)

            return ChatTurn(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                userMessage = obj.optString("userMessage"),
                steps = parsedSteps,
                assistantSummary = obj.optString("assistantSummary"),
                pendingQuestion = obj.optString("pendingQuestion"),
                state = if (rawState.isBusy) AgentRunState.STOPPED else rawState,
                createdAtMs = obj.optLong("createdAtMs", 0L),
            )
        }
    }
}

data class TaskSession(
    val id: String = UUID.randomUUID().toString(),
    val userGoal: String,
    val providerModelLabel: String,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis(),
    val state: AgentRunState = AgentRunState.IDLE,
    val finalSummary: String = "",
    val pendingQuestion: String = "",
    val steps: List<AgentStepLog> = emptyList(),
    val turns: List<ChatTurn> = listOf(
        ChatTurn(
            userMessage = userGoal,
            steps = steps,
            assistantSummary = finalSummary,
            pendingQuestion = pendingQuestion,
            state = state,
            createdAtMs = createdAtMs,
        )
    ),
) {
    val activeTurn: ChatTurn
        get() = turns.lastOrNull() ?: ChatTurn(
            userMessage = userGoal,
            steps = steps,
            assistantSummary = finalSummary,
            pendingQuestion = pendingQuestion,
            state = state,
        )

    fun appendTurn(
        newTurn: ChatTurn,
        newProviderModelLabel: String = providerModelLabel,
    ): TaskSession {
        val updatedTurns = turns + newTurn
        return copy(
            providerModelLabel = newProviderModelLabel,
            updatedAtMs = System.currentTimeMillis(),
            state = newTurn.state,
            finalSummary = newTurn.assistantSummary,
            pendingQuestion = newTurn.pendingQuestion,
            steps = newTurn.steps,
            turns = updatedTurns,
        )
    }

    fun updateLastTurn(transform: (ChatTurn) -> ChatTurn): TaskSession {
        val baseTurns = if (turns.isEmpty()) listOf(activeTurn) else turns
        val updatedLast = transform(baseTurns.last())
        val updatedTurns = baseTurns.dropLast(1) + updatedLast
        return copy(
            updatedAtMs = System.currentTimeMillis(),
            state = updatedLast.state,
            finalSummary = updatedLast.assistantSummary,
            pendingQuestion = updatedLast.pendingQuestion,
            steps = updatedLast.steps,
            turns = updatedTurns,
        )
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("userGoal", userGoal)
        put("providerModelLabel", providerModelLabel)
        put("createdAtMs", createdAtMs)
        put("updatedAtMs", updatedAtMs)
        put("state", state.name)
        put("finalSummary", finalSummary)
        put("pendingQuestion", pendingQuestion)
        val stepsArr = JSONArray()
        steps.takeLast(35).forEach { stepsArr.put(it.toJson()) }
        put("steps", stepsArr)

        val turnsArr = JSONArray()
        turns.takeLast(30).forEach { turnsArr.put(it.toJson()) }
        put("turns", turnsArr)
    }

    companion object {
        fun fromJson(obj: JSONObject): TaskSession {
            val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
            val parsedSteps = buildList {
                for (i in 0 until stepsArr.length()) {
                    stepsArr.optJSONObject(i)?.let { add(AgentStepLog.fromJson(it)) }
                }
            }
            val st = runCatching {
                AgentRunState.valueOf(obj.optString("state", AgentRunState.COMPLETED.name))
            }.getOrDefault(AgentRunState.COMPLETED)
            val safeState = if (st.isBusy) AgentRunState.STOPPED else st
            val goal = obj.optString("userGoal")
            val summary = obj.optString("finalSummary")
            val pending = obj.optString("pendingQuestion")
            val created = obj.optLong("createdAtMs", 0L)
            val updated = obj.optLong("updatedAtMs", created)

            val turnsArr = obj.optJSONArray("turns")
            val parsedTurns = if (turnsArr != null && turnsArr.length() > 0) {
                buildList {
                    for (i in 0 until turnsArr.length()) {
                        turnsArr.optJSONObject(i)?.let { add(ChatTurn.fromJson(it)) }
                    }
                }
            } else {
                listOf(
                    ChatTurn(
                        userMessage = goal,
                        steps = parsedSteps,
                        assistantSummary = summary,
                        pendingQuestion = pending,
                        state = safeState,
                        createdAtMs = created,
                    )
                )
            }

            val last = parsedTurns.last()
            return TaskSession(
                id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                userGoal = goal.ifBlank { parsedTurns.first().userMessage },
                providerModelLabel = obj.optString("providerModelLabel"),
                createdAtMs = created,
                updatedAtMs = updated,
                state = last.state,
                finalSummary = last.assistantSummary,
                pendingQuestion = last.pendingQuestion,
                steps = last.steps,
                turns = parsedTurns,
            )
        }
    }
}

data class ScreenElement(
    val index: Int,
    val className: String,
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val focused: Boolean,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2

    fun toPromptLine(screenW: Int, screenH: Int): String {
        val normX = if (screenW > 0) (centerX * 1000 / screenW).coerceIn(0, 1000) else 0
        val normY = if (screenH > 0) (centerY * 1000 / screenH).coerceIn(0, 1000) else 0
        val shortClass = className.substringAfterLast('.')
        val parts = mutableListOf<String>()
        parts.add("[$index] $shortClass")
        if (text.isNotBlank()) parts.add("text=\"${text.take(90).replace("\n", " ")}\"")
        if (contentDesc.isNotBlank() && contentDesc != text) {
            parts.add("desc=\"${contentDesc.take(70).replace("\n", " ")}\"")
        }
        if (viewId.isNotBlank()) parts.add("id=${viewId.substringAfterLast('/')}")
        val flags = buildList {
            if (clickable) add("click")
            if (editable) add("input")
            if (scrollable) add("scroll")
            if (checkable) add(if (checked) "checked" else "unchecked")
            if (focused) add("focused")
        }
        if (flags.isNotEmpty()) parts.add("(${flags.joinToString(",")})")
        parts.add("@($normX,$normY)")
        return parts.joinToString(" ")
    }
}

data class ScreenSnapshot(
    val packageName: String,
    val screenWidth: Int,
    val screenHeight: Int,
    val elements: List<ScreenElement>,
    val screenshotBase64Jpeg: String? = null,
)

data class AgentActionDecision(
    val thought: String,
    val statusText: String,
    val action: String,
    val elementId: Int = -1,
    val x: Int = -1,
    val y: Int = -1,
    val x2: Int = -1,
    val y2: Int = -1,
    val text: String = "",
    val clearFirst: Boolean = true,
    val pressEnter: Boolean = false,
    val direction: String = "down",
    val appName: String = "",
    val waitMs: Long = 1500L,
    val summary: String = "",
)
