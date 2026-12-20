package dev.klever.android

import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream
import java.io.InputStreamReader
import java.util.zip.GZIPInputStream

/**
 * Блокировка рекламы. Настольный Клевер ставит расширение WebView2 с
 * правилами declarativeNetRequest; здесь те же правила (filters/rules.gz)
 * разбираются в компактные списки доменов, фрагментов и шаблонов и
 * применяются в shouldInterceptRequest, а hide.css прячет баннеры.
 */
class Shield(private val app: KleverActivity) {

    private class Wild(val literal: String, val regex: Regex) {
        fun hit(url: String): Boolean =
            (literal.isEmpty() || url.contains(literal)) && regex.containsMatchIn(url)
    }

    private val hosts = HashSet<String>()
    private val thirdHosts = HashSet<String>()
    private val fragments = ArrayList<String>()
    private val thirdFragments = ArrayList<String>()
    private val wilds = ArrayList<Wild>()
    private val thirdWilds = ArrayList<Wild>()
    private val hostPaths = HashMap<String, ArrayList<Wild>>()
    private val thirdHostPaths = HashMap<String, ArrayList<Wild>>()
    private val allowHosts = HashSet<String>()
    private val allowFragments = ArrayList<String>()
    private val allowWilds = ArrayList<Wild>()

    @Volatile
    private var loaded = false

    @Volatile
    private var failed = ""

    @Volatile
    private var hideStyle = ""

    val listInfo: JSONObject by lazy {
        try {
            JSONObject(ShellDocument.read(app, "filters/summary.json") ?: "{}")
        } catch (_: Exception) {
            JSONObject()
        }
    }

    fun start() {
        Thread {
            try {
                load()
            } catch (error: Exception) {
                failed = "Фильтр не запустился. " + (error.message ?: error.javaClass.simpleName)
            } finally {
                loaded = true
                app.ui.post { app.sendShieldState() }
            }
        }.apply { isDaemon = true }.start()
    }

    fun hideCss(): String = hideStyle

