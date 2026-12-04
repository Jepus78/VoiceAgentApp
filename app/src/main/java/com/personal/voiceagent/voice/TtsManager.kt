package com.personal.voiceagent.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import java.util.Locale
import java.util.UUID

class TtsManager(
    context: Context,
    private val onSpeechStart: () -> Unit = {},
    private val onSpeechDone: (expectFollowUp: Boolean) -> Unit = {}
) : TextToSpeech.OnInitListener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)
    private var isReady = false
    private var pendingFollowUp = false
    private var pendingText: String? = null

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) {
            Log.e(TAG, "Error inicializando TextToSpeech: $status")
            return
        }

        val engine = tts ?: return
        val spanishLocale = Locale("es", "ES")
        val langResult = engine.setLanguage(spanishLocale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            val latamResult = engine.setLanguage(Locale("es", "419"))
            if (latamResult == TextToSpeech.LANG_MISSING_DATA || latamResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.getDefault())
            }
        }

        engine.setSpeechRate(1.05f)
        engine.setPitch(1.0f)

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                mainHandler.post { onSpeechStart() }
            }

            override fun onDone(utteranceId: String?) {
                val followUp = pendingFollowUp
                pendingFollowUp = false
                mainHandler.post { onSpeechDone(followUp) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                val followUp = pendingFollowUp
                pendingFollowUp = false
                mainHandler.post { onSpeechDone(followUp) }
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                Log.e(TAG, "Error en síntesis TTS (código $errorCode)")
                val followUp = pendingFollowUp
                pendingFollowUp = false
                mainHandler.post { onSpeechDone(followUp) }
            }
        })

        isReady = true
        pendingText?.let { queued ->
            val followUp = pendingFollowUp
            pendingText = null
            speak(queued, followUp)
        }
    }

    fun speak(text: String, expectFollowUp: Boolean = false) {
        val cleaned = sanitizeForSpeech(text)
        if (cleaned.isEmpty()) {
            mainHandler.post { onSpeechDone(expectFollowUp) }
            return
        }

        pendingFollowUp = expectFollowUp
        if (!isReady) {
            pendingText = cleaned
            return
        }

        val utteranceId = UUID.randomUUID().toString()
        tts?.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
    }

    fun stop() {
        pendingFollowUp = false
        tts?.stop()
    }

    fun shutdown() {
        pendingFollowUp = false
        tts?.stop()
        tts?.shutdown()
        tts = null
        isReady = false
    }

    private fun sanitizeForSpeech(raw: String): String {
        return raw
            .replace(Regex("[*_`#~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "TtsManager"
    }
}
