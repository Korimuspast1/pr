package com.korimus.agent

import android.app.AlertDialog
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File

class FilesActivity : BaseActivity() {
    private lateinit var prefs: AgentPrefs
    private lateinit var files: FileService
    private lateinit var currentDirectory: File
    private lateinit var pathLabel: android.widget.TextView
    private lateinit var filesBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AgentPrefs(this)
        files = FileService(this, prefs)
        currentDirectory = files.root()
        setContentView(buildFiles())
        renderFiles()
    }

    override fun onResume() {
        super.onResume()
        if (this::filesBox.isInitialized) renderFiles()
    }

    private fun buildFiles(): LinearLayout {
        val page = Ui.vertical(this, 0f)
        page.background = Ui.rounded(Ui.background(this, prefs), 0f, context = this)
        val top = Ui.horizontal(this, 8f)
        top.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        top.addView(Ui.button(this, "←", prefs).apply { setOnClickListener { finish() } })
        top.addView(Ui.title(this, getString(R.string.files), prefs, 23f))
        page.addView(top)
        val actions = Ui.horizontal(this, 8f)
        actions.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 8))
        actions.addView(Ui.button(this, getString(R.string.up), prefs).apply { setOnClickListener { goUp() } })
        actions.addView(Ui.button(this, getString(R.string.choose_this_folder), prefs, primary = true).apply {
            setOnClickListener { chooseDirectory() }
        })
        page.addView(actions)
        pathLabel = Ui.muted(this, "", prefs, 12f)
        pathLabel.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8))
        page.addView(pathLabel)
        val scroll = Ui.scroll(this)
        filesBox = Ui.vertical(this, 10f)
        filesBox.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        scroll.addView(filesBox)
        page.addView(scroll)
        return page
    }

    private fun renderFiles() {
        if (!this::filesBox.isInitialized) return
        pathLabel.text = currentDirectory.absolutePath
        filesBox.removeAllViews()
        val children = currentDirectory.listFiles()
        if (children.isNullOrEmpty()) {
            filesBox.addView(Ui.muted(this, getString(R.string.no_files), prefs, 15f))
            filesBox.addView(Ui.muted(this, getString(R.string.file_access_hint), prefs, 12f))
            return
        }
        children.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() }).take(300).forEach { file ->
            val icon = if (file.isDirectory) "📁" else if (file.name.endsWith(".apk", true)) "📦" else "📄"
            val subtitle = if (file.isDirectory) "" else "  ${file.length()} B"
            val row = Ui.button(this, "$icon  ${file.name}$subtitle", prefs)
            row.setOnClickListener {
                if (file.isDirectory) {
                    if (isAllowed(file.canonicalFile)) {
                        currentDirectory = file.canonicalFile
                        renderFiles()
                    } else Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_SHORT).show()
                } else showFileActions(file)
            }
            filesBox.addView(row)
        }
    }

    private fun isAllowed(file: File): Boolean {
        val roots = listOfNotNull(
            android.os.Environment.getExternalStorageDirectory().canonicalFile,
            getExternalFilesDir(null)?.canonicalFile,
            filesDir.canonicalFile
        )
        return roots.any { root -> file == root || file.path.startsWith(root.path + java.io.File.separator) }
    }

    private fun goUp() {
        val parent = currentDirectory.parentFile?.canonicalFile ?: return
        if (isAllowed(parent) && parent != currentDirectory) {
            currentDirectory = parent
            renderFiles()
        }
    }

    private fun chooseDirectory() {
        try {
            files.setRoot(currentDirectory)
            Toast.makeText(this, R.string.workspace_changed, Toast.LENGTH_SHORT).show()
            setResult(RESULT_OK)
            finish()
        } catch (error: Exception) {
            Toast.makeText(this, error.message, Toast.LENGTH_LONG).show()
        }
    }

    private fun showFileActions(file: File) {
        val items = ArrayList<String>()
        items.add(getString(R.string.open))
        items.add(getString(R.string.file_preview))
        if (file.name.endsWith(".apk", true)) items.add(getString(R.string.install))
        AlertDialog.Builder(this).setTitle(file.name).setItems(items.toTypedArray()) { _, which ->
            try {
                when (items[which]) {
                    getString(R.string.open) -> files.openFile(file)
                    getString(R.string.file_preview) -> showPreview(file)
                    getString(R.string.install) -> files.installApk(file)
                }
            } catch (error: Exception) {
                Toast.makeText(this, error.message, Toast.LENGTH_LONG).show()
            }
        }.show()
    }

    private fun showPreview(file: File) {
        val preview = try {
            if (file.length() > 150_000) file.readText().take(150_000) + "\n…"
            else file.readText()
        } catch (_: Exception) {
            getString(R.string.binary_file, file.name)
        }
        AlertDialog.Builder(this).setTitle(getString(R.string.file_preview)).setMessage(preview)
            .setPositiveButton(getString(R.string.close), null).show()
    }
}
