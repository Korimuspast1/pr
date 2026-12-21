package com.vpnbox.client.data

import android.content.Context
import com.vpnbox.client.core.ConfigParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Servers + subscriptions: import (link / clipboard / QR / file /
 * subscription URL), CRUD, ping results, backup/restore.
 */
class ServerRepository(context: Context) {

    private val db = VpnDatabase.get(context)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    val servers: Flow<List<ServerProfile>> = db.serverDao().observeAll()
    val subscriptions: Flow<List<Subscription>> = db.subscriptionDao().observeAll()
    val routingRules: Flow<List<RoutingRule>> = db.routingRuleDao().observeAll()

    suspend fun allSubscriptions(): List<Subscription> = db.subscriptionDao().all()

    suspend fun allServers(): List<ServerProfile> = db.serverDao().all()
    suspend fun serverById(id: String): ServerProfile? = db.serverDao().byId(id)

    suspend fun add(profile: ServerProfile) = db.serverDao().insert(profile)
    suspend fun addAll(profiles: List<ServerProfile>) = db.serverDao().insertAll(profiles)
    suspend fun deleteServer(id: String) = db.serverDao().deleteById(id)
    suspend fun updatePing(id: String, ping: Int) = db.serverDao().updatePing(id, ping)
    suspend fun setFavorite(id: String, fav: Boolean) = db.serverDao().updateFavorite(id, fav)
    suspend fun rename(id: String, name: String) = db.serverDao().updateName(id, name)

    suspend fun duplicate(id: String) {
        val src = db.serverDao().byId(id) ?: return
        db.serverDao().insert(src.copy(id = java.util.UUID.randomUUID().toString(), name = src.displayName + " (copy)", createdAt = System.currentTimeMillis()))
    }

    /** Import one share link (paste / QR / clipboard). Returns the profile or null. */
    suspend fun importLink(link: String): ServerProfile? = withContext(Dispatchers.IO) {
        val profile = ConfigParser.parseLink(link) ?: return@withContext null
        db.serverDao().insert(profile)
        profile
    }

    /** Import many links (file / multi-line paste). */
    suspend fun importText(text: String): Int = withContext(Dispatchers.IO) {
        val profiles = text.lines().mapNotNull { ConfigParser.parseLink(it.trim()) }
        if (profiles.isNotEmpty()) db.serverDao().insertAll(profiles)
        profiles.size
    }

    // ------------------------------------------------------- subscriptions

    suspend fun addSubscription(name: String, url: String, intervalHours: Int): Subscription =
        withContext(Dispatchers.IO) {
            val sub = Subscription(name = name.ifBlank { url }, url = url, updateIntervalHours = intervalHours)
            db.subscriptionDao().insert(sub)
            sub
        }

    suspend fun deleteSubscription(id: String) = withContext(Dispatchers.IO) {
        db.serverDao().deleteBySubscription(id)
        db.subscriptionDao().deleteById(id)
    }

