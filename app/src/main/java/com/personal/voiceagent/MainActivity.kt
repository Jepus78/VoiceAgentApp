package com.personal.voiceagent

import android.Manifest
import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.personal.voiceagent.data.AssistantState
import com.personal.voiceagent.data.AssistantStatus
import com.personal.voiceagent.data.ChatMessage
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.service.AssistantAccessibilityService
import com.personal.voiceagent.service.AssistantNotificationListener
import com.personal.voiceagent.service.VoiceAssistantService
import com.personal.voiceagent.ui.AppColors
import com.personal.voiceagent.ui.AssistantTab
import com.personal.voiceagent.ui.Flip3DTabBar
import com.personal.voiceagent.ui.VoiceAgentTheme
import com.personal.voiceagent.voice.TtsManager

class MainActivity : ComponentActivity() {

    private lateinit var prefsManager: SecurePrefsManager
    private var previewTts: TtsManager? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefsManager = SecurePrefsManager(this)
        previewTts = TtsManager(this)

        setContent {
            VoiceAgentTheme {
                VozPantallaApp(
                    prefsManager = prefsManager,
                    onTestTts = {
                        previewTts?.speak(
                            "Hola, soy Alice. Tu asistente de voz en español está listo para actuar."
                        )
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        previewTts?.shutdown()
        previewTts = null
        super.onDestroy()
    }
}

@Composable
private fun VozPantallaApp(
    prefsManager: SecurePrefsManager,
    onTestTts: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by remember { mutableStateOf(AssistantTab.LIVE) }
    var apiKey by remember { mutableStateOf(prefsManager.getApiKey()) }
    var showApiKey by remember { mutableStateOf(false) }
    var wakeWord by remember { mutableStateOf(prefsManager.getWakeWord()) }
    var liveModeEnabled by remember { mutableStateOf(prefsManager.isLiveModeEnabled()) }
    var handsFreeWakeLive by remember { mutableStateOf(prefsManager.isHandsFreeWakeLiveEnabled()) }
    var selectedVoice by remember { mutableStateOf(prefsManager.getLiveVoice()) }
    var customVoiceId by remember { mutableStateOf(prefsManager.getCustomVoiceId()) }
    var pcTailscaleIp by remember { mutableStateOf(prefsManager.getPcTailscaleIp()) }
    var pcTransferToken by remember { mutableStateOf(prefsManager.getPcTransferToken()) }

    val isServiceRunning by AssistantState.isServiceRunning.collectAsState()
    val status by AssistantState.status.collectAsState()
    val statusDetail by AssistantState.statusDetail.collectAsState()
    val isMuted by AssistantState.isMuted.collectAsState()
    val messages by AssistantState.messages.collectAsState()

    var hasMicPermission by remember { mutableStateOf(checkMicPermission(context)) }
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasAccessibilityPermission by remember { mutableStateOf(AssistantAccessibilityService.isConnected()) }
    var hasAllFilesPermission by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var hasPhonePermission by remember { mutableStateOf(checkPhonePermission(context)) }
    var hasNotifAccess by remember { mutableStateOf(AssistantNotificationListener.isConnected()) }
    var hasCalendarPermission by remember { mutableStateOf(checkCalendarPermission(context)) }
    var hasBatteryUnrestricted by remember { mutableStateOf(checkBatteryUnrestricted(context)) }
    var hasScreenRecordReady by remember { mutableStateOf(false) }

    fun refreshPermissions() {
        hasMicPermission = checkMicPermission(context)
        hasOverlayPermission = Settings.canDrawOverlays(context)
        hasAccessibilityPermission = AssistantAccessibilityService.isConnected()
        hasAllFilesPermission = Environment.isExternalStorageManager()
        hasPhonePermission = checkPhonePermission(context)
        hasNotifAccess = AssistantNotificationListener.isConnected()
        hasCalendarPermission = checkCalendarPermission(context)
        hasBatteryUnrestricted = checkBatteryUnrestricted(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runtimePermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshPermissions()
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            hasScreenRecordReady = true
            val startIntent = Intent(context, VoiceAssistantService::class.java).apply {
                action = VoiceAssistantService.ACTION_START
                putExtra(VoiceAssistantService.EXTRA_MEDIA_PROJECTION_CODE, result.resultCode)
                putExtra(VoiceAssistantService.EXTRA_MEDIA_PROJECTION_DATA, result.data)
            }
            ContextCompat.startForegroundService(context, startIntent)
            Toast.makeText(context, "Grabación de pantalla habilitada para esta sesión", Toast.LENGTH_SHORT).show()
        }
    }

    fun toggleService() {
        if (isServiceRunning) {
            val stopIntent = Intent(context, VoiceAssistantService::class.java)
                .setAction(VoiceAssistantService.ACTION_STOP)
            context.startService(stopIntent)
        } else {
            if (!hasMicPermission) {
                Toast.makeText(context, "Activa primero el permiso de Micrófono en la pestaña Sistema.", Toast.LENGTH_LONG).show()
                selectedTab = AssistantTab.PERMISSIONS
                return
            }
            if (!hasOverlayPermission) {
                Toast.makeText(context, "Activa primero la Burbuja flotante en la pestaña Sistema.", Toast.LENGTH_LONG).show()
                selectedTab = AssistantTab.PERMISSIONS
                return
            }
            prefsManager.saveApiKey(apiKey)
            prefsManager.saveWakeWord(wakeWord)
            prefsManager.saveLiveModeEnabled(liveModeEnabled)
            prefsManager.saveHandsFreeWakeLiveEnabled(handsFreeWakeLive)
            prefsManager.saveLiveVoice(selectedVoice)
            prefsManager.saveCustomVoiceId(customVoiceId)
            val startIntent = Intent(context, VoiceAssistantService::class.java)
                .setAction(VoiceAssistantService.ACTION_START)
            ContextCompat.startForegroundService(context, startIntent)
        }
    }

    fun toggleMuteOrListen() {
        if (!isServiceRunning) {
            toggleService()
            return
        }
        val intent = Intent(context, VoiceAssistantService::class.java)
            .setAction(VoiceAssistantService.ACTION_TRIGGER_LISTEN)
        context.startService(intent)
    }

    Scaffold(
        containerColor = AppColors.Surface,
        topBar = {
            VozPantallaTopBar(
                isServiceRunning = isServiceRunning,
                liveModeEnabled = liveModeEnabled,
                selectedVoice = selectedVoice
            )
        },
        bottomBar = {
            Flip3DTabBar(
                selectedTab = selectedTab,
                onTabSelected = { selectedTab = it }
            )
        }
    ) { innerPadding ->
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(150)) },
            label = "tab_content",
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) { tab ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                when (tab) {
                    AssistantTab.LIVE -> LiveHudSection(
                        isServiceRunning = isServiceRunning,
                        liveModeEnabled = liveModeEnabled,
                        status = status,
                        statusDetail = statusDetail,
                        isMuted = isMuted,
                        selectedVoice = selectedVoice,
                        messages = messages,
                        hasAccessibilityPermission = hasAccessibilityPermission,
                        onToggleService = { toggleService() },
                        onToggleMic = { toggleMuteOrListen() }
                    )

                    AssistantTab.API -> ApiConfigSection(
                        apiKey = apiKey,
                        onApiKeyChange = { apiKey = it },
                        showApiKey = showApiKey,
                        onToggleShowApiKey = { showApiKey = !showApiKey },
                        liveModeEnabled = liveModeEnabled,
                        onLiveModeChange = {
                            liveModeEnabled = it
                            prefsManager.saveLiveModeEnabled(it)
                        },
                        onSave = {
                            prefsManager.saveApiKey(apiKey)
                            prefsManager.saveLiveModeEnabled(liveModeEnabled)
                            prefsManager.saveHandsFreeWakeLiveEnabled(handsFreeWakeLive)
                            Toast.makeText(context, "Clave guardada de forma cifrada", Toast.LENGTH_SHORT).show()
                        },
                        pcTailscaleIp = pcTailscaleIp,
                        onPcTailscaleIpChange = { pcTailscaleIp = it },
                        pcTransferToken = pcTransferToken,
                        onPcTransferTokenChange = { pcTransferToken = it },
                        onSavePcBridge = {
                            prefsManager.savePcTailscaleIp(pcTailscaleIp)
                            prefsManager.savePcTransferToken(pcTransferToken)
                            Toast.makeText(context, "Puente PC Tailscale guardado", Toast.LENGTH_SHORT).show()
                        }
                    )

                    AssistantTab.VOICE -> VoiceConfigSection(
                        selectedVoice = selectedVoice,
                        handsFreeWakeLive = handsFreeWakeLive,
                        onHandsFreeWakeLiveChange = {
                            handsFreeWakeLive = it
                            prefsManager.saveHandsFreeWakeLiveEnabled(it)
                        },
                        onSelectVoice = { voice ->
                            selectedVoice = voice
                            prefsManager.saveLiveVoice(voice)
                        },
                        customVoiceId = customVoiceId,
                        onCustomVoiceIdChange = { customVoiceId = it },
                        wakeWord = wakeWord,
                        onWakeWordChange = { wakeWord = it },
                        onSaveVoicePrefs = {
                            prefsManager.saveLiveVoice(selectedVoice)
                            prefsManager.saveCustomVoiceId(customVoiceId)
                            prefsManager.saveWakeWord(wakeWord)
                            Toast.makeText(context, "Preferencias de voz guardadas", Toast.LENGTH_SHORT).show()
                        },
                        onTestTts = onTestTts
                    )

                    AssistantTab.PERMISSIONS -> PermissionsAndToolsSection(
                        hasMic = hasMicPermission,
                        hasOverlay = hasOverlayPermission,
                        hasAccessibility = hasAccessibilityPermission,
                        hasAllFiles = hasAllFilesPermission,
                        hasPhone = hasPhonePermission,
                        hasNotifAccess = hasNotifAccess,
                        hasCalendar = hasCalendarPermission,
                        hasBatteryUnrestricted = hasBatteryUnrestricted,
                        hasScreenRecord = hasScreenRecordReady,
                        onRequestMic = {
                            val perms = buildList {
                                add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }.toTypedArray()
                            runtimePermLauncher.launch(perms)
                        },
                        onRequestOverlay = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        },
                        onRequestAccessibility = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onRequestAllFiles = {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                )
                            )
                        },
                        onRequestPhone = {
                            runtimePermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.CALL_PHONE,
                                    Manifest.permission.ANSWER_PHONE_CALLS,
                                    Manifest.permission.READ_PHONE_STATE,
                                    Manifest.permission.READ_CONTACTS
                                )
                            )
                        },
                        onRequestNotifAccess = {
                            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                        },
                        onRequestCalendar = {
                            runtimePermLauncher.launch(
                                arrayOf(
                                    Manifest.permission.READ_CALENDAR,
                                    Manifest.permission.WRITE_CALENDAR
                                )
                            )
                        },
                        onRequestBattery = {
                            val intent = Intent(
                                Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:${context.packageName}")
                            )
                            context.startActivity(intent)
                        },
                        onRequestScreenRecord = {
                            val mpm = context.getSystemService(android.content.Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                            mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                        }
                    )
                }

                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun VozPantallaTopBar(
    isServiceRunning: Boolean,
    liveModeEnabled: Boolean,
    selectedVoice: String
) {
    Surface(
        color = AppColors.Surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(AppColors.Primary),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.CastConnected,
                            contentDescription = null,
                            tint = AppColors.OnPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(
                            text = "Alice · VozPantalla",
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold,
                            color = AppColors.OnSurface
                        )
                        Text(
                            text = if (liveModeEnabled) "Gemini Live · Voz $selectedVoice" else "Flash-Lite · Por turnos",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = AppColors.OnSurfaceVariant
                        )
                    }
                }

                // Badge de estado en vivo
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(
                            if (isServiceRunning) AppColors.SecondaryContainer else AppColors.SurfaceContainer
                        )
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                if (isServiceRunning) AppColors.Secondary else AppColors.Outline
                            )
                    )
                    Text(
                        text = if (isServiceRunning) "En vivo" else "En pausa",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = if (isServiceRunning) AppColors.OnSecondaryContainer else AppColors.OnSurfaceVariant
                    )
                }
            }
            HorizontalDivider(color = AppColors.OutlineVariant.copy(alpha = 0.7f))
        }
    }
}

