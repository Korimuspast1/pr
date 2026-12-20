package dev.klever.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.util.UUID

/**
 * Загрузки Клевера. В настольной версии их ведёт WebView2, здесь — собственный
 * загрузчик с паузой, продолжением по Range и списком в профиле.
 */
class Downloads(private val app: KleverActivity) {

    private class Job(
        val id: String,
        val url: String,
        val file: File,
        val page: String,
        val userAgent: String
    ) {
        @Volatile var paused = false
        @Volatile var canceled = false
        @Volatile var connection: HttpURLConnection? = null
    }

    private val jobs = HashMap<String, Job>()
    private val links = HashMap<String, String>()
    private val agents = HashMap<String, String>()
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            publish()
            if (jobs.isNotEmpty()) handler.postDelayed(this, 450)
        }
    }

    fun start(url: String, userAgent: String?, disposition: String?, mime: String?, length: Long, page: String) {
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            app.toast("Этот файл нельзя сохранить напрямую")
            return
        }
        val id = UUID.randomUUID().toString().replace("-", "")
        val file = unique(app.downloadDir, fileName(url, disposition, mime))
        val item = Prefs.Transfer(id, file.absolutePath, host(page), Prefs.stamp(), 0, length, "active")
        app.prefs.transfers.add(0, item)
        val job = Job(id, url, file, page, userAgent ?: DEFAULT_UA)
        jobs[id] = job
        links[id] = url
        agents[id] = userAgent ?: DEFAULT_UA
        begin(job)
        app.toast("Загрузка · " + file.name)
        publish()
        app.dirty()
    }

    fun action(message: JSONObject) {
        val action = message.optString("action")
        if (action == "clear") {
            app.prefs.transfers.removeAll { !jobs.containsKey(it.id) }
            publish()
            app.dirty()
            return
        }
        val id = message.optString("id")
        val item = app.prefs.transfers.firstOrNull { it.id == id } ?: return
        val job = jobs[id]
        when (action) {
            "pause" -> if (job != null && item.status == "active") {
                job.paused = true
                item.status = "paused"
                try {
                    job.connection?.disconnect()
                } catch (_: Exception) {
                }
            }
            "resume" -> if (job == null && item.status != "done" && item.path.isNotEmpty()) {
                val link = links[id]
                if (link == null) {
                    app.toast("После перезапуска загрузку нужно начать заново")
                } else {
                    item.status = "active"
                    val resumed = Job(id, link, File(item.path), item.site, agents[id] ?: DEFAULT_UA)
                    jobs[id] = resumed
                    begin(resumed)
                }
            }
            "cancel" -> if (job != null) {
                job.canceled = true
                item.status = "canceled"
                try {
                    job.connection?.disconnect()
                } catch (_: Exception) {
                }
            }
            "remove" -> if (job == null) {
                app.prefs.transfers.remove(item)
                links.remove(id)
                agents.remove(id)
                app.dirty()
            }
            "folder" -> if (item.status == "done") open(item.path)
        }
        publish()
    }

    fun publish() {
        if (!app.ready) return
        val list = JSONArray()
        for (item in app.prefs.transfers) {
            list.put(
                JSONObject()
                    .put("id", item.id)
                    .put("name", File(item.path).name)
                    .put("site", item.site)
                    .put("date", item.date)
                    .put("bytes", item.bytes)
                    .put("total", item.total)
                    .put("status", item.status)
            )
        }
        app.send(JSONObject().put("transfers", list))
    }

    fun shutdown() {
        handler.removeCallbacks(tick)
        for (job in jobs.values) {
            job.canceled = true
            try {
                job.connection?.disconnect()
            } catch (_: Exception) {
            }
        }
    }

    private fun begin(job: Job) {
        job.paused = false
        job.canceled = false
        val item = app.prefs.transfers.firstOrNull { it.id == job.id } ?: return
        val thread = Thread {
            var connection: HttpURLConnection? = null
            try {
                val existing = if (job.file.exists()) job.file.length() else 0L
                val http = (URL(job.url).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = true
                    connectTimeout = 20000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", job.userAgent)
                    if (job.page.isNotEmpty()) setRequestProperty("Referer", job.page)
                    CookieManager.getInstance().getCookie(job.url)?.let { setRequestProperty("Cookie", it) }
                    if (existing > 0) setRequestProperty("Range", "bytes=$existing-")
                }
                connection = http
                job.connection = http
                http.connect()
                val code = http.responseCode
                if (code !in 200..299) throw IOException("HTTP $code")
                val append = existing > 0 && code == 206
                val length = http.contentLengthLong
                item.bytes = if (append) existing else 0
                item.total = if (length > 0) item.bytes + length else -1
                FileOutputStream(job.file, append).use { output ->
                    http.inputStream.use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            if (job.paused || job.canceled) break
                            val read = input.read(buffer)
                            if (read < 0) break
                            output.write(buffer, 0, read)
                            item.bytes += read
                        }
                        output.flush()
                    }
                }
                item.status = when {
                    job.canceled -> "canceled"
                    job.paused -> "paused"
                    else -> "done"
                }
                if (item.status == "done") {
                    app.ui.post { app.toast("Загрузка завершена · " + job.file.name) }
                }
            } catch (_: Exception) {
                item.status = when {
                    job.canceled -> "canceled"
                    job.paused -> "paused"
                    else -> "stopped"
                }
            } finally {
                try {
                    connection?.disconnect()
                } catch (_: Exception) {
                }
                job.connection = null
                app.ui.post {
                    if (item.status != "active") jobs.remove(job.id)
                    trim()
                    publish()
                    app.dirty()
                }
            }
        }
        thread.isDaemon = true
        thread.start()
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 300)
    }

    private fun trim() {
        while (app.prefs.transfers.size > 150) {
            val last = app.prefs.transfers.indexOfLast { !jobs.containsKey(it.id) }
            if (last < 0) return
            app.prefs.transfers.removeAt(last)
        }
    }

    private fun open(path: String) {
        val file = File(path)
        if (!file.exists()) {
            app.toast("Файл перемещён или удалён")
            return
        }
        try {
            val uri: Uri = FileProvider.getUriForFile(app, app.packageName + ".files", file)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeOf(file.name))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            app.startActivity(intent)
        } catch (error: ActivityNotFoundException) {
            app.toast("Нет приложения для этого файла")
        } catch (_: IllegalArgumentException) {
            app.toast("Файл вне папки загрузок")
        }
    }

    private fun fileName(url: String, disposition: String?, mime: String?): String {
        if (!disposition.isNullOrEmpty()) {
            val marker = Regex("filename\\*?=(?:\"([^\"]+)\"|([^;]+))", RegexOption.IGNORE_CASE)
                .find(disposition)
            val raw = marker?.groupValues?.let { it.getOrNull(1)?.ifEmpty { it.getOrNull(2) }?.ifEmpty { null } }
            if (!raw.isNullOrEmpty()) {
                val decoded = try {
                    URLDecoder.decode(raw, "UTF-8")
                } catch (_: Exception) {
                    raw
                }
                val name = decoded.substringAfterLast('/').substringAfterLast('\\').trim()
                if (name.isNotEmpty()) return name.take(120)
            }
        }
        val last = url.substringBefore('#').substringBefore('?').substringAfterLast('/')
        val clean = try {
            URLDecoder.decode(last, "UTF-8")
        } catch (_: Exception) {
            last
        }.trim()
        if (clean.isNotEmpty()) return clean.take(120)
        return if (mime?.startsWith("image/") == true) "image.jpg" else "file"
    }

    private fun unique(dir: File, name: String): File {
        val safe = name.replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001f]"), "_").ifEmpty { "file" }
        var candidate = File(dir, safe)
        if (!candidate.exists()) return candidate
        val dot = safe.lastIndexOf('.')
        val base = if (dot > 0) safe.substring(0, dot) else safe
        val extension = if (dot > 0) safe.substring(dot) else ""
        var index = 2
        while (candidate.exists()) {
            candidate = File(dir, "$base ($index)$extension")
            index++
        }
        return candidate
    }

    private fun host(url: String): String = try {
        Uri.parse(url).host ?: ""
    } catch (_: Exception) {
        ""
    }

    private fun mimeOf(name: String): String = when {
        name.endsWith(".pdf", true) -> "application/pdf"
        name.endsWith(".apk", true) -> "application/vnd.android.package-archive"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".gif", true) -> "image/gif"
        name.endsWith(".webp", true) -> "image/webp"
        name.endsWith(".mp4", true) -> "video/mp4"
        name.endsWith(".mp3", true) -> "audio/mpeg"
        name.endsWith(".zip", true) -> "application/zip"
        name.endsWith(".txt", true) -> "text/plain"
        else -> "*/*"
    }

    companion object {
        private const val DEFAULT_UA =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/120.0 Mobile Safari/537.36"
    }
}
