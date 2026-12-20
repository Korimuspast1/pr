package com.korimus.agent

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject
import java.util.concurrent.Executors

class ProviderActivity : BaseActivity() {
    private lateinit var prefs: AgentPrefs
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var nameField: EditText
    private lateinit var urlField: EditText
    private lateinit var keyField: EditText
    private lateinit var status: android.widget.TextView
    private lateinit var modelsBox: LinearLayout
    private lateinit var loadButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AgentPrefs(this)
        setContentView(buildProvider())
        renderModels()
        if (prefs.hasEndpoint() && prefs.models.isEmpty()) loadModels()
    }

    private fun buildProvider(): LinearLayout {
        val page = Ui.vertical(this, 0f)
        page.background = Ui.rounded(Ui.background(this, prefs), 0f, context = this)
        val top = Ui.horizontal(this, 12f)
        top.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        top.addView(Ui.button(this, "←", prefs).apply { setOnClickListener { finish() } })
        top.addView(Ui.title(this, getString(R.string.provider_settings), prefs, 22f))
        page.addView(top)
        val scroll = Ui.scroll(this)
        val content = Ui.vertical(this, 16f)
        content.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        scroll.addView(content)
        page.addView(scroll)

        nameField = Ui.edit(this, getString(R.string.connection_name), prefs).apply { setText(prefs.connectionName) }
        urlField = Ui.edit(this, getString(R.string.base_url_hint), prefs).apply {
            setText(prefs.baseUrl)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        keyField = Ui.edit(this, getString(R.string.api_key_hint), prefs).apply {
            setText(prefs.apiKey)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        content.addView(label(getString(R.string.connection_name)))
        content.addView(nameField)
        content.addView(label(getString(R.string.base_url)))
        content.addView(urlField)
        content.addView(label(getString(R.string.api_key)))
        content.addView(keyField)
        content.addView(Ui.button(this, getString(R.string.save), prefs).apply {
            setOnClickListener {
                if (saveFields()) {
                    Toast.makeText(this@ProviderActivity, R.string.provider_saved, Toast.LENGTH_SHORT).show()
                    loadModels()
                }
            }
        })
        content.addView(Ui.button(this, getString(R.string.test_and_load_models), prefs, primary = true).apply {
            loadButton = this
            setOnClickListener { loadModels() }
        })
        content.addView(Ui.muted(this, getString(R.string.provider_help), prefs, 12f))
        status = Ui.muted(this, "", prefs, 13f)
        content.addView(status)
        content.addView(Ui.divider(this, prefs))
        content.addView(Ui.title(this, getString(R.string.models), prefs, 20f))
        modelsBox = Ui.vertical(this, 4f)
        content.addView(modelsBox)
        return page
    }

    private fun label(value: String): android.widget.TextView = Ui.muted(this, value, prefs, 13f)

    private fun saveFields(): Boolean {
        val url = urlField.text.toString().trim().trimEnd('/')
        val key = keyField.text.toString().trim()
        if (url.isBlank()) {
            Toast.makeText(this, R.string.save_first, Toast.LENGTH_LONG).show()
            return false
        }
        val endpointChanged = prefs.baseUrl != url || prefs.apiKey != key
        prefs.connectionName = nameField.text.toString().trim().ifBlank { getString(R.string.connections) }
        prefs.baseUrl = url
        prefs.apiKey = key
        prefs.providerConfigured = true
        if (endpointChanged) {
            prefs.model = ""
            prefs.models = emptyList()
        }
        return true
    }

    private fun loadModels() {
        if (!saveFields()) return
        loadButton.isEnabled = false
        status.text = getString(R.string.loading)
        executor.execute {
            try {
                val loaded = ProviderClient(prefs).fetchModels()
                mainHandler.post {
                    prefs.models = loaded
                    if (prefs.model !in loaded) prefs.model = loaded.first()
                    status.text = getString(R.string.model_loaded, loaded.size)
                    renderModels()
                    loadButton.isEnabled = true
                    Toast.makeText(this, R.string.models_updated, Toast.LENGTH_SHORT).show()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    status.text = error.message ?: getString(R.string.provider_test_fail)
                    loadButton.isEnabled = true
                    Toast.makeText(this, R.string.no_internet, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun renderModels() {
        if (!this::modelsBox.isInitialized) return
        modelsBox.removeAllViews()
        val models = prefs.models
        if (models.isEmpty()) {
            modelsBox.addView(Ui.muted(this, getString(R.string.no_models), prefs, 13f))
            return
        }
        modelsBox.addView(Ui.muted(this, getString(R.string.models_count, models.size), prefs, 12f))
        models.forEach { model ->
            val selected = model == prefs.model
            val row = Ui.button(this, (if (selected) "✓  " else "   ") + model, prefs, primary = selected)
            row.setOnClickListener {
                prefs.model = model
                renderModels()
                Toast.makeText(this, model, Toast.LENGTH_SHORT).show()
            }
            modelsBox.addView(row)
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
