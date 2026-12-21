package com.vpnbox.client.core

import com.vpnbox.client.data.ServerProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Ping / delay test like v2rayNG's "Test delay" and Happ's latency badge:
 * a TCP connect to server:port, measured in ms. Runs in parallel for the
 * whole list (batch tcping in Hiddify / V2RayGN terms).
 */
object NetworkTester {

    suspend fun ping(profile: ServerProfile, timeoutMs: Int = 3000): Int =
        withContext(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(profile.address, profile.port), timeoutMs)
                }
                (System.currentTimeMillis() - start).toInt()
            }.getOrDefault(-1)
        }

    suspend fun pingAll(profiles: List<ServerProfile>): Map<String, Int> =
        withContext(Dispatchers.Default) {
            profiles.map { p ->
                async { p.id to ping(p) }
            }.awaitAll().toMap()
        }

    /** Current public IP as seen by the network (via VPN when connected). */
    suspend fun currentIp(): String = withContext(Dispatchers.IO) {
        val urls = listOf("https://ifconfig.me/ip", "https://api.ipify.org", "https://ipapi.co/ip/")
        for (url in urls) {
            val ip = runCatching {
                val conn = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.getInputStream().bufferedReader().readText().trim()
            }.getOrNull()
            if (!ip.isNullOrBlank() && ip.length < 64) return@withContext ip
        }
        ""
    }
}
