package com.korimus.agent

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : BaseActivity() {
    private lateinit var prefs: AgentPrefs
    private lateinit var sessions: SessionStore
    private lateinit var currentSession: ChatSession
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var runner: AgentRunner? = null
    private var busy = false
    private var tts: TextToSpeech? = null

    private lateinit var page: LinearLayout
    private lateinit var messagesBox: LinearLayout
    private lateinit var messagesScroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var modelButton: Button
    private lateinit var agentButton: Button
    private lateinit var folderButton: Button
    private lateinit var workspaceLabel: TextView
    private lateinit var statusLabel: TextView
    private lateinit var sessionTitle: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AgentPrefs(this)
        sessions = SessionStore(this)
        currentSession = intent.getStringExtra(EXTRA_SESSION_ID)?.let { sessions.get(it) }
            ?: sessions.get(prefs.lastSessionId)
            ?: sessions.create()
        setContentView(buildChat())
        renderMessages()
        updateChrome()
    }

    override fun onResume() {
        super.onResume()
        if (this::prefs.isInitialized) {
            updateChrome()
        }
    }

    private fun buildChat(): LinearLayout {
        page = Ui.vertical(this, 0f)
        page.background = Ui.rounded(Ui.background(this, prefs), 0f, context = this)

        val top = Ui.horizontal(this, 12f)
        top.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        val menu = Ui.button(this, "≡", prefs).apply {
            contentDescription = getString(R.string.menu)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }
        sessionTitle = Ui.title(this, getString(R.string.new_session), prefs, 21f)
        sessionTitle.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        val newChat = Ui.button(this, "＋", prefs).apply {
            contentDescription = getString(R.string.new_chat)
            setOnClickListener { createNewSession() }
        }
        top.addView(menu)
        top.addView(sessionTitle)
        top.addView(newChat)
        page.addView(top)

        messagesScroll = Ui.scroll(this)
        messagesBox = Ui.vertical(this, 14f)
        messagesBox.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        messagesScroll.addView(messagesBox)
        page.addView(messagesScroll)

        val bottom = Ui.vertical(this, 10f)
        bottom.background = Ui.rounded(Ui.surface(this, prefs), 0f, context = this)
        folderButton = Ui.button(this, getString(R.string.choose_folder), prefs).apply {
            setOnClickListener { openWorkspacePicker() }
        }
        bottom.addView(folderButton)
        workspaceLabel = Ui.muted(this, "", prefs, 11f)
        bottom.addView(workspaceLabel)

        input = Ui.edit(this, getString(R.string.message), prefs, multiline = true).apply {
            minHeight = Ui.dp(this@MainActivity, 76)
            setOnEditorActionListener { _, _, _ -> false }
        }
        bottom.addView(input)

        val controls = Ui.horizontal(this)
        val plus = Ui.button(this, "+", prefs).apply {
            setOnClickListener { showAttachmentMenu() }
        }
        agentButton = Ui.button(this, "", prefs).apply { setOnClickListener { showAgentMenu() } }
        modelButton = Ui.button(this, "", prefs).apply { setOnClickListener { showModelMenu() } }
        val microphone = Ui.button(this, "🎤", prefs).apply { setOnClickListener { startVoiceInput() } }
        sendButton = Ui.button(this, "↑", prefs, primary = true).apply { setOnClickListener { if (busy) stopGeneration() else sendMessage() } }
        controls.addView(plus)
        controls.addView(weighted(agentButton, 1f))
        controls.addView(weighted(modelButton, 1.25f))
        controls.addView(microphone)
        controls.addView(sendButton)
        bottom.addView(controls)
        statusLabel = Ui.muted(this, getString(R.string.agent_ready), prefs, 11f)
        bottom.addView(statusLabel)
        page.addView(bottom)
        return page
    }

    private fun weighted(view: View, weight: Float): View {
        view.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)
        return view
    }

    private fun updateChrome() {
        if (!this::modelButton.isInitialized) return
        sessionTitle.text = currentSession.title.ifBlank { getString(R.string.new_session) }
        modelButton.text = (prefs.model.ifBlank { getString(R.string.model_empty) }) + " ⌄"
        agentButton.text = when (prefs.toolMode) {
            AgentPrefs.MODE_READ_ONLY -> getString(R.string.read_only)
            AgentPrefs.MODE_NO_TOOLS -> getString(R.string.no_tools)
            else -> getString(R.string.auto)
        } + " ⌄"
        folderButton.text = getString(R.string.choose_folder)
        workspaceLabel.text = "${getString(R.string.workspace)}: ${FileService(this, prefs).root().path}"
        statusLabel.text = if (busy) getString(R.string.thinking) else getString(R.string.agent_ready)
    }

    private fun renderMessages() {
        if (!this::messagesBox.isInitialized) return
        messagesBox.removeAllViews()
        if (currentSession.messages.length() == 0) {
            messagesBox.addView(Ui.muted(this,
                "Опишите задачу: например, «найди все APK», «отсортируй файлы» или «создай файл note.txt».", prefs, 15f))
            messagesBox.addView(Ui.divider(this, prefs))
            messagesBox.addView(Ui.muted(this, getString(R.string.full_access_warning), prefs, 12f))
        }
        for (index in 0 until currentSession.messages.length()) {
            val message = currentSession.messages.optJSONObject(index) ?: continue
            when (message.optString("role")) {
                "user" -> addBubble(message.optString("content", ""), true)
                "assistant" -> {
                    val content = message.optString("content", "")
                    if (content.isNotBlank()) addBubble(content, false)
                    else if ((message.optJSONArray("tool_calls")?.length() ?: 0) > 0) {
                        addToolBubble(getString(R.string.thinking), "")
                    }
                }
                "tool" -> addToolBubble(message.optString("name", getString(R.string.tool)), message.optString("content", ""))
            }
        }
        messagesScroll.post { messagesScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun addBubble(content: String, user: Boolean) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = if (user) Gravity.END else Gravity.START
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val card = Ui.cardView(this, prefs, 12f)
        card.background = Ui.rounded(if (user) Ui.accent(prefs) else Ui.card(this, prefs), 16f,
            if (user) null else Ui.mutedColor(this, prefs), this)
        val labelColor = if (user) android.graphics.Color.parseColor("#050506") else Ui.mutedColor(this, prefs)
        card.addView(Ui.text(this, if (user) getString(R.string.user) else getString(R.string.assistant), 11f, labelColor))
        card.addView(Ui.text(this, content, 15f, if (user) android.graphics.Color.parseColor("#050506") else Ui.textColor(this, prefs)))
        row.addView(card)
        messagesBox.addView(row)
    }

    private fun addToolBubble(name: String, result: String) {
        val card = Ui.cardView(this, prefs, 10f)
        card.background = Ui.rounded(Ui.surface(this, prefs), 12f, Ui.mutedColor(this, prefs), this)
        val preview = if (result.length > 420) result.take(420) + "…" else result
        val label = Ui.text(this, "$name\n$preview", 12f, Ui.mutedColor(this, prefs))
        label.setOnClickListener {
            AlertDialog.Builder(this).setTitle(name).setMessage(result.ifBlank { getString(R.string.thinking) })
                .setPositiveButton(getString(R.string.close), null).show()
        }
        card.addView(label)
        messagesBox.addView(card)
    }

    private fun sendMessage() {
        if (busy) return
        val text = input.text.toString().trim()
        if (text.isBlank()) {
            Toast.makeText(this, R.string.empty_message, Toast.LENGTH_SHORT).show()
            return
        }
        if (!prefs.hasProvider()) {
            Toast.makeText(this, R.string.no_provider, Toast.LENGTH_LONG).show()
            startActivity(Intent(this, ProviderActivity::class.java))
            return
        }
        currentSession.messages.put(JSONObject().put("role", "user").put("content", text))
        if (currentSession.title == getString(R.string.untitled_session) || currentSession.title == "New session") {
            currentSession.title = text.take(42)
        }
        sessions.save(currentSession)
        input.setText("")
        busy = true
        sendButton.text = "■"
        statusLabel.text = getString(R.string.thinking)
        renderMessages()
        val currentRunner = AgentRunner(this, prefs) { progress ->
            mainHandler.post { if (busy) statusLabel.text = progress }
        }
        runner = currentRunner
        executor.execute {
            try {
                val answer = currentRunner.run(currentSession, text)
                mainHandler.post {
                    finishRequest(true)
                    speak(answer)
                    notifyAnswer(answer)
                }
            } catch (error: Exception) {
                mainHandler.post {
                    val message = error.message ?: error.javaClass.simpleName
                    currentSession.messages.put(JSONObject().put("role", "assistant").put("content", "Ошибка: $message"))
                    finishRequest(false)
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun finishRequest(success: Boolean) {
        busy = false
        runner = null
        sendButton.text = "↑"
        sessions.save(currentSession)
        renderMessages()
        updateChrome()
        statusLabel.text = if (success) getString(R.string.agent_ready) else getString(R.string.error)
    }

    private fun stopGeneration() {
        runner?.stop()
        statusLabel.text = getString(R.string.response_stopped)
    }

    private fun createNewSession() {
        if (busy) {
            Toast.makeText(this, R.string.agent_busy, Toast.LENGTH_SHORT).show()
            return
        }
        currentSession = sessions.create()
        renderMessages()
        updateChrome()
    }

    private fun showAgentMenu() {
        val modes = arrayOf(getString(R.string.auto), getString(R.string.read_only), getString(R.string.no_tools))
        val values = arrayOf(AgentPrefs.MODE_AUTO, AgentPrefs.MODE_READ_ONLY, AgentPrefs.MODE_NO_TOOLS)
        var selected = values.indexOf(prefs.toolMode).coerceAtLeast(0)
        AlertDialog.Builder(this).setTitle(getString(R.string.agent)).setSingleChoiceItems(modes, selected) { dialog, which ->
            selected = which
            prefs.toolMode = values[which]
            updateChrome()
            if (which == 1) Toast.makeText(this, R.string.read_only_mode, Toast.LENGTH_LONG).show()
            if (which == 0) Toast.makeText(this, R.string.full_access_warning, Toast.LENGTH_LONG).show()
            dialog.dismiss()
        }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun showModelMenu() {
        if (prefs.models.isEmpty()) {
            startActivity(Intent(this, ProviderActivity::class.java))
            return
        }
        val models = prefs.models
        AlertDialog.Builder(this).setTitle(getString(R.string.select_model))
            .setItems(models.toTypedArray()) { _, which ->
                prefs.model = models[which]
                updateChrome()
            }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun showAttachmentMenu() {
        val items = arrayOf(getString(R.string.files), getString(R.string.command), getString(R.string.install))
        AlertDialog.Builder(this).setTitle("+").setItems(items) { _, which ->
            when (which) {
                0 -> openWorkspacePicker()
                1 -> showCommandDialog()
                2 -> openWorkspacePicker()
            }
        }.show()
    }

    private fun showCommandDialog() {
        if (prefs.toolMode != AgentPrefs.MODE_AUTO) {
            Toast.makeText(this, R.string.read_only_mode, Toast.LENGTH_SHORT).show()
            return
        }
        val field = Ui.edit(this, getString(R.string.command_placeholder), prefs)
        AlertDialog.Builder(this).setTitle(getString(R.string.command)).setView(field)
            .setPositiveButton(getString(R.string.run)) { _, _ ->
                val command = field.text.toString()
                executor.execute {
                    val result = try { FileService(this, prefs).runCommand(command).toString() } catch (e: Exception) { e.message ?: "Error" }
                    mainHandler.post { AlertDialog.Builder(this).setTitle(getString(R.string.command_output)).setMessage(result)
                        .setPositiveButton(getString(R.string.close), null).show() }
                }
            }.setNegativeButton(getString(R.string.cancel), null).show()
    }

    private fun openWorkspacePicker() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName"))
            startActivityForResult(intent, REQUEST_ALL_FILES)
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQUEST_STORAGE)
            return
        }
        startActivity(Intent(this, FilesActivity::class.java))
    }

    private fun startVoiceInput() {
        if (!prefs.voiceInput) {
            Toast.makeText(this, R.string.voice_input, Toast.LENGTH_SHORT).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_AUDIO)
            return
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
            putExtra(RecognizerIntent.EXTRA_PROMPT, getString(R.string.speech_prompt))
        }
        try {
            startActivityForResult(intent, REQUEST_SPEECH)
        } catch (_: Exception) {
            Toast.makeText(this, R.string.voice_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SPEECH && resultCode == RESULT_OK) {
            val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            results?.firstOrNull()?.let { input.setText(it) }
        }
        if (requestCode == REQUEST_ALL_FILES) openWorkspacePickerAfterPermission()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_AUDIO && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startVoiceInput()
        if (requestCode == REQUEST_STORAGE) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startActivity(Intent(this, FilesActivity::class.java))
            else Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
        }
    }

    private fun openWorkspacePickerAfterPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            Toast.makeText(this, R.string.permission_denied, Toast.LENGTH_LONG).show()
        }
        startActivity(Intent(this, FilesActivity::class.java))
    }

    private fun speak(text: String) {
        if (!prefs.voiceReplies) return
        val speech = text.take(1_200)
        if (tts == null) {
            tts = TextToSpeech(this) { status ->
                if (status == TextToSpeech.SUCCESS) tts?.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "agent_reply")
            }
        } else {
            tts?.speak(speech, TextToSpeech.QUEUE_FLUSH, null, "agent_reply")
        }
    }

    private fun notifyAnswer(text: String) {
        if (!prefs.notifications) return
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel("agent_replies", getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = getString(R.string.notification_channel_desc)
        manager.createNotificationChannel(channel)
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val contentIntent = launch?.let { PendingIntent.getActivity(this, 0, it,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE) }
        val notification = android.app.Notification.Builder(this, "agent_replies")
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text.take(140))
            .setStyle(android.app.Notification.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .apply { if (contentIntent != null) setContentIntent(contentIntent) }
            .build()
        manager.notify(1001, notification)
    }

    override fun onDestroy() {
        runner?.stop()
        executor.shutdownNow()
        tts?.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
        private const val REQUEST_SPEECH = 41
        private const val REQUEST_ALL_FILES = 42
        private const val REQUEST_STORAGE = 43
        private const val REQUEST_AUDIO = 44
    }
}
