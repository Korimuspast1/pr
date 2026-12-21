// Minimal type-info stubs for classes that are intentionally EXCLUDED from the
// offline type-check (SettingsRepository.kt / BoxVpnService.kt depend on heavy
// Android framework pieces validated by CI). These only exist so that the UI
// screens which *reference* them can be type-checked; the real implementations
// are not compiled here.

package com.vpnbox.client.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SettingsRepository(context: Context) {

    enum class TunStack { SYSTEM, GVISOR, MIXED }
    enum class RoutingMode { GLOBAL, BYPASS_LAN, BYPASS_MAINLAND, DIRECT, CUSTOM }
    enum class PerAppMode { NONE, INCLUDE, EXCLUDE }

    data class Settings(
        var tunEnabled: Boolean = false,
        var ipv6Enabled: Boolean = false,
        var tunStack: TunStack = TunStack.SYSTEM,
        var sniffingEnabled: Boolean = false,
        var killSwitch: Boolean = false,
        var routingMode: RoutingMode = RoutingMode.GLOBAL,
        var perAppMode: PerAppMode = PerAppMode.NONE,
        var perAppPackages: List<String> = emptyList(),
        var dnsLocal: String = "",
        var dnsRemote: String = "",
        var dnsFakeEnabled: Boolean = false,
        var hosts: String = "",
        var socksPort: Int = 1080,
        var httpPort: Int = 8080,
        var allowLanAccess: Boolean = false,
        var autoConnectOnBoot: Boolean = false,
        var autoUpdateSubscriptions: Boolean = true,
        var themeDark: Boolean = true,
        var mtu: Int = 9000,
        val selectedServerId: String? = null,
    )

    val settings: StateFlow<Settings> = MutableStateFlow(Settings())

    fun setSelectedServer(id: String) {}
    fun setTunEnabled(v: Boolean) {}
    fun setIpv6(v: Boolean) {}
    fun setTunStack(v: TunStack) {}
    fun setMtu(v: Int) {}
    fun setSniffing(v: Boolean) {}
    fun setKillSwitch(v: Boolean) {}
    fun setRoutingMode(v: RoutingMode) {}
    fun setPerAppMode(v: PerAppMode) {}
    fun setDnsLocal(v: String) {}
    fun setDnsRemote(v: String) {}
    fun setDnsFake(v: Boolean) {}
    fun setHosts(v: String) {}
    fun setSocksPort(v: Int) {}
    fun setHttpPort(v: Int) {}
    fun setAllowLan(v: Boolean) {}
    fun setAutoBoot(v: Boolean) {}
    fun setAutoUpdate(v: Boolean) {}
    fun setThemeDark(v: Boolean) {}
    fun setPerAppPackages(v: Set<String>) {}
}
