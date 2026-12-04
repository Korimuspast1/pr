package com.dotsagent.ai.service

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

class VoiceInputController(private val appContext: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    private val _isListening = MutableStateFlow(false)
    val isListening: StateFlow<Boolean> = _isListening.asStateFlow()

    private val _partialText = MutableStateFlow("")
    val partialText: StateFlow<String> = _partialText.asStateFlow()

    private val _voiceError = MutableStateFlow<String?>(null)
    val voiceError: StateFlow<String?> = _voiceError.asStateFlow()

    init {
        mainHandler.post {
            runCatching {
                tts = TextToSpeech(appContext) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        tts?.language = Locale("ru", "RU")
                        ttsReady = true
                    }
                }
            }
        }
    }

    fun startListening(
        localeTag: String = "ru-RU",
        onFinalResult: (String) -> Unit,
    ) {
        mainHandler.post {
            _voiceError.value = null
            val hasMic = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (!hasMic) {
                _voiceError.value = "Разрешите доступ к микрофону в приложении Dots AI"
                _isListening.value = false
                return@post
            }

            if (!SpeechRecognizer.isRecognitionAvailable(appContext)) {
                _voiceError.value = "Служба распознавания речи недоступна на устройстве"
                _isListening.value = false
                return@post
            }

            stopListeningInternal()

            val recognizer = SpeechRecognizer.createSpeechRecognizer(appContext)
            speechRecognizer = recognizer

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _isListening.value = true
                    _partialText.value = ""
                }

                override fun onBeginningOfSpeech() {
                    _isListening.value = true
                }

                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit

                override fun onEndOfSpeech() {
                    _isListening.value = false
                }

                override fun onError(error: Int) {
                    _isListening.value = false
                    val partial = _partialText.value.trim()
                    if (partial.isNotBlank() && error == SpeechRecognizer.ERROR_NO_MATCH) {
                        onFinalResult(partial)
                        _partialText.value = ""
                        return
                    }
                    if (error != SpeechRecognizer.ERROR_CLIENT &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        _voiceError.value = when (error) {
                            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет доступа к микрофону"
                            SpeechRecognizer.ERROR_NETWORK,
                            SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Ошибка сети при распознавании речи"
                            SpeechRecognizer.ERROR_NO_MATCH -> "Речь не распознана, попробуйте ещё раз"
                            else -> null
                        }
                    }
                }

                override fun onResults(results: Bundle?) {
                    _isListening.value = false
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull()?.trim().orEmpty()
                        .ifBlank { _partialText.value.trim() }
                    _partialText.value = ""
                    if (best.isNotBlank()) {
                        onFinalResult(best)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val txt = matches?.firstOrNull()?.trim().orEmpty()
                    if (txt.isNotBlank()) {
                        _partialText.value = txt
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 2)
            }

            runCatching {
                _isListening.value = true
                recognizer.startListening(intent)
            }.onFailure {
                _isListening.value = false
                _voiceError.value = "Не удалось запустить микрофон: ${it.message}"
            }
        }
    }

    fun stopListening() {
        mainHandler.post {
            stopListeningInternal()
        }
    }

    private fun stopListeningInternal() {
        _isListening.value = false
        runCatching {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        }
        speechRecognizer = null
    }

    fun speakIfEnabled(enabled: Boolean, text: String) {
        if (!enabled || !ttsReady || text.isBlank()) return
        mainHandler.post {
            runCatching {
                tts?.speak(text.take(260), TextToSpeech.QUEUE_FLUSH, null, "dots_tts")
            }
        }
    }

    fun clearError() {
        _voiceError.value = null
    }
}
