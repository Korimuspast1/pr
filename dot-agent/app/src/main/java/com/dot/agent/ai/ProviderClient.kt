package com.dot.agent.ai

import com.dot.agent.data.ModelInfo
import com.dot.agent.data.ProviderConfig
import com.dot.agent.data.ProviderKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

class AiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** A PNG screenshot, base64-encoded (no `data:` prefix). */
data class Screenshot(val base64Png: String, val width: Int, val height: Int)

data class Completion(
    val text: String,
    val toolCalls: List<ToolCall>,
    /** True when the provider stopped early (max tokens). */
    val truncated: Boolean = false,
)

data class ChatRequest(
    val model: String,
    val messages: List<Msg>,
    val tools: List<ToolSpec>,
    val temperature: Double,
    /** Called with each text delta while streaming. */
    val onToken: ((String) -> Unit)? = null,
)

/**
 * One AI provider. Implementations map [Msg]/[ToolSpec] onto their own wire
 * format; everything above this interface is provider-neutral.
 *
 * Both methods block (they are plain HTTP), so always call them through
 * [Providers.complete] / [Providers.listModels], which hop to [Dispatchers.IO].
 */
interface ProviderClient {
    fun listModels(): List<ModelInfo>
    fun complete(request: ChatRequest): Completion
}

object Providers {
    fun client(provider: ProviderConfig): ProviderClient = when (provider.kind) {
        ProviderKind.OPENAI_COMPATIBLE -> OpenAiClient(provider)
        ProviderKind.ANTHROPIC -> AnthropicClient(provider)
        ProviderKind.GEMINI -> GeminiClient(provider)
    }

    suspend fun listModels(provider: ProviderConfig): List<ModelInfo> =
        withContext(Dispatchers.IO) { client(provider).listModels() }

    suspend fun complete(provider: ProviderConfig, request: ChatRequest): Completion =
        withContext(Dispatchers.IO) { client(provider).complete(request) }
}

/** Small helpers shared by the three wire formats. */
internal object JsonBits {
    fun stringifyArgs(args: JSONObject): String = args.toString()

    fun parseInt(value: Any?, fallback: Int): Int = when (value) {
        is Number -> value.toInt()
        is String -> value.toIntOrNull() ?: fallback
        else -> fallback
    }

    fun jsonString(value: Any?): String = value?.toString().orEmpty()
}