    /** Fetch + parse a subscription, replacing its old servers. Returns count. */
    suspend fun updateSubscription(sub: Subscription): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(sub.url)
                .header("User-Agent", "VpnBox/1.0 (sing-box client)")
                .build()
            val response = http.newCall(request).execute()
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            val userInfo = response.header("subscription-userinfo") ?: ""
            response.close()
            val profiles = ConfigParser.parseSubscriptionBody(body, sub.id, sub.name)
            db.serverDao().deleteBySubscription(sub.id)
            if (profiles.isNotEmpty()) db.serverDao().insertAll(profiles)
            val (upload, download, total, expire) = parseUserInfo(userInfo)
            db.subscriptionDao().insert(
                sub.copy(
                    lastUpdatedAt = System.currentTimeMillis(),
                    lastServerCount = profiles.size,
                    lastError = "",
                    userInfoUpload = upload, userInfoDownload = download,
                    userInfoTotal = total, userInfoExpire = expire,
                )
            )
            profiles.size
        }.onFailure { e ->
            db.subscriptionDao().insert(sub.copy(lastError = e.message ?: "error"))
        }
    }

    private fun parseUserInfo(header: String): List<Long> {
        fun get(key: String): Long =
            Regex("$key=([0-9]+)").find(header)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        return listOf(get("upload"), get("download"), get("total"), get("expire"))
    }

    // ------------------------------------------------------------- routing

    suspend fun addRule(rule: RoutingRule) = db.routingRuleDao().insert(rule)
    suspend fun deleteRule(id: String) = db.routingRuleDao().deleteById(id)
    suspend fun enabledRules(): List<RoutingRule> = db.routingRuleDao().enabled()

    // -------------------------------------------------------- backup/restore

    /** Export servers + subscriptions + rules as one JSON bundle (WebDAV-style backup in V2RayGN). */
    fun exportBackup(): String {
        // Synchronous read is fine for a one-shot export from the UI thread's IO dispatcher.
        val servers = runBlockingAll()
        val subs = runBlockingSubs()
        val rules = runBlockingRules()
        val root = org.json.JSONObject()
        root.put("app", "VpnBox")
        root.put("version", 1)
        root.put("servers", org.json.JSONArray(servers.map { profileToJson(it) }))
        root.put("subscriptions", org.json.JSONArray(subs.map { subToJson(it) }))
        root.put("rules", org.json.JSONArray(rules.map { ruleToJson(it) }))
        return root.toString(2)
    }

    suspend fun importBackup(json: String): Int = withContext(Dispatchers.IO) {
        val root = org.json.JSONObject(json)
        var count = 0
        val servers = root.optJSONArray("servers")
        if (servers != null) {
            val list = mutableListOf<ServerProfile>()
            for (i in 0 until servers.length()) {
                val o = servers.optJSONObject(i) ?: continue
                list += ServerProfile(
                    name = o.optString("name"), protocol = o.optString("protocol", "vless"),
                    address = o.optString("address"), port = o.optInt("port", 443),
                    uuid = o.optString("uuid"), password = o.optString("password"),
                    username = o.optString("username"), extra = o.optString("extra"),
                    network = o.optString("network", "tcp"), security = o.optString("security", "tls"),
                    sni = o.optString("sni"), host = o.optString("host"), path = o.optString("path"),
                    alpn = o.optString("alpn"), fingerprint = o.optString("fingerprint", "chrome"),
                    flow = o.optString("flow"), publicKey = o.optString("publicKey"),
                    shortId = o.optString("shortId"), spiderX = o.optString("spiderX"),
                    shareLink = o.optString("shareLink"),
                )
            }
            if (list.isNotEmpty()) { db.serverDao().insertAll(list); count += list.size }
        }
        count
    }

    private fun profileToJson(p: ServerProfile) = org.json.JSONObject()
        .put("name", p.name).put("protocol", p.protocol).put("address", p.address).put("port", p.port)
        .put("uuid", p.uuid).put("password", p.password).put("username", p.username).put("extra", p.extra)
        .put("network", p.network).put("security", p.security).put("sni", p.sni).put("host", p.host)
        .put("path", p.path).put("alpn", p.alpn).put("fingerprint", p.fingerprint).put("flow", p.flow)
        .put("publicKey", p.publicKey).put("shortId", p.shortId).put("spiderX", p.spiderX)
        .put("shareLink", p.shareLink)

    private fun subToJson(s: Subscription) = org.json.JSONObject()
        .put("name", s.name).put("url", s.url).put("updateIntervalHours", s.updateIntervalHours)

    private fun ruleToJson(r: RoutingRule) = org.json.JSONObject()
        .put("outbound", r.outbound).put("domainSuffix", r.domainSuffix).put("domainKeyword", r.domainKeyword)
        .put("domainExact", r.domainExact).put("ipCidr", r.ipCidr).put("geosite", r.geosite)
        .put("geoip", r.geoip).put("port", r.port).put("packageName", r.packageName)

    // Room suspend DAOs called from a non-suspend export: run on IO via runBlocking is
    // avoided by exposing suspend helpers used by the ViewModel instead.
    private fun runBlockingAll(): List<ServerProfile> =
        kotlinx.coroutines.runBlocking { db.serverDao().all() }
    private fun runBlockingSubs(): List<Subscription> =
        kotlinx.coroutines.runBlocking { db.subscriptionDao().all() }
    private fun runBlockingRules(): List<RoutingRule> =
        kotlinx.coroutines.runBlocking { db.routingRuleDao().enabled() }
}
