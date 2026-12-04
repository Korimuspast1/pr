package com.dot.agent.ai

import com.dot.agent.data.ProviderConfig

/**
 * Plain question→answer chat with the selected model (no phone control).
 * The agent lives in [com.dot.agent.agent.AgentEngine]; this is the "just talk
 * to the model" path used by the Chat screen.
 */
object ChatService {

    private const val SYSTEM_PROMPT =
        "Ты — Dot, голосовой и текстовый помощник на Android. Отвечай коротко, по делу и на языке пользователя. " +
            "Если пользователь просит что-то сделать на телефоне, объясни, что для этого нужно запустить режим агента."

    suspend fun ask(
        provider: ProviderConfig,
        model: String,
        history: List<Msg>,
        temperature: Double = 0.4,
        onToken: ((String) -> Unit)? = null,
    ): String {
        val messages = listOf(Msg(MsgRole.SYSTEM, SYSTEM_PROMPT)) + history
        val completion = Providers.complete(
            provider,
            ChatRequest(
                model = model,
                messages = messages,
                tools = emptyList(),
                temperature = temperature,
                onToken = onToken,
            ),
        )
        return completion.text.trim()
    }
}