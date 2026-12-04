package com.personal.voiceagent.tools

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telecom.TelecomManager
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.service.AssistantAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.FileOutputStream
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

class PhoneCallTools(
    private val context: Context,
    private val prefsManager: SecurePrefsManager
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    @SuppressLint("MissingPermission")
    suspend fun llamarContacto(nombreONumero: String, recado: String): JsonObject {
        if (!hasPermission(Manifest.permission.CALL_PHONE)) {
            return errorJson("Falta el permiso de Teléfono (CALL_PHONE). Actívalo en la pestaña Sistema.")
        }

        val resolved = resolvePhoneNumber(nombreONumero)
            ?: return errorJson("No encontré un número válido ni un contacto llamado '$nombreONumero'.")

        return try {
            val cleanNumber = resolved.second.replace(Regex("[^0-9+#*]"), "")
            val telUri = Uri.fromParts("tel", cleanNumber, null)

            // 1. Ruta principal: TelecomManager.placeCall() (funciona directo desde servicio en segundo plano sin bloqueo BAL)
            var placed = false
            try {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                val extras = Bundle().apply {
                    putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, true)
                }
                tm.placeCall(telUri, extras)
                placed = true
            } catch (_: Exception) {
                placed = false
            }

            // 2. Fallback: Intent.ACTION_CALL
            if (!placed) {
                val callIntent = Intent(Intent.ACTION_CALL, telUri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(callIntent)
            }

            enableSpeakerphone()

            if (recado.isNotBlank()) {
                delay(4500L)
                speakOverSpeaker(recado)
            }

            buildJsonObject {
                put("ok", true)
                put("contacto", resolved.first)
                put("numero", cleanNumber)
                put("altavoz", true)
                put("recado_intentado", recado.isNotBlank())
            }
        } catch (e: Exception) {
            errorJson(e.message ?: "Error iniciando la llamada")
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    suspend fun contestarLlamada(recado: String): JsonObject {
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return errorJson("Falta el permiso para contestar llamadas (ANSWER_PHONE_CALLS).")
        }
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            tm.acceptRingingCall()
            delay(800L)
            enableSpeakerphone()
            if (recado.isNotBlank()) {
                delay(1200L)
                speakOverSpeaker(recado)
            }
            buildJsonObject {
                put("ok", true)
                put("accion", "contestar_llamada")
                put("altavoz", true)
                put("recado_intentado", recado.isNotBlank())
            }
        } catch (e: Exception) {
            errorJson(e.message ?: "No se pudo contestar la llamada")
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    fun colgarLlamada(): JsonObject {
        if (!hasPermission(Manifest.permission.ANSWER_PHONE_CALLS)) {
            return errorJson("Falta el permiso para gestionar llamadas (ANSWER_PHONE_CALLS).")
        }
        return try {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
            val ended = tm.endCall()
            buildJsonObject {
                put("ok", ended)
                put("accion", "colgar_llamada")
            }
        } catch (e: Exception) {
            errorJson(e.message ?: "No se pudo colgar la llamada")
        }
    }

    suspend fun enviarAudioWhatsapp(mensaje: String, destinatario: String): JsonObject {
        val cleanMsg = mensaje.trim()
        if (cleanMsg.isEmpty()) return errorJson("El mensaje de voz está vacío.")

        val audioFile = File(context.cacheDir, "recado_alice_${System.currentTimeMillis()}.wav")

        val generatedByGemini = generateGeminiTtsWav(cleanMsg, audioFile)
        val generatedOk = if (generatedByGemini) true else synthesizeAndroidTtsWav(cleanMsg, audioFile)

        if (!generatedOk || !audioFile.exists() || audioFile.length() == 0L) {
            return errorJson("No se pudo generar el archivo de audio del recado.")
        }

        return try {
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                audioFile
            )
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/wav"
                setPackage("com.whatsapp")
                putExtra(Intent.EXTRA_STREAM, uri)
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
                put("motor_voz", if (generatedByGemini) "gemini-3.8-flash-lite-tts" else "android-tts")
                put("destinatario", destinatario)
                put("archivo", audioFile.name)
                if (!autoSent) {
                    put("nota", "WhatsApp quedó abierto con el audio listo; si faltó confirmar, toca a '$destinatario' y Enviar.")
                }
            }
        } catch (e: Exception) {
            errorJson("No se pudo abrir WhatsApp para enviar el audio: ${e.message}")
        }
    }

    suspend fun enviarWhatsappRapido(destinatario: String, mensaje: String): JsonObject {
        val cleanDest = destinatario.trim()
        val cleanMsg = mensaje.trim()
        if (cleanDest.isEmpty() || cleanMsg.isEmpty()) {
            return errorJson("Falta el destinatario o el mensaje.")
        }
        val a11y = AssistantAccessibilityService.instance
            ?: return errorJson("El Servicio de Accesibilidad debe estar activo para enviar mensajes automáticamente.")

        // 1. Si encontramos teléfono en contactos, abrir chat directo por api.whatsapp.com
        val resolved = resolvePhoneNumber(cleanDest)
        if (resolved != null) {
            var cleanPhone = resolved.second.replace(Regex("[^0-9]"), "")
            // Normalización automática para celulares de Chile sin prefijo (9 dígitos empezando en 9)
            if (cleanPhone.length == 9 && cleanPhone.startsWith("9")) {
                cleanPhone = "56$cleanPhone"
            }
            val url = "https://api.whatsapp.com/send?phone=$cleanPhone&text=${Uri.encode(cleanMsg)}"
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                setPackage("com.whatsapp")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
                delay(1400L)
                var sent = a11y.clickSendButton()
                if (!sent) {
                    // Si el texto no se prellenó por alguna razón, escribirlo directo y enviar
                    if (a11y.inputText(cleanMsg)) {
                        delay(300L)
                        sent = a11y.clickSendButton()
                    }
                }
                if (sent) {
                    return buildJsonObject {
                        put("ok", true)
                        put("destinatario", resolved.first)
                        put("enviado_automaticamente", true)
                    }
                }
            } catch (_: Exception) {
                // Caer al fallback por búsqueda de chat
            }
        }

        // 2. Fallback (grupos o contactos sin prefijo válido): abrir WhatsApp y buscar el chat por nombre
        val launchIntent = context.packageManager.getLaunchIntentForPackage("com.whatsapp")
            ?: return errorJson("WhatsApp no está instalado.")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(launchIntent)
        val sent = a11y.searchChatAndSendText(cleanDest, cleanMsg)
        return buildJsonObject {
            put("ok", sent)
            put("destinatario", cleanDest)
            put("enviado_automaticamente", sent)
            if (!sent) put("nota", "No se pudo completar el envío automático para '$cleanDest'; revisa la pantalla.")
        }
    }

    private suspend fun generateGeminiTtsWav(text: String, targetFile: File): Boolean = withContext(Dispatchers.IO) {
        val apiKey = prefsManager.getApiKey()
        if (apiKey.isBlank()) return@withContext false

        val customVoiceId = prefsManager.getCustomVoiceId()
        val voiceName = prefsManager.getLiveVoice()

        val bodyJson = buildJsonObject {
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", text) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("responseModalities", buildJsonArray {
                    add(kotlinx.serialization.json.JsonPrimitive("AUDIO"))
                })
                put("speechConfig", buildJsonObject {
                    put("voiceConfig", buildJsonObject {
                        if (customVoiceId.startsWith("voice_")) {
                            put("voice", customVoiceId)
                        } else {
                            put("prebuiltVoiceConfig", buildJsonObject {
                                put("voiceName", voiceName)
                            })
                        }
                    })
                })
            })
        }

        val url = "https://generativelanguage.googleapis.com/v1beta/models/gemini-3.8-flash-lite-tts:generateContent?key=$apiKey"
        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        return@withContext try {
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use false
                val raw = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(raw).jsonObject
                val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("content")?.jsonObject?.get("parts")?.jsonArray.orEmpty()
                val b64 = parts.firstNotNullOfOrNull {
                    it.jsonObject["inlineData"]?.jsonObject?.get("data")?.jsonPrimitive?.contentOrNull
                } ?: return@use false

                val bytes = Base64.decode(b64, Base64.DEFAULT)
                FileOutputStream(targetFile).use { it.write(bytes) }
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun synthesizeAndroidTtsWav(text: String, targetFile: File): Boolean {
        return withTimeoutOrNull(12000L) {
            suspendCancellableCoroutine { cont ->
                var engine: TextToSpeech? = null
                engine = TextToSpeech(context.applicationContext) { status ->
                    if (status != TextToSpeech.SUCCESS) {
                        engine?.shutdown()
                        if (cont.isActive) cont.resume(false)
                        return@TextToSpeech
                    }
                    engine?.language = Locale("es", "ES")
                    val uttId = UUID.randomUUID().toString()
                    engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            engine?.shutdown()
                            if (cont.isActive) cont.resume(true)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            engine?.shutdown()
                            if (cont.isActive) cont.resume(false)
                        }
                    })
                    engine?.synthesizeToFile(text, null, targetFile, uttId)
                }
            }
        } ?: false
    }

    private suspend fun speakOverSpeaker(text: String) {
        withTimeoutOrNull(15000L) {
            suspendCancellableCoroutine { cont ->
                var engine: TextToSpeech? = null
                engine = TextToSpeech(context.applicationContext) { status ->
                    if (status != TextToSpeech.SUCCESS) {
                        engine?.shutdown()
                        if (cont.isActive) cont.resume(Unit)
                        return@TextToSpeech
                    }
                    engine?.language = Locale("es", "ES")
                    val uttId = UUID.randomUUID().toString()
                    engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            engine?.shutdown()
                            if (cont.isActive) cont.resume(Unit)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            engine?.shutdown()
                            if (cont.isActive) cont.resume(Unit)
                        }
                    })
                    engine?.speak(text, TextToSpeech.QUEUE_FLUSH, null, uttId)
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun enableSpeakerphone() {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.mode = AudioManager.MODE_IN_CALL
            am.isSpeakerphoneOn = true
        } catch (_: Exception) {
        }
    }

    private fun resolvePhoneNumber(query: String): Pair<String, String>? {
        val cleaned = query.trim()
        if (cleaned.isEmpty()) return null
        val digitsOnly = cleaned.replace(Regex("[^0-9+]"), "")
        if (digitsOnly.length >= 6 && cleaned.count { it.isDigit() } >= 6) {
            return cleaned to digitsOnly
        }
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) return null

        val needle = normalize(cleaned)
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ),
            null,
            null,
            null
        ) ?: return null

        var partialMatch: Pair<String, String>? = null
        cursor.use {
            while (it.moveToNext()) {
                val name = it.getString(0)?.trim().orEmpty()
                val number = it.getString(1)?.trim().orEmpty()
                if (name.isEmpty() || number.isEmpty()) continue
                val normName = normalize(name)
                if (normName == needle) {
                    return name to number
                }
                if (partialMatch == null && (normName.contains(needle) || needle.contains(normName))) {
                    partialMatch = name to number
                }
            }
        }
        return partialMatch
    }

    private fun normalize(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase().trim(), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun errorJson(msg: String) = buildJsonObject {
        put("ok", false)
        put("error", msg)
    }
}
