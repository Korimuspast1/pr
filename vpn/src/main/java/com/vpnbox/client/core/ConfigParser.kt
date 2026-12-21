package com.vpnbox.client.core

import android.util.Base64
import com.vpnbox.client.data.ServerProfile
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Parses every share-link format used by v2rayNG / Happ / Hiddify /
 * Streisand / NekoBox into a [ServerProfile], and renders a profile back
 * into a share link (for copy / QR share).
 *
 * Supported schemes:
 *  vless:// vmess:// trojan:// ss:// socks:// socks5:// http:// https://
 *  hysteria2:// hy2:// tuic:// wireguard:// anytls://
 *
 * Subscription bodies: base64 blob of links, plain link list, JSON array,
 * sing-box JSON (outbounds), or a minimal Clash YAML `proxies:` list.
 */
object ConfigParser {

    fun parseLink(raw: String): ServerProfile? {
        val link = raw.trim()
        if (link.isEmpty()) return null
        return when {
            link.startsWith("vmess://") -> parseVmess(link)
            link.startsWith("vless://") -> parseUriLink(link, "vless")
            link.startsWith("trojan://") -> parseUriLink(link, "trojan")
            link.startsWith("ss://") -> parseShadowsocks(link)
            link.startsWith("socks://") || link.startsWith("socks5://") -> parseUriLink(link, "socks")
            link.startsWith("http://") -> parseUriLink(link, "http")
            link.startsWith("https://") -> parseUriLink(link, "http")
            link.startsWith("hysteria2://") || link.startsWith("hy2://") -> parseUriLink(link, "hysteria2")
            link.startsWith("tuic://") -> parseTuic(link)
            link.startsWith("wireguard://") -> parseWireGuard(link)
            link.startsWith("anytls://") -> parseUriLink(link, "anytls")
            else -> null
        }
    }

    /** Parse a whole subscription / file body into many profiles. */
    fun parseSubscriptionBody(body: String, subId: String?, subName: String?): List<ServerProfile> {
        val text = body.trim()
        if (text.isEmpty()) return emptyList()
        // sing-box / Xray JSON?
        if (text.startsWith("{") || text.startsWith("[")) {
            parseJsonBody(text, subId, subName).let { if (it.isNotEmpty()) return it }
        }
        // Clash YAML?
        if (text.contains("proxies:") && (text.contains("type:") || text.contains("server:"))) {
            parseClashYaml(text, subId, subName).let { if (it.isNotEmpty()) return it }
        }
        // base64 blob?
        val decoded = tryDecodeBase64(text)
        val candidate = if (decoded != null && decoded.contains("://")) decoded else text
        return candidate.lines()
            .map { it.trim() }
            .filter { it.contains("://") }
            .mapNotNull { parseLink(it) }
            .map { it.copy(subscriptionId = subId, subscriptionName = subName) }
    }

    // ---------------------------------------------------------------- vmess