@Composable
private fun LiveHudSection(
    isServiceRunning: Boolean,
    liveModeEnabled: Boolean,
    status: AssistantStatus,
    statusDetail: String,
    isMuted: Boolean,
    selectedVoice: String,
    messages: List<ChatMessage>,
    hasAccessibilityPermission: Boolean,
    onToggleService: () -> Unit,
    onToggleMic: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "wave")
    val pulseA by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(450), RepeatMode.Reverse),
        label = "pulseA"
    )
    val pulseB by infiniteTransition.animateFloat(
        initialValue = 0.9f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(520), RepeatMode.Reverse),
        label = "pulseB"
    )

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.SurfaceContainerLowest),
        border = BorderStroke(1.dp, AppColors.OutlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Visor oscuro tipo HUD (igual a asistente_en_vivo_y_ajustes.html)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(AppColors.InverseSurface)
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Smartphone,
                            contentDescription = null,
                            tint = AppColors.InversePrimary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = if (isServiceRunning) "Control de pantalla · Activo" else "Control de pantalla · Listo",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.InverseOnSurface
                        )
                    }
                    Text(
                        text = status.displayName,
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = AppColors.InversePrimary
                    )
                }

                // Tarjeta interna de telemetría rápida
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(AppColors.SurfaceContainerLow)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Resumen del agente",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = AppColors.OnSurface
                        )
                        Text(
                            text = if (hasAccessibilityPermission) "Accesibilidad OK" else "Falta Accesibilidad",
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (hasAccessibilityPermission) AppColors.Secondary else AppColors.Primary
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        MetricMiniCard(
                            label = "Modo activo",
                            value = if (liveModeEnabled) "Live Audio" else "Flash-Lite",
                            modifier = Modifier.weight(1f)
                        )
                        MetricMiniCard(
                            label = "Herramientas",
                            value = "42 activas",
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // Barra de voz HUD + subtítulo vivo
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val isAnimating = isServiceRunning && status != AssistantStatus.IDLE && !isMuted
                        val heights = if (isAnimating) {
                            listOf(10f + 12f * pulseA, 16f + 10f * pulseB, 12f + 12f * pulseA, 8f + 10f * pulseB)
                        } else {
                            listOf(8f, 14f, 10f, 6f)
                        }
                        heights.forEach { h ->
                            Box(
                                modifier = Modifier
                                    .width(4.dp)
                                    .height(h.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(AppColors.InversePrimary)
                            )
                        }
                    }

                    val lastMsg = messages.lastOrNull()?.text
                    Text(
                        text = lastMsg ?: "\"$statusDetail — Voz $selectedVoice lista para ayudarte.\"",
                        fontSize = 13.sp,
                        color = AppColors.InverseOnSurface,
                        lineHeight = 18.sp
                    )
                }
            }

            // Botones principales del HUD
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onToggleService,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isServiceRunning) AppColors.Primary else AppColors.PrimaryContainer,
                        contentColor = AppColors.OnPrimary
                    ),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = if (isServiceRunning) Icons.Default.PauseCircle else Icons.Default.PlayCircle,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (isServiceRunning) "Detener transmisión" else "Iniciar llamada en vivo",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Surface(
                    onClick = onToggleMic,
                    shape = CircleShape,
                    color = if (isMuted) AppColors.ErrorContainer else AppColors.SecondaryContainer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isMuted) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = "Micrófono",
                            tint = if (isMuted) AppColors.OnErrorContainer else AppColors.OnSecondaryContainer,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }
        }
    }

    // Actividad reciente (historial de conversación)
    if (messages.isNotEmpty()) {
        EditorialCard(
            icon = Icons.Default.GraphicEq,
            title = "Conversación reciente",
            subtitle = "Últimos mensajes intercambiados"
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                messages.takeLast(5).forEach { msg ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (msg.isUser) AppColors.SurfaceVariant.copy(alpha = 0.55f)
                                else AppColors.SurfaceContainerLow
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = if (msg.isUser) "Tú: ${msg.text}" else "Alice: ${msg.text}",
                            fontSize = 13.sp,
                            color = AppColors.OnSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ApiConfigSection(
    apiKey: String,
    onApiKeyChange: (String) -> Unit,
    showApiKey: Boolean,
    onToggleShowApiKey: () -> Unit,
    liveModeEnabled: Boolean,
    onLiveModeChange: (Boolean) -> Unit,
    onSave: () -> Unit,
    pcTailscaleIp: String,
    onPcTailscaleIpChange: (String) -> Unit,
    pcTransferToken: String,
    onPcTransferTokenChange: (String) -> Unit,
    onSavePcBridge: () -> Unit
) {
    EditorialCard(
        icon = Icons.Default.Key,
        title = "Clave API del usuario",
        subtitle = "Usa tu clave de Google AI Studio",
        badgeText = if (apiKey.isNotBlank()) "Conectada" else "Sin clave",
        badgePositive = apiKey.isNotBlank()
    ) {
        // Pills de motor
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ModePill(
                label = "Gemini Live (Voz)",
                selected = liveModeEnabled,
                onClick = { onLiveModeChange(true) }
            )
            ModePill(
                label = "Flash-Lite (Turnos)",
                selected = !liveModeEnabled,
                onClick = { onLiveModeChange(false) }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = apiKey,
                onValueChange = onApiKeyChange,
                label = { Text("Clave secreta") },
                singleLine = true,
                leadingIcon = {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = AppColors.Outline)
                },
                visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = AppColors.Primary,
                    unfocusedBorderColor = AppColors.OutlineVariant,
                    focusedContainerColor = AppColors.SurfaceContainerLow,
                    unfocusedContainerColor = AppColors.SurfaceContainerLow
                ),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.weight(1f)
            )

            Surface(
                onClick = onToggleShowApiKey,
                shape = CircleShape,
                color = AppColors.SurfaceContainer,
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = if (showApiKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = "Mostrar clave",
                        tint = AppColors.OnSurfaceVariant
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Cifrada en almacenamiento local",
                fontSize = 11.sp,
                color = AppColors.OnSurfaceVariant
            )
            Button(
                onClick = onSave,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Primary)
            ) {
                Text("Guardar clave", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }

    EditorialCard(
        icon = Icons.Default.Computer,
        title = "Puente PC (Tailscale → D:\\)",
        subtitle = "Envía archivos pesados por voz directo a D:\\RecibidosAlice",
        badgeText = if (pcTailscaleIp.isNotBlank()) "Listo" else "Opcional",
        badgePositive = pcTailscaleIp.isNotBlank()
    ) {
        OutlinedTextField(
            value = pcTailscaleIp,
            onValueChange = onPcTailscaleIpChange,
            label = { Text("IP Tailscale de tu PC") },
            placeholder = { Text("100.x.y.z") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = pcTransferToken,
            onValueChange = onPcTransferTokenChange,
            label = { Text("Token secreto (igual a receptor_pc.py)") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        )
        Button(
            onClick = onSavePcBridge,
            shape = RoundedCornerShape(999.dp),
            colors = ButtonDefaults.buttonColors(containerColor = AppColors.Secondary),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Guardar conexión PC", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun VoiceConfigSection(
    selectedVoice: String,
    handsFreeWakeLive: Boolean,
    onHandsFreeWakeLiveChange: (Boolean) -> Unit,
    onSelectVoice: (String) -> Unit,
    customVoiceId: String,
    onCustomVoiceIdChange: (String) -> Unit,
    wakeWord: String,
    onWakeWordChange: (String) -> Unit,
    onSaveVoicePrefs: () -> Unit,
    onTestTts: () -> Unit
) {
    EditorialCard(
        icon = Icons.Default.GraphicEq,
        title = "Opciones de voz",
        subtitle = "Elige una voz HD o guarda tu voz personal",
        trailingAction = {
            Surface(
                onClick = onTestTts,
                shape = RoundedCornerShape(999.dp),
                color = AppColors.SurfaceContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp), tint = AppColors.OnSurface)
                    Text("Probar", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = AppColors.OnSurface)
                }
            }
        }
    ) {
        // Grilla 2 columnas de voces (estilo tarjetas Clara / Mateo)
        val pairs = SecurePrefsManager.LIVE_VOICES.chunked(2)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            pairs.forEach { rowVoices ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rowVoices.forEach { (voiceName, desc) ->
                        val isSelected = selectedVoice == voiceName
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(
                                    if (isSelected) AppColors.SurfaceVariant else AppColors.SurfaceContainerLow
                                )
                                .clickable { onSelectVoice(voiceName) }
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = voiceName,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) AppColors.Primary else AppColors.OnSurface
                            )
                            Text(
                                text = desc,
                                fontSize = 11.sp,
                                color = AppColors.OnSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Caja de integración de voz personal
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(AppColors.SurfaceContainerLow)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = AppColors.Secondary)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Integrar voz personal",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = AppColors.OnSurface
                    )
                    Text(
                        text = "Pega tu voice_... ID de Google AI Studio (Voice Design / Replication)",
                        fontSize = 11.sp,
                        color = AppColors.OnSurfaceVariant
                    )
                }
            }

            OutlinedTextField(
                value = customVoiceId,
                onValueChange = onCustomVoiceIdChange,
                label = { Text("Custom Voice ID (opcional)") },
                placeholder = { Text("voice_...") },
                singleLine = true,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Text(
                text = "Activación manual: enciende o apaga Alice desde la pestaña En Vivo o desde la burbuja flotante.",
                fontSize = 11.sp,
                color = AppColors.OnSurfaceVariant
            )

            Button(
                onClick = onSaveVoicePrefs,
                shape = RoundedCornerShape(999.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AppColors.Secondary),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Guardar perfil de voz", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun PermissionsAndToolsSection(
    hasMic: Boolean,
    hasOverlay: Boolean,
    hasAccessibility: Boolean,
    hasAllFiles: Boolean,
    hasPhone: Boolean,
    hasNotifAccess: Boolean,
    hasCalendar: Boolean,
    hasBatteryUnrestricted: Boolean,
    hasScreenRecord: Boolean,
    onRequestMic: () -> Unit,
    onRequestOverlay: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onRequestAllFiles: () -> Unit,
    onRequestPhone: () -> Unit,
    onRequestNotifAccess: () -> Unit,
    onRequestCalendar: () -> Unit,
    onRequestBattery: () -> Unit,
    onRequestScreenRecord: () -> Unit
) {
    EditorialCard(
        icon = Icons.Default.VerifiedUser,
        title = "Permisos del sistema",
        subtitle = "Controla qué puede ver, tocar y escuchar Alice"
    ) {
        PermissionSwitchRow(
            icon = Icons.Default.Mic,
            title = "Micrófono y notificaciones",
            description = "Escucha tu voz en segundo plano",
            checked = hasMic,
            onClick = onRequestMic
        )
        PermissionSwitchRow(
            icon = Icons.Default.Layers,
            title = "Burbuja flotante",
            description = "Muestra controles sobre otras apps",
            checked = hasOverlay,
            onClick = onRequestOverlay
        )
        PermissionSwitchRow(
            icon = Icons.Default.AccessibilityNew,
            title = "Servicio de Accesibilidad",
            description = "Captura pantalla, toca, desliza y navega",
            checked = hasAccessibility,
            onClick = onRequestAccessibility
        )
        PermissionSwitchRow(
            icon = Icons.Default.Folder,
            title = "Acceso a todos los archivos",
            description = "Crea PDF, Word, Excel, ZIP y gestiona archivos",
            checked = hasAllFiles,
            onClick = onRequestAllFiles
        )
        PermissionSwitchRow(
            icon = Icons.Default.Call,
            title = "Teléfono y Contactos",
            description = "Marca, contesta llamadas y busca contactos",
            checked = hasPhone,
            onClick = onRequestPhone
        )
        PermissionSwitchRow(
            icon = Icons.Default.NotificationsActive,
            title = "Acceso a Notificaciones",
            description = "Te avisa mensajes entrantes y responde si confirmas",
            checked = hasNotifAccess,
            onClick = onRequestNotifAccess
        )
        PermissionSwitchRow(
            icon = Icons.Default.CalendarMonth,
            title = "Calendario",
            description = "Lee tu agenda de hoy y crea eventos",
            checked = hasCalendar,
            onClick = onRequestCalendar
        )
        PermissionSwitchRow(
            icon = Icons.Default.BatteryChargingFull,
            title = "Batería sin restricciones",
            description = "Evita que Android apague Accesibilidad y Oye Alice",
            checked = hasBatteryUnrestricted,
            onClick = onRequestBattery
        )
        PermissionSwitchRow(
            icon = Icons.Default.Videocam,
            title = "Grabación de pantalla (5s MP4)",
            description = "Habilita MediaProjection para grabar pantalla y enviar videos",
            checked = hasScreenRecord,
            onClick = onRequestScreenRecord
        )
    }

    EditorialCard(
        icon = Icons.Default.Tune,
        title = "Capacidades activas",
        subtitle = "42 herramientas nativas listas para el agente"
    ) {
        val items = listOf(
            "Pantalla y UI" to "capturar_pantalla, tocar, deslizar, escribir, atrás/inicio",
            "Documentos reales" to "PDF, Word (.docx), Excel (.xlsx) y ZIP",
            "Archivos y Apps" to "listar, leer, escribir, borrar y abrir cualquier app",
            "Llamadas y Audios" to "llamar, contestar/colgar y enviar notas de audio por WhatsApp",
            "Productividad y Hardware" to "notificaciones, alarmas, agenda, linterna, volumen, música, Maps y memoria"
        )
        items.forEachIndexed { idx, (label, value) ->
            if (idx > 0) HorizontalDivider(color = AppColors.OutlineVariant.copy(alpha = 0.5f))
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AppColors.OnSurface)
                Text(value, fontSize = 12.sp, color = AppColors.OnSurfaceVariant)
            }
        }
    }
}

@Composable
private fun EditorialCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgePositive: Boolean = true,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = AppColors.SurfaceContainerLowest),
        border = BorderStroke(1.dp, AppColors.OutlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(icon, contentDescription = null, tint = AppColors.Primary, modifier = Modifier.size(22.dp))
                    Column {
                        Text(title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = AppColors.OnSurface)
                        Text(subtitle, fontSize = 12.sp, color = AppColors.OnSurfaceVariant)
                    }
                }
                if (badgeText != null) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(
                                if (badgePositive) AppColors.SecondaryContainer else AppColors.ErrorContainer
                            )
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = badgeText,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (badgePositive) AppColors.OnSecondaryContainer else AppColors.OnErrorContainer
                        )
                    }
                }
                trailingAction?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun MetricMiniCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(AppColors.SurfaceContainerLowest)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, fontSize = 11.sp, color = AppColors.OnSurfaceVariant)
        Text(value, fontSize = 13.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, color = AppColors.OnSurface)
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        color = if (selected) AppColors.Primary else AppColors.SurfaceContainer
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) AppColors.OnPrimary else AppColors.OnSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
        )
    }
}

