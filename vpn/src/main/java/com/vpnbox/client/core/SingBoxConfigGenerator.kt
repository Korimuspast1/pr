package com.vpnbox.client.core

import com.vpnbox.client.data.RoutingRule
import com.vpnbox.client.data.ServerProfile
import com.vpnbox.client.data.SettingsRepository
import org.json.JSONArray
import org.json.JSONObject

/**
 * Turns a [ServerProfile] + user [SettingsRepository.Settings] + routing
 * rules into a sing-box JSON config — the same shape Happ / Hiddify /
 * NekoBox generate before handing it to the core.
 *
 * Layout:
 *  inbounds:  tun (if TUN mode) + socks + http (always, for proxy-only use)
 *  outbounds: proxy (selected server) + direct + block + dns-out
 *  dns:       local + remote (DoH) + fakeip (optional) + hosts
 *  route:     sniffing, hijack-dns, user rules, preset (global / bypass-lan /
 *             bypass-mainland via geoip/geosite rule-sets), final -> proxy
 *
 * The TUN inbound carries `fd` — the VpnService TUN descriptor number.
 * The child sing-box process inherits that fd (same trick tun2socks /
 * hev-socks5-tunnel use), so the core reads/writes packets directly.
 * `bind_interface` on the proxy outbound points the core's own sockets at
 * the physical interface, which keeps them out of the TUN routing loop
 * (the binary-core equivalent of libbox's protect() callback).
 */
object SingBoxConfigGenerator {

    fun generate(
        profile: ServerProfile,
        settings: SettingsRepository.Settings,
        rules: List<RoutingRule> = emptyList(),
        tunFd: Int? = null,
        bindInterface: String? = null,
    ): String {
        val root = JSONObject()
        root.put("log", JSONObject().put("level", "info").put("timestamp", true))
        root.put("inbounds", buildInbounds(settings, tunFd))
        root.put("outbounds", buildOutbounds(profile, settings, bindInterface))
        root.put("dns", buildDns(settings))
        root.put("route", buildRoute(settings, rules))
        root.put("experimental", JSONObject()
            .put("clash_api", JSONObject()
                .put("external_controller", "127.0.0.1:9090")
                .put("secret", "")
            )
        )
        return root.toString(2)
    }

    private fun buildInbounds(settings: SettingsRepository.Settings, tunFd: Int?): JSONArray {
        val arr = JSONArray()
        if (settings.tunEnabled && tunFd != null) {
            val tun = JSONObject()
                .put("type", "tun")
                .put("tag", "tun-in")
                .put("interface_name", "tun0")
                .put("address", JSONArray(listOf("172.19.0.1/30", "fd00::1/126")))
                .put("mtu", settings.mtu)
                .put("auto_route", false)
                .put("strict_route", false)
                .put("stack", settings.tunStack.name.lowercase())
                .put("fd", tunFd)
            if (settings.sniffingEnabled) {
                tun.put("sniff", true)
                tun.put("sniff_override_destination", true)
            }
            // Per-app proxy is enforced by VpnService.Builder on Android
            // (addAllowedApplication / addDisallowedApplication); sing-box
            // also accepts package filters, kept here for completeness.
            if (settings.perAppMode != SettingsRepository.PerAppMode.NONE &&
                settings.perAppPackages.isNotEmpty()
            ) {
                val pkgs = JSONArray(settings.perAppPackages.toList())
                if (settings.perAppMode == SettingsRepository.PerAppMode.INCLUDE) {
                    tun.put("include_package", pkgs)
                } else {
                    tun.put("exclude_package", pkgs)
                }
            }
            arr.put(tun)
        }
        arr.put(
            JSONObject()
                .put("type", "socks")
                .put("tag", "socks-in")
                .put("listen", "127.0.0.1")
                .put("listen_port", settings.socksPort)
                .put("udp_timeout", "5m")
        )
        arr.put(
            JSONObject()
                .put("type", "http")
                .put("tag", "http-in")
                .put("listen", "127.0.0.1")
                .put("listen_port", settings.httpPort)
        )
        return arr
    }

    private fun buildOutbounds(
        profile: ServerProfile,
        settings: SettingsRepository.Settings,
        bindInterface: String?,
    ): JSONArray {
        val arr = JSONArray()
        val proxy = buildProxyOutbound(profile)
        if (!bindInterface.isNullOrBlank()) {
            proxy.put("bind_interface", bindInterface)
        }
        // Mux is a sing-box outbound option for vless/vmess/trojan/ss.
        if (settings.tunEnabled && profile.muxEnabled && profile.protocol in listOf("vless", "vmess", "trojan", "shadowsocks")) {
            proxy.put("multiplex", JSONObject()
                .put("enabled", true)
                .put("padding", false)
                .put("max_streams", 4)
            )
        }
        arr.put(proxy)
        arr.put(JSONObject().put("type", "direct").put("tag", "direct"))
        arr.put(JSONObject().put("type", "block").put("tag", "block"))
        arr.put(JSONObject().put("type", "dns").put("tag", "dns-out"))
        return arr
    }

