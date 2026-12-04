package com.dotsagent.ai.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

data class InstalledAppEntry(
    val label: String,
    val packageName: String,
)

object AppLauncherHelper {

    private val commonAliases: Map<String, List<String>> = mapOf(
        "телеграм" to listOf("telegram", "org.telegram.messenger", "org.thunderdog.challegram"),
        "тг" to listOf("telegram", "org.telegram.messenger"),
        "ватсап" to listOf("whatsapp", "com.whatsapp"),
        "вотсап" to listOf("whatsapp", "com.whatsapp"),
        "ютуб" to listOf("youtube", "com.google.android.youtube"),
        "хром" to listOf("chrome", "com.android.chrome"),
        "браузер" to listOf("chrome", "browser", "samsung internet", "com.sec.android.app.sbrowser", "com.android.chrome"),
        "настройки" to listOf("настройки", "settings", "com.android.settings"),
        "камера" to listOf("камера", "camera", "com.sec.android.app.camera", "com.oplus.camera", "com.oneplus.camera"),
        "галерея" to listOf("галерея", "фото", "gallery", "photos", "com.sec.android.gallery3d", "com.oneplus.gallery", "com.google.android.apps.photos"),
        "калькулятор" to listOf("калькулятор", "calculator", "com.sec.android.app.popupcalculator", "com.oneplus.calculator", "com.google.android.calculator"),
        "часы" to listOf("часы", "будильник", "clock", "com.sec.android.app.clockpackage", "com.oneplus.deskclock", "com.google.android.deskclock"),
        "будильник" to listOf("часы", "clock", "com.sec.android.app.clockpackage", "com.oneplus.deskclock"),
        "заметки" to listOf("заметки", "samsung notes", "notes", "keep", "com.samsung.android.app.notes", "com.oneplus.note", "com.google.android.keep"),
        "плей маркет" to listOf("play store", "play маркет", "com.android.vending"),
        "карты" to listOf("maps", "карты", "2гис", "яндекс карты", "com.google.android.apps.maps"),
        "музыка" to listOf("spotify", "youtube music", "яндекс музыка", "музыка"),
        "тикток" to listOf("tiktok", "com.zhiliaoapp.musically"),
        "инстаграм" to listOf("instagram", "com.instagram.android"),
        "вк" to listOf("вконтакте", "vk", "com.vkontakte.android"),
        "почта" to listOf("gmail", "почта", "com.google.android.gm"),
        "файлы" to listOf("мои файлы", "файлы", "files", "com.sec.android.app.myfiles", "com.oneplus.filemanager"),
        "телефон" to listOf("телефон", "phone", "звонки", "com.samsung.android.dialer", "com.google.android.dialer"),
        "сообщения" to listOf("сообщения", "messages", "com.samsung.android.messaging", "com.google.android.apps.messaging"),
    )

    fun listLaunchableApps(context: Context): List<InstalledAppEntry> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        return resolveInfos
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                InstalledAppEntry(label = label, packageName = pkg)
            }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
    }

    fun launchAppByNameOrPackage(
        context: Context,
        query: String,
        currentForegroundPackage: String = "",
    ): Result<InstalledAppEntry> {
        val q = query.trim().lowercase()
        if (q.isBlank()) return Result.failure(IllegalArgumentException("Пустое имя приложения"))

        val apps = listLaunchableApps(context)
        val expandedTargets = mutableListOf(q)
        commonAliases.forEach { (ruKey, targets) ->
            if (q == ruKey || q.contains(ruKey)) {
                expandedTargets.addAll(targets)
            }
        }

        var matched: InstalledAppEntry? = null
        for (target in expandedTargets) {
            matched = apps.firstOrNull {
                it.label.lowercase() == target || it.packageName.lowercase() == target
            } ?: apps.firstOrNull {
                it.label.lowercase().contains(target) || target.contains(it.label.lowercase()) ||
                    it.packageName.lowercase().contains(target)
            }
            if (matched != null) break
        }

        if (matched == null) {
            return Result.failure(
                IllegalStateException("Приложение «$query» не найдено среди установленных")
            )
        }

        // If target app is ALREADY open on screen, do NOT reset its backstack or exit current chat!
        if (currentForegroundPackage.isNotBlank() &&
            matched.packageName.equals(currentForegroundPackage, ignoreCase = true)
        ) {
            return Result.success(matched)
        }

        val launchIntent = context.packageManager.getLaunchIntentForPackage(matched.packageName)
            ?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ?: return Result.failure(IllegalStateException("Не удалось запустить ${matched.label}"))

        return runCatching {
            context.startActivity(launchIntent)
            matched
        }
    }
}
