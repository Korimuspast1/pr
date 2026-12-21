package com.vpnbox.client.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

/**
 * One proxy server (node) — the unit every screen in Happ / v2rayNG / Hiddify
 * revolves around. Stored in Room, imported from a share link / QR /
 * subscription / file, edited manually, and finally turned into a sing-box
 * outbound by [com.vpnbox.client.core.SingBoxConfigGenerator].
 *
 * All protocol-specific fields live in one flat table (like v2rayNG's
 * ProfileItem) instead of a sealed hierarchy: it keeps Room migrations and
 * the manual editor trivial, and unused fields simply stay empty.
 */
@Entity(tableName = "servers")
data class ServerProfile(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    /** Display name shown in the list (from `#fragment` in the link). */
    val name: String = "",
    /** sing-box outbound type: vless, vmess, trojan, shadowsocks, hysteria2,
     *  tuic, wireguard, socks, http, anytls, ssh */
    val protocol: String = "vless",
    val address: String = "",
    val port: Int = 443,
    /** UUID (vless/vmess), password (trojan/ss/hysteria2/anytls), user (socks/http) */
    val uuid: String = "",
    val password: String = "",
    val username: String = "",
    /** VMess alterId, Shadowsocks method, WireGuard private key, etc. */
    val extra: String = "",
    /** Transport: tcp, ws, grpc, httpupgrade, quic, http */
    val network: String = "tcp",
    val security: String = "tls", // none, tls, reality
    val sni: String = "",
    val host: String = "", // WS Host header / gRPC service name / HTTP host
    val path: String = "",
    val alpn: String = "",
    val fingerprint: String = "chrome", // uTLS fingerprint
    val flow: String = "", // xtls-rprx-vision, etc.
    val publicKey: String = "", // Reality public key / WireGuard peer key
    val shortId: String = "", // Reality shortId
    val spiderX: String = "", // Reality spiderX
    val allowInsecure: Boolean = false,
    val udpRelayMode: Boolean = false,
    val muxEnabled: Boolean = true,
    /** Original share link, kept for "copy link" / "share QR". */
    val shareLink: String = "",
    /** Subscription this server came from (null = manual / single link). */
    val subscriptionId: String? = null,
    val subscriptionName: String? = null,
    val pingMs: Int = -1,
    val speedKbps: Int = -1,
    val isFavorite: Boolean = false,
    val sortOrder: Int = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val displayName: String
        get() = name.ifBlank { "$address:$port" }

    val isValid: Boolean
        get() = address.isNotBlank() && port in 1..65535 &&
            (uuid.isNotBlank() || password.isNotBlank() || username.isNotBlank() ||
                protocol == "wireguard" || protocol == "http" || protocol == "socks")

    fun pingLabel(): String = when {
        pingMs < 0 -> "—"
        pingMs < 100 -> "$pingMs ms"
        pingMs < 300 -> "$pingMs ms"
        else -> "$pingMs ms"
    }

    fun pingColor(): PingColor = when {
        pingMs < 0 -> PingColor.Gray
        pingMs < 100 -> PingColor.Green
        pingMs < 300 -> PingColor.Yellow
        else -> PingColor.Red
    }

    enum class PingColor { Green, Yellow, Red, Gray }

    companion object {
        val PROTOCOLS = listOf(
            "vless", "vmess", "trojan", "shadowsocks", "hysteria2",
            "tuic", "wireguard", "anytls", "socks", "http", "ssh",
        )
        val NETWORKS = listOf("tcp", "ws", "grpc", "httpupgrade", "quic", "http")
        val SECURITIES = listOf("none", "tls", "reality")
    }
}

/** A hosted subscription (подписка) as in Happ / v2rayNG. */
@Entity(tableName = "subscriptions")
data class Subscription(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val url: String = "",
    val enabled: Boolean = true,
    /** Auto-update interval in hours, 0 = manual only. */
    val updateIntervalHours: Int = 24,
    val lastUpdatedAt: Long = 0L,
    val lastServerCount: Int = 0,
    val lastError: String = "",
    // From `subscription-userinfo` header: upload=..; download=..; total=..; expire=..
    val userInfoUpload: Long = 0L,
    val userInfoDownload: Long = 0L,
    val userInfoTotal: Long = 0L,
    val userInfoExpire: Long = 0L,
) {
    val usedBytes: Long get() = userInfoUpload + userInfoDownload
    val quotaText: String
        get() = if (userInfoTotal > 0) {
            "${humanBytes(usedBytes)} / ${humanBytes(userInfoTotal)}"
        } else if (usedBytes > 0) humanBytes(usedBytes) else ""

    val expireText: String
        get() = if (userInfoExpire > 0) {
            val days = (userInfoExpire - System.currentTimeMillis() / 1000) / 86400
            if (days >= 0) "осталось $days дн." else "истёк"
        } else ""

    companion object {
        fun humanBytes(bytes: Long): String {
            if (bytes <= 0) return "0 B"
            val units = arrayOf("B", "KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var unit = 0
            while (value >= 1024 && unit < units.lastIndex) {
                value /= 1024; unit++
            }
            return "%.1f %s".format(value, units[unit])
        }
    }
}

/** One user routing rule (domain / IP / geosite / geoip / port / package). */
@Entity(tableName = "routing_rules")
data class RoutingRule(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    /** direct | block | proxy */
    val outbound: String = "direct",
    val domainSuffix: String = "",
    val domainKeyword: String = "",
    val domainExact: String = "",
    val ipCidr: String = "",
    val geosite: String = "",
    val geoip: String = "",
    val port: String = "",
    val packageName: String = "",
    val enabled: Boolean = true,
    val sortOrder: Int = 0,
)
