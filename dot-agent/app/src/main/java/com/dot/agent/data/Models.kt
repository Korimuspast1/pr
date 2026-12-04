package com.dot.agent.data

/**
 * Domain model of everything the app persists. Kept deliberately plain so it
 * can be serialised with a single JSON blob (see [SettingsRepository]).
 */

enum class ProviderKind(val label: String) {
    /** OpenAI /v1/chat/completions — covers OpenAI, OpenRouter, Groq, Together, LM Studio, ... */
    OPENAI_COMPATIBLE("OpenAI-совместимый"),

    /** Anthropic /v1/messages with x-api-key. */
    ANTHROPIC("Anthropic"),

    /** Google Gemini v1beta models. */
    GEMINI("Google Gemini"),
    ;

    companion object {
        fun fromName(raw: String?): ProviderKind =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: OPENAI_COMPATIBLE
    }
}

data class ProviderConfig(
    val id: String,
    val name: String,
    val kind: ProviderKind = ProviderKind.OPENAI_COMPATIBLE,
    val baseUrl: String = "",
    val apiKey: String = "",
    /** Optional extra headers, e.g. OpenRouter's HTTP-Referer / X-Title. */
    val extraHeaders: Map<String, String> = emptyMap(),
) {
    /** Trailing-slash-free, scheme-complete base URL. */
    fun normalizedBaseUrl(): String {
        var url = baseUrl.trim().trimEnd('/')
        if (url.isEmpty()) return url
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://$url"
        return when (kind) {
            // OpenAI-style endpoints already contain /v1 in every provider we know of;
            // if the user pasted a bare host, add it for them.
            ProviderKind.OPENAI_COMPATIBLE ->
                if (url.endsWith("/v1") || url.contains("/api")) url else "$url/v1"
            ProviderKind.ANTHROPIC ->
                if (url.endsWith("/v1")) url else "$url/v1"
            ProviderKind.GEMINI ->
                if (url.endsWith("/v1beta")) url else "$url/v1beta"
        }
    }
}

data class ModelInfo(
    val id: String,
    val displayName: String? = null,
) {
    val label: String get() = displayName?.takeIf { it.isNotBlank() } ?: id
}

data class AgentSettings(
    val activeProviderId: String? = null,
    val activeModelId: String? = null,
    val maxSteps: Int = 14,
    val sendScreenshots: Boolean = false,
    val voiceInput: Boolean = true,
    val speechLocale: String = "ru-RU",
    val speakReplies: Boolean = false,
    val showBubble: Boolean = true,
    val autoStartOnBoot: Boolean = true,
    /** Empty set == no restriction. Otherwise only these packages may be automated. */
    val allowedPackages: Set<String> = emptySet(),
    val temperature: Double = 0.2,
)

/** One line in the live agent log shown in the app and in the bubble. */
data class AgentStep(
    val index: Int,
    val title: String,
    val detail: String = "",
    val ok: Boolean = true,
    val ts: Long = System.currentTimeMillis(),
)

enum class AgentPhase { IDLE, THINKING, ACTING, OBSERVING, DONE, FAILED, CANCELLED }

data class AgentRunState(
    val phase: AgentPhase = AgentPhase.IDLE,
    val task: String = "",
    val step: Int = 0,
    val maxSteps: Int = 0,
    val steps: List<AgentStep> = emptyList(),
    val answer: String = "",
    val error: String? = null,
) {
    val busy: Boolean get() = phase == AgentPhase.THINKING || phase == AgentPhase.ACTING || phase == AgentPhase.OBSERVING
    val progress: Float
        get() = if (maxSteps <= 0) 0f else (step.toFloat() / maxSteps.toFloat()).coerceIn(0f, 1f)
}

data class ChatMessage(
    val id: Long = System.nanoTime(),
    val role: Role,
    val text: String,
) {
    enum class Role { USER, ASSISTANT, SYSTEM }
}