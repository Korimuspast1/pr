package com.dot.agent.agent

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

/** Optional spoken feedback ("готово", "не получилось"). Off by default. */
class Speaker(private val context: Context) {

    private var tts: TextToSpeech? = null
    private var ready = false

    fun init(locale: String) {
        if (tts != null) return
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val language = runCatching {
                    tts?.language = Locale.forLanguageTag(locale)
                }.getOrDefault(TextToSpeech.LANG_MISSING_DATA)
                ready = language != TextToSpeech.LANG_MISSING_DATA && language != TextToSpeech.LANG_NOT_SUPPORTED
            }
        }
    }

    fun speak(text: String) {
        val engine = tts ?: return
        if (!ready) {
            init(Locale.getDefault().toLanguageTag())
            return
        }
        engine.speak(text.take(300), TextToSpeech.QUEUE_ADD, null, "dot")
    }

    fun shutdown() {
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
        ready = false
    }
}