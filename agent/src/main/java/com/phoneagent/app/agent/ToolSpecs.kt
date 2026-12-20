package com.phoneagent.app.agent

import org.json.JSONArray
import org.json.JSONObject

/**
 * OpenAI-style function schemas. Every tool is exposed to the model verbatim, so
 * any OpenAI-compatible endpoint can drive it.
 */
object ToolSpecs {

    private fun prop(type: String, description: String, enum: List<String>? = null): JSONObject =
        JSONObject().apply {
            put("type", type)
            put("description", description)
            if (enum != null) put("enum", JSONArray(enum))
        }

    private fun fn(
        name: String,
        description: String,
        properties: Map<String, JSONObject>,
        required: List<String> = emptyList(),
    ): JSONObject = JSONObject().apply {
        put("type", "function")
        put(
            "function",
            JSONObject().apply {
                put("name", name)
                put("description", description)
                put(
                    "parameters",
                    JSONObject().apply {
                        put("type", "object")
                        put("properties", JSONObject(properties))
                        put("required", JSONArray(required))
                    },
                )
            },
        )
    }

    private val pathProp = prop("string", "Абсолютный путь или путь от рабочей папки")

    val listFiles: JSONObject = fn(
        "list_files",
        "Показать содержимое папки: файлы и подпапки с размерами.",
        mapOf(
            "path" to prop("string", "Путь к папке. По умолчанию — рабочая папка."),
            "show_hidden" to prop("boolean", "Включать ли скрытые файлы (с точкой в начале)."),
        ),
    )

    val readFile: JSONObject = fn(
        "read_file",
        "Прочитать текстовый файл. Большие файлы читаются постранично.",
        mapOf(
            "path" to pathProp,
            "offset" to prop("integer", "Номер строки, с которой начать (по умолчанию 1)."),
            "limit" to prop("integer", "Сколько строк вернуть (по умолчанию 2000)."),
        ),
        listOf("path"),
    )

    val writeFile: JSONObject = fn(
        "write_file",
        "Создать файл или полностью перезаписать его содержимое.",
        mapOf(
            "path" to pathProp,
            "content" to prop("string", "Полное новое содержимое файла."),
        ),
        listOf("path", "content"),
    )

    val editFile: JSONObject = fn(
        "edit_file",
        "Точечно заменить фрагмент текста в файле. Править файл нужно этим инструментом, а не перезаписью целиком.",
        mapOf(
            "path" to pathProp,
            "old_text" to prop("string", "Фрагмент, который нужно заменить."),
            "new_text" to prop("string", "Чем заменить."),
            "replace_all" to prop("boolean", "Заменить все вхождения."),
        ),
        listOf("path", "old_text", "new_text"),
    )

    val createFolder: JSONObject = fn(
        "create_folder",
        "Создать папку (вместе с родительскими, если нужно).",
        mapOf("path" to pathProp),
        listOf("path"),
    )

    val deletePath: JSONObject = fn(
        "delete_path",
        "Удалить файл или папку. Перед удалением обязательно согласуй с пользователем.",
        mapOf(
            "path" to pathProp,
            "recursive" to prop("boolean", "Удалить папку вместе со содержимым."),
        ),
        listOf("path"),
    )

    val movePath: JSONObject = fn(
        "move_path",
        "Переместить или переименовать файл/папку.",
        mapOf(
            "from" to prop("string", "Исходный путь."),
            "to" to prop("string", "Куда переместить."),
        ),
        listOf("from", "to"),
    )

    val copyPath: JSONObject = fn(
        "copy_path",
        "Скопировать файл или папку.",
        mapOf(
            "from" to prop("string", "Исходный путь."),
            "to" to prop("string", "Куда копировать."),
        ),
        listOf("from", "to"),
    )

    val searchFiles: JSONObject = fn(
        "search_files",
        "Поиск по имени или содержимому файлов в папке.",
        mapOf(
            "path" to prop("string", "Папка для поиска."),
            "query" to prop("string", "Что искать."),
            "file_pattern" to prop("string", "Маска файлов, например *.kt или *.txt."),
            "search_content" to prop("boolean", "Искать внутри файлов, а не только в именах."),
            "max_results" to prop("integer", "Максимум результатов."),
        ),
        listOf("path", "query"),
    )

    val organizeFolder: JSONObject = fn(
        "organize_folder",
        "Разложить файлы в папке по подпапкам. Режимы: by_extension (по расширению), by_type (картинки/видео/документы/архивы/прочее), by_date (по месяцу изменения).",
        mapOf(
            "path" to prop("string", "Папка, которую нужно разобрать."),
            "mode" to prop("string", "Режим сортировки.", listOf("by_extension", "by_type", "by_date")),
            "dry_run" to prop("boolean", "Только показать план, ничего не перемещая."),
        ),
        listOf("path", "mode"),
    )

    val runShell: JSONObject = fn(
        "run_shell",
        "Выполнить команду в терминале Android (sh). Не требует root.",
        mapOf(
            "command" to prop("string", "Команда целиком."),
            "cwd" to prop("string", "Рабочая папка команды."),
            "timeout_ms" to prop("integer", "Таймаут в миллисекундах."),
        ),
        listOf("command"),
    )

    val listApps: JSONObject = fn(
        "list_apps",
        "Список установленных приложений с именами пакетов.",
        mapOf(
            "filter" to prop("string", "Отфильтровать по названию или пакету."),
        ),
    )

    val launchApp: JSONObject = fn(
        "launch_app",
        "Запустить установленное приложение по имени пакета или по названию.",
        mapOf("query" to prop("string", "Пакет (com.example.app) или часть названия.")),
        listOf("query"),
    )

    val installApk: JSONObject = fn(
        "install_apk",
        "Установить APK-файл с телефона через системный установщик.",
        mapOf("path" to prop("string", "Путь к .apk файлу.")),
        listOf("path"),
    )

    val downloadFile: JSONObject = fn(
        "download_file",
        "Скачать файл по ссылке и сохранить на телефон.",
        mapOf(
            "url" to prop("string", "http(s) ссылка на файл."),
            "path" to prop("string", "Куда сохранить, включая имя файла."),
        ),
        listOf("url", "path"),
    )

    val deviceInfo: JSONObject = fn(
        "device_info",
        "Информация об устройстве: модель, Android, батарея, память, хранилище.",
        emptyMap(),
    )

    fun all(): List<JSONObject> = listOf(
        listFiles,
        readFile,
        writeFile,
        editFile,
        createFolder,
        deletePath,
        movePath,
        copyPath,
        searchFiles,
        organizeFolder,
        runShell,
        listApps,
        launchApp,
        installApk,
        downloadFile,
        deviceInfo,
    )
}
