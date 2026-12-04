package com.personal.voiceagent.tools

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.service.AssistantAccessibilityService
import com.personal.voiceagent.service.ReminderReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

class MediaAndShareTools(private val context: Context) {

    private val prefsManager = SecurePrefsManager(context.applicationContext)
    private val uploadClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(0, TimeUnit.MILLISECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun resolveFile(ruta: String): File {
        val cleaned = ruta.trim()
        val root = Environment.getExternalStorageDirectory()
        val candidate = File(cleaned)
        return if (candidate.isAbsolute) candidate else File(root, cleaned)
    }

    private fun guessMimeType(file: File): String {
        val ext = file.extension.lowercase()
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "mp4", "mkv", "mov" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "pdf" -> "application/pdf"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "zip" -> "application/zip"
            "txt", "md", "csv" -> "text/plain"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
        }
    }

    suspend fun enviarArchivoWhatsapp(ruta: String, destinatario: String, mensaje: String): JsonObject {
        val shortcut = ruta.lowercase().trim()
        val resolvedRuta = when {
            shortcut in listOf("ultima_foto", "ultima foto", "foto_reciente", "ultima_imagen") -> {
                obtenerUltimoArchivoMedia("foto")["ruta"]?.toString()?.trim('"').orEmpty()
            }
            shortcut in listOf("ultimo_video", "ultimo video", "video_reciente") -> {
                obtenerUltimoArchivoMedia("video")["ruta"]?.toString()?.trim('"').orEmpty()
            }
            shortcut in listOf("ultima_captura", "ultima captura", "ultimo_screenshot") -> {
                obtenerUltimoArchivoMedia("captura")["ruta"]?.toString()?.trim('"').orEmpty()
            }
            else -> ruta
        }
        val file = resolveFile(resolvedRuta)
        if (!file.exists() || !file.isFile) {
            return errorJson("No se encontró el archivo: ${file.absolutePath}")
        }
        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
            val mime = guessMimeType(file)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = mime
                setPackage("com.whatsapp")
                putExtra(Intent.EXTRA_STREAM, uri)
                if (mensaje.isNotBlank()) {
                    putExtra(Intent.EXTRA_TEXT, mensaje.trim())
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(shareIntent)
            val a11y = AssistantAccessibilityService.instance
            val autoSent = if (a11y != null && destinatario.isNotBlank()) {
                a11y.completeWhatsappShareToContact(destinatario)
            } else {
                false
            }

            buildJsonObject {
                put("ok", true)
                put("enviado_automaticamente", autoSent)
                put("archivo", file.name)
                put("mime", mime)
                put("destinatario", destinatario)
                if (!autoSent) {
                    put("nota", "WhatsApp quedó abierto con el archivo; si faltó confirmar, toca a '$destinatario' y Enviar.")
                }
            }
        } catch (e: Exception) {
            errorJson("No se pudo abrir WhatsApp para compartir el archivo: ${e.message}")
        }
    }

    @Suppress("DEPRECATION")
    fun obtenerUltimoArchivoMedia(tipo: String): JsonObject {
        val kind = tipo.lowercase().trim()
        val isVideo = kind == "video" || kind == "videos"
        val onlyScreenshots = kind == "captura" || kind == "screenshot" || kind == "pantallazo"

        val collectionUri = if (isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }

        val projection = arrayOf(
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE
        )
        val selection = if (onlyScreenshots) "${MediaStore.MediaColumns.DATA} LIKE ?" else null
        val selectionArgs = if (onlyScreenshots) arrayOf("%Screenshot%") else null

        return try {
            val cursor = context.contentResolver.query(
                collectionUri,
                projection,
                selection,
                selectionArgs,
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )
            cursor?.use {
                if (it.moveToFirst()) {
                    val path = it.getString(0).orEmpty()
                    val name = it.getString(1).orEmpty()
                    val size = it.getLong(2)
                    return buildJsonObject {
                        put("ok", true)
                        put("tipo", tipo)
                        put("ruta", path)
                        put("nombre", name)
                        put("bytes", size)
                    }
                }
            }
            errorJson("No se encontró ningún archivo reciente de tipo '$tipo' en la galería.")
        } catch (e: Exception) {
            errorJson("Error consultando galería: ${e.message}")
        }
    }

