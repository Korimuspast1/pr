package com.dot.agent.ai

import com.dot.agent.data.ModelInfo
import com.dot.agent.data.ProviderConfig
import org.json.JSONArray
import org.json.JSONObject

/** Anthropic `/v1/messages` — the `x-api-key` + `anthropic-version` dialect. */
class AnthropicClient(private val provider: ProviderConfig) : ProviderClient {

    private val base: String get() = provider.normalizedBaseUrl()
    private val model: String get() = provider.extraHeaders["model"] ?: ""

    private fun headers(): Map<String, String> = buildMap {
        put("Content-Type", "application/json")
        put("x-api-key", provider.apiKey)
        put("anthropic-version", "2023-06-01")
        provider.extraHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank() && !k.equals("model", true)) put(k, v)
        }
    }

    override fun listModels(): List<ModelInfo> {
        requireKey()
        val response = Http.get("$base/models", headers())
        if (!response.ok) throw AiException(Http.describeError(response.status, response.body))
        val root = JSONObject(response.body)
        val array = when {
            root.opt("data") is JSONArray -> root.getJSONArray("data")
            response.body.trim().startsWith("[") -> JSONArray(response.body)
            else -> JSONArray()
        }
        return (0 until array.length()).mapNotNull { i ->
            val item = array.opt(i)
            when (item) {
                is JSONObject -> {
                    val id = item.optString("id")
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
            .put("max_tokens", 4096)
            .put("temperature", request.temperature)
        val system = request.messages.filter { it.role == MsgRole.SYSTEM }
            .joinToString("\n") { it.text }
            .ifBlank { null }
        if (system != null) body.put("system", system)
        body.put("messages", wireMessages(request.messages.filter { it.role != MsgRole.SYSTEM }))
        if (request.tools.isNotEmpty()) {
            body.put(
                "tools",
                JSONArray(
                    request.tools.map { spec ->
                        JSONObject().apply {
                            put("name", spec.name)
                            put("description", spec.description)
                            put("input_schema", spec.parameters)
                        }
                    },
                ),
            )
        }

        if (request.onToken != null) return completeStreaming(body.toString(), request)

        val response = Http.postJson("$base/messages", headers(), body.toString())
        if (!response.ok) throw AiException(Http.describeError(response.status, response.body))
        val root = JSONObject(response.body)
        val blocks = root.optJSONArray("content") ?: JSONArray()
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        for (i in 0 until blocks.length()) {
            val block = blocks.optJSONObject(i) ?: continue
            when (block.optString("type")) {
                "text" -> text.append(block.optString("text"))
                "tool_use" -> calls += ToolCall(
                    id = block.optString("id").ifBlank { "tu_$i" },
                    name = block.optString("name"),
                    args = block.optJSONObject("input") ?: JSONObject(),
                )
            }
        }
        return Completion(text.toString(), calls, truncated = root.optString("stop_reason") == "max_tokens")
    }

    private fun completeStreaming(body: String, request: ChatRequest): Completion {
        val text = StringBuilder()
        val calls = mutableListOf<ToolCall>()
        // tool_use blocks arrive in pieces: id+name on start, JSON on deltas
        val openNames = mutableListOf<String>()
        val openArgs = mutableListOf<StringBuilder>()
        val openIds = mutableListOf<String>()

        Http.postJsonStream("$base/messages", headers(), body) { payload ->
            val event = JSONObject(payload)
            when (event.optString("type")) {
                "content_block_start" -> {
                    val block = event.optJSONObject("content_block") ?: return@postJsonStream
                    if (block.optString("type") == "tool_use") {
                        openIds += block.optString("id")
                        openNames += block.optString("name")
                        openArgs += StringBuilder()
                    }
                }
                "content_block_delta" -> {
                    val delta = event.optJSONObject("delta") ?: return@postJsonStream
                    when (delta.optString("type")) {
                        "text_delta" -> {
                            val piece = delta.optString("text")
                            text.append(piece)
                            request.onToken?.invoke(piece)
                        }
                        "input_json_delta" -> {
                            val index = event.optInt("index", -1)
                            if (index in openArgs.indices) openArgs[index].append(delta.optString("partial_json"))
                        }
                    }
                }
                "content_block_stop" -> {
                    val index = event.optInt("index", -1)
                    if (index in openNames.indices) {
                        val args = runCatching { JSONObject(openArgs[index].toString()) }
                            .getOrDefault(JSONObject())
                        calls += ToolCall(
                            id = openIds.getOrElse(index) { "tu_$index" },
                            name = openNames[index],
                            args = args,
                        )
                    }
                }
                "error" -> {
                    val message = event.optJSONObject("error")?.optString("message").orEmpty()
                    throw AiException("Anthropic: $message")
                }
            }
        }
        return Completion(text.toString(), calls)
    }

    private fun requireKey() {
        if (provider.apiKey.isBlank()) throw AiException("Не задан API-ключ для «${provider.name}»")
    }

    private fun wireMessages(messages: List<Msg>): JSONArray {
        val out = JSONArray()
        messages.forEach { msg ->
            when (msg.role) {
                MsgRole.USER -> out.put(JSONObject().put("role", "user").put("content", userBlocks(msg)))
                MsgRole.ASSISTANT -> {
                    val blocks = JSONArray()
                    if (msg.text.isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", msg.text))
                    msg.toolCalls.forEach { call ->
                        blocks.put(
                            JSONObject().apply {
                                put("type", "tool_use")
                                put("id", call.id)
                                put("name", call.name)
                                put("input", call.args)
                            },
                        )
                    }
                    if (blocks.length() > 0) out.put(JSONObject().put("role", "assistant").put("content", blocks))
                }
                MsgRole.TOOL -> out.put(
                    JSONObject().put("role", "user").put(
                        "content",
                        JSONArray(
                            listOf(
                                JSONObject().apply {
                                    put("type", "tool_result")
                                    put("tool_use_id", msg.toolCallId ?: "")
                                    put("content", msg.text)
                                },
                            ),
                        ),
                    ),
                )
                MsgRole.SYSTEM -> Unit // hoisted into the top-level `system` field
            }
        }
        return out
    }

    private fun userBlocks(msg: Msg): JSONArray {
        val blocks = JSONArray()
        msg.images.forEach { shot ->
            blocks.put(
                JSONObject().apply {
                    put("type", "image")
                    put(
                        "source",
                        JSONObject().apply {
                            put("type", "base64")
                            put("media_type", "image/png")
                            put("data", shot.base64Png)
                        },
                    )
                },
            )
        }
        if (msg.text.isNotBlank()) blocks.put(JSONObject().put("type", "text").put("text", msg.text))
        if (blocks.length() == 0) blocks.put(JSONObject().put("type", "text").put("text", " "))
        return blocks
    }
}