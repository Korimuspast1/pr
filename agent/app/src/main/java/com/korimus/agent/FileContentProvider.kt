package com.korimus.agent

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.util.Base64
import java.io.File
import java.io.FileNotFoundException

/** Minimal read-only FileProvider equivalent, avoiding an AndroidX dependency in the APK. */
class FileContentProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = fileFromUri(uri)
        val roots = listOfNotNull(
            Environment.getExternalStorageDirectory()?.canonicalFile,
            context?.filesDir?.canonicalFile,
            context?.cacheDir?.canonicalFile,
            context?.getExternalFilesDir(null)?.canonicalFile
        )
        val allowed = roots.any { root -> file == root || file.path.startsWith(root.path + File.separator) }
        if (!allowed || !file.isFile) throw FileNotFoundException("File is not accessible: ${file.path}")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun getType(uri: Uri): String? = when (fileFromUri(uri).extension.lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        "pdf" -> "application/pdf"
        else -> "text/plain"
    }

    private fun fileFromUri(uri: Uri): File {
        val encodedPath = uri.lastPathSegment ?: ""
        val rawPath = try {
            String(Base64.decode(encodedPath, Base64.URL_SAFE or Base64.NO_WRAP), Charsets.UTF_8)
        } catch (_: Exception) { "" }
        if (rawPath.isBlank()) throw FileNotFoundException("Missing file path")
        return File(rawPath).canonicalFile
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        const val AUTHORITY = "com.korimus.agent.files"
    }
}
