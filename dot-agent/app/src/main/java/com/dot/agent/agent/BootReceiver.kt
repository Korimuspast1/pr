package com.dot.agent.agent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.dot.agent.data.SettingsRepository

/**
 * Brings the bubble back after a reboot or an app update.
 *
 * On OxygenOS / One UI this often needs the user to allow autostart manually —
 * if that is blocked, [DotService.start] simply fails and nothing crashes.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_LOCKED_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            return
        }
        val state = SettingsRepository.state.value
        if (!state.settings.autoStartOnBoot) return
        DotService.start(context, DotService.ACTION_SHOW_BUBBLE)
    }
}