    fun activeFor(url: String): Boolean {
        if (!app.prefs.blockAds || !loaded) return false
        val host = try {
            Uri.parse(url).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return false
        return !exempt(host)
    }

    fun state(): JSONObject = JSONObject()
        .put("enabled", app.prefs.blockAds)
        .put("exceptions", JSONArray(app.prefs.allowedSites))
        .put("error", failed)
        .put("installing", !loaded)
        .put("listInfo", listInfo)

    fun intercept(request: WebResourceRequest, page: String): WebResourceResponse? {
        if (!app.prefs.blockAds || !loaded) return null
        if (request.isForMainFrame) return null
        val url = request.url
        val host = url.host?.lowercase() ?: return null
        if (exempt(host)) return null
        if (!blocked(url.toString().lowercase(), host, thirdParty(page, host))) return null
        return WebResourceResponse(
            "text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))
        )
    }

    private fun exempt(host: String): Boolean =
        app.prefs.allowedSites.any { it.isNotEmpty() && (host == it || host.endsWith(".$it")) }

    private fun blocked(url: String, host: String, third: Boolean): Boolean {
        val names = suffixes(host)
        for (name in names) if (allowHosts.contains(name)) return false
        for (fragment in allowFragments) if (url.contains(fragment)) return false
        for (wild in allowWilds) if (wild.hit(url)) return false

        for (name in names) {
            if (hosts.contains(name)) return true
            if (third && thirdHosts.contains(name)) return true
        }
        for (name in names) {
            hostPaths[name]?.let { list ->
                for (wild in list) if (wild.hit(url)) return true
            }
            if (third) thirdHostPaths[name]?.let { list ->
                for (wild in list) if (wild.hit(url)) return true
            }
        }
        for (fragment in fragments) if (url.contains(fragment)) return true
        if (third) for (fragment in thirdFragments) if (url.contains(fragment)) return true
        for (wild in wilds) if (wild.hit(url)) return true
        if (third) for (wild in thirdWilds) if (wild.hit(url)) return true
        return false
    }

    /** a.b.com → a.b.com, b.com, com */
    private fun suffixes(host: String): List<String> {
        val names = ArrayList<String>(4)
        names.add(host)
        var index = host.indexOf('.')
        while (index >= 0 && index + 1 < host.length) {
            names.add(host.substring(index + 1))
            index = host.indexOf('.', index + 1)
        }
        return names
    }

    private fun load() {
        hideStyle = ShellDocument.read(app, "filters/hide.css") ?: ""
        val stream = ShellDocument.open(app, "filters/rules.gz") ?: throw IllegalStateException("rules.gz")
        val reader = InputStreamReader(GZIPInputStream(stream), Charsets.UTF_8)
        val rules = JSONArray(JSONTokener(reader.readText()))
        for (index in 0 until rules.length()) {
            val rule = rules.optJSONObject(index) ?: continue
            val action = rule.optJSONObject("action") ?: continue
            val condition = rule.optJSONObject("condition") ?: continue
            val filter = condition.optString("urlFilter", "")
            if (filter.isEmpty() || filter.contains('$')) continue
            val third = condition.optString("domainType", "") == "thirdParty"
            when (action.optString("type", "")) {
                "block" -> addBlocking(filter, third)
                "allow" -> addAllowing(filter)
            }
        }
    }

    private fun addBlocking(filter: String, third: Boolean) {
        val domainAnchor = filter.startsWith("||")
        val body = if (domainAnchor) filter.substring(2) else filter.trimStart('|')
        if (body.isEmpty()) return
        if (domainAnchor) {
            val split = body.indexOfFirst { it == '/' || it == '^' || it == '*' }
            val host = (if (split < 0) body else body.substring(0, split)).lowercase()
            val tail = if (split < 0) "" else body.substring(split)
            if (host.isEmpty() || host.contains('*') || !host.contains('.')) {
                addWild(body, third)
                return
            }
            if (tail.isEmpty() || tail == "^") {
                (if (third) thirdHosts else hosts).add(host)
                return
            }
            val map = if (third) thirdHostPaths else hostPaths
            map.getOrPut(host) { ArrayList() }.add(wild(tail))
            return
        }
        if (body.contains('*') || body.contains('^')) addWild(body, third)
        else (if (third) thirdFragments else fragments).add(body.lowercase())
    }

    private fun addAllowing(filter: String) {
        val domainAnchor = filter.startsWith("||")
        val body = if (domainAnchor) filter.substring(2) else filter.trimStart('|')
        if (body.isEmpty()) return
        if (domainAnchor) {
            val split = body.indexOfFirst { it == '/' || it == '^' || it == '*' }
            val host = (if (split < 0) body else body.substring(0, split)).lowercase()
            val tail = if (split < 0) "" else body.substring(split)
            if (host.contains('.') && !host.contains('*') && (tail.isEmpty() || tail == "^")) {
                allowHosts.add(host)
                return
            }
        }
        if (body.contains('*') || body.contains('^') || body.contains('|')) {
            allowWilds.add(wild(body))
        } else {
            allowFragments.add(body.lowercase())
        }
    }

    private fun addWild(body: String, third: Boolean) {
        val wild = wild(body)
        (if (third) thirdWilds else wilds).add(wild)
    }

    /** Шаблон в стиле Adblock: * — любое продолжение, ^ — разделитель. */
    private fun wild(body: String): Wild {
        val builder = StringBuilder()
        var literal = StringBuilder()
        var best = ""
        for (character in body) {
            when (character) {
                '*' -> {
                    builder.append(".*")
                    if (literal.length > best.length) best = literal.toString()
                    literal = StringBuilder()
                }
                '^' -> {
                    builder.append("(?:[^a-z0-9._%-]|$)")
                    if (literal.length > best.length) best = literal.toString()
                    literal = StringBuilder()
                }
                '|' -> {
                    if (literal.length > best.length) best = literal.toString()
                    literal = StringBuilder()
                }
                else -> {
                    builder.append(Regex.escape(character.toString()))
                    literal.append(character.lowercaseChar())
                }
            }
        }
        if (literal.length > best.length) best = literal.toString()
        return Wild(best.lowercase(), Regex(builder.toString(), RegexOption.IGNORE_CASE))
    }

    private fun thirdParty(page: String, host: String): Boolean {
        val pageHost = try {
            Uri.parse(page).host?.lowercase()
        } catch (_: Exception) {
            null
        } ?: return true
        if (pageHost.isEmpty()) return true
        return site(pageHost) != site(host)
    }

    private fun site(host: String): String {
        val parts = host.split('.')
        if (parts.size <= 2) return host
        val tail = parts.takeLast(2).joinToString(".")
        return if (SECOND_LEVEL.contains(tail)) parts.takeLast(3).joinToString(".") else tail
    }

    companion object {
        private val SECOND_LEVEL = setOf(
            "co.uk", "org.uk", "ac.uk", "com.ru", "net.ru", "org.ru", "co.jp", "com.au",
            "co.nz", "com.br", "co.in", "com.tr", "co.kr", "com.ua", "com.cn", "co.za", "com.mx"
        )
    }
}
