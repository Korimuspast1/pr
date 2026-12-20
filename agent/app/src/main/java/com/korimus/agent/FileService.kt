package com.korimus.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.util.concurrent.TimeUnit

/**
 * File operations are deliberately rooted at the user-selected workspace. Absolute paths are
 * accepted only when they resolve inside that workspace (or the standard /sdcard alias).
 */
class FileService(private val context: Context, private val prefs: AgentPrefs) {

    fun root(): File {
        val saved = prefs.workspacePath.trim()
        if (saved.isNotEmpty()) {
            val file = File(saved)
            if (file.isDirectory) return file.canonicalFile
        }
        val external = Environment.getExternalStorageDirectory()
        val canUseShared = external.isDirectory && (Build.VERSION.SDK_INT < Build.VERSION_CODES.R ||
            Environment.isExternalStorageManager() || external.canWrite())
        val fallback = context.getExternalFilesDir(null) ?: File(context.filesDir, "workspace")
        val selected = if (canUseShared) external else fallback
        selected.mkdirs()
        return selected.canonicalFile
    }

    fun setRoot(file: File) {
        file.mkdirs()
        if (!file.isDirectory) throw IllegalArgumentException("Not a directory: ${file.path}")
        prefs.workspacePath = file.canonicalPath
    }

    fun resolve(path: String): File {
        val root = root().canonicalFile
        var requested = path.trim()
        if (requested.isEmpty() || requested == ".") return root
        if (requested.startsWith("/sdcard/") || requested == "/sdcard") {
            requested = File(Environment.getExternalStorageDirectory(), requested.removePrefix("/sdcard").removePrefix("/")).path
        }
        val candidate = if (File(requested).isAbsolute) File(requested) else File(root, requested)
        val canonical = candidate.canonicalFile
        if (!isInside(canonical, root)) {
            throw SecurityException("Path is outside the selected workspace: $requested")
        }
        return canonical
    }

    fun relative(file: File): String {
        val root = root().canonicalPath
        val path = file.canonicalPath
        return if (path == root) "." else if (path.startsWith(root + File.separator)) path.substring(root.length + 1) else path
    }

    private fun isInside(file: File, root: File): Boolean =
        file == root || file.path.startsWith(root.path + File.separator)

    fun list(path: String = ""): JSONArray {
        val directory = resolve(path)
        if (!directory.isDirectory) throw IllegalArgumentException("Not a directory: ${directory.path}")
        val files = directory.listFiles() ?: throw IllegalStateException("Cannot list ${directory.path}")
        val result = JSONArray()
        files.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            .take(300).forEach { file ->
                result.put(JSONObject()
                    .put("name", file.name)
                    .put("path", relative(file))
                    .put("type", if (file.isDirectory) "directory" else "file")
                    .put("size", if (file.isFile) file.length() else 0L))
            }
        return result
    }

    fun read(path: String, maxChars: Int = 100_000): String {
        val file = resolve(path)
        if (!file.isFile) throw IllegalArgumentException("File not found: ${file.path}")
        val limit = maxChars.coerceIn(1, 250_000)
        val bytes = FileInputStream(file).use { input ->
            val buffer = ByteArray(minOf(file.length().coerceAtMost(250_000).toInt(), 250_000).coerceAtLeast(1))
            val output = java.io.ByteArrayOutputStream()
            var total = 0
            while (total < buffer.size) {
                val count = input.read(buffer, total, buffer.size - total)
                if (count < 0) break
                total += count
            }
            output.write(buffer, 0, total)
            output.toByteArray()
        }
        val binary = bytes.take(8_000).any { it.toInt() == 0 }
        if (binary) {
            return JSONObject().put("binary", true).put("path", relative(file))
                .put("size", file.length()).put("message", "Binary file; use open_file to view it.").toString()
        }
        val text = String(bytes, Charsets.UTF_8)
        return if (text.length > limit) text.take(limit) + "\n… [truncated]" else text
    }

    fun write(path: String, content: String): JSONObject {
        val file = resolve(path)
        if (file.isDirectory) throw IllegalArgumentException("Path is a directory: ${file.path}")
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        return JSONObject().put("ok", true).put("path", relative(file)).put("size", file.length())
    }

    fun edit(path: String, oldString: String, newString: String, replaceAll: Boolean = false): JSONObject {
        if (oldString.isEmpty()) throw IllegalArgumentException("old_string must not be empty")
        val file = resolve(path)
        val original = file.readText(Charsets.UTF_8)
        if (!original.contains(oldString)) throw IllegalArgumentException("old_string was not found")
        val updated = if (replaceAll) original.replace(oldString, newString) else original.replaceFirst(oldString, newString)
        file.writeText(updated, Charsets.UTF_8)
        return JSONObject().put("ok", true).put("path", relative(file)).put("changed", original != updated)
    }

    fun delete(path: String, recursive: Boolean = false): JSONObject {
        val file = resolve(path)
        if (file == root().canonicalFile) throw SecurityException("Refusing to delete the workspace itself")
        if (!file.exists()) throw IllegalArgumentException("File not found: ${file.path}")
        if (file.isDirectory && !recursive && (file.list()?.isNotEmpty() == true)) {
            throw IllegalArgumentException("Directory is not empty; set recursive=true")
        }
        val deleted = if (file.isDirectory && recursive) file.deleteRecursively() else file.delete()
        if (!deleted && file.exists()) throw IllegalStateException("Could not delete ${file.path}")
        return JSONObject().put("ok", true).put("path", relative(file))
    }

