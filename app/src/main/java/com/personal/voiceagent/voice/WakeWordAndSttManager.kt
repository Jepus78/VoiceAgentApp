package com.personal.voiceagent.voice

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import java.text.Normalizer

class WakeWordAndSttManager(
    private val context: Context,
    private val wakeWordProvider: () -> String,
    private val onWakeWordDetected: () -> Unit,
    private val onCommandListeningStarted: () -> Unit,
    private val onPartialText: (String) -> Unit,
    private val onCommandRecognized: (String) -> Unit,
    private val onIdleRestored: () -> Unit
) {

    enum class ListeningMode {
        WAKE_WORD,
        COMMAND
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var toneGenerator: ToneGenerator? = null

    private var mode: ListeningMode = ListeningMode.WAKE_WORD
    private var isPaused = false
    private var isDestroyed = false
    private var isCurrentlyListening = false

    private val restartRunnable = Runnable {
        if (!isPaused && !isDestroyed) {
            startInternalListening()
        }
    }

    private val recognitionListener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            isCurrentlyListening = true
            if (mode == ListeningMode.COMMAND) {
                onCommandListeningStarted()
            }
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() {
            isCurrentlyListening = false
        }

        override fun onError(error: Int) {
            isCurrentlyListening = false
            if (isPaused || isDestroyed) return

            val delayMs = when (error) {
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 700L
                SpeechRecognizer.ERROR_NO_MATCH,
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                    if (mode == ListeningMode.COMMAND) {
                        mode = ListeningMode.WAKE_WORD
                        onIdleRestored()
                    }
                    350L
                }
                SpeechRecognizer.ERROR_AUDIO,
                SpeechRecognizer.ERROR_CLIENT -> 900L
                else -> 600L
            }

            scheduleRestart(delayMs)
        }

        override fun onResults(results: Bundle?) {
            isCurrentlyListening = false
            if (isPaused || isDestroyed) return

            val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val bestText = matches.firstOrNull()?.trim().orEmpty()

            if (bestText.isEmpty()) {
                if (mode == ListeningMode.COMMAND) {
                    mode = ListeningMode.WAKE_WORD
                    onIdleRestored()
                }
                scheduleRestart(300L)
                return
            }

            if (mode == ListeningMode.WAKE_WORD) {
                handleWakeWordTranscript(bestText)
            } else {
                mode = ListeningMode.WAKE_WORD
                pause()
                onCommandRecognized(bestText)
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (isPaused || isDestroyed) return
            val matches = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            val partial = matches.firstOrNull()?.trim().orEmpty()
            if (partial.isEmpty()) return

            if (mode == ListeningMode.COMMAND) {
                onPartialText(partial)
            } else {
                val wakeNorm = normalize(wakeWordProvider())
                val partialNorm = normalize(partial)
                if (wakeNorm.isNotEmpty() && partialNorm.contains(wakeNorm)) {
                    // Palabra clave detectada en parcial: esperamos el resultado final por si dictó la orden junta,
                    // o si solo dijo la palabra clave se procesará inmediatamente al finalizar la frase.
                    onPartialText(partial)
                }
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    fun startWakeWordLoop() {
        mainHandler.post {
            if (isDestroyed) return@post
            isPaused = false
            mode = ListeningMode.WAKE_WORD
            onIdleRestored()
            startInternalListening()
        }
    }

    fun triggerCommandListening() {
        mainHandler.post {
            if (isDestroyed) return@post
            mainHandler.removeCallbacks(restartRunnable)
            isPaused = false
            mode = ListeningMode.COMMAND
            playConfirmationBeep()
            onCommandListeningStarted()
            restartRecognizerFresh()
        }
    }

    fun pause() {
        mainHandler.post {
            isPaused = true
            isCurrentlyListening = false
            mainHandler.removeCallbacks(restartRunnable)
            try {
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Error cancelando SpeechRecognizer al pausar", e)
            }
        }
    }

    fun resume() {
        mainHandler.post {
            if (isDestroyed) return@post
            isPaused = false
            mode = ListeningMode.WAKE_WORD
            onIdleRestored()
            scheduleRestart(350L)
        }
    }

    fun destroy() {
        mainHandler.post {
            isDestroyed = true
            isPaused = true
            mainHandler.removeCallbacks(restartRunnable)
            try {
                speechRecognizer?.destroy()
            } catch (_: Exception) {
            }
            speechRecognizer = null
            try {
                toneGenerator?.release()
            } catch (_: Exception) {
            }
            toneGenerator = null
        }
    }

    private fun handleWakeWordTranscript(rawTranscript: String) {
        val wakeWord = wakeWordProvider()
        val normWake = normalize(wakeWord)
        val normText = normalize(rawTranscript)

        if (normWake.isNotEmpty() && normText.contains(normWake)) {
            playConfirmationBeep()
            onWakeWordDetected()

            val afterWake = extractCommandAfterWakeWord(rawTranscript, wakeWord)
            if (afterWake.length >= 3) {
                // El usuario dijo "Oye Asistente abre YouTube" de corrido
                pause()
                onCommandRecognized(afterWake)
            } else {
                // Solo dijo la palabra clave -> pasar a modo escucha de orden
                mode = ListeningMode.COMMAND
                onCommandListeningStarted()
                scheduleRestart(250L)
            }
        } else {
            scheduleRestart(250L)
        }
    }

    private fun extractCommandAfterWakeWord(raw: String, wakeWord: String): String {
        val tokensRaw = raw.trim().split(Regex("\\s+"))
        val tokensWake = normalize(wakeWord).split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokensWake.isEmpty() || tokensRaw.size <= tokensWake.size) return ""

        val normTokens = tokensRaw.map { normalize(it) }
        for (i in 0..(normTokens.size - tokensWake.size)) {
            val slice = normTokens.subList(i, i + tokensWake.size)
            if (slice == tokensWake) {
                val remainder = tokensRaw.drop(i + tokensWake.size).joinToString(" ").trim()
                return remainder.trimStart(',', '.', ':', ';', '-', ' ')
            }
        }
        return ""
    }

    private fun restartRecognizerFresh() {
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
        scheduleRestart(180L)
    }

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.postDelayed(restartRunnable, delayMs)
    }

    private fun startInternalListening() {
        if (isPaused || isDestroyed) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            Log.e(TAG, "SpeechRecognizer no disponible en este dispositivo")
            return
        }

        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context.applicationContext).apply {
                    setRecognitionListener(recognitionListener)
                }
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "es-ES")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                    if (mode == ListeningMode.COMMAND) 1800L else 1200L
                )
                putExtra(
                    RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                    if (mode == ListeningMode.COMMAND) 1500L else 1000L
                )
            }

            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "Error iniciando SpeechRecognizer", e)
            restartRecognizerFresh()
        }
    }

    private fun playConfirmationBeep() {
        try {
            if (toneGenerator == null) {
                toneGenerator = ToneGenerator(AudioManager.STREAM_MUSIC, 85)
            }
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 160)
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo reproducir el tono de confirmación", e)
        }
    }

    private fun normalize(text: String): String {
        val decomposed = Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "WakeWordAndSttManager"
    }
}
