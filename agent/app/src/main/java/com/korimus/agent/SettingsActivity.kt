package com.korimus.agent

import android.Manifest
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : BaseActivity() {
    private lateinit var prefs: AgentPrefs
    private lateinit var sessions: SessionStore
    private lateinit var connectionTitle: TextView
    private lateinit var connectionStatus: TextView
    private lateinit var connectionSubtitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AgentPrefs(this)
        sessions = SessionStore(this)
        setContentView(buildSettings())
        updateConnection()
    }

    override fun onResume() {
        super.onResume()
        if (this::connectionTitle.isInitialized) updateConnection()
    }

    private fun buildSettings(): LinearLayout {
        val page = Ui.vertical(this, 0f)
        page.background = Ui.rounded(Ui.background(this, prefs), 0f, context = this)
        val top = Ui.horizontal(this, 12f)
        top.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        val back = Ui.button(this, "←", prefs).apply { setOnClickListener { finish() } }
        top.addView(back)
        top.addView(Ui.title(this, getString(R.string.settings), prefs, 25f))
        page.addView(top)

        val scroll = Ui.scroll(this)
        val content = Ui.vertical(this, 16f)
        content.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        scroll.addView(content)
        page.addView(scroll)

        val connection = Ui.cardView(this, prefs, 18f)
        val dots = Ui.text(this, "·  ·  ·  ●  ·  ·  ·  ·", 18f, Ui.accent(prefs))
        connection.addView(dots)
        connectionTitle = Ui.title(this, prefs.connectionName, prefs, 18f)
        connection.addView(connectionTitle)
        val statusRow = Ui.horizontal(this)
        connectionStatus = Ui.muted(this, "", prefs, 14f)
        statusRow.addView(connectionStatus)
        connection.addView(statusRow)
        connectionSubtitle = Ui.muted(this, "", prefs, 12f)
        connection.addView(connectionSubtitle)
        connection.setOnClickListener { startActivity(Intent(this, ProviderActivity::class.java)) }
        content.addView(connection)
        content.addView(Ui.divider(this, prefs))

        val list = Ui.cardView(this, prefs, 8f)
        addRow(list, "⚙", getString(R.string.appearance)) { showAppearance() }
        addRow(list, "◎", getString(R.string.language)) { showLanguage() }
        addRow(list, "▣", getString(R.string.sessions)) { showSessions() }
        addRow(list, "⌁", getString(R.string.connections)) { startActivity(Intent(this, ProviderActivity::class.java)) }
        addRow(list, "▦", getString(R.string.files)) { startActivity(Intent(this, FilesActivity::class.java)) }
        addRow(list, "◉", getString(R.string.models)) { startActivity(Intent(this, ModelsActivity::class.java)) }
        addRow(list, "♬", getString(R.string.voice)) { showVoice() }
        addRow(list, "♢", getString(R.string.notifications)) { showNotifications() }
        content.addView(list)
        content.addView(Ui.divider(this, prefs))

        val whatNew = Ui.cardView(this, prefs, 16f)
        whatNew.addView(Ui.text(this, "✦  ${getString(R.string.whats_new)}", 17f, Ui.textColor(this, prefs)))
        whatNew.setOnClickListener {
            AlertDialog.Builder(this).setTitle(getString(R.string.whats_new))
                .setMessage(getString(R.string.what_new_text)).setPositiveButton(getString(R.string.close), null).show()
        }
        content.addView(whatNew)
        return page
    }

    private fun addRow(parent: LinearLayout, icon: String, label: String, action: () -> Unit) {
        val row = Ui.horizontal(this, 10f)
        row.setPadding(Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12))
        row.addView(Ui.text(this, icon, 23f, Ui.mutedColor(this, prefs)))
        row.addView(Ui.text(this, label, 17f, Ui.textColor(this, prefs)))
        row.setOnClickListener { action() }
        parent.addView(row)
        parent.addView(Ui.divider(this, prefs))
    }

    private fun updateConnection() {
        connectionTitle.text = prefs.connectionName.ifBlank { getString(R.string.connections) }
        connectionStatus.text = if (prefs.hasEndpoint()) getString(R.string.connected) else getString(R.string.not_connected)
        connectionStatus.setTextColor(if (prefs.hasEndpoint()) Ui.accent(prefs) else Ui.mutedColor(this, prefs))
        connectionSubtitle.text = "${prefs.baseUrl} · ${prefs.model.ifBlank { getString(R.string.model_empty) }}"
    }

    private fun showAppearance() {
        val items = arrayOf(getString(R.string.dark_theme), getString(R.string.light_theme))
        AlertDialog.Builder(this).setTitle(getString(R.string.appearance))
            .setSingleChoiceItems(items, if (prefs.darkTheme) 0 else 1) { dialog, which ->
                prefs.darkTheme = which == 0
                dialog.dismiss()
                recreate()
            }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun showLanguage() {
        val items = arrayOf(getString(R.string.language_ru), getString(R.string.language_en))
        AlertDialog.Builder(this).setTitle(getString(R.string.language))
            .setSingleChoiceItems(items, if (prefs.language == "en") 1 else 0) { dialog, which ->
                val language = if (which == 1) "en" else "ru"
                prefs.language = language
                LocaleHelper.setLanguage(this, language)
                dialog.dismiss()
                recreate()
            }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun showSessions() {
        val items = sessions.all()
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle(getString(R.string.sessions))
                .setMessage(getString(R.string.no_sessions)).setPositiveButton(getString(R.string.close), null).show()
            return
        }
        val names = items.map { it.title.ifBlank { getString(R.string.untitled_session) } }.toTypedArray()
        AlertDialog.Builder(this).setTitle(getString(R.string.sessions)).setItems(names) { _, which ->
            startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SESSION_ID, items[which].id))
        }.setNeutralButton(getString(R.string.delete)) { _, _ -> showDeleteSessions(items) }
            .setNegativeButton(getString(R.string.new_chat)) { _, _ ->
                val session = sessions.create()
                startActivity(Intent(this, MainActivity::class.java).putExtra(MainActivity.EXTRA_SESSION_ID, session.id))
            }.show()
    }

    private fun showDeleteSessions(items: List<ChatSession>) {
        val names = items.map { it.title.ifBlank { getString(R.string.untitled_session) } }.toTypedArray()
        AlertDialog.Builder(this).setTitle(getString(R.string.delete_session)).setItems(names) { _, which ->
            sessions.delete(items[which].id)
            Toast.makeText(this, R.string.session_deleted, Toast.LENGTH_SHORT).show()
            recreate()
        }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun showVoice() {
        val items = arrayOf(getString(R.string.voice_input), getString(R.string.voice_replies))
        val checked = booleanArrayOf(prefs.voiceInput, prefs.voiceReplies)
        AlertDialog.Builder(this).setTitle(getString(R.string.voice))
            .setMultiChoiceItems(items, checked) { _, which, isChecked ->
                if (which == 0) prefs.voiceInput = isChecked else prefs.voiceReplies = isChecked
            }.setPositiveButton(getString(R.string.save), null).show()
    }

    private fun showNotifications() {
        val checked = booleanArrayOf(prefs.notifications)
        AlertDialog.Builder(this).setTitle(getString(R.string.notifications))
            .setMultiChoiceItems(arrayOf(getString(R.string.notifications_enabled)), checked) { _, _, isChecked ->
                prefs.notifications = isChecked
                if (isChecked && Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 71)
                }
            }.setPositiveButton(getString(R.string.save), null).show()
    }
}
