package com.scanner.app.domain

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.scanner.app.data.ArtifactEntity
import com.scanner.app.data.ScanRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shares exported artifacts through the system sharesheet (Telegram, Discord,
 * Drive, PC via Nearby Share, ...) and reports their human-readable sizes.
 */
class ExportModelUseCase(
    private val context: Context,
    private val repository: ScanRepository,
) {

    data class ShareTarget(val artifact: ArtifactEntity, val sizeLabel: String)

    suspend fun artifacts(scanId: String): List<ShareTarget> = withContext(Dispatchers.IO) {
        repository.artifactsFor(scanId).map { artifact ->
            ShareTarget(artifact, humanBytes(artifact.bytes))
        }
    }

    /** Builds a chooser intent for one artifact. */
    fun shareIntent(artifact: ArtifactEntity): Intent {
        val file = File(artifact.path)
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeTypeFor(file.extension)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.nameWithoutExtension)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, "Share ${file.name}")
    }

    /** Shares several artifacts at once (ACTION_SEND_MULTIPLE). */
    fun shareAllIntent(artifacts: List<ArtifactEntity>): Intent? {
        val uris = artifacts.mapNotNull { artifact ->
            val file = File(artifact.path)
            if (!file.exists()) return@mapNotNull null
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }
        if (uris.isEmpty()) return null
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(intent, "Share scan")
    }

    private fun mimeTypeFor(extension: String): String = when (extension.lowercase()) {
        "glb" -> "model/gltf-binary"
        "gltf" -> "model/gltf+json"
        "obj" -> "model/obj"
        "ply" -> "application/octet-stream"
        "usdz" -> "model/vnd.usdz+zip"
        "zip" -> "application/zip"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        else -> "*/*"
    }

    companion object {
        fun humanBytes(bytes: Long): String = when {
            bytes >= 1L shl 30 -> "%.2f GB".format(bytes / (1L shl 30).toDouble())
            bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
            bytes >= 1L shl 10 -> "%.1f KB".format(bytes / (1L shl 10).toDouble())
            else -> "$bytes B"
        }
    }
}
