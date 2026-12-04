package com.dotsagent.ai.util

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.dotsagent.ai.service.DotsAccessibilityService

enum class OemSkin(val displayTitle: String) {
    ONE_UI("Samsung One UI"),
    OXYGEN_OS("OnePlus OxygenOS"),
    STANDARD("Android")
}

data class SystemPermissionsStatus(
    val accessibilityEnabled: Boolean,
    val overlayEnabled: Boolean,
    val batteryUnrestricted: Boolean,
    val micGranted: Boolean,
    val notificationsGranted: Boolean,
    val oemSkin: OemSkin,
) {
    val readyForAutonomousControl: Boolean
        get() = accessibilityEnabled && overlayEnabled
}

object OemCompatibilityHelper {

    fun detectOemSkin(): OemSkin {
        val m = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase()
        return when {
            m.contains("samsung") -> OemSkin.ONE_UI
            m.contains("oneplus") || m.contains("oppo") || m.contains("realme") -> OemSkin.OXYGEN_OS
            else -> OemSkin.STANDARD
        }
    }

    fun checkPermissions(context: Context): SystemPermissionsStatus {
        val acc = isAccessibilityServiceEnabled(context)
        val overlay = Settings.canDrawOverlays(context)
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val batteryOk = pm?.isIgnoringBatteryOptimizations(context.packageName) ?: false
        val mic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val notif = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        return SystemPermissionsStatus(
            accessibilityEnabled = acc,
            overlayEnabled = overlay,
            batteryUnrestricted = batteryOk,
            micGranted = mic,
            notificationsGranted = notif,
            oemSkin = detectOemSkin(),
        )
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        if (DotsAccessibilityService.isRunning.value) return true
        val expected = ComponentName(context, DotsAccessibilityService::class.java)
        val enabledServices = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false

        return enabledServices.split(':').any { entry ->
            val cn = ComponentName.unflattenFromString(entry)
            cn == expected
        }
    }

    fun getOemRestrictedSettingsHint(skin: OemSkin): String {
        return when (skin) {
            OemSkin.ONE_UI ->
                "На Samsung One UI (Android 13–16): если переключатель «Dots AI» в Специальных возможностях серый — нажмите кнопку «1. О приложении», затем ⋮ в правом верхнем углу → «Разрешить ограниченные настройки»."
            OemSkin.OXYGEN_OS ->
                "На OxygenOS (Android 13–16): если система пишет «Ограниченная настройка» — нажмите «1. О приложении», затем ⋮ сверху справа → «Разрешить ограниченные настройки», а в Батарее включите «Разрешить работу в фоне»."
            OemSkin.STANDARD ->
                "На Android 13+: если переключатель в Специальных возможностях недоступен — откройте «О приложении» → меню ⋮ сверху справа → «Разрешить ограниченные настройки»."
        }
    }

    fun openAppDetailsSettings(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun openAccessibilitySettings(context: Context) {
        runCatching {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun openOverlayPermissionSettings(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            openAppDetailsSettings(context)
        }
    }

    fun requestIgnoreBatteryOptimizations(context: Context) {
        runCatching {
            val intent = Intent(
                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }.onFailure {
            runCatching {
                val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
            }
        }
    }
}
