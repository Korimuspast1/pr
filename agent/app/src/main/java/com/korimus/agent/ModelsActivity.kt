package com.korimus.agent

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Toast
import java.util.concurrent.Executors

class ModelsActivity : BaseActivity() {
    private lateinit var prefs: AgentPrefs
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var modelsBox: LinearLayout
    private lateinit var status: android.widget.TextView
    private lateinit var refreshButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = AgentPrefs(this)
        setContentView(buildModels())
        renderModels()
        if (prefs.hasEndpoint() && prefs.models.isEmpty()) loadModels()
    }

    private fun buildModels(): LinearLayout {
        val page = Ui.vertical(this, 0f)
        page.background = Ui.rounded(Ui.background(this, prefs), 0f, context = this)
        val top = Ui.horizontal(this, 12f)
        top.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        top.addView(Ui.button(this, "←", prefs).apply { setOnClickListener { finish() } })
        top.addView(Ui.title(this, getString(R.string.models), prefs, 24f))
        page.addView(top)
        val scroll = Ui.scroll(this)
        val content = Ui.vertical(this, 16f)
        content.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        scroll.addView(content)
        page.addView(scroll)
        refreshButton = Ui.button(this, getString(R.string.refresh_models), prefs, primary = true).apply {
            setOnClickListener { loadModels() }
        }
        content.addView(refreshButton)
        status = Ui.muted(this, getString(R.string.current_model) + ": " + prefs.model.ifBlank { getString(R.string.model_empty) }, prefs, 13f)
        content.addView(status)
        modelsBox = Ui.vertical(this, 6f)
        content.addView(modelsBox)
        content.addView(Ui.divider(this, prefs))
        val manual = Ui.edit(this, getString(R.string.model_empty), prefs).apply {
            setText(prefs.model)
            hint = getString(R.string.select_model)
        }
        content.addView(manual)
        content.addView(Ui.button(this, getString(R.string.save), prefs).apply {
            setOnClickListener {
                val value = manual.text.toString().trim()
                if (value.isBlank()) Toast.makeText(this@ModelsActivity, R.string.model_required, Toast.LENGTH_SHORT).show()
                else {
                    prefs.model = value
                    status.text = getString(R.string.current_model) + ": $value"
                    renderModels()
                    Toast.makeText(this@ModelsActivity, R.string.provider_saved, Toast.LENGTH_SHORT).show()
                }
            }
        })
        return page
    }

    private fun loadModels() {
        if (!prefs.hasEndpoint()) {
            Toast.makeText(this, R.string.no_provider, Toast.LENGTH_LONG).show()
            return
        }
        refreshButton.isEnabled = false
        status.text = getString(R.string.loading)
        executor.execute {
            try {
                val loaded = ProviderClient(prefs).fetchModels()
                mainHandler.post {
                    prefs.models = loaded
                    if (prefs.model !in loaded) prefs.model = loaded.first()
                    status.text = getString(R.string.model_loaded, loaded.size)
                    refreshButton.isEnabled = true
                    renderModels()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    status.text = error.message ?: getString(R.string.provider_test_fail)
                    refreshButton.isEnabled = true
                    Toast.makeText(this, R.string.no_internet, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun renderModels() {
        if (!this::modelsBox.isInitialized) return
        modelsBox.removeAllViews()
        if (prefs.models.isEmpty()) {
            modelsBox.addView(Ui.muted(this, getString(R.string.no_models), prefs, 13f))
            return
        }
        prefs.models.forEach { model ->
            val selected = model == prefs.model
            val row = Ui.button(this, (if (selected) "✓  " else "   ") + model, prefs, primary = selected)
            row.setOnClickListener {
                prefs.model = model
                status.text = getString(R.string.current_model) + ": $model"
                renderModels()
            }
            modelsBox.addView(row)
        }
    }

    override fun onDestroy() {
        executor.shutdownNow()
        super.onDestroy()
    }
}