    private fun parseVmess(link: String): ServerProfile? {
        val b64 = link.removePrefix("vmess://").substringBefore("#").trim()
        val jsonText = try {
            String(Base64.decode(b64, Base64.NO_WRAP), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        val j = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
        val name = j.optString("ps").ifBlank { j.optString("remarks") }
        val port = j.optInt("port", 443)
        return ServerProfile(
            name = name,
            protocol = "vmess",
            address = j.optString("add"),
            port = port,
            uuid = j.optString("id"),
            extra = j.optString("aid", "0"),
            network = normalizeNetwork(j.optString("net", "tcp")),
            security = if (j.optString("tls").isNotBlank()) "tls" else "none",
            sni = j.optString("sni"),
            host = j.optString("host"),
            path = j.optString("path"),
            alpn = j.optString("alpn"),
            fingerprint = j.optString("fp", "chrome"),
            flow = j.optString("flow"),
            publicKey = j.optString("pbk"),
            shortId = j.optString("sid"),
            spiderX = j.optString("spx"),
            shareLink = link,
        )
    }

    // ------------------------------------------------------- generic URI

    private fun parseUriLink(link: String, protocol: String): ServerProfile? {
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        val q = parseQuery(uri.rawQuery)
        val userInfo = uri.rawUserInfo?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val name = uri.fragment?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else defaultPort(protocol)
        val (username, password) = splitUserInfo(userInfo)
        return ServerProfile(
            name = name,
            protocol = protocol,
            address = host,
            port = port,
            uuid = if (protocol == "vless") userInfo else "",
            password = password,
            username = username,
            network = normalizeNetwork(q["type"] ?: q["network"] ?: "tcp"),
            security = normalizeSecurity(q["security"] ?: if (protocol == "trojan" || protocol == "anytls") "tls" else "none"),
            sni = q["sni"] ?: q["peer"] ?: "",
            host = q["host"] ?: "",
            path = q["path"] ?: "",
            alpn = q["alpn"] ?: "",
            fingerprint = q["fp"] ?: q["fingerprint"] ?: "chrome",
            flow = q["flow"] ?: "",
            publicKey = q["pbk"] ?: q["publickey"] ?: "",
            shortId = q["sid"] ?: "",
            spiderX = q["spx"] ?: "",
            allowInsecure = q["allowInsecure"] == "1" || q["insecure"] == "1",
            extra = q["obfs"] ?: q["obfs-password"] ?: "",
            shareLink = link,
        )
    }

    private fun parseShadowsocks(link: String): ServerProfile? {
        // ss://method:password@host:port#name
        // ss://base64(method:password)@host:port#name
        // ss://base64(method:password@host:port)#name
        val withoutScheme = link.removePrefix("ss://")
        val fragment = withoutScheme.substringAfter("#", "")
        val name = if (fragment.isNotEmpty()) URLDecoder.decode(fragment, "UTF-8") else ""
        val main = withoutScheme.substringBefore("#")
        // Try plain userinfo form first.
        if (main.contains("@")) {
            val userInfoB64OrPlain = main.substringBefore("@")
            val hostPort = main.substringAfter("@")
            val host = hostPort.substringBefore(":").trim('[', ']')
            val port = hostPort.substringAfter(":", "8388").toIntOrNull() ?: 8388
            val methodPass = decodeSsUserInfo(userInfoB64OrPlain)
            val method = methodPass.substringBefore(":")
            val password = methodPass.substringAfter(":", "")
            return ServerProfile(
                name = name, protocol = "shadowsocks", address = host, port = port,
                password = password, extra = method, shareLink = link,
            )
        }
        // Whole thing is base64(method:password@host:port)
        val decoded = try {
            String(Base64.decode(main, Base64.NO_WRAP or Base64.URL_SAFE), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            return null
        }
        if (!decoded.contains("@")) return null
        val methodPass = decoded.substringBefore("@")
        val hostPort = decoded.substringAfter("@")
        val host = hostPort.substringBefore(":").trim('[', ']')
        val port = hostPort.substringAfter(":", "8388").toIntOrNull() ?: 8388
        val method = methodPass.substringBefore(":")
        val password = methodPass.substringAfter(":", "")
        return ServerProfile(
            name = name, protocol = "shadowsocks", address = host, port = port,
            password = password, extra = method, shareLink = link,
        )
    }

    private fun parseTuic(link: String): ServerProfile? {
        val base = parseUriLink(link, "tuic") ?: return null
        val uri = runCatching { URI(link) }.getOrNull() ?: return base
        val q = parseQuery(uri.rawQuery)
        val userInfo = uri.rawUserInfo?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val uuid = userInfo.substringBefore(":")
        val password = userInfo.substringAfter(":", "")
        return base.copy(uuid = uuid, password = password, extra = q["congestion_control"] ?: "bbr", security = "tls")
    }

    private fun parseWireGuard(link: String): ServerProfile? {
        val uri = runCatching { URI(link) }.getOrNull() ?: return null
        val q = parseQuery(uri.rawQuery)
        val name = uri.fragment?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        val host = uri.host ?: return null
        val port = if (uri.port > 0) uri.port else 51820
        val privateKey = uri.rawUserInfo?.let { URLDecoder.decode(it, "UTF-8") } ?: ""
        return ServerProfile(
            name = name, protocol = "wireguard", address = host, port = port,
            extra = privateKey, publicKey = q["publickey"] ?: "",
            path = q["allowedips"] ?: "0.0.0.0/0,::/0",
            host = q["presharedkey"] ?: "",
            shareLink = link,
        )
    }

    // ------------------------------------------------------------- JSON

    private fun parseJsonBody(text: String, subId: String?, subName: String?): List<ServerProfile> {
        val out = mutableListOf<ServerProfile>()
        runCatching {
            val root = JSONObject(text)
            val arr = root.optJSONArray("outbounds") ?: root.optJSONArray("proxies") ?: return@runCatching
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = o.optString("type")
                if (type == "direct" || type == "block" || type == "dns" || type == "selector" || type == "urltest") continue
                val server = o.optString("server")
                if (server.isBlank()) continue
                out += ServerProfile(
                    name = o.optString("tag", o.optString("name")),
                    protocol = type,
                    address = server,
                    port = o.optInt("server_port", 443),
                    uuid = o.optString("uuid"),
                    password = o.optString("password"),
                    username = o.optString("username"),
                    extra = o.optString("method"),
                    network = o.optString("network", "tcp"),
                    subscriptionId = subId, subscriptionName = subName,
                )
            }
        }
        return out
    }

    // -------------------------------------------------------- Clash YAML

    /** Minimal Clash `proxies:` parser — enough for the common vless/vmess/trojan/ss entries. */
    private fun parseClashYaml(text: String, subId: String?, subName: String?): List<ServerProfile> {
        val out = mutableListOf<ServerProfile>()
        val blocks = text.split(Regex("(?m)^\\s*-\\s+name:")).drop(1)
        for (block in blocks) {
            val name = block.lineSequence().firstOrNull()?.trim()?.trim('"', '\'') ?: ""
            fun field(key: String): String {
                val m = Regex("(?m)^\\s*$key:\\s*(.+)$").find(block) ?: return ""
                return m.groupValues[1].trim().trim('"', '\'')
            }
            val type = field("type").lowercase()
            val server = field("server")
            if (server.isBlank() || type.isBlank()) continue
            val port = field("port").toIntOrNull() ?: 443
            val proto = when (type) {
                "vless" -> "vless"; "vmess" -> "vmess"; "trojan" -> "trojan"
                "ss", "shadowsocks" -> "shadowsocks"; "socks5", "socks" -> "socks"
                "http" -> "http"; "hysteria2", "hysteria" -> "hysteria2"
                "tuic" -> "tuic"; "wireguard", "wg" -> "wireguard"; "anytls" -> "anytls"
                else -> type
            }
            out += ServerProfile(
                name = name, protocol = proto, address = server, port = port,
                uuid = field("uuid"), password = field("password"),
                username = field("username"), extra = field("cipher").ifBlank { field("method") },
                network = normalizeNetwork(field("network").ifBlank { "tcp" }),
                security = if (field("tls") == "true" || field("reality-opts").isNotBlank()) "tls" else "none",
                sni = field("servername"), host = field("ws-opts").let { "" },
                path = field("path"), subscriptionId = subId, subscriptionName = subName,
            )
        }
        return out
    }

    // ------------------------------------------------------------ helpers

    private fun decodeSsUserInfo(s: String): String {
        // Already "method:password"?
        if (s.contains(":")) return URLDecoder.decode(s, "UTF-8")
        return try {
            String(Base64.decode(s, Base64.NO_WRAP or Base64.URL_SAFE), StandardCharsets.UTF_8)
        } catch (e: Exception) {
            URLDecoder.decode(s, "UTF-8")
        }
    }

    private fun splitUserInfo(userInfo: String): Pair<String, String> {
        if (userInfo.isEmpty()) return "" to ""
        if (!userInfo.contains(":")) return userInfo to ""
        return userInfo.substringBefore(":") to userInfo.substringAfter(":")
    }

    private fun parseQuery(raw: String?): Map<String, String> {
        if (raw.isNullOrBlank()) return emptyMap()
        return raw.split("&").mapNotNull { part ->
            val kv = part.split("=", limit = 2)
            val k = URLDecoder.decode(kv[0], "UTF-8")
            val v = if (kv.size > 1) URLDecoder.decode(kv[1], "UTF-8") else ""
            k to v
        }.toMap()
    }

    private fun normalizeNetwork(n: String): String = when (n.lowercase()) {
        "ws", "websocket" -> "ws"
        "grpc" -> "grpc"
        "httpupgrade", "http-upgrade" -> "httpupgrade"
        "quic" -> "quic"
        "h2", "http" -> "http"
        else -> "tcp"
    }

    private fun normalizeSecurity(s: String): String = when (s.lowercase()) {
        "tls" -> "tls"
        "reality" -> "reality"
        else -> "none"
    }

    private fun defaultPort(protocol: String): Int = when (protocol) {
        "socks", "http" -> 1080
        "hysteria2" -> 443
        "wireguard" -> 51820
        else -> 443
    }

    private fun tryDecodeBase64(text: String): String? {
        val compact = text.replace(Regex("\\s"), "")
        if (compact.length < 20 || !compact.all { it.isLetterOrDigit() || it in "+/=_-" }) return null
        return runCatching {
            String(Base64.decode(compact, Base64.NO_WRAP or Base64.URL_SAFE), StandardCharsets.UTF_8)
        }.getOrNull()
    }

    // --------------------------------------------------------- to link

    /** Render a profile back to a share link (copy / QR). */
    fun toLink(p: ServerProfile): String {
        val name = java.net.URLEncoder.encode(p.displayName, "UTF-8")
        return when (p.protocol) {
            "vmess" -> {
                val json = JSONObject()
                    .put("v", "2").put("ps", p.displayName).put("add", p.address)
                    .put("port", p.port).put("id", p.uuid).put("aid", p.extra.ifBlank { "0" })
                    .put("net", p.network).put("type", "none").put("host", p.host)
                    .put("path", p.path).put("tls", if (p.security != "none") "tls" else "")
                    .put("sni", p.sni).put("alpn", p.alpn).put("fp", p.fingerprint)
                "vmess://" + Base64.encodeToString(json.toString().toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
            }
            "shadowsocks" -> {
                val methodPass = "${p.extra.ifBlank { "aes-256-gcm" }}:${p.password}"
                val b64 = Base64.encodeToString(methodPass.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP or Base64.URL_SAFE)
                "ss://$b64@${p.address}:${p.port}#$name"
            }
            "wireguard" -> {
                "wireguard://${p.extra}@${p.address}:${p.port}?publickey=${p.publicKey}&allowedips=${java.net.URLEncoder.encode(p.path.ifBlank { "0.0.0.0/0,::/0" }, "UTF-8")}#$name"
            }
            else -> {
                val user = when (p.protocol) {
                    "vless" -> p.uuid
                    "tuic" -> "${p.uuid}:${p.password}"
                    "socks", "http" -> if (p.username.isNotBlank()) "${p.username}:${p.password}" else ""
                    else -> p.password
                }
                val q = mutableListOf<String>()
                if (p.security != "none") q += "security=${p.security}"
                if (p.sni.isNotBlank()) q += "sni=${p.sni}"
                if (p.network != "tcp") q += "type=${p.network}"
                if (p.host.isNotBlank()) q += "host=${p.host}"
                if (p.path.isNotBlank()) q += "path=${java.net.URLEncoder.encode(p.path, "UTF-8")}"
                if (p.alpn.isNotBlank()) q += "alpn=${p.alpn}"
                if (p.fingerprint.isNotBlank()) q += "fp=${p.fingerprint}"
                if (p.flow.isNotBlank()) q += "flow=${p.flow}"
                if (p.publicKey.isNotBlank()) q += "pbk=${p.publicKey}"
                if (p.shortId.isNotBlank()) q += "sid=${p.shortId}"
                if (p.spiderX.isNotBlank()) q += "spx=${p.spiderX}"
                if (p.allowInsecure) q += "allowInsecure=1"
                val query = if (q.isNotEmpty()) "?" + q.joinToString("&") else ""
                val auth = if (user.isNotBlank()) "$user@" else ""
                "${p.protocol}://$auth${p.address}:${p.port}$query#$name"
            }
        }
    }
}
