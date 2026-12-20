package dev.klever.android

import android.content.Context
import android.util.Log
import android.webkit.WebResourceResponse
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Сборка и выдача оболочки Клевера. Настольная версия собирает один HTML-файл
 * из встроенных ресурсов и отдаёт его по адресу https://ui.klever.invalid/.
 * Здесь используется тот же подход: оболочка живёт в WebView и получает
 * ресурсы через shouldInterceptRequest, поэтому относительные ссылки на
 * обои, шрифт и значки работают без изменений.
 */
object ShellDocument {

    const val HOME = "https://ui.klever.invalid/"
    private const val ROOT = "klever/"
    private const val STYLE_MARK = "/* klever-styles */"
    private const val CODE_MARK = "<!-- klever-code -->"

    /** Порядок совпадает с настольной сборкой; phone.css идёт последним. */
    private val STYLES = listOf("ui", "style", "chrome", "sites", "design", "widgets", "phone", "welcome")
    private val SCRIPTS = listOf("boot", "ui", "chrome", "sites", "design", "widgets", "style", "welcome")

    fun open(context: Context, path: String): InputStream? =
        try {
            context.assets.open(ROOT + path)
        } catch (_: Exception) {
            null
        }

    fun read(context: Context, path: String): String? =
        open(context, path)?.use { it.bufferedReader().readText() }

    private fun readAsset(context: Context, name: String): String =
        read(context, "ui/$name") ?: ""

    fun build(context: Context): String {
        val template = readAsset(context, "index.html")
        val head = template.indexOf(STYLE_MARK).let { if (it < 0) 0 else it }
        val body = template.indexOf(CODE_MARK).let { if (it < 0) template.length else it }
        val page = StringBuilder(320 * 1024)
        page.append(template, 0, head)
        for (name in STYLES) page.append(readAsset(context, "$name.css")).append('\n')
        if (head >= 0 && body >= head) {
            page.append(template, head + STYLE_MARK.length, body)
        }
        page.append("<script>")
        for (name in SCRIPTS) {
            val code = readAsset(context, "$name.js")
            Log.i("KleverDoc", "скрипт $name: ${code.length}")
            page.append(code).append("\n;\n")
        }
        page.append("</script>")
        if (body < template.length) {
            page.append(template, body + CODE_MARK.length, template.length)
        }
        // Плотность телефона: без этого WebView рисует оболочку как широкий десктоп.
        return page.toString().replace(
            "<meta charset=\"UTF-8\">",
            "<meta charset=\"UTF-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1,viewport-fit=cover\">"
        )
    }

    fun respond(
        context: Context,
        url: android.net.Uri,
        document: String,
        wallpaper: java.io.File
    ): WebResourceResponse? {
        if (!url.host.equals("ui.klever.invalid", ignoreCase = true)) return null
        val name = (url.path ?: "").trimStart('/')
        Log.i("KleverDoc", "запрос: $name")
        return when {
            name.isEmpty() -> bytes(document.toByteArray(Charsets.UTF_8), "text/html", cache = false)
            name.startsWith("wallpaper") && wallpaper.exists() ->
                bytes(wallpaper.readBytes(), "image/jpeg", cache = false)
            else -> asset(context, name)
        }
    }

    private fun asset(context: Context, name: String): WebResourceResponse {
        val candidates = listOf(
            "ui/$name",
            "filters/$name",
            "licenses/$name"
        )
        for (candidate in candidates) {
            val stream = open(context, candidate) ?: continue
            val type = mime(name)
            val text = type.startsWith("text/") || type.contains("javascript") || type.contains("json")
            return WebResourceResponse(
                type,
                if (text) "utf-8" else null,
                200,
                "OK",
                cacheHeaders(cache = true),
                stream
            )
        }
        return WebResourceResponse(
            "text/plain", "utf-8", 404, "Not Found",
            cacheHeaders(cache = false), ByteArrayInputStream(ByteArray(0))
        )
    }

    /** Тип без параметров: «text/html; charset=utf-8» в mimeType WebView не понимает
     *  и показывает документ как обычный текст. Кодировка передаётся отдельно. */
    private fun bytes(data: ByteArray, type: String, cache: Boolean): WebResourceResponse {
        val text = type.startsWith("text/") || type.contains("javascript") || type.contains("json")
        return WebResourceResponse(
            type,
            if (text) "utf-8" else null,
            200,
            "OK",
            cacheHeaders(cache),
            ByteArrayInputStream(data)
        )
    }

    private fun cacheHeaders(cache: Boolean): Map<String, String> =
        mapOf("Cache-Control" to if (cache) "private, max-age=3600" else "no-store")

    private fun mime(name: String): String = when {
        name.endsWith(".html", true) -> "text/html"
        name.endsWith(".css", true) -> "text/css"
        name.endsWith(".js", true) -> "application/javascript"
        name.endsWith(".json", true) -> "application/json"
        name.endsWith(".md", true) || name.endsWith(".txt", true) -> "text/plain"
        name.endsWith(".jpg", true) || name.endsWith(".jpeg", true) -> "image/jpeg"
        name.endsWith(".png", true) -> "image/png"
        name.endsWith(".ico", true) -> "image/x-icon"
        name.endsWith(".ttf", true) -> "font/ttf"
        name.endsWith(".gz", true) -> "application/gzip"
        else -> "application/octet-stream"
    }
}