    fun enviarCorreo(para: String, asunto: String, cuerpo: String, rutaAdjunto: String): JsonObject {
        return try {
            val hasAttachment = rutaAdjunto.isNotBlank()
            val intent = Intent(Intent.ACTION_SEND).apply {
                if (para.isNotBlank()) {
                    putExtra(Intent.EXTRA_EMAIL, arrayOf(para.trim()))
                }
                putExtra(Intent.EXTRA_SUBJECT, asunto.trim())
                putExtra(Intent.EXTRA_TEXT, cuerpo.trim())
                if (hasAttachment) {
                    val file = resolveFile(rutaAdjunto)
                    if (!file.exists() || !file.isFile) {
                        return errorJson("No existe el archivo adjunto: ${file.absolutePath}")
                    }
                    val uri = FileProvider.getUriForFile(
                        context,
                        "${context.packageName}.fileprovider",
                        file
                    )
                    type = guessMimeType(file)
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                } else {
                    type = "message/rfc822"
                }
                setPackage("com.google.android.gm")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                intent.setPackage(null)
                context.startActivity(Intent.createChooser(intent, "Enviar correo").apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
            }
            buildJsonObject {
                put("ok", true)
                put("para", para)
                put("asunto", asunto)
                put("con_adjunto", hasAttachment)
                put("nota", "Borrador abierto en Gmail listo para revisar y enviar.")
            }
        } catch (e: Exception) {
            errorJson("No se pudo abrir el correo: ${e.message}")
        }
    }

    fun programarRecordatorio(minutos: Int, mensaje: String): JsonObject {
        val mins = minutos.coerceAtLeast(1)
        val cleanMsg = mensaje.trim().ifBlank { "Recordatorio de Alice" }
        return try {
            val triggerAtMs = System.currentTimeMillis() + (mins * 60_000L)
            val intent = Intent(context, ReminderReceiver::class.java).apply {
                putExtra(ReminderReceiver.EXTRA_MESSAGE, cleanMsg)
            }
            val requestCode = (System.currentTimeMillis() % Int.MAX_VALUE).toInt()
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)

            buildJsonObject {
                put("ok", true)
                put("minutos", mins)
                put("mensaje", cleanMsg)
            }
        } catch (e: Exception) {
            errorJson("No se pudo programar el recordatorio: ${e.message}")
        }
    }

    suspend fun enviarAlPc(ruta: String, subcarpeta: String = ""): JsonObject = withContext(Dispatchers.IO) {
        val rawHost = prefsManager.getPcTailscaleIp()
        if (rawHost.isBlank()) {
            return@withContext errorJson("Falta configurar la IP de Tailscale de tu PC en la pestaña API.")
        }
        val file = resolveFile(ruta)
        if (!file.exists() || !file.isFile) {
            return@withContext errorJson("No se encontró el archivo a enviar: ${file.absolutePath}")
        }

        val hostWithPort = if (rawHost.contains(":")) rawHost else "$rawHost:8787"
        val cleanHost = hostWithPort.removePrefix("http://").removePrefix("https://").trimEnd('/')
        val url = "http://$cleanHost/upload"
        val token = prefsManager.getPcTransferToken()

        return@withContext try {
            val encodedName = URLEncoder.encode(file.name, "UTF-8")
            val encodedSub = URLEncoder.encode(subcarpeta.trim(), "UTF-8")
            val req = Request.Builder()
                .url(url)
                .addHeader("X-Token", token)
                .addHeader("X-Filename", encodedName)
                .addHeader("X-Subfolder", encodedSub)
                .post(file.asRequestBody("application/octet-stream".toMediaType()))
                .build()

            uploadClient.newCall(req).execute().use { resp ->
                val reply = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@use errorJson("El PC rechazó el envío (${resp.code}): $reply")
                }
                buildJsonObject {
                    put("ok", true)
                    put("archivo", file.name)
                    put("bytes", file.length())
                    put("destino_pc", reply.ifBlank { "D:\\RecibidosAlice\\${file.name}" })
                }
            }
        } catch (e: Exception) {
            errorJson("No se pudo conectar al PC ($url). Verifica que Tailscale esté activo y receptor_pc.py esté corriendo: ${e.message}")
        }
    }

    private fun errorJson(msg: String) = buildJsonObject {
        put("ok", false)
        put("error", msg)
    }
}