    fun buildProxyOutbound(p: ServerProfile): JSONObject {
        val o = JSONObject()
            .put("type", p.protocol)
            .put("tag", "proxy")
            .put("server", p.address)
            .put("server_port", p.port)
        when (p.protocol) {
            "vless" -> {
                o.put("uuid", p.uuid)
                if (p.flow.isNotBlank()) o.put("flow", p.flow)
            }
            "vmess" -> {
                o.put("uuid", p.uuid)
                o.put("alter_id", p.extra.toIntOrNull() ?: 0)
                o.put("security", "auto")
            }
            "trojan", "anytls" -> o.put("password", p.password)
            "shadowsocks" -> {
                o.put("method", p.extra.ifBlank { "aes-256-gcm" })
                o.put("password", p.password)
            }
            "hysteria2" -> {
                o.put("password", p.password)
                if (p.extra.isNotBlank()) o.put("obfs", JSONObject().put("type", "salamander").put("password", p.extra))
            }
            "tuic" -> {
                o.put("uuid", p.uuid)
                o.put("password", p.password)
                o.put("congestion_control", p.extra.ifBlank { "bbr" })
            }
            "wireguard" -> {
                o.put("private_key", p.extra)
                o.put("peers", JSONArray(listOf(
                    JSONObject()
                        .put("server", p.address)
                        .put("server_port", p.port)
                        .put("public_key", p.publicKey)
                        .put("allowed_ips", JSONArray(p.path.ifBlank { "0.0.0.0/0,::/0" }.split(",")))
                )))
                // WireGuard has no TLS/transport block.
                return o
            }
            "socks" -> {
                if (p.username.isNotBlank()) o.put("username", p.username)
                if (p.password.isNotBlank()) o.put("password", p.password)
                o.put("version", "5")
            }
            "http" -> {
                if (p.username.isNotBlank()) o.put("username", p.username)
                if (p.password.isNotBlank()) o.put("password", p.password)
            }
            "ssh" -> {
                if (p.username.isNotBlank()) o.put("username", p.username)
                if (p.password.isNotBlank()) o.put("password", p.password)
            }
        }
        if (p.protocol != "wireguard") {
            o.put("network", p.network.ifBlank { "tcp" })
            o.put("tls", buildTls(p))
            o.put("transport", buildTransport(p))
        }
        return o
    }

    private fun buildTls(p: ServerProfile): JSONObject {
        val tls = JSONObject()
        when (p.security) {
            "tls" -> {
                tls.put("enabled", true)
                if (p.sni.isNotBlank()) tls.put("server_name", p.sni)
                if (p.alpn.isNotBlank()) tls.put("alpn", JSONArray(p.alpn.split(",")))
                if (p.fingerprint.isNotBlank() && p.fingerprint != "none") {
                    tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", p.fingerprint))
                }
                tls.put("insecure", p.allowInsecure)
            }
            "reality" -> {
                tls.put("enabled", true)
                tls.put("server_name", p.sni.ifBlank { "www.microsoft.com" })
                tls.put("utls", JSONObject().put("enabled", true).put("fingerprint", p.fingerprint.ifBlank { "chrome" }))
                tls.put("reality", JSONObject()
                    .put("enabled", true)
                    .put("public_key", p.publicKey)
                    .put("short_id", p.shortId)
                    .put("spider_x", p.spiderX.ifBlank { "/" })
                )
            }
            else -> tls.put("enabled", false)
        }
        return tls
    }

    private fun buildTransport(p: ServerProfile): JSONObject {
        val t = JSONObject()
        when (p.network) {
            "ws" -> {
                t.put("type", "ws")
                if (p.path.isNotBlank()) t.put("path", p.path)
                if (p.host.isNotBlank()) t.put("headers", JSONObject().put("Host", p.host))
                if (p.alpn.isNotBlank()) t.put("max_early_data", 0)
            }
            "grpc" -> {
                t.put("type", "grpc")
                t.put("service_name", p.host.ifBlank { p.path.ifBlank { "grpc" } })
            }
            "httpupgrade" -> {
                t.put("type", "httpupgrade")
                if (p.path.isNotBlank()) t.put("path", p.path)
                if (p.host.isNotBlank()) t.put("host", p.host)
            }
            "quic" -> t.put("type", "quic")
            "http" -> {
                t.put("type", "http")
                if (p.host.isNotBlank()) t.put("host", JSONArray(listOf(p.host)))
                if (p.path.isNotBlank()) t.put("path", p.path)
            }
            else -> t.put("type", "tcp")
        }
        return t
    }

