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
 *
 * Условия initiatorDomains учитываются: правило, привязанное к сайту,
 * срабатывает только на нём, как в браузере на компьютере.
 */
class Shield(private val app: KleverActivity) {

    private class Wild(val literal: String, val regex: Regex) {
        fun hit(url: String): Boolean =
            (literal.isEmpty() || url.contains(literal)) && regex.containsMatchIn(url)
    }

    /** Правило, ограниченное сайтом-инициатором. */
    private class SiteRule(val host: String?, val fragment: String?, val wild: Wild?) {
        fun hit(url: String, names: List<String>): Boolean = when {
            host != null -> names.contains(host)
            fragment != null -> url.contains(fragment)
            wild != null -> wild.hit(url)
            else -> false
        }
    }

    private val blockHosts = HashSet<String>()
    private val blockThirdHosts = HashSet<String>()
    private val blockFragments = ArrayList<String>()
    private val blockThirdFragments = ArrayList<String>()
    private val blockWilds = ArrayList<Wild>()
    private val blockThirdWilds = ArrayList<Wild>()
    private val blockHostPaths = HashMap<String, ArrayList<Wild>>()
    private val blockThirdHostPaths = HashMap<String, ArrayList<Wild>>()
    private val allowHosts = HashSet<String>()
    private val allowFragments = ArrayList<String>()
    private val allowWilds = ArrayList<Wild>()
    private val siteBlock = HashMap<String, ArrayList<SiteRule>>()
    private val siteAllow = HashMap<String, ArrayList<SiteRule>>()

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
        val host = hostOf(url) ?: return false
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
        if (!blocked(url.toString().lowercase(), host, hostOf(page))) return null
        return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    private fun exempt(host: String): Boolean =
        app.prefs.allowedSites.any { it.isNotEmpty() && (host == it || host.endsWith(".$it")) }

    private fun hostOf(url: String): String? = try {
        Uri.parse(url).host?.lowercase()?.takeIf { it.isNotEmpty() }
    } catch (_: Exception) {
        null
    }

