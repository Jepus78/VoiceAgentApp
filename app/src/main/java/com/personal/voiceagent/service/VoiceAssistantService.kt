package com.personal.voiceagent.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.personal.voiceagent.MainActivity
import com.personal.voiceagent.R
import com.personal.voiceagent.ai.AgentOrchestrator
import com.personal.voiceagent.ai.GeminiApiClient
import com.personal.voiceagent.ai.GeminiLiveSessionManager
import com.personal.voiceagent.data.AssistantState
import com.personal.voiceagent.data.AssistantStatus
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.overlay.FloatingBubbleController
import com.personal.voiceagent.tools.DeviceToolExecutor
import com.personal.voiceagent.tools.ScreenCaptureHelper
import com.personal.voiceagent.voice.TtsManager
import com.personal.voiceagent.voice.WakeWordAndSttManager
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class VoiceAssistantService : LifecycleService() {

    private lateinit var prefsManager: SecurePrefsManager
    private lateinit var screenCaptureHelper: ScreenCaptureHelper
    private lateinit var toolExecutor: DeviceToolExecutor
    private lateinit var orchestrator: AgentOrchestrator
    private lateinit var liveSessionManager: GeminiLiveSessionManager
    private lateinit var ttsManager: TtsManager
    private lateinit var voiceManager: WakeWordAndSttManager
    private lateinit var bubbleController: FloatingBubbleController

    private var hasMediaProjection = false
    private var isLiveModeActive = true
    private var isHandsFreeWakeLive = true
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        acquireCpuWakeLock()

        prefsManager = SecurePrefsManager(this)
        screenCaptureHelper = ScreenCaptureHelper(this)
        toolExecutor = DeviceToolExecutor(this, screenCaptureHelper)
        orchestrator = AgentOrchestrator(
            prefsManager = prefsManager,
            geminiApiClient = GeminiApiClient(),
            toolExecutor = toolExecutor
        )

        liveSessionManager = GeminiLiveSessionManager(
            prefsManager = prefsManager,
            toolExecutor = toolExecutor,
            onSessionAutoClosed = {
                // Al terminar o quedar inactiva la llamada Live, volver automáticamente a escuchar "Oye Alice"
                if (isLiveModeActive && isHandsFreeWakeLive && AssistantState.isServiceRunning.value) {
                    voiceManager.resume()
                    AssistantState.setStatus(
                        AssistantStatus.IDLE,
                        "Esperando \"${prefsManager.getWakeWord()}\""
                    )
                }
            }
        )

        ttsManager = TtsManager(
            context = this,
            onSpeechStart = {
                voiceManager.pause()
                AssistantState.setStatus(AssistantStatus.SPEAKING, "Hablando...")
            },
            onSpeechDone = { expectFollowUp ->
                if (expectFollowUp) {
                    voiceManager.triggerCommandListening()
                } else {
                    voiceManager.resume()
                }
            }
        )

        voiceManager = WakeWordAndSttManager(
            context = this,
            wakeWordProvider = { prefsManager.getWakeWord() },
            onWakeWordDetected = {
                if (isLiveModeActive && isHandsFreeWakeLive) {
                    // Despertar Gemini Live automáticamente liberando el micrófono de SpeechRecognizer
                    voiceManager.pause()
                    liveSessionManager.start(initialPrompt = null, enableAutoIdleClose = true)
                } else {
                    AssistantState.setStatus(AssistantStatus.LISTENING, "Te escucho...")
                }
            },
            onCommandListeningStarted = {
                AssistantState.setStatus(AssistantStatus.LISTENING, "Escuchando orden...")
            },
            onPartialText = { partial ->
                AssistantState.setLastTranscript(partial)
            },
            onCommandRecognized = { command ->
                if (isLiveModeActive && isHandsFreeWakeLive) {
                    // Dijo "Oye Alice <orden>" de corrido -> abre Live y envía la orden al instante
                    voiceManager.pause()
                    liveSessionManager.start(initialPrompt = command, enableAutoIdleClose = true)
                } else {
                    handleClassicOrder(command)
                }
            },
            onIdleRestored = {
                AssistantState.setStatus(AssistantStatus.IDLE, "Esperando \"${prefsManager.getWakeWord()}\"")
            }
        )

        bubbleController = FloatingBubbleController(
            context = this,
            isLiveModeProvider = { isLiveModeActive },
            onBubbleMicClicked = {
                if (isLiveModeActive) {
                    if (liveSessionManager.isRunning()) {
                        liveSessionManager.toggleMute()
                    } else {
                        voiceManager.pause()
                        liveSessionManager.start(enableAutoIdleClose = isHandsFreeWakeLive)
                    }
                } else {
                    ttsManager.stop()
                    voiceManager.triggerCommandListening()
                }
            },
            onChatTextSubmitted = { text ->
                if (isLiveModeActive) {
                    if (!liveSessionManager.isRunning()) {
                        voiceManager.pause()
                        liveSessionManager.start(initialPrompt = text, enableAutoIdleClose = isHandsFreeWakeLive)
                    } else {
                        liveSessionManager.sendText(text)
                    }
                } else {
                    ttsManager.stop()
                    voiceManager.pause()
                    handleClassicOrder(text)
                }
            }
        )

        // Avisar al usuario en voz alta si llega una notificación mientras está en llamada Live
        AssistantNotificationListener.onIncomingNotification = { notif ->
            if (liveSessionManager.isRunning()) {
                liveSessionManager.announceIncomingNotification(notif.appName, notif.title, notif.text)
            }
        }

        observeStateForUi()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        when (intent?.action) {
            ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_TRIGGER_LISTEN -> {
                if (isLiveModeActive) {
                    if (liveSessionManager.isRunning()) {
                        liveSessionManager.toggleMute()
                    } else {
                        voiceManager.pause()
                        liveSessionManager.start(enableAutoIdleClose = isHandsFreeWakeLive)
                    }
                } else {
                    ttsManager.stop()
                    voiceManager.triggerCommandListening()
                }
                return START_STICKY
            }

            ACTION_SUBMIT_TEXT -> {
                val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
                if (text.isNotBlank()) {
                    if (isLiveModeActive) {
                        if (!liveSessionManager.isRunning()) {
                            voiceManager.pause()
                            liveSessionManager.start(initialPrompt = text, enableAutoIdleClose = isHandsFreeWakeLive)
                        } else {
                            liveSessionManager.sendText(text)
                        }
                    } else {
                        ttsManager.stop()
                        voiceManager.pause()
                        handleClassicOrder(text)
                    }
                }
                return START_STICKY
            }
        }

        val resultCode = intent?.getIntExtra(EXTRA_MEDIA_PROJECTION_CODE, Int.MIN_VALUE) ?: Int.MIN_VALUE
        @Suppress("DEPRECATION")
        val projectionData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA, Intent::class.java)
        } else {
            intent?.getParcelableExtra(EXTRA_MEDIA_PROJECTION_DATA)
        }

        hasMediaProjection = (resultCode != Int.MIN_VALUE && projectionData != null)
        isLiveModeActive = prefsManager.isLiveModeEnabled()
        isHandsFreeWakeLive = false
        startAsForeground()

        if (hasMediaProjection && projectionData != null) {
            try {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                val mp = mpm.getMediaProjection(resultCode, projectionData)
                screenCaptureHelper.setMediaProjection(mp)
            } catch (e: Exception) {
                Log.w(TAG, "No se pudo inicializar MediaProjection; se usará AccessibilityService.takeScreenshot()", e)
            }
        }

        AssistantState.setServiceRunning(true)
        bubbleController.showBubble()

        if (isLiveModeActive) {
            // Control manual: al encender el servicio conecta Gemini Live directo sin palabra de activación
            voiceManager.pause()
            liveSessionManager.start(enableAutoIdleClose = false)
        } else {
            // Modo clásico por turnos (manual desde burbuja/notificación, sin bucle de Wake Word)
            liveSessionManager.stop()
            voiceManager.pause()
            AssistantState.setStatus(AssistantStatus.IDLE, "Listo (toca la burbuja para hablar)")
        }

        return START_STICKY
    }

    private fun handleClassicOrder(orderText: String) {
        lifecycleScope.launch {
            orchestrator.processUserCommand(orderText) { spokenText, expectFollowUp ->
                ttsManager.speak(spokenText, expectFollowUp)
            }
        }
    }

    private fun observeStateForUi() {
        lifecycleScope.launch {
            AssistantState.status.collectLatest { status ->
                val detail = AssistantState.statusDetail.value
                bubbleController.updateStatus(status, detail)
                updateNotification(detail)
            }
        }
        lifecycleScope.launch {
            AssistantState.isMuted.collectLatest { muted ->
                bubbleController.updateMuted(muted)
            }
        }
        lifecycleScope.launch {
            AssistantState.messages.collectLatest { messages ->
                bubbleController.updateMessages(messages)
            }
        }
    }

    private fun startAsForeground() {
        val initialText = when {
            isLiveModeActive && isHandsFreeWakeLive -> "Esperando \"${prefsManager.getWakeWord()}\" para abrir Live..."
            isLiveModeActive -> "Conectando llamada en vivo..."
            else -> "Esperando palabra clave..."
        }
        val notification = buildNotification(initialText)
        val fgsTypes = if (hasMediaProjection) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        }
        startForeground(NOTIFICATION_ID, notification, fgsTypes)
    }

    private fun buildNotification(statusText: String): Notification {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val actionIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, VoiceAssistantService::class.java).setAction(ACTION_TRIGGER_LISTEN),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val stopIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, VoiceAssistantService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val primaryActionLabel = if (isLiveModeActive) {
            when {
                !liveSessionManager.isRunning() -> "Abrir Live"
                AssistantState.isMuted.value -> "Activar Mic"
                else -> "Silenciar"
            }
        } else {
            "Escuchar"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (isLiveModeActive) "Alice • Gemini Live" else "Asistente Autónomo Activo")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(openAppIntent)
            .addAction(0, primaryActionLabel, actionIntent)
            .addAction(0, "Detener", stopIntent)
            .build()
    }

    private fun updateNotification(statusText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(statusText))
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Servicio de Asistente de Voz",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Mantiene activa la palabra clave, la llamada en vivo y la burbuja flotante."
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        AssistantNotificationListener.onIncomingNotification = null
        AssistantState.setServiceRunning(false)
        liveSessionManager.destroy()
        voiceManager.destroy()
        ttsManager.shutdown()
        bubbleController.hideAll()
        screenCaptureHelper.release()
        releaseCpuWakeLock()
        super.onDestroy()
    }

    private fun acquireCpuWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoiceAgent::AudioCpuLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo adquirir PARTIAL_WAKE_LOCK", e)
        }
    }

    private fun releaseCpuWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    companion object {
        private const val TAG = "VoiceAssistantService"
        private const val CHANNEL_ID = "voice_agent_service_channel"
        private const val NOTIFICATION_ID = 1001

        const val ACTION_START = "com.personal.voiceagent.ACTION_START"
        const val ACTION_STOP = "com.personal.voiceagent.ACTION_STOP"
        const val ACTION_TRIGGER_LISTEN = "com.personal.voiceagent.ACTION_TRIGGER_LISTEN"
        const val ACTION_SUBMIT_TEXT = "com.personal.voiceagent.ACTION_SUBMIT_TEXT"

        const val EXTRA_TEXT = "extra_text"
        const val EXTRA_MEDIA_PROJECTION_CODE = "extra_mp_code"
        const val EXTRA_MEDIA_PROJECTION_DATA = "extra_mp_data"
    }
}
