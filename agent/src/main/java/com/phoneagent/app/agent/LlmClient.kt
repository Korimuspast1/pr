package com.phoneagent.app.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Minimal OpenAI-compatible chat-completions client with SSE streaming.
 * Works with OpenAI, OpenRouter, Groq, Together, LM Studio, Ollama, vLLM,
 * llama.cpp server and anything else exposing /v1/chat/completions.
 */
class LlmClient {

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .writeTimeout(30, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    interface Listener {
        fun onContentDelta(text: String) {}
        fun onToolCallDelta(index: Int, id: String?, name: String?, argumentsFragment: String) {}
        fun onDone() {}
        fun onError(message: String) {}
    }

    data class Outcome(
        val content: String,
        val toolCalls: List<ToolCall>,
        val finishReason: String?,
    )

    /** GET /v1/models — used by the settings screen to auto-discover models. */
    suspend fun fetchModels(baseUrl: String, apiKey: String): Result<List<String>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = normalizeBase(baseUrl) + "/models"
                val builder = Request.Builder().url(url).get()
                if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")
                client.newCall(builder.build()).execute().use { resp ->
                    val body = resp.body?.string() ?: "{}"
                    if (!resp.isSuccessful) {
                        error("HTTP ${resp.code}: ${body.take(300)}")
                    }
                    val arr = JSONObject(body).optJSONArray("data") ?: JSONArray()
                    (0 until arr.length())
                        .map { arr.optJSONObject(it)?.optString("id", "") ?: "" }
                        .filter { it.isNotBlank() }
                }
            }
        }

    /** POST /v1/chat/completions with stream=true, parsed as Server-Sent Events. */
    suspend fun streamChat(
        baseUrl: String,
        apiKey: String,
        body: JSONObject,
        listener: Listener,
    ): Result<Outcome> = withContext(Dispatchers.IO) {
        runCatching {
            val url = normalizeBase(baseUrl) + "/chat/completions"
            val payload = body.toString().toRequestBody("application/json".toMediaType())
            val builder = Request.Builder()
                .url(url)
                .post(payload)
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
            if (apiKey.isNotBlank()) builder.header("Authorization", "Bearer $apiKey")

            client.newCall(builder.build()).execute().use { resp ->
                val rawBody = resp.body ?: error("Empty response body")
                if (!resp.isSuccessful) {
                    val text = rawBody.string().take(400)
                    listener.onError("HTTP ${resp.code}: $text")
                    error("HTTP ${resp.code}: $text")
                }

                val contentType = resp.header("Content-Type") ?: ""
                if (!contentType.contains("event-stream")) {
                    // Some gateways ignore stream=true and answer with a single JSON body.
                    val parsed = parseSingleCompletion(rawBody.string())
                    if (parsed.content.isNotEmpty()) listener.onContentDelta(parsed.content)
                    listener.onDone()
                    return@use parsed
                }

                val source = rawBody.source()
                val content = StringBuilder()
                val ids = mutableListOf<StringBuilder>()
                val names = mutableListOf<StringBuilder>()
                val args = mutableListOf<StringBuilder>()
                var finishReason: String? = null

                while (true) {
                    val line = source.readUtf8Line() ?: break
                    if (!line.startsWith("data:")) continue
                    val data = line.removePrefix("data:").trim()
                    if (data == "[DONE]") break
                    val chunk = runCatching { JSONObject(data) }.getOrNull() ?: continue

                    val choices = chunk.optJSONArray("choices") ?: continue
                    val choice = choices.optJSONObject(0) ?: continue
                    val reason = choice.optString("finish_reason", "")
                    if (reason.isNotBlank()) finishReason = reason

                    val delta = choice.optJSONObject("delta")
                    if (delta != null) {
                        val text = delta.optString("content", "")
                        if (text.isNotEmpty()) {
                            content.append(text)
                            listener.onContentDelta(text)
                        }
                        val toolCalls = delta.optJSONArray("tool_calls")
                        if (toolCalls != null) {
                            for (i in 0 until toolCalls.length()) {
                                val tc = toolCalls.optJSONObject(i) ?: continue
                                val idx = tc.optInt("index", i)
                                while (ids.size <= idx) {
                                    ids.add(StringBuilder())
                                    names.add(StringBuilder())
                                    args.add(StringBuilder())
                                }
                                val idPart = tc.optString("id", "")
                                if (idPart.isNotEmpty()) ids[idx].append(idPart)
                                val fn = tc.optJSONObject("function")
                                val namePart = fn?.optString("name", "") ?: ""
                                if (namePart.isNotEmpty()) names[idx].append(namePart)
                                val argPart = fn?.optString("arguments", "") ?: ""
                                if (argPart.isNotEmpty()) args[idx].append(argPart)
                                listener.onToolCallDelta(idx, idPart.ifBlank { null }, namePart.ifBlank { null }, argPart)
                            }
                        }
                    }
                }

                val calls = ids.indices.map { i ->
                    ToolCall(
                        id = ids[i].toString().ifBlank { "call_$i" },
                        name = names[i].toString(),
                        arguments = args[i].toString(),
                    )
                }.filter { it.name.isNotBlank() || it.arguments.isNotBlank() }

                listener.onDone()
                Outcome(content.toString(), calls, finishReason)
            }
        }
    }

    private fun parseSingleCompletion(body: String): Outcome {
        val root = JSONObject(body)
        val choice = root.optJSONArray("choices")?.optJSONObject(0)
        val message = choice?.optJSONObject("message")
        val content = message?.optString("content", "") ?: ""
        val calls = message?.optJSONArray("tool_calls")?.let { arr ->
            (0 until arr.length()).map { ToolCall.fromJson(arr.getJSONObject(it)) }
        } ?: emptyList()
        return Outcome(content, calls, choice?.optString("finish_reason", ""))
    }

    companion object {
        /** Trim trailing slashes and make sure the base ends in /v1. */
        fun normalizeBase(baseUrl: String): String {
            val trimmed = baseUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""
            return if (trimmed.endsWith("/v1") || trimmed.endsWith("/v1beta")) trimmed else "$trimmed/v1"
        }
    }
}
