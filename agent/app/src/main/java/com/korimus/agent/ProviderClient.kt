package com.korimus.agent

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** OpenAI-compatible HTTP client. All network work is invoked from a background executor. */
class ProviderClient(private val prefs: AgentPrefs) {
    fun fetchModels(): List<String> {
        val response = request("GET", "/models", null)
        val root = JSONObject(response)
        val data = root.optJSONArray("data") ?: throw IOException("API response has no data array")
        val models = ArrayList<String>()
        val seen = HashSet<String>()
        for (index in 0 until data.length()) {
            val item = data.opt(index)
            val id = when (item) {
                is String -> item
                is JSONObject -> item.optString("id", "")
                else -> ""
            }
            if (id.isNotBlank() && seen.add(id)) models.add(id)
        }
        if (models.isEmpty()) throw IOException("The /models endpoint returned no model IDs")
        return models.sorted()
    }

    fun chat(messages: JSONArray, tools: JSONArray, model: String): JSONObject {
        val body = JSONObject().put("model", model)
            .put("messages", messages)
            .put("temperature", 0.2)
            .put("stream", false)
        if (tools.length() > 0) {
            body.put("tools", tools)
            body.put("tool_choice", "auto")
        }
        return JSONObject(request("POST", "/chat/completions", body))
    }

    fun testConnection(): Boolean {
        fetchModels()
        return true
    }

    private fun request(method: String, path: String, body: JSONObject?): String {
        if (!prefs.hasEndpoint()) throw IOException("Base URL is required; API key is optional for local servers")
        val endpoint = prefs.baseUrl.trimEnd('/') + path
        val connection = URL(endpoint).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            if (prefs.apiKey.isNotBlank()) connection.setRequestProperty("Authorization", "Bearer ${prefs.apiKey}")
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (status !in 200..299) {
                val message = try { JSONObject(response).optJSONObject("error")?.optString("message", "").orEmpty() } catch (_: Exception) { "" }
                throw IOException("HTTP $status ${if (message.isNotBlank()) message else response.take(1_200)}")
            }
            return response
        } finally {
            connection.disconnect()
        }
    }
}