    private fun blocked(url: String, host: String, pageHost: String?): Boolean {
        val names = suffixes(host)
        val sites = if (pageHost != null) suffixes(pageHost) else emptyList()
        val third = pageHost == null || site(pageHost) != site(host)

        for (name in names) if (allowHosts.contains(name)) return false
        for (fragment in allowFragments) if (url.contains(fragment)) return false
        for (wild in allowWilds) if (wild.hit(url)) return false
        for (site in sites) siteAllow[site]?.forEach { rule -> if (rule.hit(url, names)) return false }

        for (name in names) {
            if (blockHosts.contains(name)) return true
            if (third && blockThirdHosts.contains(name)) return true
        }
        for (name in names) {
            blockHostPaths[name]?.let { list ->
                for (wild in list) if (wild.hit(url)) return true
            }
            if (third) blockThirdHostPaths[name]?.let { list ->
                for (wild in list) if (wild.hit(url)) return true
            }
        }
        for (fragment in blockFragments) if (url.contains(fragment)) return true
        if (third) for (fragment in blockThirdFragments) if (url.contains(fragment)) return true
        for (wild in blockWilds) if (wild.hit(url)) return true
        if (third) for (wild in blockThirdWilds) if (wild.hit(url)) return true
        for (site in sites) siteBlock[site]?.forEach { rule -> if (rule.hit(url, names)) return true }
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

    private fun site(host: String): String {
        val parts = host.split('.')
        if (parts.size <= 2) return host
        val tail = parts.takeLast(2).joinToString(".")
        return if (SECOND_LEVEL.contains(tail)) parts.takeLast(3).joinToString(".") else tail
    }

    // — разбор правил —

    private fun load() {
        hideStyle = ShellDocument.read(app, "filters/hide.css") ?: ""
        // AAPT распаковывает .gz при сборке: в APK правила лежат как filters/rules.
        val rules = openRules()
        for (index in 0 until rules.length()) {
            val rule = rules.optJSONObject(index) ?: continue
            val action = rule.optJSONObject("action") ?: continue
            val condition = rule.optJSONObject("condition") ?: continue
            val filter = condition.optString("urlFilter", "")
            if (filter.isEmpty() || filter.contains('$')) continue
            val type = action.optString("type", "")
            if (type != "block" && type != "allow") continue
            val third = condition.optString("domainType", "") == "thirdParty"
            addRule(filter, third, type == "block", initiators(condition))
        }
    }

    private fun openRules(): JSONArray {
        ShellDocument.open(app, "filters/rules")?.let { stream ->
            return JSONArray(JSONTokener(InputStreamReader(stream, Charsets.UTF_8).readText()))
        }
        val gz = ShellDocument.open(app, "filters/rules.gz") ?: throw IllegalStateException("filters/rules")
        return JSONArray(JSONTokener(InputStreamReader(GZIPInputStream(gz), Charsets.UTF_8).readText()))
    }

    private fun initiators(condition: JSONObject): Set<String>? {
        val array = condition.optJSONArray("initiatorDomains") ?: return null
        if (array.length() == 0) return null
        val sites = HashSet<String>(array.length() * 2)
        for (index in 0 until array.length()) {
            val value = array.optString(index, "").trim().lowercase()
            if (value.isNotEmpty()) sites.add(value)
        }
        return sites.ifEmpty { null }
    }

    private fun addRule(filter: String, third: Boolean, block: Boolean, sites: Set<String>?) {
        val anchor = filter.startsWith("||")
        val body = if (anchor) filter.substring(2) else filter.trimStart('|')
        if (body.isEmpty()) return
        var host: String? = null
        var fragment: String? = null
        var wild: Wild? = null
        if (anchor) {
            val split = body.indexOfFirst { it == '/' || it == '^' || it == '*' }
            val rawHost = (if (split < 0) body else body.substring(0, split)).lowercase().trimEnd('.')
            val tail = if (split < 0) "" else body.substring(split)
            when {
                rawHost.isEmpty() || rawHost.contains('*') || !rawHost.contains('.') -> wild = wild(body)
                tail.isEmpty() || tail == "^" -> host = rawHost
                else -> {
                    val paths = when {
                        sites != null -> null
                        !block -> null
                        third -> blockThirdHostPaths
                        else -> blockHostPaths
                    }
                    if (paths == null) wild = wild(body)
                    else {
                        paths.getOrPut(rawHost) { ArrayList() }.add(wild(tail))
                        return
                    }
                }
            }
        } else if (body.contains('*') || body.contains('^')) wild = wild(body) else fragment = body.lowercase()

        if (sites != null) {
            val rule = SiteRule(host, fragment, wild)
            val target = if (block) siteBlock else siteAllow
            for (site in sites) target.getOrPut(site) { ArrayList() }.add(rule)
            return
        }
        when {
            host != null -> if (block && third) blockThirdHosts.add(host) else if (block) blockHosts.add(host) else allowHosts.add(host)
            fragment != null -> when {
                block && third -> blockThirdFragments.add(fragment)
                block -> blockFragments.add(fragment)
                else -> allowFragments.add(fragment)
            }
            wild != null -> when {
                block && third -> blockThirdWilds.add(wild)
                block -> blockWilds.add(wild)
                else -> allowWilds.add(wild)
            }
        }
    }

    /** Шаблон в стиле Adblock: * — любое продолжение, ^ — разделитель. */
    private fun wild(body: String): Wild {
        val builder = StringBuilder()
        val literal = StringBuilder()
        var best = ""
        for (character in body) {
            when (character) {
                '*' -> {
                    builder.append(".*")
                    if (literal.length > best.length) best = literal.toString()
                    literal.setLength(0)
                }
                '^' -> {
                    builder.append("(?:[^a-z0-9._%-]|\$)")
                    if (literal.length > best.length) best = literal.toString()
                    literal.setLength(0)
                }
                '|' -> {
                    if (literal.length > best.length) best = literal.toString()
                    literal.setLength(0)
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

    companion object {
        private val SECOND_LEVEL = setOf(
            "co.uk", "org.uk", "ac.uk", "com.ru", "net.ru", "org.ru", "co.jp", "com.au",
            "co.nz", "com.br", "co.in", "com.tr", "co.kr", "com.ua", "com.cn", "co.za", "com.mx"
        )
    }
}