    private fun buildDns(settings: SettingsRepository.Settings): JSONObject {
        val servers = JSONArray()
        servers.put(JSONObject().put("tag", "local").put("type", "local"))
        val remote = JSONObject().put("tag", "remote").put("type", "https")
        remote.put("server", settings.dnsRemote.ifBlank { "https://1.1.1.1/dns-query" })
        servers.put(remote)
        if (settings.dnsFakeEnabled) {
            servers.put(JSONObject()
                .put("tag", "fakeip")
                .put("type", "fakeip")
                .put("inet4_range", "198.18.0.0/15")
                .put("inet6_range", "fc00::/18")
            )
        }
        val rules = JSONArray()
        rules.put(JSONObject().put("outbound", "any").put("server", "local"))
        val dns = JSONObject()
            .put("servers", servers)
            .put("rules", rules)
            .put("strategy", "prefer_ipv4")
            .put("disable_cache", false)
        if (settings.hosts.isNotBlank()) {
            val hosts = JSONObject()
            settings.hosts.lines().forEach { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 2) hosts.put(parts[0], JSONArray(listOf(parts[1])))
            }
            if (hosts.length() > 0) dns.put("hosts", hosts)
        }
        return dns
    }

    private fun buildRoute(settings: SettingsRepository.Settings, rules: List<RoutingRule>): JSONObject {
        val route = JSONObject()
        route.put("auto_detect_interface", true)
        route.put("override_android_dns", true)
        if (settings.sniffingEnabled) {
            route.put("sniff", true)
            route.put("sniff_override_destination", true)
        }
        val ruleArr = JSONArray()
        // Hijack DNS to the core's DNS engine.
        ruleArr.put(JSONObject().put("protocol", "dns").put("outbound", "dns-out"))
        // Private / LAN ranges -> direct (Bypass LAN preset and always for LAN).
        if (settings.routingMode == SettingsRepository.RoutingMode.BYPASS_LAN ||
            settings.routingMode == SettingsRepository.RoutingMode.BYPASS_MAINLAND ||
            settings.routingMode == SettingsRepository.RoutingMode.CUSTOM
        ) {
            ruleArr.put(JSONObject()
                .put("ip_cidr", JSONArray(listOf(
                    "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16",
                    "127.0.0.0/8", "169.254.0.0/16", "::1/128", "fc00::/7", "fe80::/10",
                )))
                .put("outbound", "direct")
            )
        }
        // Bypass mainland preset: CN geoip/geosite -> direct.
        if (settings.routingMode == SettingsRepository.RoutingMode.BYPASS_MAINLAND) {
            ruleArr.put(JSONObject()
                .put("geoip", JSONArray(listOf("cn")))
                .put("outbound", "direct")
            )
            ruleArr.put(JSONObject()
                .put("geosite", JSONArray(listOf("cn")))
                .put("outbound", "direct")
            )
        }
        // User rules (custom mode + always applied on top).
        for (r in rules) {
            if (!r.enabled) continue
            val rule = JSONObject().put("outbound", r.outbound)
            if (r.domainSuffix.isNotBlank()) rule.put("domain_suffix", JSONArray(r.domainSuffix.split(",").map { it.trim() }))
            if (r.domainKeyword.isNotBlank()) rule.put("domain_keyword", JSONArray(r.domainKeyword.split(",").map { it.trim() }))
            if (r.domainExact.isNotBlank()) rule.put("domain", JSONArray(r.domainExact.split(",").map { it.trim() }))
            if (r.ipCidr.isNotBlank()) rule.put("ip_cidr", JSONArray(r.ipCidr.split(",").map { it.trim() }))
            if (r.geosite.isNotBlank()) rule.put("geosite", JSONArray(r.geosite.split(",").map { it.trim() }))
            if (r.geoip.isNotBlank()) rule.put("geoip", JSONArray(r.geoip.split(",").map { it.trim() }))
            if (r.port.isNotBlank()) rule.put("port", r.port)
            if (r.packageName.isNotBlank()) rule.put("package_name", JSONArray(r.packageName.split(",").map { it.trim() }))
            ruleArr.put(rule)
        }
        route.put("rules", ruleArr)
        route.put("rule_set", JSONArray(listOf(
            JSONObject()
                .put("type", "remote")
                .put("tag", "geoip-cn")
                .put("format", "binary")
                .put("url", "https://raw.githubusercontent.com/SagerNet/sing-geoip/rule-set/geoip-cn.srs")
                .put("download_detour", "proxy"),
            JSONObject()
                .put("type", "remote")
                .put("tag", "geosite-cn")
                .put("format", "binary")
                .put("url", "https://raw.githubusercontent.com/SagerNet/sing-geosite/rule-set/geosite-cn.srs")
                .put("download_detour", "proxy"),
        )))
        route.put("final", if (settings.routingMode == SettingsRepository.RoutingMode.DIRECT) "direct" else "proxy")
        return route
    }
}
