package dev.klever.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Профиль Клевера. Формат файла совпадает с настольной версией
 * (`%LOCALAPPDATA%\Klever\Profile\browser.json`), поэтому профиль можно
 * перенести с компьютера на телефон.
 */
class Prefs(private val file: File) {

    data class Visit(val url: String, val title: String, val date: String)

    data class Transfer(
        var id: String,
        var path: String,
        var site: String,
        var date: String,
        var bytes: Long,
        var total: Long,
        var status: String
    )

    var blockAds = true
    var shieldRevision = ""
    val allowedSites = mutableListOf<String>()
    var options: JSONObject? = null
    val history = mutableListOf<Visit>()
    val transfers = mutableListOf<Transfer>()
    val session = mutableListOf<String>()
    var active = 0

    fun on(name: String, fallback: Boolean = false): Boolean {
        val source = options ?: return fallback
        if (!source.has(name)) return fallback
        return source.optBoolean(name, fallback)
    }

    fun number(name: String, fallback: Int): Int {
        val source = options ?: return fallback
        val value = source.opt(name)
        return if (value is Number) value.toInt() else fallback
    }

    fun load() {
        if (!file.exists()) return
        try {
            val root = JSONObject(file.readText())
            blockAds = root.optBoolean("blockAds", true)
            shieldRevision = root.optString("shieldRevision", "")
            root.optJSONArray("allowedSites")?.let { array ->
                for (index in 0 until array.length()) {
                    val site = array.optString(index, "").trim().lowercase()
                    if (site.isNotEmpty()) allowedSites.add(site)
                }
            }
            options = root.optJSONObject("options")
            history.clear()
            root.optJSONArray("history")?.let { array ->
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val url = item.optString("url", "")
                    if (url.isEmpty()) continue
                    history.add(Visit(url, item.optString("title", ""), item.optString("date", "")))
                }
            }
            transfers.clear()
            root.optJSONArray("transfers")?.let { array ->
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id", "")
                    if (id.isEmpty()) continue
                    var status = item.optString("status", "stopped")
                    // Незавершённые загрузки настольной версии не продолжаются.
                    if (status == "active" || status == "paused") status = "stopped"
                    transfers.add(
                        Transfer(
                            id, item.optString("path", ""), item.optString("site", ""),
                            item.optString("date", ""), item.optLong("bytes", 0L),
                            item.optLong("total", -1L), status
                        )
                    )
                }
            }
            session.clear()
            root.optJSONArray("session")?.let { array ->
                for (index in 0 until array.length()) {
                    val url = array.optString(index, "")
                    if (url.isNotEmpty()) session.add(url)
                }
            }
            active = root.optInt("active", 0)
        } catch (error: Exception) {
            try {
                file.renameTo(File(file.path + ".broken-" + System.currentTimeMillis()))
            } catch (_: Exception) {
            }
            options = null
            history.clear()
            transfers.clear()
            session.clear()
            active = 0
        }
    }

    @Synchronized
    fun save() {
        val root = JSONObject()
        root.put("blockAds", blockAds)
        root.put("shieldRevision", shieldRevision)
        root.put("allowedSites", JSONArray(allowedSites))
        root.put("options", options ?: JSONObject.NULL)
        val visits = JSONArray()
        for (visit in history) {
            visits.put(
                JSONObject()
                    .put("url", visit.url)
                    .put("title", visit.title)
                    .put("date", visit.date)
            )
        }
        root.put("history", visits)
        val list = JSONArray()
        for (item in transfers) {
            list.put(
                JSONObject()
                    .put("id", item.id)
                    .put("path", item.path)
                    .put("site", item.site)
                    .put("date", item.date)
                    .put("bytes", item.bytes)
                    .put("total", item.total)
                    .put("status", item.status)
            )
        }
        root.put("transfers", list)
        root.put("session", JSONArray(session))
        root.put("active", active)
        val temporary = File(file.path + ".tmp")
        try {
            temporary.writeText(root.toString())
            if (!temporary.renameTo(file)) {
                file.delete()
                temporary.renameTo(file)
            }
        } catch (_: Exception) {
        }
    }

    companion object {
        fun stamp(): String =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US).format(Date())
    }
}
