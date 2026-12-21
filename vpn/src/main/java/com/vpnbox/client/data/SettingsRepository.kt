package com.vpnbox.client.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "vpnbox_settings")

/**
 * All user settings (DataStore) — routing mode, DNS, TUN, per-app proxy,
 * kill switch, autostart, theme. Mirrors the Settings screens of
 * v2rayNG / Happ / Hiddify.
 */
class SettingsRepository(private val context: Context) {

    enum class RoutingMode { GLOBAL, BYPASS_LAN, BYPASS_MAINLAND, DIRECT, CUSTOM }
    enum class PerAppMode { NONE, INCLUDE, EXCLUDE }
    enum class TunStack { SYSTEM, GVISOR, MIXED }

    data class Settings(
        val routingMode: RoutingMode = RoutingMode.BYPASS_MAINLAND,
        val perAppMode: PerAppMode = PerAppMode.NONE,
        val perAppPackages: Set<String> = emptySet(),
        val tunEnabled: Boolean = true, // false = proxy-only (SOCKS/HTTP)
        val ipv6Enabled: Boolean = true,
        val mtu: Int = 1500,
        val tunStack: TunStack = TunStack.SYSTEM,
        val sniffingEnabled: Boolean = true,
        val killSwitch: Boolean = false, // block traffic if VPN drops
        val autoConnectOnBoot: Boolean = false,
        val autoUpdateSubscriptions: Boolean = true,
        val dnsLocal: String = "1.1.1.1",
        val dnsRemote: String = "https://1.1.1.1/dns-query",
        val dnsFakeEnabled: Boolean = false,
        val hosts: String = "",
        val socksPort: Int = 10808,
        val httpPort: Int = 10809,
        val allowLanAccess: Boolean = false,
        val themeDark: Boolean = true,
        val selectedServerId: String? = null,
        val lastSubscriptionUpdateCheck: Long = 0L,
    )

    private object Keys {
        val routingMode = stringPreferencesKey("routing_mode")
        val perAppMode = stringPreferencesKey("per_app_mode")
        val perAppPackages = stringPreferencesKey("per_app_packages")
        val tunEnabled = booleanPreferencesKey("tun_enabled")
        val ipv6 = booleanPreferencesKey("ipv6")
        val mtu = intPreferencesKey("mtu")
        val tunStack = stringPreferencesKey("tun_stack")
        val sniffing = booleanPreferencesKey("sniffing")
        val killSwitch = booleanPreferencesKey("kill_switch")
        val autoBoot = booleanPreferencesKey("auto_boot")
        val autoUpdate = booleanPreferencesKey("auto_update_subs")
        val dnsLocal = stringPreferencesKey("dns_local")
        val dnsRemote = stringPreferencesKey("dns_remote")
        val dnsFake = booleanPreferencesKey("dns_fake")
        val hosts = stringPreferencesKey("hosts")
        val socksPort = intPreferencesKey("socks_port")
        val httpPort = intPreferencesKey("http_port")
        val allowLan = booleanPreferencesKey("allow_lan")
        val themeDark = booleanPreferencesKey("theme_dark")
        val selectedServer = stringPreferencesKey("selected_server")
        val lastSubCheck = intPreferencesKey("last_sub_check")
    }

    val settings: Flow<Settings> = context.dataStore.data.map { p ->
        Settings(
            routingMode = p[Keys.routingMode]?.let {
                runCatching { RoutingMode.valueOf(it) }.getOrNull()
            } ?: RoutingMode.BYPASS_MAINLAND,
            perAppMode = p[Keys.perAppMode]?.let {
                runCatching { PerAppMode.valueOf(it) }.getOrNull()
            } ?: PerAppMode.NONE,
            perAppPackages = p[Keys.perAppPackages]?.split(",")?.filter { it.isNotBlank() }?.toSet() ?: emptySet(),
            tunEnabled = p[Keys.tunEnabled] ?: true,
            ipv6Enabled = p[Keys.ipv6] ?: true,
            mtu = p[Keys.mtu] ?: 1500,
            tunStack = p[Keys.tunStack]?.let {
                runCatching { TunStack.valueOf(it) }.getOrNull()
            } ?: TunStack.SYSTEM,
            sniffingEnabled = p[Keys.sniffing] ?: true,
            killSwitch = p[Keys.killSwitch] ?: false,
            autoConnectOnBoot = p[Keys.autoBoot] ?: false,
            autoUpdateSubscriptions = p[Keys.autoUpdate] ?: true,
            dnsLocal = p[Keys.dnsLocal] ?: "1.1.1.1",
            dnsRemote = p[Keys.dnsRemote] ?: "https://1.1.1.1/dns-query",
            dnsFakeEnabled = p[Keys.dnsFake] ?: false,
            hosts = p[Keys.hosts] ?: "",
            socksPort = p[Keys.socksPort] ?: 10808,
            httpPort = p[Keys.httpPort] ?: 10809,
            allowLanAccess = p[Keys.allowLan] ?: false,
            themeDark = p[Keys.themeDark] ?: true,
            selectedServerId = p[Keys.selectedServer],
            lastSubscriptionUpdateCheck = (p[Keys.lastSubCheck] ?: 0).toLong(),
        )
    }

    suspend fun setRoutingMode(v: RoutingMode) = edit { it[Keys.routingMode] = v.name }
    suspend fun setPerAppMode(v: PerAppMode) = edit { it[Keys.perAppMode] = v.name }
    suspend fun setPerAppPackages(v: Set<String>) = edit { it[Keys.perAppPackages] = v.joinToString(",") }
    suspend fun setTunEnabled(v: Boolean) = edit { it[Keys.tunEnabled] = v }
    suspend fun setIpv6(v: Boolean) = edit { it[Keys.ipv6] = v }
    suspend fun setMtu(v: Int) = edit { it[Keys.mtu] = v }
    suspend fun setTunStack(v: TunStack) = edit { it[Keys.tunStack] = v.name }
    suspend fun setSniffing(v: Boolean) = edit { it[Keys.sniffing] = v }
    suspend fun setKillSwitch(v: Boolean) = edit { it[Keys.killSwitch] = v }
    suspend fun setAutoBoot(v: Boolean) = edit { it[Keys.autoBoot] = v }
    suspend fun setAutoUpdate(v: Boolean) = edit { it[Keys.autoUpdate] = v }
    suspend fun setDnsLocal(v: String) = edit { it[Keys.dnsLocal] = v }
    suspend fun setDnsRemote(v: String) = edit { it[Keys.dnsRemote] = v }
    suspend fun setDnsFake(v: Boolean) = edit { it[Keys.dnsFake] = v }
    suspend fun setHosts(v: String) = edit { it[Keys.hosts] = v }
    suspend fun setSocksPort(v: Int) = edit { it[Keys.socksPort] = v }
    suspend fun setHttpPort(v: Int) = edit { it[Keys.httpPort] = v }
    suspend fun setAllowLan(v: Boolean) = edit { it[Keys.allowLan] = v }
    suspend fun setThemeDark(v: Boolean) = edit { it[Keys.themeDark] = v }
    suspend fun setSelectedServer(v: String?) = edit {
        if (v == null) it.remove(Keys.selectedServer) else it[Keys.selectedServer] = v
    }
    suspend fun setLastSubCheck(v: Long) = edit { it[Keys.lastSubCheck] = v.toInt() }

    private suspend fun edit(block: suspend (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }
}
