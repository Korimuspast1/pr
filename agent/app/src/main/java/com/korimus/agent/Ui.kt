package com.korimus.agent

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Programmatic views keep the APK small and make the local, dependency-free build possible. */
@Suppress("UNUSED_PARAMETER")
object Ui {
    private val accents = intArrayOf(Color.parseColor("#4DE8FF"), Color.parseColor("#B388FF"), Color.parseColor("#69F0AE"))

    fun dp(context: Context, value: Number): Int = (value.toFloat() * context.resources.displayMetrics.density).toInt()

    fun background(context: Context, prefs: AgentPrefs): Int {
        return if (prefs.darkTheme) Color.parseColor("#050506") else Color.parseColor("#F4F5F7")
    }

    fun surface(context: Context, prefs: AgentPrefs): Int {
        return if (prefs.darkTheme) Color.parseColor("#0C0D0F") else Color.parseColor("#FFFFFF")
    }

    fun card(context: Context, prefs: AgentPrefs): Int {
        return if (prefs.darkTheme) Color.parseColor("#111214") else Color.parseColor("#ECEFF3")
    }

    fun textColor(context: Context, prefs: AgentPrefs): Int {
        return if (prefs.darkTheme) Color.parseColor("#F5F5F7") else Color.parseColor("#17181C")
    }

    @Suppress("UNUSED_PARAMETER")
    fun mutedColor(context: Context, prefs: AgentPrefs): Int {
        return if (prefs.darkTheme) Color.parseColor("#8E8E93") else Color.parseColor("#62656D")
    }

    fun accent(prefs: AgentPrefs): Int = accents[prefs.accentIndex.coerceIn(0, accents.lastIndex)]

    fun rounded(color: Int, radiusDp: Float = 18f, stroke: Int? = null, context: Context): GradientDrawable {
        return GradientDrawable().apply {
            cornerRadius = dp(context, radiusDp) * 1f
            setColor(color)
            if (stroke != null) {
                setStroke(dp(context, 1f), stroke)
            }
        }
    }

    fun text(context: Context, value: CharSequence, size: Float = 16f, color: Int = Color.WHITE): TextView {
        return TextView(context).apply {
            text = value
            textSize = size
            setTextColor(color)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(context, 4), dp(context, 4), dp(context, 4), dp(context, 4))
        }
    }

    fun title(context: Context, value: CharSequence, prefs: AgentPrefs, size: Float = 28f): TextView {
        return text(context, value, size, textColor(context, prefs)).apply {
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        }
    }

    fun muted(context: Context, value: CharSequence, prefs: AgentPrefs, size: Float = 13f): TextView {
        return text(context, value, size, mutedColor(context, prefs))
    }

    fun button(context: Context, value: CharSequence, prefs: AgentPrefs, primary: Boolean = false): Button {
        return Button(context).apply {
            text = value
            textSize = 14f
            setTextColor(if (primary) Color.parseColor("#050506") else textColor(context, prefs))
            setPadding(dp(context, 14), dp(context, 8), dp(context, 14), dp(context, 8))
            minHeight = dp(context, 44)
            background = rounded(if (primary) accent(prefs) else card(context, prefs), 12f, context = context)
            isAllCaps = false
        }
    }

    fun edit(context: Context, hint: String, prefs: AgentPrefs, multiline: Boolean = false): EditText {
        return EditText(context).apply {
            this.hint = hint
            setHintTextColor(mutedColor(context, prefs))
            setTextColor(textColor(context, prefs))
            textSize = 16f
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = rounded(card(context, prefs), 12f, mutedColor(context, prefs), context)
            minHeight = dp(context, if (multiline) 110 else 48)
            gravity = if (multiline) Gravity.TOP or Gravity.START else Gravity.CENTER_VERTICAL
            if (multiline) {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                minLines = 4
            } else {
                inputType = InputType.TYPE_CLASS_TEXT
                maxLines = 1
            }
        }
    }

    fun vertical(context: Context, padding: Float = 16f): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, padding), dp(context, padding), dp(context, padding), dp(context, padding))
        }
    }

    fun horizontal(context: Context, padding: Float = 0f): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, padding), 0, dp(context, padding), 0)
        }
    }

    fun cardView(context: Context, prefs: AgentPrefs, padding: Float = 16f): LinearLayout {
        return vertical(context, padding).apply {
            background = rounded(card(context, prefs), 18f, mutedColor(context, prefs), context)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
    }

    fun divider(context: Context, prefs: AgentPrefs): View {
        return View(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(context, 1))
            setBackgroundColor(if (prefs.darkTheme) Color.parseColor("#26272B") else Color.parseColor("#D8DCE2"))
            (layoutParams as? ViewGroup.MarginLayoutParams)?.setMargins(0, dp(context, 8), 0, dp(context, 8))
        }
    }

    fun scroll(context: Context): ScrollView {
        return ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
            setBackgroundColor(Color.TRANSPARENT)
        }
    }

    fun margins(view: View, left: Int = 0, top: Int = 0, right: Int = 0, bottom: Int = 0) {
        val params = view.layoutParams as? ViewGroup.MarginLayoutParams
        params?.setMargins(left, top, right, bottom)
        view.layoutParams = params
    }
}
