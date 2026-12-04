package com.dotsagent.ai

import com.dotsagent.ai.model.ProviderProtocol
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
}
