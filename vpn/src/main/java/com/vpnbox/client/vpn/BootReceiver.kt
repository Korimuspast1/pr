package com.vpnbox.client.vpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.vpnbox.client.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Auto-start on boot (v2rayNG / Happ "start on boot" toggle). Only connects
 * if the user enabled autostart in settings and a server is selected.
 */
class BootReceiver : BroadcastReceiver() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != "android.intent.action.QUICKBOOT_POWERON") return
        val settings = runBlocking(Dispatchers.IO) { SettingsRepository(context).settings.first() }
        if (!settings.autoConnectOnBoot || settings.selectedServerId == null) return
        scope.launch {
            BoxVpnService.connect(context, settings.selectedServerId)
        }
        scope.cancel()
    }
}
