package com.phoneagent.app.fs

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException

/** One entry as the agent sees it. */
data class FsEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
)

/** Storage the agent is allowed to touch. */
interface FsBackend {
    val label: String
    val rootPath: String

    fun list(path: String): List<FsEntry>
    fun readText(path: String): String
    fun readBytes(path: String): ByteArray
    fun writeText(path: String, content: String)
    fun writeBytes(path: String, content: ByteArray)
    fun mkdir(path: String)
    fun delete(path: String)
    fun move(from: String, to: String)
    fun copy(from: String, to: String)
    fun exists(path: String): Boolean
    fun isDirectory(path: String): Boolean
    fun stat(path: String): FsEntry?
}

/** Plain java.io.File backend rooted at the workspace directory. */
class JavaFsBackend(
    override val label: String,
    val root: File,
) : FsBackend {

    override val rootPath: String get() = root.absolutePath

    private fun resolve(path: String): File {
        val cleaned = path.trim().replace('\\', '/')
        val f = File(cleaned)
        val abs = if (f.isAbsolute) f else File(root, cleaned)
        val canonical = abs.canonicalFile
        val rootCanonical = root.canonicalFile
        if (canonical != rootCanonical && !canonical.path.startsWith(rootCanonical.path + File.separator)) {
            throw IOException("Путь выходит за пределы рабочей папки: $path")
        }
        return canonical
    }

    override fun list(path: String): List<FsEntry> {
        val dir = resolve(path)
        if (!dir.exists()) throw IOException("Не найдено: $path")
        if (!dir.isDirectory) throw IOException("Это не папка: $path")
        val children = dir.listFiles() ?: throw IOException("Нет доступа к папке: $path")
        return children
            .sortedWith(compareByDescending<File> { it.isDirectory }.thenBy { it.name.lowercase() })
            .map { it.toEntry() }
    }

    override fun readText(path: String): String {
        val f = resolve(path)
        if (!f.exists()) throw IOException("Файл не найден: $path")
        if (f.isDirectory) throw IOException("Это папка, а не файл: $path")
        if (f.length() > MAX_TEXT_BYTES) throw IOException("Файл слишком большой для чтения (${f.length()} байт)")
        return f.readText(Charsets.UTF_8)
    }

    override fun readBytes(path: String): ByteArray = resolve(path).readBytes()

    override fun writeText(path: String, content: String) {
        val f = resolve(path)
        f.parentFile?.mkdirs()
        f.writeText(content, Charsets.UTF_8)
    }

    override fun writeBytes(path: String, content: ByteArray) {
        val f = resolve(path)
        f.parentFile?.mkdirs()
        f.writeBytes(content)
    }

    override fun mkdir(path: String) {
        val f = resolve(path)
        if (f.exists()) throw IOException("Уже существует: $path")
        if (!f.mkdirs()) throw IOException("Не удалось создать папку: $path")
    }

    override fun delete(path: String) {
        val f = resolve(path)
        if (!f.exists()) throw IOException("Не найдено: $path")
        if (f.isDirectory) {
            if (!f.deleteRecursively()) throw IOException("Не удалось удалить: $path")
        } else {
            if (!f.delete()) throw IOException("Не удалось удалить: $path")
        }
    }

    override fun move(from: String, to: String) {
        val src = resolve(from)
        val dst = resolve(to)
        if (!src.exists()) throw IOException("Не найдено: $from")
        dst.parentFile?.mkdirs()
        if (src.renameTo(dst)) return
        // Cross-filesystem fallback.
        if (src.isDirectory) src.copyRecursively(dst, overwrite = true) else src.copyTo(dst, overwrite = true)
        src.deleteRecursively()
    }

    override fun copy(from: String, to: String) {
        val src = resolve(from)
        val dst = resolve(to)
        if (!src.exists()) throw IOException("Не найдено: $from")
        dst.parentFile?.mkdirs()
        if (src.isDirectory) src.copyRecursively(dst, overwrite = true) else src.copyTo(dst, overwrite = true)
    }

    override fun exists(path: String): Boolean = runCatching { resolve(path).exists() }.getOrDefault(false)

    override fun isDirectory(path: String): Boolean = runCatching { resolve(path).isDirectory }.getOrDefault(false)

    override fun stat(path: String): FsEntry? = runCatching { resolve(path).toEntry() }.getOrNull()

    private fun File.toEntry(): FsEntry = FsEntry(
        path = absolutePath,
        name = name.ifBlank { absolutePath },
        isDirectory = isDirectory,
        size = if (isDirectory) 0L else length(),
        lastModified = lastModified(),
    )

    private companion object {
        const val MAX_TEXT_BYTES = 4 * 1024 * 1024
    }
}

