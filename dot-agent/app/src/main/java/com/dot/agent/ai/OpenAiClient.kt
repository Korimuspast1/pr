package com.dot.agent.ai

import com.dot.agent.data.ModelInfo
import com.dot.agent.data.ProviderConfig
import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI-compatible `/chat/completions` (+ `/models`).
 *
 * Works with OpenAI itself, OpenRouter, Groq, Together, DeepSeek, x.ai,
 * local LM Studio / llama.cpp servers and anything else speaking the same
 * dialect — which is why it is the default provider kind.
 */
class OpenAiClient(private val provider: ProviderConfig) : ProviderClient {

    private val base: String get() = provider.normalizedBaseUrl()

    private fun headers(): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("Authorization", "Bearer ${provider.apiKey}")
        provider.extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) put(k, v) }
    }

    override fun listModels(): List<ModelInfo> {
        requireKey()
        val response = Http.get("$base/models", headers())
        if (!response.ok) throw AiException(Http.describeError(response.status, response.body))
        val root = JSONObject(response.body)
        val array: JSONArray = when {
            root.opt("data") is JSONArray -> root.getJSONArray("data")
            root.opt("models") is JSONArray -> root.getJSONArray("models")
            response.body.trim().startsWith("[") -> JSONArray(response.body)
            else -> JSONArray()
        }
        return (0 until array.length()).mapNotNull { i ->
            val item = array.opt(i)
            when (item) {
                is JSONObject -> {
                    val id = item.optString("id").ifBlank { item.optString("name") }
                    if (id.isBlank()) null
                    else ModelInfo(id = id, displayName = item.optString("display_name").ifBlank { null })
                }
                is String -> ModelInfo(id = item)
                else -> null
            }
        }.distinctBy { it.id }
    }

    override fun complete(request: ChatRequest): Completion {
        requireKey()
        val body = JSONObject()
            .put("model", request.model)
            .put("temperature", request.temperature)
            .put("messages", wireMessages(request.messages))
        if (request.tools.isNotEmpty()) {
            body.put("tools", JSONArray(request.tools.map { it.toJson() }))
            body.put("tool_choice", "auto")
        }
        val url = "$base/chat/completions"

        if (request.onToken != null) {
            val content = StringBuilder()
            val toolNames = mutableListOf<String>()
            val toolArgs = mutableListOf<StringBuilder>()
            val toolIds = mutableListOf<String>()
            Http.postJsonStream(url, headers(), body.toString()) { payload ->
                val chunk = JSONObject(payload)
                val choice = chunk.optJSONArray("choices")?.optJSONObject(0) ?: return@postJsonStream
                val delta = choice.optJSONObject("delta") ?: choice.optJSONObject("message") ?: return@postJsonStream
                delta.optString("content").takeIf { it.isNotEmpty() }?.let { piece ->
                    content.append(piece)
                    request.onToken.invoke(piece)
                }
                val calls = delta.optJSONArray("tool_calls") ?: return@postJsonStream
                for (i in 0 until calls.length()) {
                    val call = calls.optJSONObject(i) ?: continue
                    val index = call.optInt("index", i)
                    while (toolIds.size <= index) {
                        toolIds.add(""); toolNames.add(""); toolArgs.add(StringBuilder())
                    }
                    call.optString("id").takeIf { it.isNotEmpty() }?.let { toolIds[index] = it }
                    val function = call.optJSONObject("function")
                    function?.optString("name")?.takeIf { it.isNotEmpty() }?.let { toolNames[index] = it }
                    function?.optString("arguments")?.let { toolArgs[index].append(it) }
                }
            }
            val calls = (0 until toolNames.size).mapNotNull { i ->
                val name = toolNames[i]
                if (name.isBlank()) return@mapNotNull null
                val args = runCatching { JSONObject(toolArgs[i].toString()) }.getOrDefault(JSONObject())
                ToolCall(id = toolIds[i].ifBlank { "call_$i" }, name = name, args = args)
            }
            return Completion(content.toString(), calls)
        }

        val response = Http.postJson(url, headers(), body.toString())
        if (!response.ok) throw AiException(Http.describeError(response.status, response.body))
        val root = JSONObject(response.body)
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
            ?: throw AiException("Провайдер вернул пустой ответ: ${response.body.take(200)}")
        val message = choice.optJSONObject("message") ?: JSONObject()
        val text = when (val raw = message.opt("content")) {
            is JSONArray -> (0 until raw.length()).joinToString("") {
                raw.optJSONObject(it)?.optString("text").orEmpty()
            }
            else -> raw?.toString().orEmpty()
        }
        val callsArray = message.optJSONArray("tool_calls") ?: JSONArray()
        val calls = (0 until callsArray.length()).mapNotNull { i ->
            val call = callsArray.optJSONObject(i) ?: return@mapNotNull null
            val function = call.optJSONObject("function") ?: return@mapNotNull null
            val name = function.optString("name")
            if (name.isBlank()) return@mapNotNull null
            val args = runCatching {
                JSONObject(function.optString("arguments").ifBlank { "{}" })
            }.getOrDefault(JSONObject())
            ToolCall(id = call.optString("id").ifBlank { "call_$i" }, name = name, args = args)
        }
        val finish = choice.optString("finish_reason")
        return Completion(text, calls, truncated = finish == "length")
    }

    private fun requireKey() {
        if (provider.apiKey.isBlank()) throw AiException("Не задан API-ключ для «${provider.name}»")
        if (base.isBlank()) throw AiException("Не задан адрес провайдера в настройках")
    }

    /** Msg list → OpenAI `messages` array. */
    private fun wireMessages(messages: List<Msg>): JSONArray {
        val out = JSONArray()
        messages.forEach { msg ->
            when (msg.role) {
                MsgRole.SYSTEM -> out.put(JSONObject().put("role", "system").put("content", msg.text))
                MsgRole.USER -> out.put(JSONObject().put("role", "user").put("content", userContent(msg)))
                MsgRole.ASSISTANT -> {
                    val item = JSONObject().put("role", "assistant")
                    if (msg.text.isNotBlank()) item.put("content", msg.text) else item.put("content", JSONObject.NULL)
                    if (msg.toolCalls.isNotEmpty()) {
                        item.put(
                            "tool_calls",
                            JSONArray(
                                msg.toolCalls.map { call ->
                                    JSONObject().apply {
                                        put("id", call.id)
                                        put("type", "function")
                                        put(
                                            "function",
                                            JSONObject().apply {
                                                put("name", call.name)
                                                put("arguments", JsonBits.stringifyArgs(call.args))
                                            },
                                        )
                                    }
                                },
                            ),
                        )
                    }
                    out.put(item)
                }
                MsgRole.TOOL -> out.put(
                    JSONObject()
                        .put("role", "tool")
                        .put("tool_call_id", msg.toolCallId ?: "")
                        .put("content", msg.text),
                )
            }
        }
        return out
    }

    /** Plain text, or a content array when screenshots are attached. */
    private fun userContent(msg: Msg): Any {
        if (msg.images.isEmpty()) return msg.text
        val parts = JSONArray()
        if (msg.text.isNotBlank()) parts.put(JSONObject().put("type", "text").put("text", msg.text))
        msg.images.forEach { shot ->
            parts.put(
                JSONObject().apply {
                    put("type", "image_url")
                    put(
                        "image_url",
                        JSONObject().put("url", "data:image/png;base64,${shot.base64Png}"),
                    )
                },
            )
        }
        return parts
    }
}