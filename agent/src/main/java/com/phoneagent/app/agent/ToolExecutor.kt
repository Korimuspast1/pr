package com.phoneagent.app.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.StatFs
import androidx.core.content.FileProvider
import com.phoneagent.app.fs.AgentFs
import com.phoneagent.app.fs.FsEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ToolResult(val text: String, val isError: Boolean = false)

/**
 * Executes the tool calls the model asks for. Every method returns plain text —
 * that text is fed back to the model as the tool result message.
 */
class ToolExecutor(
    private val context: Context,
    private val fs: AgentFs,
) {

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .followRedirects(true)
        .build()

    suspend fun execute(name: String, arguments: String): ToolResult = withContext(Dispatchers.IO) {
        val args = runCatching { JSONObject(if (arguments.isBlank()) "{}" else arguments) }
            .getOrElse { return@withContext ToolResult("Некорректные аргументы: ${it.message}", true) }

        runCatching {
            when (name) {
                "list_files" -> listFiles(args)
                "read_file" -> readFile(args)
                "write_file" -> writeFile(args)
                "edit_file" -> editFile(args)
                "create_folder" -> createFolder(args)
                "delete_path" -> deletePath(args)
                "move_path" -> movePath(args)
                "copy_path" -> copyPath(args)
                "search_files" -> searchFiles(args)
                "organize_folder" -> organizeFolder(args)
                "run_shell" -> runShell(args)
                "list_apps" -> listApps(args)
                "launch_app" -> launchApp(args)
                "install_apk" -> installApk(args)
                "download_file" -> downloadFile(args)
                "device_info" -> deviceInfo()
                else -> ToolResult("Неизвестный инструмент: $name", true)
            }
        }.getOrElse { e ->
            ToolResult("Ошибка ${name}: ${e.message ?: e::class.java.simpleName}", true)
        }
    }

    // ---------------------------------------------------------------- files

    private fun listFiles(args: JSONObject): ToolResult {
        val path = args.optString("path", fs.readablePath("."))
        val showHidden = args.optBoolean("show_hidden", false)
        val entries = fs.list(path).filter { showHidden || !it.name.startsWith(".") }
        if (entries.isEmpty()) return ToolResult("Папка пуста: ${fs.readablePath(path)}")
        val header = "Папка ${fs.readablePath(path)} — ${entries.size} объектов:\n"
        val body = entries.joinToString("\n") { e ->
            if (e.isDirectory) {
                "  [папка] ${e.name}/"
            } else {
                "  ${formatSize(e.size)}  ${e.name}"
            }
        }
        return ToolResult(header + body)
    }

    private fun readFile(args: JSONObject): ToolResult {
        val path = args.optString("path")
        if (path.isBlank()) return ToolResult("Укажите path", true)
        val offset = args.optInt("offset", 1).coerceAtLeast(1)
        val limit = args.optInt("limit", 2000).coerceIn(1, 20000)
        val text = fs.readText(path)
        if (text.isEmpty()) return ToolResult("Файл пуст: ${fs.readablePath(path)}")
        val lines = text.lines()
        val total = lines.size
        val from = offset.coerceAtMost(total + 1)
        val to = (from + limit - 1).coerceAtMost(total)
        val slice = lines.subList(from - 1, to)
        val numbered = slice.mapIndexed { i, line -> "%5d| %s".format(Locale.ROOT, from + i, line) }
        val summary = "Файл ${fs.readablePath(path)}: строки $from–$to из $total"
        return ToolResult(summary + "\n" + numbered.joinToString("\n"))
    }

    private fun writeFile(args: JSONObject): ToolResult {
        val path = args.optString("path")
        val content = args.optString("content", "")
        if (path.isBlank()) return ToolResult("Укажите path", true)
        fs.writeText(path, content)
        return ToolResult("Записано ${content.length} символов в ${fs.readablePath(path)}")
    }

    private fun editFile(args: JSONObject): ToolResult {
        val path = args.optString("path")
        val oldText = args.optString("old_text", "")
        val newText = args.optString("new_text", "")
        if (path.isBlank()) return ToolResult("Укажите path", true)
        if (oldText.isEmpty()) return ToolResult("old_text не может быть пустым", true)
        val original = fs.readText(path)
        val replaceAll = args.optBoolean("replace_all", false)
        val occurrences = if (replaceAll) original.split(oldText).size - 1 else if (original.contains(oldText)) 1 else 0
        if (occurrences == 0) {
            return ToolResult("Фрагмент не найден в ${fs.readablePath(path)}. Сначала прочитай файл инструментом read_file.", true)
        }
        val updated = if (replaceAll) original.replace(oldText, newText) else original.replaceFirst(oldText, newText)
        fs.writeText(path, updated)
        return ToolResult("Заменено вхождений: $occurrences. Файл: ${fs.readablePath(path)}")
    }

    private fun createFolder(args: JSONObject): ToolResult {
        val path = args.optString("path")
        if (path.isBlank()) return ToolResult("Укажите path", true)
        fs.mkdir(path)
        return ToolResult("Создана папка ${fs.readablePath(path)}")
    }

    private fun deletePath(args: JSONObject): ToolResult {
        val path = args.optString("path")
        if (path.isBlank()) return ToolResult("Укажите path", true)
        val target = fs.stat(path)
        if (target == null) return ToolResult("Не найдено: ${fs.readablePath(path)}", true)
        fs.delete(path)
        return ToolResult("Удалено: ${fs.readablePath(path)}")
    }

    private fun movePath(args: JSONObject): ToolResult {
        val from = args.optString("from")
        val to = args.optString("to")
        if (from.isBlank() || to.isBlank()) return ToolResult("Укажите from и to", true)
        fs.move(from, to)
        return ToolResult("Перемещено: ${fs.readablePath(from)} → ${fs.readablePath(to)}")
    }

    private fun copyPath(args: JSONObject): ToolResult {
        val from = args.optString("from")
        val to = args.optString("to")
        if (from.isBlank() || to.isBlank()) return ToolResult("Укажите from и to", true)
        fs.copy(from, to)
        return ToolResult("Скопировано: ${fs.readablePath(from)} → ${fs.readablePath(to)}")
    }

    private fun searchFiles(args: JSONObject): ToolResult {
        val path = args.optString("path", fs.readablePath("."))
        val query = args.optString("query")
        if (query.isBlank()) return ToolResult("Укажите query", true)
        val pattern = args.optString("file_pattern", "*")
        val searchContent = args.optBoolean("search_content", false)
        val maxResults = args.optInt("max_results", 50).coerceIn(1, 500)

        val results = mutableListOf<String>()
        var visited = 0
        val stack = ArrayDeque<String>()
        stack.addLast(fs.expand(path))
        val regex = runCatching { Regex(pattern.replace("*", ".*").replace("?", ".")) }.getOrNull()

        while (stack.isNotEmpty() && results.size < maxResults && visited < 4000) {
            val current = stack.removeLast()
            visited++
            val entries = runCatching { fs.list(current) }.getOrNull() ?: continue
            for (e in entries) {
                if (e.name.startsWith(".")) continue
                if (e.isDirectory) {
                    stack.addLast(e.path)
                    continue
                }
                val nameMatches = e.name.contains(query, ignoreCase = true) ||
                    (regex != null && regex.matches(e.name))
                var contentMatches = false
                if (!nameMatches && searchContent && e.size in 1..1_000_000) {
                    val text = runCatching { fs.readText(e.path) }.getOrNull() ?: ""
                    contentMatches = text.contains(query, ignoreCase = true)
                }
                if (nameMatches || contentMatches) {
                    results.add("${e.path}${if (contentMatches) "  (совпадение в содержимом)" else ""}")
                }
                if (results.size >= maxResults) break
            }
        }
        if (results.isEmpty()) return ToolResult("Ничего не найдено по запросу «$query»")
        return ToolResult("Найдено ${results.size}:\n" + results.joinToString("\n"))
    }

    private fun organizeFolder(args: JSONObject): ToolResult {
        val path = args.optString("path", fs.readablePath("."))
        val mode = args.optString("mode", "by_extension")
        val dryRun = args.optBoolean("dry_run", false)
        val entries = fs.list(path).filterNot { it.isDirectory || it.name.startsWith(".") }
        if (entries.isEmpty()) return ToolResult("Нет файлов для сортировки в ${fs.readablePath(path)}")

        val folderFor: (FsEntry) -> String = when (mode) {
            "by_type" -> { e -> typeFolder(e.name) }
            "by_date" -> { e ->
                val fmt = SimpleDateFormat("yyyy-MM", Locale.US)
                fmt.format(Date(e.lastModified))
            }
            else -> { e -> extensionOf(e.name).ifBlank { "без_расширения" } }
        }

        val plan = entries.groupBy(folderFor).toSortedMap()
        val lines = plan.map { (folder, files) -> "$folder/ — ${files.size} файл(ов): ${files.joinToString(", ") { it.name }}" }
        if (dryRun) return ToolResult("План сортировки (${fs.readablePath(path)}, режим $mode):\n" + lines.joinToString("\n"))

        var moved = 0
        val failures = mutableListOf<String>()
        for ((folder, files) in plan) {
            runCatching { fs.mkdir("$path/$folder") }
            for (f in files) {
                val target = "$path/$folder/${f.name}"
                if (runCatching { fs.move(f.path, target); true }.getOrDefault(false)) moved++ else failures.add(f.name)
            }
        }
        val sb = StringBuilder("Сортировка завершена: перемещено $moved из ${entries.size} файлов.\n")
        sb.append(lines.joinToString("\n"))
        if (failures.isNotEmpty()) sb.append("\nНе удалось: ").append(failures.joinToString(", "))
        return ToolResult(sb.toString())
    }

    // ---------------------------------------------------------------- shell

    private fun runShell(args: JSONObject): ToolResult {
        val command = args.optString("command")
        if (command.isBlank()) return ToolResult("Укажите command", true)
        val timeout = args.optLong("timeout_ms", 20_000L).coerceIn(1_000L, 300_000L)

        val pb = ProcessBuilder("sh", "-c", command)
        pb.redirectErrorStream(true)
        args.optString("cwd").takeIf { it.isNotBlank() }?.let { cwd ->
            val dir = File(fs.expand(cwd))
            if (dir.isDirectory) pb.directory(dir)
        }

        return try {
            val process = pb.start()
            val output = StringBuilder()
            val reader = Thread {
                runCatching {
                    process.inputStream.bufferedReader().useLines { seq ->
                        seq.forEach { output.append(it).append('\n') }
                    }
                }
            }.also { it.start() }

            val finished = process.waitFor(timeout, TimeUnit.MILLISECONDS)
            reader.join(2_000)
            if (!finished) {
                process.destroyForcibly()
                ToolResult("Команда прервана по таймауту ${timeout}мс.\nВывод:\n${clip(output.toString())}")
            } else {
                val text = output.toString().ifBlank { "(нет вывода)" }
                val code = runCatching { process.exitValue() }.getOrDefault(-1)
                ToolResult("Код выхода: $code\n${clip(text)}")
            }
        } catch (e: Exception) {
            ToolResult("Не удалось выполнить команду: ${e.message}", true)
        }
    }

    private fun clip(text: String, max: Int = 8_000): String =
        if (text.length <= max) text else text.take(max) + "\n… (обрезано, всего ${text.length} символов)"

    // ---------------------------------------------------------------- apps

    private fun listApps(args: JSONObject): ToolResult {
        val filter = args.optString("filter", "").trim()
        val pm = context.packageManager
        val packages = runCatching { pm.getInstalledPackages(0) }.getOrDefault(emptyList())
        val rows = packages.mapNotNull { pkg ->
            val appInfo = pkg.applicationInfo ?: return@mapNotNull null
            val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault(pkg.packageName)
            val launchable = runCatching { pm.getLaunchIntentForPackage(pkg.packageName) != null }.getOrDefault(false)
            Triple(pkg.packageName, label, launchable)
        }
            .filter { filter.isBlank() || it.first.contains(filter, true) || it.second.contains(filter, true) }
            .sortedBy { it.second.lowercase() }

        if (rows.isEmpty()) return ToolResult("Приложения не найдены")
        return ToolResult(
            "Установлено приложений: ${rows.size}\n" +
                rows.joinToString("\n") { (pkg, label, launchable) ->
                    "$label — $pkg${if (launchable) "" else " (без иконки запуска)"}"
                },
        )
    }

    private fun launchApp(args: JSONObject): ToolResult {
        val query = args.optString("query").trim()
        if (query.isBlank()) return ToolResult("Укажите query", true)
        val pm = context.packageManager

        val direct = runCatching { pm.getLaunchIntentForPackage(query) }.getOrNull()
        if (direct != null) {
            return startLaunchIntent(direct, query)
        }
        // Поиск по названию.
        val matches = runCatching { pm.getInstalledPackages(0) }.getOrDefault(emptyList())
            .filter { pkg ->
                val appInfo = pkg.applicationInfo ?: return@filter false
                val label = runCatching { pm.getApplicationLabel(appInfo).toString() }.getOrDefault("")
                label.contains(query, ignoreCase = true)
            }
            .take(5)
        if (matches.isEmpty()) return ToolResult("Приложение не найдено: $query", true)
        val target = matches.first()
        val intent = runCatching { pm.getLaunchIntentForPackage(target.packageName) }.getOrNull()
            ?: return ToolResult("У приложения нет экрана запуска: $query", true)
        return startLaunchIntent(intent, target.packageName)
    }

    private fun startLaunchIntent(intent: Intent, query: String): ToolResult {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            ToolResult("Запущено приложение: $query")
        } catch (e: Exception) {
            ToolResult("Не удалось запустить $query: ${e.message}", true)
        }
    }

    private suspend fun installApk(args: JSONObject): ToolResult = withContext(Dispatchers.Main) {
        val path = args.optString("path")
        if (path.isBlank()) return@withContext ToolResult("Укажите path", true)
        val file = File(fs.expand(path))
        if (!file.exists()) return@withContext ToolResult("APK не найден: ${fs.readablePath(path)}", true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            return@withContext ToolResult(
                "Нет разрешения на установку приложений. Откройте Настройки → Хранилище и разрешите «Установка неизвестных приложений» для PhoneAgent.",
                true,
            )
        }
        return@withContext try {
            val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            ToolResult("Открыт системный установщик для ${file.name}. Подтвердите установку на экране.")
        } catch (e: Exception) {
            ToolResult("Не удалось открыть установщик: ${e.message}", true)
        }
    }

    // ---------------------------------------------------------------- misc

    private fun downloadFile(args: JSONObject): ToolResult {
        val url = args.optString("url")
        val path = args.optString("path")
        if (url.isBlank() || path.isBlank()) return ToolResult("Укажите url и path", true)
        return try {
            val request = Request.Builder().url(url).get().build()
            http.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return ToolResult("HTTP ${resp.code} при загрузке $url", true)
                val bytes = resp.body?.bytes() ?: return ToolResult("Пустой ответ", true)
                fs.writeBytes(path, bytes)
                ToolResult("Скачано ${bytes.size} байт в ${fs.readablePath(path)}")
            }
        } catch (e: Exception) {
            ToolResult("Ошибка загрузки: ${e.message}", true)
        }
    }

    private fun deviceInfo(): ToolResult {
        val sb = StringBuilder()
        sb.append("Модель: ${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})\n")
        sb.append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n")
        sb.append("Процессор: ${Build.SUPPORTED_ABIS.joinToString(", ")}\n")

        val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        if (bm != null) {
            val level = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            val status = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            sb.append("Батарея: $level%${if (charging) " (заряжается)" else ""}\n")
        }

        val stat = StatFs(context.filesDir.absolutePath)
        val total = stat.totalBytes
        val free = stat.availableBytes
        sb.append("Память: свободно ${formatSize(free)} из ${formatSize(total)}\n")

        val ext = context.getExternalFilesDir(null)
        if (ext != null) {
            val extStat = StatFs(ext.absolutePath)
            sb.append("Хранилище: свободно ${formatSize(extStat.availableBytes)} из ${formatSize(extStat.totalBytes)}\n")
        }
        sb.append("Рабочая папка агента: ${fs.javaBackend.rootPath}\n")
        sb.append("Общий доступ к файлам: ${if (fs.hasAllFilesAccess()) "разрешён" else "не разрешён"}")
        return ToolResult(sb.toString().trimEnd())
    }

    // ---------------------------------------------------------------- helpers

    private fun formatSize(bytes: Long): String = when {
        bytes < 1024 -> "$bytes Б"
        bytes < 1024 * 1024 -> "%.1f КБ".format(Locale.ROOT, bytes / 1024.0)
        bytes < 1024L * 1024 * 1024 -> "%.1f МБ".format(Locale.ROOT, bytes / (1024.0 * 1024))
        else -> "%.2f ГБ".format(Locale.ROOT, bytes / (1024.0 * 1024 * 1024))
    }

    private fun extensionOf(name: String): String {
        val idx = name.lastIndexOf('.')
        return if (idx <= 0) "" else name.substring(idx + 1).lowercase(Locale.ROOT)
    }

    private fun typeFolder(name: String): String = when (extensionOf(name)) {
        "jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif" -> "Изображения"
        "mp4", "mkv", "avi", "mov", "webm", "3gp", "m4v" -> "Видео"
        "mp3", "wav", "ogg", "flac", "m4a", "aac" -> "Аудио"
        "pdf", "doc", "docx", "txt", "md", "rtf", "odt", "xls", "xlsx", "ppt", "pptx", "csv" -> "Документы"
        "zip", "rar", "7z", "tar", "gz", "apk" -> "Архивы"
        else -> "Прочее"
    }
}
