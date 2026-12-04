package com.dot.agent.util

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

data class AppEntry(val packageName: String, val label: String)

/** Launching and listing apps — the agent's "open_app" / "list_apps" tools. */
object AppLauncher {

    fun installed(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(intent, 0)
        }.getOrDefault(emptyList())
        return resolved.asSequence()
            .map { info ->
                AppEntry(
                    packageName = info.activityInfo.packageName,
                    label = info.loadLabel(pm).toString(),
                )
            }
            .filter { it.label.isNotBlank() }
            .distinctBy { it.packageName }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    /** Best-effort match of a human name ("ютуб", "Telegram") to a package. */
    fun resolveByName(context: Context, name: String): String? {
        val needle = name.trim().lowercase().filter { !it.isWhitespace() }
        if (needle.isEmpty()) return null
        val apps = installed(context)
        apps.firstOrNull { it.label.lowercase().filter { c -> !c.isWhitespace() } == needle }?.let { return it.packageName }
        apps.firstOrNull { it.label.lowercase().contains(needle) }?.let { return it.packageName }
        // reverse: the needle contains the app name
        apps.lastOrNull { needle.contains(it.label.lowercase().filter { c -> !c.isWhitespace() }) && it.label.length >= 3 }
            ?.let { return it.packageName }
        return null
    }

    fun launch(context: Context, packageName: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    fun openAppSettings(context: Context, packageName: String): Boolean = runCatching {
        context.startActivity(
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.parse("package:$packageName"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    }.getOrDefault(false)
}

/** True when [context] can see any launcher activity for [packageName]. */
fun PackageManager.canLaunch(packageName: String): Boolean =
    runCatching { getLaunchIntentForPackage(packageName) != null }.getOrDefault(false)