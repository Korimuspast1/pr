package com.dot.agent.util

import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

/**
 * Permission checks and the "how do I enable this on MY phone" helpers.
 *
 * OxygenOS (OnePlus) and One UI (Samsung) hide the interesting switches behind
 * their own settings screens, so beyond the standard Android intents this also
 * tries the OEM-specific ones and falls back to plain instructions.
 */
object Permissions {

    data class Status(
        val overlay: Boolean,
        val accessibility: Boolean,
        val microphone: Boolean,
        val notifications: Boolean,
        val batteryUnrestricted: Boolean,
    ) {
        val allGranted: Boolean get() = overlay && accessibility && microphone
        val ready: Boolean get() = allGranted
    }

    fun status(context: Context): Status {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        return Status(
            overlay = Settings.canDrawOverlays(context),
            accessibility = com.dot.agent.agent.DotAccessibilityService.isConnected,
            microphone = hasAudioPermission(context),
            notifications = notificationsEnabled(context),
            batteryUnrestricted = pm?.isIgnoringBatteryOptimizations(context.packageName) == true,
        )
    }

    fun hasAudioPermission(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return@runCatching false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            pm.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.packageName)
        } else {
            @Suppress("DEPRECATION")
            pm.checkOpNoThrow(AppOpsManager.OPSTR_RECORD_AUDIO, Process.myUid(), context.packageName)
        }
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    fun notificationsEnabled(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching {
                val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager
                nm?.areNotificationsEnabled() == true
            }.getOrDefault(true)
        } else true

    // ---------------- intents ----------------

    fun overlayIntent(context: Context): Intent =
        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}"))

    fun accessibilityIntent(context: Context): Intent =
        Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    fun batteryIntent(context: Context): Intent =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}"))

    fun appDetailsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    fun appSettingsIntent(context: Context): Intent = Intent(Settings.ACTION_SETTINGS)

    /**
     * OEM autostart screens. Tried in order; the first one that exists wins.
     * OxygenOS/ColorOS/HyperOS, One UI, MIUI and Vivo each have their own.
     */
    private val oemAutostartCandidates = listOf(
        // OnePlus / Oppo / Realme (OxygenOS, ColorOS, realme UI)
        "com.coloros.safecenter/.startupapp.StartupAppListActivity",
        "com.coloros.safecenter/.permission.startapp.StartAppPermissionActivity",
        "com.oneplus.security/.feature.bootmanager.BootMasterActivity",
        "com.oplus.securitypermission/.PermissionActivity",
        // Samsung One UI
        "com.samsung.android.lool/.ui.main.MainActivity",
        "com.samsung.android.hdm.moduleapp/.ui.MainActivity",
        // Xiaomi / Redmi (HyperOS, MIUI)
        "com.miui.securitycenter/.permission.IntentTrampolineActivity",
        "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
        // Vivo
        "com.vivo.imanager/.ui.cleaner.CleanerActivity",
    )

    fun oemAutostartIntents(): List<Intent> = oemAutostartCandidates.mapNotNull { candidate ->
        val parts = candidate.split('/')
        val pkg = parts.first()
        val cls = if (parts.size > 1) parts[1] else null
        if (cls == null) return@mapNotNull null
        Intent().setClassName(pkg, cls).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    fun isOemKnown(context: Context): String {
        val manufacturer = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return when {
            manufacturer.contains("oneplus") || manufacturer.contains("oppo") || manufacturer.contains("realme") ->
                "OxygenOS / ColorOS"
            manufacturer.contains("samsung") -> "One UI"
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") || manufacturer.contains("poco") -> "HyperOS / MIUI"
            else -> "Android"
        }
    }

    /** Launch the first OEM screen that exists, else the app's own settings page. */
    fun openOemAutostart(context: Context): Boolean {
        for (intent in oemAutostartIntents()) {
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) return true
        }
        return AppLauncher.openAppSettings(context, context.packageName)
    }

    fun requestBatteryExemption(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        if (pm.isIgnoringBatteryOptimizations(context.packageName)) return@runCatching true
        context.startActivity(batteryIntent(context))
        true
    }.getOrDefault(false)

    fun isAutoStartSupported(): Boolean = Build.VERSION.SDK_INT >= 23

    /** Human-readable hint shown in the UI next to each switch. */
    fun hint(context: Context, kind: Kind): String = when (kind) {
        Kind.OVERLAY -> "Разрешить «Поверх других приложений» — без этого не появится кружок."
        Kind.ACCESSIBILITY ->
            "Специальные возможности → установленные службы → Dot → включить. " +
                "Android спросит подтверждение: это нужно, чтобы агент мог нажимать кнопки."
        Kind.MICROPHONE -> "Разреши микрофон, чтобы ставить задачи голосом."
        Kind.BATTERY ->
            "Без этого ${isOemKnown(context)} может убивать агента через минуту после выхода из приложения."
        Kind.AUTOSTART ->
            "${isOemKnown(context)}: разреши автозапуск и «работу в фоне», иначе после перезагрузки кружок не появится."
        Kind.NOTIFICATIONS -> "Нужно, чтобы в шторке висел статус агента и его можно было остановить."
    }

    enum class Kind { OVERLAY, ACCESSIBILITY, MICROPHONE, BATTERY, AUTOSTART, NOTIFICATIONS }

    fun maskSecret(value: String): String = when {
        value.isBlank() -> "—"
        value.length <= 8 -> "••••"
        else -> value.take(4) + "…" + value.takeLast(4)
    }

    fun sanitizeFileName(value: String): String = value.replace(Regex("[^A-Za-z0-9._-]"), "_")
}