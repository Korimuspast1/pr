package com.dot.agent.agent

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ProgressBar
import android.widget.TextView
import com.dot.agent.MainActivity
import com.dot.agent.R
import com.dot.agent.data.AgentPhase
import com.dot.agent.data.AgentRunState
import com.dot.agent.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * The floating circle that lives over every other app — including the home
 * screen — plus the little composer that opens when you tap it.
 *
 * Implemented with plain Views on purpose: an overlay window that has to accept
 * the soft keyboard is much less trouble as a classic View than as Compose.
 */
class BubbleController(
    private val context: Context,
    private val scope: CoroutineScope,
) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val prefs = context.getSharedPreferences("bubble_position", Context.MODE_PRIVATE)
    private val speech = SpeechToText(context)

    private var bubbleView: View? = null
    private var panelView: View? = null
    private var bubbleParams: WindowManager.LayoutParams? = null

    private var statusText: TextView? = null
    private var input: EditText? = null
    private var progress: ProgressBar? = null
    private var modelLabel: TextView? = null

    val isBubbleShown: Boolean get() = bubbleView != null
    val isPanelShown: Boolean get() = panelView != null

    fun show() {
        if (bubbleView != null) return
        if (!android.provider.Settings.canDrawOverlays(context)) return
        val view = LayoutInflater.from(context).inflate(R.layout.overlay_bubble, null)
        val params = baseParams(dp(58), dp(58), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        params.gravity = Gravity.TOP or Gravity.START
        params.x = prefs.getInt("x", dp(24))
        params.y = prefs.getInt("y", dp(160))
        attachDrag(view, params)
        runCatching {
            windowManager.addView(view, params)
            bubbleView = view
            bubbleParams = params
            DotRuntime.setBubbleVisible(true)
        }
    }

    fun hide() {
        hidePanel()
        bubbleView?.let { runCatching { windowManager.removeView(it) } }
        bubbleView = null
        bubbleParams = null
        DotRuntime.setBubbleVisible(false)
    }

    fun togglePanel() {
        if (panelView == null) showPanel() else hidePanel()
    }

    fun hidePanel() {
        speech.stop()
        panelView?.let { runCatching { windowManager.removeView(it) } }
        panelView = null
        statusText = null
        input = null
        progress = null
        modelLabel = null
    }

    // ------------------------------------------------------------------ panel

    @SuppressLint("InflateParams")
    private fun showPanel() {
        if (panelView != null || !android.provider.Settings.canDrawOverlays(context)) return
        val view = LayoutInflater.from(context).inflate(R.layout.overlay_panel, null)
        val margin = dp(14)
        val width = (windowManager.currentWindowMetrics.bounds.width() - margin * 2).coerceAtLeast(dp(240))
        val params = baseParams(width, WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH)
        params.gravity = Gravity.TOP or Gravity.START
        params.x = margin
        params.y = dp(96)
        params.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE

        statusText = view.findViewById(R.id.panel_status)
        input = view.findViewById(R.id.panel_input)
        progress = view.findViewById(R.id.panel_progress)
        modelLabel = view.findViewById(R.id.panel_model)

        view.findViewById<ImageButton>(R.id.panel_close).setOnClickListener { hidePanel() }
        view.findViewById<ImageButton>(R.id.panel_settings).setOnClickListener { openApp(SETTINGS_ROUTE) }
        val mic = view.findViewById<ImageButton>(R.id.panel_mic)
        mic.setOnClickListener { startListening() }
        view.findViewById<ImageButton>(R.id.panel_send).setOnClickListener { submit() }

        input?.setOnEditorActionListener { textView, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else {
                false
            }
        }
        // Tap outside the panel closes it.
        view.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) hidePanel()
            false
        }

        runCatching {
            windowManager.addView(view, params)
            panelView = view
            input?.requestFocus()
            input?.post {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
            }
        }
        render(DotRuntime.run.value)
    }

    private fun submit() {
        val text = input?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        input?.setText("")
        hidePanelSoftKeyboard()
        val started = DotRuntime.submit(text)
        if (!started) {
            statusText?.setText(R.string.bubble_no_provider)
        }
    }

    private fun hidePanelSoftKeyboard() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        val token = panelView?.windowToken
        if (imm != null && token != null) imm.hideSoftInputFromWindow(token, 0)
    }

    private fun startListening() {
        val locale = SettingsRepository.state.value.settings.speechLocale
        statusText?.setText(R.string.bubble_listening)
        speech.start(locale, object : SpeechToText.Callback {
            override fun onPartial(text: String) {
                input?.setText(text)
                input?.setSelection(text.length)
            }

            override fun onResult(text: String) {
                input?.setText(text)
                input?.setSelection(text.length)
                statusText?.setText(R.string.bubble_idle)
                submit()
            }

            override fun onError(message: String) {
                statusText?.text = message
            }
        })
    }

    private fun render(state: AgentRunState) {
        val label = statusText ?: return
        val bar = progress ?: return
        when (state.phase) {
            AgentPhase.IDLE -> {
                label.setText(R.string.bubble_idle)
                bar.visibility = View.GONE
            }
            AgentPhase.THINKING -> {
                label.text = "Думаю…"
                bar.isIndeterminate = true
                bar.visibility = View.VISIBLE
            }
            AgentPhase.ACTING -> {
                label.text = "Действую: ${state.steps.lastOrNull()?.title.orEmpty()}"
                bar.progress = (state.progress * 100).toInt()
                bar.isIndeterminate = false
                bar.visibility = View.VISIBLE
            }
            AgentPhase.OBSERVING -> {
                label.text = "Смотрю на экран…"
                bar.isIndeterminate = true
                bar.visibility = View.VISIBLE
            }
            AgentPhase.DONE -> {
                label.text = state.answer.ifBlank { "Готово" }
                bar.visibility = View.GONE
            }
            AgentPhase.FAILED -> {
                label.text = state.error ?: "Не получилось"
                bar.visibility = View.GONE
            }
            AgentPhase.CANCELLED -> {
                label.setText(R.string.bubble_idle)
                bar.visibility = View.GONE
            }
        }
        val model = SettingsRepository.state.value.activeModel
        modelLabel?.text = model.orEmpty()
    }

    /** Live status updates while the overlay is open. */
    fun observeRun() {
        scope.launch {
            DotRuntime.run.collect { render(it) }
        }
        scope.launch {
            DotRuntime.flash.collect { message ->
                message ?: return@collect
                statusText?.text = message
                DotRuntime.clearFlash()
            }
        }
    }

    // ------------------------------------------------------------------ utils

    private fun openApp(route: String) {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(MainActivity.EXTRA_ROUTE, route)
        }
        runCatching { context.startActivity(intent) }
    }

    private fun baseParams(width: Int, height: Int, flags: Int): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        return WindowManager.LayoutParams(width, height, type, flags, PixelFormat.TRANSLUCENT)
    }

    private fun attachDrag(view: View, params: WindowManager.LayoutParams) {
        var initialX = 0
        var initialY = 0
        var downX = 0f
        var downY = 0f
        var dragging = false
        view.setOnTouchListener { target, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    downX = event.rawX
                    downY = event.rawY
                    dragging = false
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    if (!dragging && (abs(dx) > dp(6) || abs(dy) > dp(6))) {
                        dragging = true
                        target.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    }
                    if (dragging) {
                        params.x = initialX + dx.toInt()
                        params.y = initialY + dy.toInt()
                        runCatching { windowManager.updateViewLayout(target, params) }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        prefs.edit().putInt("x", params.x).putInt("y", params.y).apply()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        togglePanel()
                    }
                    dragging = false
                    true
                }

                else -> false
            }
        }
        view.setOnLongClickListener {
            openApp(SETTINGS_ROUTE)
            true
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    private companion object {
        const val SETTINGS_ROUTE = "settings"
    }
}