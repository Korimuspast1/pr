package com.korimus.agent

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import java.util.Locale

/** Activities use the same locale as the saved Language setting. */
@Suppress("DEPRECATION")
abstract class BaseActivity : Activity() {
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(LocaleHelper.attach(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility and
                android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        }
    }
}

object LocaleHelper {
    const val PREFS_NAME = "agent_prefs"

    fun attach(base: Context): Context {
        val language = base.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(AgentPrefs.KEY_LANGUAGE, "ru") ?: "ru"
        val locale = Locale(if (language == "en") "en" else "ru")
        val configuration = Configuration(base.resources.configuration)
        configuration.setLocale(locale)
        configuration.setLayoutDirection(locale)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            base.createConfigurationContext(configuration)
        } else {
            base.resources.updateConfiguration(configuration, base.resources.displayMetrics)
            base
        }
    }

    fun setLanguage(context: Context, language: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(AgentPrefs.KEY_LANGUAGE, language).apply()
    }
}
