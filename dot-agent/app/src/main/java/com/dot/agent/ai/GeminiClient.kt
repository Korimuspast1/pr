package com.dot.agent.ai

import com.dot.agent.data.ModelInfo
import com.dot.agent.data.ProviderConfig
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Google Gemini `v1beta` REST API (`generateContent` / `streamGenerateContent`).
 * Auth via the `x-goog-api-key` header, so the key never ends up in a URL.
 */
class GeminiClient(private val provider: ProviderConfig) : ProviderClient {

    private val base: String get() = provider.normalizedBaseUrl()

    private fun headers(): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("x-goog-api-key", provider.apiKey)
        provider.extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) put(k, v) }
    }

    override fun listModels(): List<ModelInfo> {
        requireKey()
        val response = Http.get("$base/models", headers())
        if (!response.ok) throw AiException(Http.describeError(response.status, response.body))
        val root = JSONObject(response.body)
        val array = root.optJSONArray("models") ?: JSONArray()
        return (0 until array.length()).mapNotNull { i ->
            val item = array.optJSONObject(i) ?: return@mapNotNull null
            // "models/gemini-2.5-flash" → the id the API expects in the path
            val name = item.optString("name").removePrefix("models/")
            if (name.isBlank()) null else ModelInfo(id = name, displayName = item.optString("displayName").ifBlank { null })
        }.distinctBy { it.id }
    }

    override fun complete(request: ChatRequest): Completion {
        requireKey()
        val body = JSONObject()
        val system = request.messages.filter { it.role == MsgRole.SYSTEM }
            .joinToString("\n") { it.text }
        if (system.isNotBlank()) {
            body.put("systemInstruction", JSONObject().put("parts", JSONArray(listOf(JSONObject().put("text", system)))))
        }
        body.put("contents", wireContents(request.messages.filter { it.role != MsgRole.SYSTEM }))
        if (request.tools.isNotEmpty()) {
            body.put(
                "tools",
                JSONArray(
                    listOf(
                        JSONObject().put(
                            "functionDeclarations",
                            JSONArray(request.tools.map { spec ->
                                JSONObject().apply {
                                    put("name", spec.name)
                                    put("description", spec.description)
                                    put("parameters", spec.parameters)
                                }
                            }),
                        ),
                    ),
                ),
            )
        }
        body.put("generationConfig", JSONObject().put("temperature", request.temperature))

        val safeModel = URLEncoder.encode(request.model, "UTF-8").replace("+", "%20")
        if (request.onToken != null) {
            val text = StringBuilder()
            val calls = mutableListOf<ToolCall>()
            Http.postJsonStream(
                "$base/models/$safeModel:streamGenerateContent?alt=sse",
                headers(),
                body.toString(),
            ) { payload ->
                val chunk = JSONObject(payload)
                val parts = chunk.optJSONArray("candidates")
                    ?.optJSONObject(0)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts")
                    ?: JSONArray()
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    part.optString("text").takeIf { it.isNotEmpty() }?.let { piece ->
                        text.append(piece)
                        request.onToken?.invoke(piece)
                    }
                    part.optJSONObject("functionCall")?.let { call ->
                        val name = call.optString("name")
                        if (name.isNotBlank()) {
                            calls += ToolCall(
                                id = "gem_${calls.size}",
                                name = name,
                                args = call.optJSONObject("args") ?: JSONObject(),
                            )
                        }
                    }
                }
            }
            return Completion(text.toString(), calls)
        }

        val response = Http.postJson("$base/models/$safeModel:generateContent", headers(), body.toString())
        if (!response.ok) throw AiException(Http.describeError(response.status, response.body))
        val root = JSONObject(response.body)
        val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw AiException("Gemini вернул пустой ответ: ${response.body.take(200)}")
        val parts = candidate.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            part.optString("text").takeIf { it.isNotEmpty() }?.let { text.append(it) }
            part.optJSONObject("functionCall")?.let { call ->
                val name = call.optString("name")
                if (name.isNotBlank()) {
                    calls += ToolCall(
                        id = "gem_${calls.size}",
                        name = name,
                        args = call.optJSONObject("args") ?: JSONObject(),
                    )
                }
            }
        }
        return Completion(text.toString(), calls, truncated = candidate.optString("finishReason") == "MAX_TOKENS")
    }

    private fun requireKey() {
        if (provider.apiKey.isBlank()) throw AiException("Не задан API-ключ для «${provider.name}»")
    }

    private fun wireContents(messages: List<Msg>): JSONArray {
        val out = JSONArray()
        messages.forEach { msg ->
            val role = if (msg.role == MsgRole.ASSISTANT) "model" else "user"
            val parts = JSONArray()
            when (msg.role) {
                MsgRole.TOOL -> parts.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject().apply {
                            put("name", msg.toolName ?: "")
                            put("response", JSONObject().put("result", msg.text))
                        },
                    ),
                )
                else -> {
                    if (msg.text.isNotBlank()) parts.put(JSONObject().put("text", msg.text))
                    msg.images.forEach { shot ->
                        parts.put(
                            JSONObject().put(
                                "inlineData",
                                JSONObject().apply {
                                    put("mimeType", "image/png")
                                    put("data", shot.base64Png)
                                },
                            ),
                        )
                    }
                    msg.toolCalls.forEach { call ->
                        parts.put(
                            JSONObject().put(
                                "functionCall",
                                JSONObject().apply {
                                    put("name", call.name)
                                    put("args", call.args)
                                },
                            ),
                        )
                    }
                    if (parts.length() == 0) parts.put(JSONObject().put("text", " "))
                }
            }
            out.put(JSONObject().put("role", role).put("parts", parts))
        }
        return out
    }
}