package com.dotsagent.ai

import com.dotsagent.ai.model.AgentRunState
import com.dotsagent.ai.model.ChatTurn
import com.dotsagent.ai.model.ProviderProtocol
import com.dotsagent.ai.model.TaskSession
import com.dotsagent.ai.network.AiApiClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiApiClientTest {

    @Test
    fun normalizeBaseUrl_stripsEndpointSuffixesAndAddsHttps() {
        assertEquals(
            "https://openrouter.ai/api/v1",
            AiApiClient.normalizeBaseUrl(
                "https://openrouter.ai/api/v1/chat/completions/",
                ProviderProtocol.OPENAI_COMPATIBLE
            )
        )
        assertEquals(
            "https://api.deepseek.com/v1",
            AiApiClient.normalizeBaseUrl("api.deepseek.com/v1/", ProviderProtocol.OPENAI_COMPATIBLE)
        )
    }

    @Test
    fun parseOpenAiOrOpenRouterModels_filtersNonChatAndDetectsVision() {
        val raw = """
            {
              "data": [
                {
                  "id": "text-embedding-3-large",
                  "object": "model"
                },
                {
                  "id": "whisper-1",
                  "object": "model"
                },
                {
                  "id": "google/gemini-2.5-flash",
                  "name": "Google: Gemini 2.5 Flash",
                  "context_length": 1048576,
                  "architecture": { "modality": "text+image->text" }
                },
                {
                  "id": "deepseek/deepseek-chat",
                  "name": "DeepSeek V3"
                }
              ]
            }
        """.trimIndent()

        val parsed = AiApiClient.parseOpenAiOrAnthropicModelsJson(raw)
        assertEquals(2, parsed.size)
        val gemini = parsed.first { it.id == "google/gemini-2.5-flash" }
        val deepseek = parsed.first { it.id == "deepseek/deepseek-chat" }

        assertTrue(gemini.supportsVision)
        assertFalse(deepseek.supportsVision)
        assertEquals("google/gemini-2.5-flash", AiApiClient.pickRecommendedModel(parsed))
    }

    @Test
    fun parseGeminiModels_extractsGenerateContentModelsOnly() {
        val raw = """
            {
              "models": [
                {
                  "name": "models/gemini-2.5-flash",
                  "displayName": "Gemini 2.5 Flash",
                  "supportedGenerationMethods": ["generateContent", "countTokens"],
                  "inputTokenLimit": 1048576
                },
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Text Embedding 004",
                  "supportedGenerationMethods": ["embedContent"]
                }
              ]
            }
        """.trimIndent()

        val parsed = AiApiClient.parseGeminiModelsJson(raw)
        assertEquals(1, parsed.size)
        assertEquals("gemini-2.5-flash", parsed[0].id)
        assertTrue(parsed[0].supportsVision)
    }

    @Test
    fun parseDecisionFromLlmOutput_handlesReasoningThinkTagsAndCodeFences() {
        val raw = """
            <think>
            Пользователь попросил открыть Telegram и написать привет.
            Сначала запустим приложение Telegram через open_app.
            </think>
            ```json
            {
              "thought": "Открываю Telegram напрямую",
              "status_text": "Запускаю Telegram",
              "action": "open_app",
              "app_name": "Telegram"
            }
            ```
        """.trimIndent()

        val decision = AiApiClient.parseDecisionFromLlmOutput(raw)
        assertEquals("open_app", decision.action)
        assertEquals("Telegram", decision.appName)
        assertEquals("Запускаю Telegram", decision.statusText)
    }

    @Test
    fun taskSession_secondMessageStaysInSameChatAndPreservesAllTurns() {
        val turn1 = ChatTurn(
            userMessage = "Открой Телеграм и зайди в чат Друг",
            assistantSummary = "Чат Друг открыт",
            state = AgentRunState.COMPLETED,
        )
        val initialChat = TaskSession(
            userGoal = turn1.userMessage,
            providerModelLabel = "Gemini • gemini-2.5-flash",
            state = AgentRunState.COMPLETED,
            finalSummary = turn1.assistantSummary,
            turns = listOf(turn1),
        )

        val turn2 = ChatTurn(
            userMessage = "Напиши ему ещё привет как дела",
            state = AgentRunState.THINKING,
        )
        val afterSecondMsg = initialChat.appendTurn(turn2).updateLastTurn {
            it.copy(
                state = AgentRunState.COMPLETED,
                assistantSummary = "Второе сообщение отправлено в этот же чат",
            )
        }

        // Same chat ID and title — NOT a new 2nd chat!
        assertEquals(initialChat.id, afterSecondMsg.id)
        assertEquals("Открой Телеграм и зайди в чат Друг", afterSecondMsg.userGoal)
        assertEquals(2, afterSecondMsg.turns.size)
        assertEquals("Открой Телеграм и зайди в чат Друг", afterSecondMsg.turns[0].userMessage)
        assertEquals("Чат Друг открыт", afterSecondMsg.turns[0].assistantSummary)
        assertEquals("Напиши ему ещё привет как дела", afterSecondMsg.turns[1].userMessage)
        assertEquals("Второе сообщение отправлено в этот же чат", afterSecondMsg.turns[1].assistantSummary)

        // JSON persistence round-trip preserves all turns in the same chat
        val restored = TaskSession.fromJson(afterSecondMsg.toJson())
        assertEquals(initialChat.id, restored.id)
        assertEquals(2, restored.turns.size)
        assertEquals("Напиши ему ещё привет как дела", restored.activeTurn.userMessage)
    }

    @Test
    fun parseOpenAiBodyOrSse_handlesStreamChunksAndHumanizesStreamErrors() {
        val sseStream = """
            : keep-alive
            data: {"choices":[{"delta":{"content":"```json\n{\"thought\":\"Вижу меню игры Drone Flames\","}}]}
            data: {"choices":[{"delta":{"content":"\"status_text\":\"Нажимаю Новый мир\",\"action\":\"tap_xy\",\"x\":500,\"y\":640}\n```"}}]}
            data: [DONE]
        """.trimIndent()

        val joined = AiApiClient.parseOpenAiBodyOrSse(sseStream)
        val decision = AiApiClient.parseDecisionFromLlmOutput(joined)
        assertEquals("tap_xy", decision.action)
        assertEquals(500, decision.x)
        assertEquals(640, decision.y)

        // Never leak raw com.android.okhttp.Address@... strings to UI
        val friendly = AiApiClient.humanizeThrowable(
            java.io.IOException("unexpected end of stream on com.android.okhttp.Address@93f23fc9")
        )
        assertFalse(friendly.contains("okhttp.Address"))
        assertTrue(friendly.contains("Повторить"))

        // Router models (coding-router, arena-router) support Vision and win default model selection
        assertTrue(AiApiClient.inferVisionSupport("coding-router", null))
    }
}
