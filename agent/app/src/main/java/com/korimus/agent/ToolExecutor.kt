package com.korimus.agent

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** OpenAI-shaped tool schemas and their local Android implementations. */
class ToolExecutor(context: Context, private val prefs: AgentPrefs) {
    private val files = FileService(context, prefs)

    fun schemas(): JSONArray {
        val result = JSONArray()
        if (prefs.toolMode == AgentPrefs.MODE_NO_TOOLS) return result
        result.put(tool("list_files", "List files and directories in the workspace.", properties(
            "path" to property("string", "Relative directory path; empty means workspace root.")
        ), arrayOf()))
        result.put(tool("read_file", "Read a UTF-8 text file. Binary files are reported as JSON.", properties(
            "path" to property("string", "Relative file path."),
            "max_chars" to property("integer", "Optional maximum characters to return.")
        ), arrayOf("path")))
        result.put(tool("search_files", "Search file names and text contents below a directory.", properties(
            "query" to property("string", "Text to find, case insensitive."),
            "path" to property("string", "Optional starting directory."),
            "max_results" to property("integer", "Optional result limit.")
        ), arrayOf("query")))
        result.put(tool("open_file", "Open a file with an installed Android viewer.", properties(
            "path" to property("string", "Relative file path.")
        ), arrayOf("path")))
        if (prefs.toolMode == AgentPrefs.MODE_READ_ONLY) return result

        result.put(tool("write_file", "Create or replace a UTF-8 text file, creating parent folders.", properties(
            "path" to property("string", "Relative file path."),
            "content" to property("string", "Complete file content.")
        ), arrayOf("path", "content")))
        result.put(tool("edit_file", "Replace an exact string in a text file.", properties(
            "path" to property("string", "Relative file path."),
            "old_string" to property("string", "Exact text to replace."),
            "new_string" to property("string", "Replacement text."),
            "replace_all" to property("boolean", "Replace every occurrence instead of the first.")
        ), arrayOf("path", "old_string", "new_string")))
        result.put(tool("make_dir", "Create a directory and missing parents.", properties(
            "path" to property("string", "Relative directory path.")
        ), arrayOf("path")))
        result.put(tool("move_file", "Move or rename a file or directory inside the workspace.", properties(
            "path" to property("string", "Source path."),
            "destination" to property("string", "Destination path.")
        ), arrayOf("path", "destination")))
        result.put(tool("delete_file", "Delete a file or directory. Non-empty directories require recursive=true.", properties(
            "path" to property("string", "Path to delete."),
            "recursive" to property("boolean", "Allow recursive directory deletion.")
        ), arrayOf("path")))
        result.put(tool("run_command", "Run a shell command in the workspace and return its output. Use carefully.", properties(
            "command" to property("string", "Shell command to execute."),
            "timeout_seconds" to property("integer", "Optional timeout, default 15 seconds.")
        ), arrayOf("command")))
        result.put(tool("launch_app", "Launch an installed Android app by package name.", properties(
            "package_name" to property("string", "Android application package name.")
        ), arrayOf("package_name")))
        result.put(tool("install_apk", "Open Android's installer for an APK in the workspace.", properties(
            "path" to property("string", "Relative path to the APK file.")
        ), arrayOf("path")))
        return result
    }

    fun execute(name: String, arguments: JSONObject): String {
        val readOnly = prefs.toolMode == AgentPrefs.MODE_READ_ONLY || prefs.toolMode == AgentPrefs.MODE_NO_TOOLS
        val mutating = name in setOf("write_file", "edit_file", "make_dir", "move_file", "delete_file", "run_command", "launch_app", "install_apk")
        if (readOnly && mutating) throw SecurityException("Tool $name is disabled in the current agent mode")
        val value = when (name) {
            "list_files" -> files.list(string(arguments, "path", "")).toString()
            "read_file" -> files.read(string(arguments, "path", ""), int(arguments, "max_chars", 100_000))
            "search_files" -> files.search(string(arguments, "query", ""), string(arguments, "path", ""), int(arguments, "max_results", 50)).toString()
            "open_file" -> files.openFile(string(arguments, "path", "")).toString()
            "write_file" -> files.write(string(arguments, "path", ""), string(arguments, "content", "")).toString()
            "edit_file" -> files.edit(string(arguments, "path", ""), string(arguments, "old_string", ""),
                string(arguments, "new_string", ""), boolean(arguments, "replace_all", false)).toString()
            "make_dir" -> files.makeDir(string(arguments, "path", "")).toString()
            "move_file" -> files.move(string(arguments, "path", ""), string(arguments, "destination", "")).toString()
            "delete_file" -> files.delete(string(arguments, "path", ""), boolean(arguments, "recursive", false)).toString()
            "run_command" -> files.runCommand(string(arguments, "command", ""), int(arguments, "timeout_seconds", 15).toLong()).toString()
            "launch_app" -> files.launchApp(string(arguments, "package_name", "")).toString()
            "install_apk" -> files.installApk(string(arguments, "path", "")).toString()
            else -> throw IllegalArgumentException("Unknown tool: $name")
        }
        return if (value.length > 24_000) value.take(24_000) + "\n… [truncated]" else value
    }

    fun executeSafely(name: String, arguments: JSONObject): String = try {
        execute(name, arguments)
    } catch (error: Exception) {
        JSONObject().put("ok", false).put("error", error.message ?: error.javaClass.simpleName).toString()
    }

    private fun string(objects: JSONObject, key: String, default: String): String {
        val value = objects.opt(key)
        return if (value == null || value == JSONObject.NULL) default else value.toString()
    }

    private fun int(objects: JSONObject, key: String, default: Int): Int = objects.optInt(key, default)
    private fun boolean(objects: JSONObject, key: String, default: Boolean): Boolean = objects.optBoolean(key, default)

    private fun property(type: String, description: String): JSONObject =
        JSONObject().put("type", type).put("description", description)

    private fun properties(vararg values: Pair<String, JSONObject>): JSONObject {
        val result = JSONObject()
        values.forEach { (key, value) -> result.put(key, value) }
        return result
    }

    private fun tool(name: String, description: String, properties: JSONObject, required: Array<String>): JSONObject {
        val function = JSONObject().put("name", name).put("description", description)
            .put("parameters", JSONObject().put("type", "object").put("properties", properties)
                .put("required", JSONArray(required)))
        return JSONObject().put("type", "function").put("function", function)
    }
}