/**
 * Storage Access Framework backend. Paths are exposed under the "/saf" prefix so
 * the agent can address both roots with one grammar.
 */
class SafFsBackend(
    private val context: Context,
    treeUri: Uri,
    override val label: String,
) : FsBackend {

    override val rootPath: String = SAF_PREFIX

    private val root: DocumentFile = DocumentFile.fromTreeUri(context, treeUri)
        ?: throw IOException("Не удалось открыть выбранную папку")

    private fun split(path: String): List<String> = path
        .trim()
        .removePrefix(SAF_PREFIX)
        .replace('\\', '/')
        .split('/')
        .filter { it.isNotBlank() && it != "." }

    /** Walk to [path]; keeps the node stack so ".." resolves like a real FS. */
    private fun node(path: String): DocumentFile? {
        val segments = split(path)
        val stack = mutableListOf(root)
        for (seg in segments) {
            val cur = stack.last()
            if (seg == "..") {
                if (stack.size > 1) stack.removeAt(stack.size - 1)
                continue
            }
            val next = cur.findFile(seg) ?: return null
            stack.add(next)
        }
        return stack.last()
    }

    private fun nodeOrThrow(path: String): DocumentFile =
        node(path) ?: throw IOException("Не найдено: $path")

    private fun parent(path: String): Pair<DocumentFile, String> {
        val segments = split(path).toMutableList()
        if (segments.isEmpty()) throw IOException("Нельзя создать файл в корне SAF-папки без имени")
        val name = segments.removeAt(segments.size - 1)
        val parentPath = SAF_PREFIX + segments.joinToString("/", prefix = "/")
        val parent = nodeOrThrow(parentPath)
        if (!parent.isDirectory) throw IOException("Родитель — не папка: $parentPath")
        return parent to name
    }

    override fun list(path: String): List<FsEntry> {
        val dir = nodeOrThrow(path)
        if (!dir.isDirectory) throw IOException("Это не папка: $path")
        return (dir.listFiles() ?: emptyArray())
            .sortedWith(compareByDescending<DocumentFile> { it.isDirectory }.thenBy { it.name?.lowercase() })
            .map { doc ->
                FsEntry(
                    path = joinPath(path, doc.name ?: ""),
                    name = doc.name ?: "",
                    isDirectory = doc.isDirectory,
                    size = if (doc.isDirectory) 0L else doc.length(),
                    lastModified = doc.lastModified(),
                )
            }
    }

    private fun joinPath(base: String, name: String): String {
        val trimmed = base.trimEnd('/')
        return "$trimmed/$name"
    }

    override fun readText(path: String): String {
        val doc = nodeOrThrow(path)
        if (doc.isDirectory) throw IOException("Это папка, а не файл: $path")
        if (doc.length() > 4 * 1024 * 1024) throw IOException("Файл слишком большой: $path")
        return context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: throw IOException("Нет доступа к файлу: $path")
    }

    override fun readBytes(path: String): ByteArray {
        val doc = nodeOrThrow(path)
        return context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
            ?: throw IOException("Нет доступа к файлу: $path")
    }

    override fun writeText(path: String, content: String) {
        val doc = node(path)
        if (doc != null && doc.isDirectory) throw IOException("Это папка: $path")
        if (doc == null) {
            val (parent, name) = parent(path)
            val created = parent.createFile("text/plain", name)
                ?: throw IOException("Не удалось создать файл: $path")
            context.contentResolver.openOutputStream(created.uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                ?: throw IOException("Не удалось записать: $path")
            return
        }
        context.contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
            ?: throw IOException("Не удалось записать: $path")
    }

    override fun writeBytes(path: String, content: ByteArray) {
        val doc = node(path)
        if (doc == null) {
            val (parent, name) = parent(path)
            val created = parent.createFile("application/octet-stream", name)
                ?: throw IOException("Не удалось создать файл: $path")
            context.contentResolver.openOutputStream(created.uri, "wt")?.use { it.write(content) }
                ?: throw IOException("Не удалось записать: $path")
            return
        }
        context.contentResolver.openOutputStream(doc.uri, "wt")?.use { it.write(content) }
            ?: throw IOException("Не удалось записать: $path")
    }

    override fun mkdir(path: String) {
        val segments = split(path)
        if (segments.isEmpty()) throw IOException("Укажите имя папки")
        var current = root
        for (seg in segments) {
            if (seg == "..") continue
            val next = current.findFile(seg)
            current = when {
                next == null -> current.createDirectory(seg) ?: throw IOException("Не удалось создать: $path")
                next.isDirectory -> next
                else -> throw IOException("Файл с таким именем уже существует: $path")
            }
        }
    }

    override fun delete(path: String) {
        if (split(path).isEmpty()) throw IOException("Нельзя удалить корневую папку")
        nodeOrThrow(path).delete()
    }

    override fun move(from: String, to: String) {
        copy(from, to)
        delete(from)
    }

    override fun copy(from: String, to: String) {
        val src = nodeOrThrow(from)
        val (dstParent, dstName) = parent(to)
        if (src.isDirectory) {
            val dstDir = dstParent.findFile(dstName)?.takeIf { it.isDirectory }
                ?: dstParent.createDirectory(dstName)
                ?: throw IOException("Не удалось создать папку: $to")
            src.listFiles().forEach { child ->
                copyChild(child, dstDir, child.name ?: "item")
            }
        } else {
            val mime = src.type ?: "application/octet-stream"
            val dst = dstParent.findFile(dstName) ?: dstParent.createFile(mime, dstName)
            ?: throw IOException("Не удалось создать файл: $to")
            context.contentResolver.openInputStream(src.uri)?.use { input ->
                context.contentResolver.openOutputStream(dst.uri, "wt")?.use { output ->
                    input.copyTo(output)
                } ?: throw IOException("Не удалось записать: $to")
            } ?: throw IOException("Не удалось прочитать: $from")
        }
    }

    private fun copyChild(src: DocumentFile, dstParent: DocumentFile, name: String) {
        if (src.isDirectory) {
            val next = dstParent.createDirectory(name) ?: return
            src.listFiles().forEach { copyChild(it, next, it.name ?: "item") }
        } else {
            val dst = dstParent.createFile(src.type ?: "application/octet-stream", name) ?: return
            context.contentResolver.openInputStream(src.uri)?.use { input ->
                context.contentResolver.openOutputStream(dst.uri, "wt")?.use { input.copyTo(it) }
            }
        }
    }

    override fun exists(path: String): Boolean = node(path) != null

    override fun isDirectory(path: String): Boolean = node(path)?.isDirectory == true

    override fun stat(path: String): FsEntry? = node(path)?.let {
        FsEntry(
            path = path,
            name = it.name ?: "",
            isDirectory = it.isDirectory,
            size = if (it.isDirectory) 0L else it.length(),
            lastModified = it.lastModified(),
        )
    }

    companion object {
        const val SAF_PREFIX = "/saf"
    }
}

/**
 * Facade that routes agent paths to the right backend.
 *
 * Path grammar:
 *   /storage/emulated/0/...  — java.io.File workspace
 *   /saf/...                 — SAF tree picked by the user (only when granted)
 *   Documents/report.txt     — relative to the current working directory
 *   ~                        — the working directory itself
 */
class AgentFs(private val context: Context) {

    var workingDirectory: String = ""
        private set

    private var saf: SafFsBackend? = null

    fun hasAllFilesAccess(): Boolean {
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            @Suppress("DEPRECATION")
            androidx.core.content.ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        }
        return granted
    }

    val javaBackend: JavaFsBackend
        get() {
            val root = if (hasAllFilesAccess()) {
                @Suppress("DEPRECATION")
                Environment.getExternalStorageDirectory()
            } else {
                context.getExternalFilesDir(null) ?: context.filesDir
            }
            return JavaFsBackend(
                label = if (hasAllFilesAccess()) "Хранилище" else "Папка приложения",
                root = root,
            )
        }

    fun safBackend(): SafFsBackend? = saf

    fun roots(): List<FsBackend> = buildList {
        add(javaBackend)
        saf?.let { add(it) }
    }

    fun attachSaf(treeUri: Uri): SafFsBackend {
        val backend = SafFsBackend(
            context = context,
            treeUri = treeUri,
            label = DocumentFile.fromTreeUri(context, treeUri)?.name ?: "Общая папка",
        )
        saf = backend
        return backend
    }

    fun detachSaf() {
        saf = null
    }

    fun setWorkingDirectory(path: String) {
        workingDirectory = expand(path)
    }

    /** Expand ~, relative and . segments into an absolute agent path. */
    fun expand(path: String): String {
        val raw = path.trim()
        val cwd = if (workingDirectory.isBlank()) javaBackend.rootPath else workingDirectory
        return when {
            raw.isEmpty() || raw == "." -> cwd
            raw == "~" || raw == "~/" -> cwd
            raw.startsWith("~/") -> joinPaths(cwd, raw.removePrefix("~/"))
            raw.startsWith(SafFsBackend.SAF_PREFIX) -> normalizeSafPath(raw)
            raw.startsWith("/") -> raw
            else -> joinPaths(cwd, raw)
        }
    }

    private fun normalizeSafPath(path: String): String {
        val segments = path.split('/').filter { it.isNotBlank() && it != "." }
        return "/" + segments.joinToString("/")
    }

    private fun joinPaths(base: String, relative: String): String {
        val b = base.trimEnd('/')
        val r = relative.trim('/')
        return "$b/$r"
    }

    private fun backendFor(path: String): FsBackend {
        val expanded = expand(path)
        return if (expanded.startsWith(SafFsBackend.SAF_PREFIX)) {
            saf ?: throw IOException("Общая папка не выбрана. Откройте Настройки → Хранилище и выберите папку.")
        } else {
            javaBackend
        }
    }

    private fun stripPrefix(path: String, backend: FsBackend): String = when (backend) {
        is SafFsBackend -> expand(path)
        else -> expand(path)
    }

    private fun dispatch(path: String, block: (FsBackend, String) -> Unit) {
        val backend = backendFor(path)
        block(backend, stripPrefix(path, backend))
    }

    fun list(path: String): List<FsEntry> = runCatching {
        dispatch(path) { b, p -> b.list(p) }
    }.getOrElse { throw it }

    fun readText(path: String): String = dispatch(path) { b, p -> b.readText(p) }
    fun readBytes(path: String): ByteArray = dispatch(path) { b, p -> b.readBytes(p) }
    fun writeText(path: String, content: String) = dispatch(path) { b, p -> b.writeText(p, content) }
    fun writeBytes(path: String, content: ByteArray) = dispatch(path) { b, p -> b.writeBytes(p, content) }
    fun mkdir(path: String) = dispatch(path) { b, p -> b.mkdir(p) }
    fun delete(path: String) = dispatch(path) { b, p -> b.delete(p) }
    fun move(from: String, to: String) {
        val backend = backendFor(from)
        backend.move(stripPrefix(from, backend), stripPrefix(to, backend))
    }

    fun copy(from: String, to: String) {
        val backend = backendFor(from)
        backend.copy(stripPrefix(from, backend), stripPrefix(to, backend))
    }

    fun exists(path: String): Boolean = runCatching { dispatch(path) { b, p -> b.exists(p) } }.getOrDefault(false)
    fun isDirectory(path: String): Boolean = runCatching { dispatch(path) { b, p -> b.isDirectory(p) } }.getOrDefault(false)

    fun stat(path: String): FsEntry? = runCatching { dispatch(path) { b, p -> b.stat(p) } }.getOrNull()

    fun readablePath(path: String): String = expand(path)
}
