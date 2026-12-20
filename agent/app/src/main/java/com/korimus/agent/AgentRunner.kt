package com.korimus.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Runs the model/tool loop. Network and file operations are called from a background thread. */
class AgentRunner(context: Context, private val prefs: AgentPrefs, private val progress: (String) -> Unit = {}) {
    private val client = ProviderClient(prefs)
    private val tools = ToolExecutor(context, prefs)
    private val files = FileService(context, prefs)
    @Volatile private var stopped = false

    fun stop() { stopped = true }

    fun run(session: ChatSession, userText: String): String {
        if (stopped) throw InterruptedException("Response stopped")
        if (!prefs.hasProvider()) throw IllegalStateException("Configure a provider and select a model first")
        val lastMessage = if (session.messages.length() > 0) session.messages.optJSONObject(session.messages.length() - 1) else null
        if (lastMessage == null || lastMessage.optString("role") != "user" || lastMessage.optString("content", "") != userText) {
            session.messages.put(JSONObject().put("role", "user").put("content", userText))
        }
        val requestMessages = JSONArray()
        requestMessages.put(JSONObject().put("role", "system").put("content", systemPrompt()))
        for (index in 0 until session.messages.length()) {
            val message = session.messages.optJSONObject(index) ?: continue
            requestMessages.put(JSONObject(message.toString()))
        }
        val schemas = tools.schemas()
        repeat(12) { step ->
            if (stopped) throw InterruptedException("Response stopped")
            progress(if (step == 0) "Waiting for the model…" else "Continuing with tool results…")
            val response = client.chat(requestMessages, schemas, prefs.model)
            if (stopped) throw InterruptedException("Response stopped")
            val choices = response.optJSONArray("choices")
            val choice = choices?.optJSONObject(0) ?: throw IllegalStateException("API response has no choices")
            val message = choice.optJSONObject("message") ?: choice.optJSONObject("delta")
                ?: throw IllegalStateException("API response has no message")
            val assistantMessage = JSONObject(message.toString())
            if (!assistantMessage.has("role")) assistantMessage.put("role", "assistant")
            requestMessages.put(assistantMessage)
            session.messages.put(JSONObject(assistantMessage.toString()))
            val calls = message.optJSONArray("tool_calls")
            if (calls != null && calls.length() > 0) {
                for (index in 0 until calls.length()) {
                    if (stopped) throw InterruptedException("Response stopped")
                    val call = calls.optJSONObject(index) ?: continue
                    val function = call.optJSONObject("function") ?: continue
                    val name = function.optString("name", "")
                    if (name.isBlank()) continue
                    val rawArguments = function.opt("arguments")
                    val arguments = when (rawArguments) {
                        is JSONObject -> rawArguments
                        is String -> try { JSONObject(rawArguments) } catch (_: Exception) { JSONObject() }
                        else -> JSONObject()
                    }
                    val callId = call.optString("id", "call_${UUID.randomUUID().toString().take(12)}")
                    progress("Tool: $name")
                    val result = tools.executeSafely(name, arguments)
                    val toolMessage = JSONObject().put("role", "tool").put("tool_call_id", callId)
                        .put("name", name).put("content", result)
                    requestMessages.put(toolMessage)
                    session.messages.put(JSONObject(toolMessage.toString()))
                }
                return@repeat
            }
            val content = message.optString("content", "").ifBlank { choice.optString("text", "") }
            if (content.isBlank()) throw IllegalStateException("The model returned an empty response")
            return content
        }
        throw IllegalStateException("The model exceeded the tool-call limit")
    }

    private fun systemPrompt(): String {
        val mode = when (prefs.toolMode) {
            AgentPrefs.MODE_READ_ONLY -> "Read-only mode: do not modify files or run commands."
            AgentPrefs.MODE_NO_TOOLS -> "Do not use tools; answer directly."
            else -> "Use tools when they help complete the user's request."
        }
        return "You are Phone Agent, a capable Android coding and file agent. " +
            "The user's workspace is ${files.root().path}. " +
            "Use relative paths inside that workspace for file tools. $mode " +
            "You can inspect, create, edit, sort, move, search and delete files, run shell commands, " +
            "launch installed apps and open APK installers when appropriate. " +
            "Always use the available tools instead of claiming that an action happened. " +
            "Keep responses concise, explain important changes, and ask for clarification if a request is ambiguous. " +
            "Never expose your API key or ask the user to send it in chat."
    }
}