    fun move(path: String, destination: String): JSONObject {
        val source = resolve(path)
        val target = resolve(destination)
        if (source == root().canonicalFile) throw SecurityException("Refusing to move the workspace itself")
        if (!source.exists()) throw IllegalArgumentException("Source not found: ${source.path}")
        if (target.exists()) throw IllegalArgumentException("Destination already exists: ${target.path}")
        target.parentFile?.mkdirs()
        if (!source.renameTo(target)) throw IllegalStateException("Could not move ${source.path}")
        return JSONObject().put("ok", true).put("from", relative(source)).put("to", relative(target))
    }

    fun makeDir(path: String): JSONObject {
        val directory = resolve(path)
        if (!directory.mkdirs() && !directory.isDirectory) throw IllegalStateException("Could not create ${directory.path}")
        return JSONObject().put("ok", true).put("path", relative(directory))
    }

    fun search(query: String, path: String = "", maxResults: Int = 50): JSONArray {
        if (query.isBlank()) throw IllegalArgumentException("query must not be empty")
        val start = resolve(path)
        val result = JSONArray()
        val visited = HashSet<String>()
        var inspected = 0
        fun walk(directory: File, depth: Int) {
            if (result.length() >= maxResults || inspected >= 1500 || depth > 10) return
            val canonical = directory.canonicalPath
            if (!visited.add(canonical)) return
            val children = directory.listFiles() ?: return
            children.sortedBy { it.name.lowercase() }.forEach { file ->
                if (result.length() >= maxResults || inspected >= 1500) return@forEach
                inspected++
                val nameMatch = file.name.contains(query, ignoreCase = true)
                var contentMatch = false
                if (!nameMatch && file.isFile && file.length() <= 1_000_000) {
                    contentMatch = try { file.readText(Charsets.UTF_8).contains(query, ignoreCase = true) } catch (_: Exception) { false }
                }
                if (nameMatch || contentMatch) {
                    result.put(JSONObject().put("path", relative(file))
                        .put("type", if (file.isDirectory) "directory" else "file")
                        .put("name_match", nameMatch).put("content_match", contentMatch))
                }
                if (file.isDirectory) walk(file, depth + 1)
            }
        }
        if (start.isDirectory) walk(start, 0) else if (start.name.contains(query, true)) {
            result.put(JSONObject().put("path", relative(start)).put("type", "file"))
        }
        return result
    }

    fun runCommand(command: String, timeoutSeconds: Long = 15): JSONObject {
        if (command.isBlank()) throw IllegalArgumentException("command must not be empty")
        val timeout = timeoutSeconds.coerceIn(1, 120)
        val process = ProcessBuilder("/system/bin/sh", "-c", command)
            .directory(root())
            .redirectErrorStream(true)
            .start()
        process.outputStream.close()
        val output = StringBuilder()
        val reader = Thread {
            try {
                process.inputStream.bufferedReader().use { input ->
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.length < 30_000) output.append(buffer, 0, minOf(count, 30_000 - output.length))
                    }
                }
            } catch (_: Exception) { }
        }
        reader.isDaemon = true
        reader.start()
        val finished = process.waitFor(timeout, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            process.waitFor(2, TimeUnit.SECONDS)
        }
        reader.join(2_000)
        val exitCode = try { if (finished) process.exitValue() else -1 } catch (_: IllegalThreadStateException) { -1 }
        return JSONObject().put("exitCode", exitCode)
            .put("timedOut", !finished).put("output", output.toString())
    }

    fun launchApp(packageName: String): JSONObject {
        val intent = context.packageManager.getLaunchIntentForPackage(packageName.trim())
            ?: throw IllegalArgumentException("App is not installed: ${packageName.trim()}")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        return JSONObject().put("ok", true).put("action", "launched").put("package", packageName.trim())
    }

    fun contentUri(file: File): Uri = Uri.Builder()
        .scheme("content")
        .authority(FileContentProvider.AUTHORITY)
        .appendPath(Base64.encodeToString(file.canonicalPath.toByteArray(Charsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP))
        .build()

    fun mimeType(file: File): String = when (file.extension.lowercase()) {
        "apk" -> "application/vnd.android.package-archive"
        "txt", "md", "json", "xml", "html", "htm", "csv", "kt", "java", "py", "js", "css" -> "text/plain"
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "mp3" -> "audio/mpeg"
        "mp4" -> "video/mp4"
        "pdf" -> "application/pdf"
        else -> "*/*"
    }

    fun openFile(path: String): JSONObject = openFile(resolve(path))

    fun openFile(file: File): JSONObject {
        if (!file.isFile) throw IllegalArgumentException("File not found: ${file.path}")
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(contentUri(file), mimeType(file))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
        return JSONObject().put("ok", true).put("action", "opened").put("path", file.path)
    }

    fun installApk(path: String): JSONObject = installApk(resolve(path))

    fun installApk(file: File): JSONObject {
        if (!file.isFile || !file.name.endsWith(".apk", ignoreCase = true)) {
            throw IllegalArgumentException("APK not found: ${file.path}")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            return JSONObject().put("ok", false).put("action", "permission_required")
                .put("message", "Allow installs from this source, then retry install_apk.")
        }
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(contentUri(file), "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
        return JSONObject().put("ok", true).put("action", "installer_opened").put("path", file.path)
    }
}