@Composable
private fun PermissionSwitchRow(
    icon: ImageVector,
    title: String,
    description: String,
    checked: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (checked) AppColors.Secondary else AppColors.Outline,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = AppColors.OnSurface)
            Text(description, fontSize = 12.sp, color = AppColors.OnSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = { onClick() },
            colors = SwitchDefaults.colors(
                checkedThumbColor = AppColors.OnSecondary,
                checkedTrackColor = AppColors.Secondary,
                uncheckedThumbColor = AppColors.SurfaceContainerLowest,
                uncheckedTrackColor = AppColors.SurfaceContainerHighest
            )
        )
    }
}

private fun checkMicPermission(context: android.content.Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO
    ) == PackageManager.PERMISSION_GRANTED
}

private fun checkPhonePermission(context: android.content.Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.CALL_PHONE
    ) == PackageManager.PERMISSION_GRANTED &&
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
}

private fun checkCalendarPermission(context: android.content.Context): Boolean {
    return ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CALENDAR
    ) == PackageManager.PERMISSION_GRANTED
}

private fun checkBatteryUnrestricted(context: android.content.Context): Boolean {
    val pm = context.getSystemService(android.content.Context.POWER_SERVICE) as PowerManager
    return pm.isIgnoringBatteryOptimizations(context.packageName)
}
