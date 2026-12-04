package com.personal.voiceagent.tools

import android.Manifest
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.view.KeyEvent
import androidx.core.content.ContextCompat
import com.personal.voiceagent.service.AssistantNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class ProductivityTools(private val context: Context) {

    private val memoryFile: File
        get() = File(context.filesDir, "alice_memoria.txt")

    fun leerNotificaciones(): JsonObject {
        val listener = AssistantNotificationListener.instance
            ?: return errorJson("Falta activar el Acceso a Notificaciones en la pestaña Sistema.")

        val list = listener.refreshActiveNotifications()
        return buildJsonObject {
            put("ok", true)
            put("total", list.size)
            put("notificaciones", buildJsonArray {
                list.take(12).forEach { n ->
                    add(buildJsonObject {
                        put("app", n.appName)
                        put("remitente", n.title)
                        put("mensaje", n.text.take(220))
                        put("puede_responder", n.replyAction != null)
                    })
                }
            })
        }
    }

    fun responderNotificacion(remitenteOApp: String, textoRespuesta: String): JsonObject {
        val listener = AssistantNotificationListener.instance
            ?: return errorJson("Falta activar el Acceso a Notificaciones en la pestaña Sistema.")

        val ok = listener.replyToNotification(remitenteOApp, textoRespuesta)
        return buildJsonObject {
            put("ok", ok)
            put("destinatario", remitenteOApp)
            put("respuesta", textoRespuesta)
            if (!ok) {
                put("error", "No encontré una notificación activa con respuesta rápida para '$remitenteOApp'.")
            }
        }
    }

    fun crearAlarma(hora: Int, minuto: Int, etiqueta: String): JsonObject {
        return try {
            val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                putExtra(AlarmClock.EXTRA_HOUR, hora.coerceIn(0, 23))
                putExtra(AlarmClock.EXTRA_MINUTES, minuto.coerceIn(0, 59))
                putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta.ifBlank { "Alarma de Alice" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            buildJsonObject {
                put("ok", true)
                put("hora", "%02d:%02d".format(hora.coerceIn(0, 23), minuto.coerceIn(0, 59)))
                put("etiqueta", etiqueta)
            }
        } catch (e: Exception) {
            errorJson("No se pudo crear la alarma: ${e.message}")
        }
    }

    fun crearTemporizador(segundos: Int, etiqueta: String): JsonObject {
        return try {
            val secs = segundos.coerceAtLeast(1)
            val intent = Intent(AlarmClock.ACTION_SET_TIMER).apply {
                putExtra(AlarmClock.EXTRA_LENGTH, secs)
                putExtra(AlarmClock.EXTRA_MESSAGE, etiqueta.ifBlank { "Temporizador de Alice" })
                putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            buildJsonObject {
                put("ok", true)
                put("segundos", secs)
                put("etiqueta", etiqueta)
            }
        } catch (e: Exception) {
            errorJson("No se pudo iniciar el temporizador: ${e.message}")
        }
    }

    fun leerAgendaHoy(): JsonObject {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) {
            return errorJson("Falta el permiso de Calendario. Actívalo en la pestaña Sistema.")
        }

        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
        }
        val endCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
        }

        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            android.content.ContentUris.appendId(this, startCal.timeInMillis)
            android.content.ContentUris.appendId(this, endCal.timeInMillis)
        }.build()

        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        val events = mutableListOf<JsonObject>()

        val cursor = context.contentResolver.query(
            uri,
            arrayOf(
                CalendarContract.Instances.TITLE,
                CalendarContract.Instances.BEGIN,
                CalendarContract.Instances.END,
                CalendarContract.Instances.EVENT_LOCATION
            ),
            null,
            null,
            "${CalendarContract.Instances.BEGIN} ASC"
        )

        cursor?.use {
            while (it.moveToNext() && events.size < 15) {
                val title = it.getString(0) ?: "Sin título"
                val begin = it.getLong(1)
                val end = it.getLong(2)
                val loc = it.getString(3).orEmpty()
                events.add(buildJsonObject {
                    put("titulo", title)
                    put("inicio", timeFmt.format(Date(begin)))
                    put("fin", timeFmt.format(Date(end)))
                    if (loc.isNotBlank()) put("ubicacion", loc)
                })
            }
        }

        return buildJsonObject {
            put("ok", true)
            put("total", events.size)
            put("eventos", buildJsonArray { events.forEach { add(it) } })
        }
    }

    fun crearEventoCalendario(titulo: String, descripcion: String, minutosDesdeAhora: Int, duracionMinutos: Int): JsonObject {
        return try {
            val beginMs = System.currentTimeMillis() + (minutosDesdeAhora.coerceAtLeast(0) * 60_000L)
            val endMs = beginMs + (duracionMinutos.coerceAtLeast(15) * 60_000L)
            val intent = Intent(Intent.ACTION_INSERT).apply {
                data = CalendarContract.Events.CONTENT_URI
                putExtra(CalendarContract.Events.TITLE, titulo.ifBlank { "Evento de Alice" })
                putExtra(CalendarContract.Events.DESCRIPTION, descripcion)
                putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, beginMs)
                putExtra(CalendarContract.EXTRA_EVENT_END_TIME, endMs)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            buildJsonObject {
                put("ok", true)
                put("titulo", titulo)
                put("nota", "Formulario de calendario abierto listo para confirmar o guardar.")
            }
        } catch (e: Exception) {
            errorJson("No se pudo abrir el calendario: ${e.message}")
        }
    }

    fun controlarLinterna(encender: Boolean): JsonObject {
        return try {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val cameraId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return errorJson("Este dispositivo no tiene flash disponible.")
            cm.setTorchMode(cameraId, encender)
            buildJsonObject {
                put("ok", true)
                put("linterna", if (encender) "encendida" else "apagada")
            }
        } catch (e: Exception) {
            errorJson("No se pudo controlar la linterna: ${e.message}")
        }
    }

    fun ajustarVolumen(tipo: String, porcentaje: Int): JsonObject {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val stream = when (tipo.lowercase().trim()) {
                "llamada", "call" -> AudioManager.STREAM_VOICE_CALL
                "alarma", "alarm" -> AudioManager.STREAM_ALARM
                "timbre", "ring", "notificacion" -> AudioManager.STREAM_RING
                else -> AudioManager.STREAM_MUSIC
            }
            val maxVol = am.getStreamMaxVolume(stream)
            val clampedPct = porcentaje.coerceIn(0, 100)
            val target = (maxVol * clampedPct / 100f).toInt().coerceIn(0, maxVol)
            am.setStreamVolume(stream, target, 0)
            buildJsonObject {
                put("ok", true)
                put("tipo", tipo)
                put("porcentaje", clampedPct)
            }
        } catch (e: Exception) {
            errorJson("No se pudo ajustar el volumen: ${e.message}")
        }
    }

    fun activarNoMolestar(activar: Boolean): JsonObject {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (!nm.isNotificationPolicyAccessGranted) {
            return errorJson("Falta permiso de No Molestar. Actívalo en Ajustes > Acceso a No molestar.")
        }
        return try {
            nm.setInterruptionFilter(
                if (activar) NotificationManager.INTERRUPTION_FILTER_PRIORITY
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            buildJsonObject {
                put("ok", true)
                put("no_molestar", activar)
            }
        } catch (e: Exception) {
            errorJson("Error cambiando No Molestar: ${e.message}")
        }
    }

    fun controlMultimedia(accion: String): JsonObject {
        val keyCode = when (accion.lowercase().trim()) {
            "play", "reproducir" -> KeyEvent.KEYCODE_MEDIA_PLAY
            "pause", "pausar" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "toggle", "play_pause" -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
            "siguiente", "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "anterior", "previous", "prev" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> return errorJson("Acción multimedia no reconocida. Usa: play, pause, toggle, siguiente o anterior.")
        }
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            buildJsonObject {
                put("ok", true)
                put("accion", accion)
            }
        } catch (e: Exception) {
            errorJson("Error controlando multimedia: ${e.message}")
        }
    }

    suspend fun leerPortapapeles(): JsonObject = withContext(Dispatchers.Main) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val text = cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
            buildJsonObject {
                put("ok", true)
                put("texto", text.ifEmpty { "(Portapapeles vacío)" })
            }
        } catch (e: Exception) {
            errorJson("No se pudo leer el portapapeles: ${e.message}")
        }
    }

    suspend fun copiarPortapapeles(texto: String): JsonObject = withContext(Dispatchers.Main) {
        try {
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Alice", texto))
            buildJsonObject {
                put("ok", true)
                put("copiado", texto.take(120))
            }
        } catch (e: Exception) {
            errorJson("No se pudo copiar al portapapeles: ${e.message}")
        }
    }

    fun abrirRutaMaps(destino: String): JsonObject {
        return try {
            val uri = Uri.parse("google.navigation:q=${Uri.encode(destino.trim())}")
            val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                setPackage("com.google.android.apps.maps")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            buildJsonObject {
                put("ok", true)
                put("destino", destino)
            }
        } catch (e: Exception) {
            errorJson("No se pudo abrir Google Maps: ${e.message}")
        }
    }

    fun guardarMemoria(nota: String): JsonObject {
        return try {
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date())
            memoryFile.appendText("[$stamp] ${nota.trim()}\n", Charsets.UTF_8)
            buildJsonObject {
                put("ok", true)
                put("nota_guardada", nota.trim())
            }
        } catch (e: Exception) {
            errorJson("Error guardando memoria: ${e.message}")
        }
    }

    fun leerMemoria(): JsonObject {
        return try {
            val content = if (memoryFile.exists()) memoryFile.readText(Charsets.UTF_8).takeLast(6000) else ""
            buildJsonObject {
                put("ok", true)
                put("memoria", content.ifBlank { "Todavía no hay notas guardadas en memoria." })
            }
        } catch (e: Exception) {
            errorJson("Error leyendo memoria: ${e.message}")
        }
    }

    private fun errorJson(msg: String) = buildJsonObject {
        put("ok", false)
        put("error", msg)
    }
}
