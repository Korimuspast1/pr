package com.korimus.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

data class ChatSession(
    var id: String,
    var title: String = "",
    var createdAt: Long = System.currentTimeMillis(),
    var messages: JSONArray = JSONArray()
)

/** Sessions are stored locally as JSON in SharedPreferences; no account or cloud service is required. */
class SessionStore(context: Context) {
    private val prefs = AgentPrefs(context)

    @Synchronized
    fun all(): List<ChatSession> {
        val result = ArrayList<ChatSession>()
        try {
            val array = JSONArray(prefs.sessionsJson)
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                result.add(ChatSession(
                    item.optString("id", UUID.randomUUID().toString()),
                    item.optString("title", ""),
                    item.optLong("createdAt", System.currentTimeMillis()),
                    item.optJSONArray("messages") ?: JSONArray()
                ))
            }
        } catch (_: Exception) { }
        return result.sortedByDescending { it.createdAt }
    }

    @Synchronized
    fun get(id: String): ChatSession? = all().firstOrNull { it.id == id }

    @Synchronized
    fun create(): ChatSession {
        val session = ChatSession(UUID.randomUUID().toString())
        save(session)
        return session
    }

    @Synchronized
    fun save(session: ChatSession) {
        if (session.title.isBlank() || session.title == "New session") {
            val firstUser = (0 until session.messages.length()).map { session.messages.optJSONObject(it) }
                .firstOrNull { it?.optString("role") == "user" }?.optString("content", "").orEmpty()
            if (firstUser.isNotBlank()) session.title = firstUser.take(42)
        }
        val sessions = all().toMutableList()
        val index = sessions.indexOfFirst { it.id == session.id }
        if (index >= 0) sessions[index] = session else sessions.add(0, session)
        write(sessions)
        prefs.lastSessionId = session.id
    }

    @Synchronized
    fun delete(id: String) {
        val sessions = all().filterNot { it.id == id }
        write(sessions)
        if (prefs.lastSessionId == id) prefs.lastSessionId = sessions.firstOrNull()?.id ?: ""
    }

    private fun write(sessions: List<ChatSession>) {
        val array = JSONArray()
        sessions.forEach { item ->
            array.put(JSONObject().put("id", item.id).put("title", item.title)
                .put("createdAt", item.createdAt).put("messages", item.messages))
        }
        prefs.sessionsJson = array.toString()
    }
}
