package com.scanner.app.data

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * File-system layout for scans:
 *
 *   files/scans/<scanId>/session/          raw depth dumps + keyframes (native)
 *   files/scans/<scanId>/export/           final assets (glb / ply / usdz / ...)
 *   files/scans/<scanId>/thumbnail.jpg     gallery preview
 */
class ScanStorage(private val context: Context) {

    val root: File
        get() = File(context.filesDir, "scans").apply { mkdirs() }

    fun newScanId(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + "_" +
            UUID.randomUUID().toString().take(6)

    fun sessionDir(scanId: String): File =
        File(root, "$scanId/session").apply { mkdirs() }

    fun exportDir(scanId: String): File =
        File(root, "$scanId/export").apply { mkdirs() }

    fun thumbnail(scanId: String): File = File(root, "$scanId/thumbnail.jpg")

    fun defaultName(): String =
        "Scan " + SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date())

    fun deleteScan(scanId: String) {
        File(root, scanId).deleteRecursively()
    }

    /** Total bytes used by all scans (shown in settings). */
    fun totalBytes(): Long {
        var total = 0L
        root.walkTopDown().filter { it.isFile }.forEach { total += it.length() }
        return total
    }

    companion object {
        fun baseNameFor(scanId: String, suffix: String): String = "${scanId}_$suffix"
    }
}
