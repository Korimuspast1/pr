package com.vpnbox.client.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.vpnbox.client.core.CoreManager
import com.vpnbox.client.core.NetworkTester
import com.vpnbox.client.core.SingBoxConfigGenerator
import com.vpnbox.client.data.ServerRepository
import com.vpnbox.client.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File

/**
 * Android VpnService — the TUN owner, exactly like v2rayNG / Happ /
 * sing-box-for-Android:
 *
 *  1. Builder.establish() creates the TUN interface (addresses, routes,
 *     DNS, per-app allow/deny lists, blocking mode for kill-switch).
 *  2. The TUN fd number is written into the sing-box config (`fd` field)
 *     and the core process inherits it.
 *  3. sing-box runs as a child process (`run -c config.json`), its
 *     stdout/stderr are streamed into the in-app log viewer.
 *  4. A foreground notification shows live up/down traffic (read from
 *     /proc/<pid>/net/dev for the tun0 interface).
 *
 * Proxy-only mode (TUN disabled in settings) skips step 1 and just runs
 * the core with SOCKS/HTTP inbounds — no VPN permission needed.
 */
class BoxVpnService : VpnService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tunFd: ParcelFileDescriptor? = null
    private var coreProcess: Process? = null
    private var logJob: Job? = null
    private var statsJob: Job? = null
    private var ipJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> startVpn(intent.getStringExtra(EXTRA_SERVER_ID))
            ACTION_DISCONNECT -> stopVpn()
        }
        return START_STICKY
    }

    private fun startVpn(serverId: String?) {
        scope.launch {
            VpnState.setStatus(VpnState.Status.CONNECTING)
            VpnState.appendLog("Starting VPN…")
            try {
                val settingsRepo = SettingsRepository(this@BoxVpnService)
                val settings = settingsRepo.settings.first()
                val repo = ServerRepository(this@BoxVpnService)
                val profile = serverId?.let { repo.serverById(it) }
                    ?: settings.selectedServerId?.let { repo.serverById(it) }
                    ?: repo.allServers().firstOrNull()
                    ?: throw IllegalStateException("No server selected — add a server first")
                VpnState.setServer(profile.displayName, "${profile.address}:${profile.port}")
                VpnState.appendLog("Server: ${profile.displayName} (${profile.protocol} ${profile.address}:${profile.port})")

                val core = CoreManager.coreFile(this@BoxVpnService)
                    ?: throw IllegalStateException(
                        "sing-box core not bundled. Build via GitHub Actions (vpn.yml) " +
                            "or place libsingbox.so into jniLibs/<abi>/."
                    )

                // TUN (unless proxy-only mode).
                var fdNumber: Int? = null
                if (settings.tunEnabled) {
                    val builder = Builder()
                        .setSession("VpnBox")
                        .setMtu(settings.mtu)
                        .addAddress("172.19.0.1", 30)
                        .addAddress("fd00::1", 126)
                        .addRoute("0.0.0.0", 0)
                    if (settings.ipv6Enabled) builder.addRoute("::", 0)
                    builder.addDnsServer(settings.dnsLocal.ifBlank { "1.1.1.1" })
                    if (settings.dnsRemote.isNotBlank()) {
                        // DoH is handled inside sing-box; the system DNS is the local one.
                    }
                    // Per-app proxy (Android enforces this in the Builder).
                    when (settings.perAppMode) {
                        SettingsRepository.PerAppMode.INCLUDE ->
                            settings.perAppPackages.forEach { pkg ->
                                runCatching { builder.addAllowedApplication(pkg) }
                            }
                        SettingsRepository.PerAppMode.EXCLUDE ->
                            settings.perAppPackages.forEach { pkg ->
                                runCatching { builder.addDisallowedApplication(pkg) }
                            }
                        SettingsRepository.PerAppMode.NONE -> Unit
                    }
                    // Kill switch: blocking mode drops traffic if the VPN dies.
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && settings.killSwitch) {
                        builder.setBlocking(true)
                    }
                    tunFd = builder.establish()
                        ?: throw IllegalStateException("TUN establish() returned null (VPN permission?)")
                    fdNumber = tunFd!!.fd
                    VpnState.appendLog("TUN established (fd=$fdNumber, mtu=${settings.mtu})")
                } else {
                    VpnState.appendLog("Proxy-only mode: SOCKS ${settings.socksPort} / HTTP ${settings.httpPort}")
                }

                val bindInterface = underlyingInterface()
                val rules = repo.enabledRules()
                val configJson = SingBoxConfigGenerator.generate(
                    profile = profile,
                    settings = settings,
                    rules = rules,
                    tunFd = fdNumber,
                    bindInterface = bindInterface,
                )
                val configFile = File(filesDir, "config.json")
                configFile.writeText(configJson)
                VpnState.appendLog("Config written (${configJson.length} bytes, bind=$bindInterface)")

                CoreManager.checkConfig(this@BoxVpnService, configFile)
                    .onFailure { throw IllegalStateException("Config check: ${it.message}") }
                VpnState.appendLog("Config check OK")

                startForeground(NOTIF_ID, buildNotification("Connecting…"))
                coreProcess = ProcessBuilder(core.absolutePath, "run", "-c", configFile.absolutePath)
                    .redirectErrorStream(true)
                    .start()
                VpnState.appendLog("sing-box started (pid=${coreProcess!!.pid()})")
                VpnState.setStatus(VpnState.Status.CONNECTED)

                logJob = launch {
                    coreProcess!!.inputStream.bufferedReader().useLines { lines ->
                        lines.forEach { line -> VpnState.appendLog(line) }
                    }
                }
                statsJob = launch { trafficLoop() }
                ipJob = launch {
                    delay(2500)
                    val ip = NetworkTester.currentIp()
                    if (ip.isNotBlank()) {
                        VpnState.setPublicIp(ip)
                        VpnState.appendLog("Public IP: $ip")
                    }
                }
            } catch (e: Exception) {
                VpnState.appendLog("ERROR: ${e.message}")
                VpnState.setStatus(VpnState.Status.ERROR, e.message ?: "failed")
                stopVpnInternal()
            }
        }
    }

    private fun stopVpn() {
        VpnState.setStatus(VpnState.Status.DISCONNECTING)
        stopVpnInternal()
        VpnState.setStatus(VpnState.Status.DISCONNECTED)
        stopSelf()
    }

    private fun stopVpnInternal() {
        logJob?.cancel(); statsJob?.cancel(); ipJob?.cancel()
        runCatching { coreProcess?.destroy() }
        runCatching { coreProcess?.destroyForcibly() }
        coreProcess = null
        runCatching { tunFd?.close() }
        tunFd = null
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    private suspend fun trafficLoop() {
        var lastUp = 0L; var lastDown = 0L; var lastTime = System.currentTimeMillis()
        while (true) {
            delay(1000)
            val (up, down) = readTunCounters()
            val now = System.currentTimeMillis()
            val dt = (now - lastTime) / 1000.0
            if (dt > 0 && (up >= lastUp && down >= lastDown)) {
                val upSpeed = ((up - lastUp) / dt).toLong()
                val downSpeed = ((down - lastDown) / dt).toLong()
                VpnState.setTraffic(up, down, upSpeed, downSpeed)
                updateNotification(up, down)
            }
            lastUp = up; lastDown = down; lastTime = now
        }
    }

    private fun readTunCounters(): Pair<Long, Long> {
        // /proc/net/dev: "  tun0: rx_bytes ... tx_bytes ..."
        return runCatching {
            val line = File("/proc/net/dev").readLines().firstOrNull { it.contains("tun0:") } ?: return@runCatching 0L to 0L
            val parts = line.substringAfter(":").trim().split(Regex("\\s+"))
            val rx = parts.getOrNull(0)?.toLongOrNull() ?: 0L
            val tx = parts.getOrNull(8)?.toLongOrNull() ?: 0L
            tx to rx
        }.getOrDefault(0L to 0L)
    }

    private fun underlyingInterface(): String? {
        return runCatching {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return@runCatching null
            val caps = cm.getNetworkCapabilities(network) ?: return@runCatching null
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return@runCatching null
            val lp = cm.getLinkProperties(network) ?: return@runCatching null
            lp.interfaceName
        }.getOrNull()
    }

    private fun buildNotification(text: String): Notification {
        val channelId = "vpnbox_vpn"
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(channelId, "VPN", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION") Notification.Builder(this)
        }
        return builder
            .setContentTitle("VpnBox")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .build()
    }

    private fun updateNotification(up: Long, down: Long) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification("↑ ${human(up)}  ↓ ${human(down)}"))
    }

    private fun human(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        if (bytes < 1024 * 1024) return "%.1f KB".format(bytes / 1024.0)
        return "%.1f MB".format(bytes / (1024.0 * 1024.0))
    }

    override fun onRevoke() {
        VpnState.appendLog("VPN revoked by system")
        stopVpn()
    }

    override fun onDestroy() {
        stopVpnInternal()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CONNECT = "com.vpnbox.client.CONNECT"
        const val ACTION_DISCONNECT = "com.vpnbox.client.DISCONNECT"
        const val EXTRA_SERVER_ID = "server_id"
        private const val NOTIF_ID = 1001

        fun connect(context: Context, serverId: String?) {
            val intent = Intent(context, BoxVpnService::class.java)
                .setAction(ACTION_CONNECT)
                .putExtra(EXTRA_SERVER_ID, serverId)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun disconnect(context: Context) {
            context.startService(Intent(context, BoxVpnService::class.java).setAction(ACTION_DISCONNECT))
        }
    }
}
