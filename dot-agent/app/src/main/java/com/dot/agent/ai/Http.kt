package com.dot.agent.ai

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/**
 * Tiny HTTP layer built on [HttpURLConnection].
 *
 * Deliberately dependency-free: the app ships with OkHttp-free code so the APK
 * stays small and there is one less thing to break. Everything here blocks, so
 * callers must run it on [kotlinx.coroutines.Dispatchers.IO].
 */
object Http {

    data class Response(val status: Int, val body: String) {
        val ok: Boolean get() = status in 200..299
    }

    const val CONNECT_TIMEOUT_MS = 20_000
    const val READ_TIMEOUT_MS = 180_000

    fun get(url: String, headers: Map<String, String> = emptyMap()): Response =
        request("GET", url, headers, null)

    fun postJson(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String,
    ): Response = request("POST", url, headers, body)

    /**
     * POST and consume a `text/event-stream` response. [onEvent] receives every
     * `data:` payload (without the prefix); return `false` to stop reading.
     */
    fun postJsonStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: String,
        onEvent: (String) -> Unit,
    ): Response {
        val conn = open("POST", url, headers)
        conn.doOutput = true
        conn.setFixedLengthStreamingMode(body.toByteArray(StandardCharsets.UTF_8).size)
        conn.getOutputStream().use { out ->
            out.write(body.toByteArray(StandardCharsets.UTF_8))
            out.flush()
        }
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        val sb = StringBuilder()
        if (stream != null) {
            BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { reader ->
                var line: String?
                while (reader.readLine().also { line = it } != null) {
                    val text = line ?: continue
                    if (!text.startsWith("data:")) continue
                    val payload = text.removePrefix("data:").trim()
                    if (payload.isEmpty()) continue
                    if (payload == "[DONE]") break
                    sb.append(payload).append('\n')
                    onEvent(payload)
                }
            }
        }
        conn.disconnect()
        return Response(status, sb.toString())
    }

    private fun request(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): Response {
        val conn = open(method, url, headers)
        if (body != null) {
            conn.doOutput = true
            val bytes = body.toByteArray(StandardCharsets.UTF_8)
            conn.setFixedLengthStreamingMode(bytes.size)
            DataOutputStream(conn.outputStream).use { it.write(bytes) }
        }
        val status = conn.responseCode
        val stream = if (status in 200..299) conn.inputStream else conn.errorStream
        val text = stream?.let {
            BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { r -> r.readText() }
        } ?: ""
        conn.disconnect()
        return Response(status, text)
    }

    private fun open(method: String, url: String, headers: Map<String, String>): HttpURLConnection {
        val target = URL(url)
        val conn = (target.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "DotAgent/0.1 (Android)")
        }
        headers.forEach { (key, value) ->
            if (key.isNotBlank() && value.isNotBlank()) conn.setRequestProperty(key, value)
        }
        return conn
    }

    /** Turns an HTTP failure into a message a human (and the log) can read. */
    fun describeError(status: Int, body: String): String {
        val snippet = body.take(600).ifBlank { "(пустое тело ответа)" }
        val message = runCatching {
            val json = JSONObject(body)
            json.optJSONObject("error")?.optString("message")
                ?: json.optString("message")
                ?: json.optJSONObject("error")?.optString("type")
                ?: snippet
        }.getOrDefault(snippet)
        return "HTTP $status — $message"
    }

    fun readableThrow(t: Throwable): String = when (t) {
        is IOException -> "Нет связи с провайдером: ${t.localizedMessage ?: t.javaClass.simpleName}"
        else -> t.localizedMessage ?: t.toString()
    }
}