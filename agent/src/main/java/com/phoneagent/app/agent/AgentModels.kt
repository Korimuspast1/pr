package com.phoneagent.app.agent

import com.phoneagent.app.data.db.MessageEntity
import org.json.JSONArray
import org.json.JSONObject

enum class Role { SYSTEM, USER, ASSISTANT, TOOL }

/** A function call requested by the model. */
data class ToolCall(
    val id: String,
    val name: String,
    val arguments: String,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", "function")
        put(
            "function",
            JSONObject().apply {
                put("name", name)
                put("arguments", arguments)
            },
        )
    }

    companion object {
        fun fromJson(o: JSONObject): ToolCall {
            val fn = o.optJSONObject("function")
            return ToolCall(
                id = o.optString("id", ""),
                name = fn?.optString("name", "") ?: "",
                arguments = fn?.optString("arguments", "") ?: "",
            )
        }
    }
}

/** A single message in a conversation, in provider-neutral form. */
data class ChatMessage(
    val id: String,
    val role: Role,
    val content: String,
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    val toolName: String? = null,
    val createdAt: Long = 0L,
) {
    fun toLlmJson(): JSONObject = JSONObject().apply {
        put("role", role.name.lowercase())
        put("content", content)
        if (role == Role.TOOL) {
            put("tool_call_id", toolCallId ?: "")
            put("name", toolName ?: "")
        }
        if (toolCalls.isNotEmpty()) {
            put("tool_calls", JSONArray(toolCalls.map { it.toJson() }))
        }
    }

    fun toEntity(conversationId: String) = MessageEntity(
        id = id,
        conversationId = conversationId,
        role = role.name,
        content = content,
        toolCalls = if (toolCalls.isEmpty()) null else JSONArray(toolCalls.map { it.toJson() }).toString(),
        toolCallId = toolCallId,
        toolName = toolName,
        createdAt = createdAt,
    )

    companion object {
        fun fromEntity(e: MessageEntity): ChatMessage = ChatMessage(
            id = e.id,
            role = runCatching { Role.valueOf(e.role) }.getOrDefault(Role.USER),
            content = e.content,
            toolCalls = e.toolCalls?.let {
                runCatching {
                    val arr = JSONArray(it)
                    (0 until arr.length()).map { i -> ToolCall.fromJson(arr.getJSONObject(i)) }
                }.getOrDefault(emptyList())
            } ?: emptyList(),
            toolCallId = e.toolCallId,
            toolName = e.toolName,
            createdAt = e.createdAt,
        )
    }
}

/** Progress signals the chat UI renders while the agent works. */
sealed interface AgentEvent {
    data class Saved(val message: ChatMessage) : AgentEvent
    data class ContentDelta(val text: String) : AgentEvent
    data class ToolStarted(val name: String, val arguments: String) : AgentEvent
    data class ToolFinished(val name: String, val result: String, val isError: Boolean) : AgentEvent
    data class Failed(val message: String) : AgentEvent
    data object Completed : AgentEvent
}
