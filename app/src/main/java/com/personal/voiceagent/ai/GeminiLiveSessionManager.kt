package com.personal.voiceagent.ai

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.util.Base64
import android.util.Log
import com.personal.voiceagent.data.AssistantState
import com.personal.voiceagent.data.AssistantStatus
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.tools.DeviceToolExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class GeminiLiveSessionManager(
    private val prefsManager: SecurePrefsManager,
    private val toolExecutor: DeviceToolExecutor,
    private val onSessionAutoClosed: () -> Unit = {}
) {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var audioTrack: AudioTrack? = null

    private var micJob: Job? = null
    private var speakerJob: Job? = null
    private var idleWatchdogJob: Job? = null
    private var audioPlaybackChannel = Channel<ByteArray>(capacity = 64)

    private val isActiveSession = AtomicBoolean(false)
    private val isSetupComplete = AtomicBoolean(false)
    private val isMuted = AtomicBoolean(false)
    private val lastActivityMs = AtomicLong(0L)

    private var pendingInitialPrompt: String? = null
    private var autoCloseOnIdle: Boolean = false
    private var modelAttemptIndex = 0
    private var currentModelName = CANDIDATE_LIVE_MODELS.first()
    private val userTranscriptBuffer = StringBuilder()
    private val modelTranscriptBuffer = StringBuilder()

    fun isRunning(): Boolean = isActiveSession.get()

    fun start(initialPrompt: String? = null, enableAutoIdleClose: Boolean = false) {
        val apiKey = prefsManager.getApiKey()
        if (apiKey.isBlank()) {
            val msg = "Configura primero tu API Key de Google AI Studio en la pestaña API."
            AssistantState.addMessage(isUser = false, text = msg)
            AssistantState.setStatus(AssistantStatus.IDLE, "Falta API Key")
            return
        }

        if (isActiveSession.getAndSet(true)) {
            if (!initialPrompt.isNullOrBlank()) sendText(initialPrompt)
            return
        }

        pendingInitialPrompt = initialPrompt?.trim()?.takeIf { it.isNotEmpty() }
        autoCloseOnIdle = enableAutoIdleClose
        lastActivityMs.set(System.currentTimeMillis())
        modelAttemptIndex = 0
        isMuted.set(false)
        AssistantState.setMuted(false)
        connectNextCandidate(apiKey)
    }

    fun toggleMute(): Boolean {
        val newMuted = !isMuted.get()
        isMuted.set(newMuted)
        AssistantState.setMuted(newMuted)
        if (newMuted) {
            AssistantState.setStatus(AssistantStatus.IDLE, "Mic silenciado (Live)")
        } else if (isSetupComplete.get()) {
            lastActivityMs.set(System.currentTimeMillis())
            AssistantState.setStatus(AssistantStatus.LISTENING, "En llamada ($currentModelName)")
        }
        return newMuted
    }

    fun sendText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        val ws = webSocket
        if (ws == null || !isSetupComplete.get()) {
            pendingInitialPrompt = cleaned
            return
        }
        lastActivityMs.set(System.currentTimeMillis())
        AssistantState.addMessage(isUser = true, text = cleaned)
        AssistantState.setStatus(AssistantStatus.THINKING, "Enviando mensaje...")
        val payload = buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("text", cleaned)
            })
        }
        ws.send(payload.toString())
    }

    fun announceIncomingNotification(appName: String, sender: String, text: String) {
        val ws = webSocket ?: return
        if (!isActiveSession.get() || !isSetupComplete.get()) return
        lastActivityMs.set(System.currentTimeMillis())
        val notice = "[NOTIFICACIÓN ENTRANTE de $appName — $sender dice: \"$text\"]. " +
            "Avísale brevemente al usuario en voz alta y pregúntale si quiere que respondas. NO respondas sin su confirmación."
        val payload = buildJsonObject {
            put("realtimeInput", buildJsonObject {
                put("text", notice)
            })
        }
        ws.send(payload.toString())
    }

    fun stop() {
        isActiveSession.set(false)
        isSetupComplete.set(false)
        idleWatchdogJob?.cancel()
        idleWatchdogJob = null
        stopAudioStreams()
        try {
            webSocket?.close(1000, "Sesión finalizada")
        } catch (_: Exception) {
        }
        webSocket = null
    }

    fun destroy() {
        stop()
        scope.cancel()
    }

    private fun startIdleWatchdog() {
        idleWatchdogJob?.cancel()
        if (!autoCloseOnIdle) return
        idleWatchdogJob = scope.launch {
            while (isActive && isActiveSession.get()) {
                delay(5000L)
                val idleMs = System.currentTimeMillis() - lastActivityMs.get()
                if (idleMs >= AUTO_IDLE_TIMEOUT_MS) {
                    Log.i(TAG, "Auto-cierre de Gemini Live tras inactividad (${idleMs}ms)")
                    stop()
                    onSessionAutoClosed()
                    break
                }
            }
        }
    }

    private fun connectNextCandidate(apiKey: String) {
        if (!isActiveSession.get()) return
        if (modelAttemptIndex >= CANDIDATE_LIVE_MODELS.size) {
            isActiveSession.set(false)
            val errMsg = "No se pudo conectar a ningún modelo Live. Verifica tu conexión o API Key."
            AssistantState.addMessage(isUser = false, text = errMsg)
            AssistantState.setStatus(AssistantStatus.IDLE, "Error de conexión Live")
            onSessionAutoClosed()
            return
        }

        currentModelName = CANDIDATE_LIVE_MODELS[modelAttemptIndex]
        val voiceName = prefsManager.getLiveVoice()
        isSetupComplete.set(false)
        AssistantState.setStatus(AssistantStatus.THINKING, "Conectando $currentModelName...")

        val wsUrl =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val request = Request.Builder().url(wsUrl).build()

        webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.i(TAG, "WebSocket Live abierto para $currentModelName (voz: $voiceName)")
                val setupMsg = buildSetupMessage(currentModelName, voiceName)
                webSocket.send(setupMsg.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerMessage(webSocket, text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                handleServerMessage(webSocket, bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                handleDisconnect(apiKey, "Cierre $code: $reason")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                handleDisconnect(apiKey, t.message ?: "Error de red")
            }
        })
    }

    private fun handleDisconnect(apiKey: String, reason: String) {
        stopAudioStreams()
        if (!isActiveSession.get()) return

        if (!isSetupComplete.get()) {
            modelAttemptIndex++
            scope.launch {
                delay(400L)
                connectNextCandidate(apiKey)
            }
        } else {
            isSetupComplete.set(false)
            AssistantState.setStatus(AssistantStatus.THINKING, "Reconectando llamada...")
            scope.launch {
                delay(1200L)
                if (isActiveSession.get()) {
                    connectNextCandidate(apiKey)
                }
            }
        }
        Log.d(TAG, "handleDisconnect: $reason")
    }

    private fun handleServerMessage(ws: WebSocket, rawJson: String) {
        val root = try {
            json.parseToJsonElement(rawJson).jsonObject
        } catch (e: Exception) {
            return
        }

        if (root.containsKey("setupComplete")) {
            isSetupComplete.set(true)
            lastActivityMs.set(System.currentTimeMillis())
            startAudioStreams(ws)
            startIdleWatchdog()
            AssistantState.setStatus(
                if (isMuted.get()) AssistantStatus.IDLE else AssistantStatus.LISTENING,
                if (isMuted.get()) "Mic silenciado (Live)" else "En llamada • Voz ${prefsManager.getLiveVoice()}"
            )
            pendingInitialPrompt?.let { initial ->
                pendingInitialPrompt = null
                sendText(initial)
            }
            return
        }

        root["toolCall"]?.jsonObject?.let { toolCallObj ->
            lastActivityMs.set(System.currentTimeMillis())
            handleToolCall(ws, toolCallObj)
        }

        root["serverContent"]?.jsonObject?.let { serverContent ->
            lastActivityMs.set(System.currentTimeMillis())

            if (serverContent["interrupted"]?.jsonPrimitive?.booleanOrNull == true) {
                flushAudioPlayback()
                flushPendingTranscripts()
                if (!isMuted.get()) {
                    AssistantState.setStatus(AssistantStatus.LISTENING, "Te escucho...")
                }
                return
            }

            serverContent["inputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { t ->
                if (t.isNotBlank()) {
                    userTranscriptBuffer.append(t)
                    AssistantState.setLastTranscript(userTranscriptBuffer.toString().trim())
                }
            }

            serverContent["outputTranscription"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull?.let { t ->
                if (t.isNotBlank()) {
                    modelTranscriptBuffer.append(t)
                }
            }

            val parts = serverContent["modelTurn"]?.jsonObject?.get("parts")?.jsonArray.orEmpty()
            for (partElem in parts) {
                val partObj = partElem.jsonObject
                val inlineData = partObj["inlineData"]?.jsonObject
                val b64 = inlineData?.get("data")?.jsonPrimitive?.contentOrNull
                if (!b64.isNullOrBlank()) {
                    AssistantState.setStatus(AssistantStatus.SPEAKING, "Hablando (${prefsManager.getLiveVoice()})...")
                    val pcmBytes = Base64.decode(b64, Base64.DEFAULT)
                    audioPlaybackChannel.trySend(pcmBytes)
                }
            }

            if (serverContent["turnComplete"]?.jsonPrimitive?.booleanOrNull == true) {
                flushPendingTranscripts()
                if (!isMuted.get()) {
                    AssistantState.setStatus(
                        AssistantStatus.LISTENING,
                        "En llamada • Voz ${prefsManager.getLiveVoice()}"
                    )
                }
            }
        }
    }

    private fun flushPendingTranscripts() {
        val userText = userTranscriptBuffer.toString().trim()
        if (userText.isNotEmpty()) {
            AssistantState.addMessage(isUser = true, text = userText)
            userTranscriptBuffer.clear()
        }
        val modelText = modelTranscriptBuffer.toString().trim()
        if (modelText.isNotEmpty()) {
            AssistantState.addMessage(isUser = false, text = modelText)
            modelTranscriptBuffer.clear()
        }
    }

    private fun handleToolCall(ws: WebSocket, toolCallObj: JsonObject) {
        val calls = toolCallObj["functionCalls"]?.jsonArray.orEmpty()
        if (calls.isEmpty()) return

        scope.launch {
            var shouldCloseAfterReply = false
            val responsesArray = buildJsonArray {
                for (callElem in calls) {
                    val fc = callElem.jsonObject
                    val callId = fc["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val args = fc["args"]?.jsonObject ?: buildJsonObject {}

                    if (name == "finalizar_llamada") {
                        shouldCloseAfterReply = true
                        add(buildJsonObject {
                            put("id", callId)
                            put("name", name)
                            put("response", buildJsonObject {
                                put("ok", true)
                                put("mensaje", "Despidiéndome y volviendo a modo espera Oye Alice.")
                            })
                        })
                        continue
                    }

                    AssistantState.setStatus(AssistantStatus.THINKING, "Ejecutando $name...")
                    val execResult = toolExecutor.execute(name, args)

                    if (!execResult.imageBase64.isNullOrBlank()) {
                        val videoMsg = buildJsonObject {
                            put("realtimeInput", buildJsonObject {
                                put("video", buildJsonObject {
                                    put("mimeType", execResult.imageMimeType ?: "image/jpeg")
                                    put("data", execResult.imageBase64)
                                })
                            })
                        }
                        ws.send(videoMsg.toString())
                    }

                    add(buildJsonObject {
                        put("id", callId)
                        put("name", name)
                        put("response", execResult.payload)
                    })
                }
            }

            val toolResponseMsg = buildJsonObject {
                put("toolResponse", buildJsonObject {
                    put("functionResponses", responsesArray)
                })
            }
            ws.send(toolResponseMsg.toString())

            if (shouldCloseAfterReply) {
                delay(2800L)
                stop()
                onSessionAutoClosed()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startAudioStreams(ws: WebSocket) {
        stopAudioStreams()
        audioPlaybackChannel = Channel(capacity = 64)

        val minOutBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4800)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minOutBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
        audioTrack = track

        speakerJob = scope.launch {
            for (chunk in audioPlaybackChannel) {
                if (!isActive || !isActiveSession.get()) break
                try {
                    track.write(chunk, 0, chunk.size)
                } catch (_: Exception) {
                }
            }
        }

        val minInBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minInBuf * 2
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            return
        }

        if (AcousticEchoCanceler.isAvailable()) {
            try {
                echoCanceler = AcousticEchoCanceler.create(recorder.audioSessionId)?.apply {
                    enabled = true
                }
            } catch (_: Exception) {
            }
        }

        recorder.startRecording()
        audioRecord = recorder

        micJob = scope.launch {
            val buffer = ByteArray(2048)
            while (isActive && isActiveSession.get() && isSetupComplete.get()) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0 && !isMuted.get()) {
                    val b64 = Base64.encodeToString(buffer, 0, read, Base64.NO_WRAP)
                    val audioMsg = buildJsonObject {
                        put("realtimeInput", buildJsonObject {
                            put("audio", buildJsonObject {
                                put("mimeType", "audio/pcm;rate=16000")
                                put("data", b64)
                            })
                        })
                    }
                    ws.send(audioMsg.toString())
                }
            }
        }
    }

    private fun flushAudioPlayback() {
        while (audioPlaybackChannel.tryReceive().isSuccess) {
            // Vaciar cola pendiente
        }
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
        } catch (_: Exception) {
        }
    }

    private fun stopAudioStreams() {
        micJob?.cancel()
        micJob = null
        speakerJob?.cancel()
        speakerJob = null
        audioPlaybackChannel.close()

        try { echoCanceler?.release() } catch (_: Exception) {}
        echoCanceler = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null
    }

    private fun buildSetupMessage(modelName: String, voiceName: String): JsonObject = buildJsonObject {
        put("setup", buildJsonObject {
            put("model", "models/$modelName")
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("AUDIO"))
                })
                put("speechConfig", buildJsonObject {
                    put("voiceConfig", buildJsonObject {
                        put("prebuiltVoiceConfig", buildJsonObject {
                            put("voiceName", voiceName)
                        })
                    })
                })
            })
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject {
                        put("text", GeminiApiClient.SYSTEM_INSTRUCTION)
                    })
                })
            })
            put("tools", GeminiApiClient.buildToolsDeclaration())
            put("inputAudioTranscription", buildJsonObject {})
            put("outputAudioTranscription", buildJsonObject {})
        })
    }

    companion object {
        private const val TAG = "GeminiLiveSession"
        private const val INPUT_SAMPLE_RATE = 16000
        private const val OUTPUT_SAMPLE_RATE = 24000
        private const val AUTO_IDLE_TIMEOUT_MS = 45_000L

        private val CANDIDATE_LIVE_MODELS = listOf(
            "gemini-3.8-live",
            "gemini-3.1-flash-live-preview",
            "gemini-2.5-flash-native-audio-preview-12-2025"
        )
    }
}
