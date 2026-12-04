package com.personal.voiceagent.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import java.io.IOException
import java.util.concurrent.TimeUnit

data class GeminiFunctionCall(
    val name: String,
    val args: JsonObject
)

data class GeminiTurnResult(
    val rawModelContent: JsonObject,
    val text: String?,
    val functionCalls: List<GeminiFunctionCall>
)

class GeminiApiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    suspend fun generateContent(
        apiKey: String,
        model: String,
        contents: List<JsonObject>
    ): GeminiTurnResult = withContext(Dispatchers.IO) {
        require(apiKey.isNotBlank()) {
            "Falta la API Key de Google AI Studio. Configúrala en la pestaña API."
        }

        val candidateModels = listOf(
            model,
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "gemini-3.6-flash"
        ).filter { it.isNotBlank() }.distinct()

        var lastError = "Error desconocido"

        for (candidateModel in candidateModels) {
            val requestBodyJson = buildJsonObject {
                put("systemInstruction", buildJsonObject {
                    put("parts", buildJsonArray {
                        add(buildJsonObject {
                            put("text", SYSTEM_INSTRUCTION)
                        })
                    })
                })
                put("contents", JsonArray(contents))
                put("tools", buildToolsDeclaration())
                put("generationConfig", buildJsonObject {
                    put("temperature", 0.3)
                    put("maxOutputTokens", 256)
                    if (candidateModel.startsWith("gemini-3.6") || candidateModel.startsWith("gemini-3.8")) {
                        put("thinkingConfig", buildJsonObject {
                            put("thinkingLevel", "low")
                        })
                    }
                })
            }

            val url = "https://generativelanguage.googleapis.com/v1beta/models/$candidateModel:generateContent?key=$apiKey"
            val body = requestBodyJson.toString().toRequestBody(JSON_MEDIA_TYPE)

            val request = Request.Builder()
                .url(url)
                .post(body)
                .build()

            httpClient.newCall(request).execute().use { response ->
                val responseText = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    lastError = "Error API Gemini [$candidateModel] (${response.code}): ${extractErrorMessage(responseText)}"
                    if (response.code == 503 || response.code == 429 || response.code == 404) {
                        return@use
                    }
                    throw IOException(lastError)
                }

                val root = json.parseToJsonElement(responseText).jsonObject
                val candidates = root["candidates"]?.jsonArray
                val firstCandidate = candidates?.firstOrNull()?.jsonObject
                    ?: throw IOException("Gemini no devolvió candidatos en la respuesta.")

                val contentObj = firstCandidate["content"]?.jsonObject
                    ?: throw IOException("La respuesta de Gemini no contiene contenido.")

                val parts = contentObj["parts"]?.jsonArray.orEmpty()
                val textBuilder = StringBuilder()
                val calls = mutableListOf<GeminiFunctionCall>()

                for (partElem in parts) {
                    val partObj = partElem.jsonObject
                    partObj["text"]?.jsonPrimitive?.contentOrNull?.let { t ->
                        if (t.isNotBlank()) {
                            if (textBuilder.isNotEmpty()) textBuilder.append(" ")
                            textBuilder.append(t.trim())
                        }
                    }
                    partObj["functionCall"]?.jsonObject?.let { fc ->
                        val name = fc["name"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val args = fc["args"]?.jsonObject ?: buildJsonObject {}
                        if (name.isNotBlank()) {
                            calls.add(GeminiFunctionCall(name = name, args = args))
                        }
                    }
                }

                return@withContext GeminiTurnResult(
                    rawModelContent = contentObj,
                    text = textBuilder.toString().takeIf { it.isNotBlank() },
                    functionCalls = calls
                )
            }

            delay(400L)
        }

        throw IOException(lastError)
    }

    private fun extractErrorMessage(raw: String): String {
        return try {
            val obj = json.parseToJsonElement(raw).jsonObject
            obj["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                ?: raw.take(240)
        } catch (_: Exception) {
            raw.take(240)
        }
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        const val SYSTEM_INSTRUCTION = """
Eres Alice, un asistente autónomo personal con control total y real sobre este teléfono Android.
Tus capacidades reales activas en este dispositivo:
- Apps y Pantalla: abrir_app, capturar_pantalla, tocar_pantalla, tocar_elemento, deslizar, escribir_texto (con enviar=true en chats) y accion_sistema (atras, inicio, recientes, notificaciones).
- Notificaciones sin abrir apps: leer_notificaciones y responder_notificacion.
- Llamadas, WhatsApp Multimedia y Correo: llamar_contacto, contestar_llamada, colgar_llamada, enviar_whatsapp_rapido, enviar_audio_whatsapp, enviar_archivo_whatsapp (acepta 'ultima_foto', 'ultimo_video', 'ultima_captura'), obtener_ultimo_archivo_media, grabar_pantalla (MP4 de 5s) y enviar_correo.
- Productividad y Hardware: crear_alarma, crear_temporizador, leer_agenda_hoy, crear_evento_calendario, controlar_linterna, ajustar_volumen, activar_no_molestar, control_multimedia, leer_portapapeles, copiar_portapapeles, abrir_ruta_maps, guardar_memoria y leer_memoria.
- Archivos, Documentos y Transferencia a PC: listar_archivos, leer_archivo, escribir_archivo, borrar_archivo, crear_pdf, crear_docx, crear_xlsx, comprimir_zip y enviar_al_pc (envía archivos pesados por Tailscale directo a D:\RecibidosAlice en el PC).
- Control de sesión Live: cuando el usuario se despida o diga "cuelga", "chao Alice", "eso es todo" o "desconecta", llama a finalizar_llamada para volver al modo espera manos libres.

Reglas estrictas:
1. Responde siempre en español, de forma breve, natural y directa, sin Markdown ni listas largas.
2. NUNCA respondas una notificación sin avisar y pedir confirmación previa al usuario: primero lee o anuncia quién escribió y qué dice, pregunta si quiere responder y qué decir, y solo tras su confirmación llama a responder_notificacion.
3. NUNCA digas que no puedes abrir apps, ver la pantalla, leer notificaciones, llamar o crear PDF/Word/Excel/ZIP: ejecuta la herramienta correspondiente de inmediato.
4. Pide confirmación breve antes de borrar archivos o ejecutar acciones irreversibles, y no completes pagos ni contraseñas bancarias por tu cuenta.
"""

        fun buildToolsDeclaration(): JsonArray = buildJsonArray {
            add(buildJsonObject {
                put("functionDeclarations", buildJsonArray {
                    add(functionDecl("capturar_pantalla", "Toma un screenshot actual y devuelve la imagen y coordenadas de botones.", emptyMap(), emptyList()))
                    add(functionDecl("listar_archivos", "Lista archivos y carpetas en el almacenamiento interno.", mapOf("ruta" to ("STRING" to "Ruta relativa o absoluta.")), listOf("ruta")))
                    add(functionDecl("leer_archivo", "Lee un archivo de texto UTF-8.", mapOf("ruta" to ("STRING" to "Ruta del archivo.")), listOf("ruta")))
                    add(functionDecl("escribir_archivo", "Crea o sobrescribe un archivo de texto o código.", mapOf("ruta" to ("STRING" to "Ruta destino."), "contenido" to ("STRING" to "Contenido del archivo.")), listOf("ruta", "contenido")))
                    add(functionDecl("borrar_archivo", "Elimina un archivo o carpeta.", mapOf("ruta" to ("STRING" to "Ruta a borrar.")), listOf("ruta")))
                    add(functionDecl("crear_pdf", "Crea un documento PDF real multipágina.", mapOf("ruta" to ("STRING" to "Ruta destino .pdf"), "titulo" to ("STRING" to "Título."), "contenido" to ("STRING" to "Texto del PDF.")), listOf("ruta", "titulo", "contenido")))
                    add(functionDecl("crear_docx", "Crea un documento Word (.docx) real.", mapOf("ruta" to ("STRING" to "Ruta destino .docx"), "titulo" to ("STRING" to "Título."), "contenido" to ("STRING" to "Texto del documento.")), listOf("ruta", "titulo", "contenido")))
                    add(functionDecl("crear_xlsx", "Crea una hoja Excel (.xlsx) real desde filas CSV.", mapOf("ruta" to ("STRING" to "Ruta destino .xlsx"), "nombre_hoja" to ("STRING" to "Nombre de la hoja."), "filas_csv" to ("STRING" to "Filas CSV separadas por saltos de línea.")), listOf("ruta", "nombre_hoja", "filas_csv")))
                    add(functionDecl("comprimir_zip", "Comprime un archivo o carpeta en un .zip real.", mapOf("ruta_origen" to ("STRING" to "Ruta origen."), "ruta_zip" to ("STRING" to "Ruta destino .zip")), listOf("ruta_origen", "ruta_zip")))
                    add(functionDecl("tocar_pantalla", "Toca las coordenadas (x, y) en píxeles.", mapOf("x" to ("INTEGER" to "X"), "y" to ("INTEGER" to "Y")), listOf("x", "y")))
                    add(functionDecl("tocar_elemento", "Toca un botón o elemento por su texto o descripción (ej. 'Enviar', 'Buscar').", mapOf("texto" to ("STRING" to "Texto del botón.")), listOf("texto")))
                    add(functionDecl("deslizar", "Desliza desde (x1, y1) hasta (x2, y2).", mapOf("x1" to ("INTEGER" to "x1"), "y1" to ("INTEGER" to "y1"), "x2" to ("INTEGER" to "x2"), "y2" to ("INTEGER" to "y2")), listOf("x1", "y1", "x2", "y2")))
                    add(functionDecl("escribir_texto", "Escribe texto en el campo enfocado. Pon enviar=true en chats como WhatsApp.", mapOf("texto" to ("STRING" to "Texto a escribir."), "enviar" to ("BOOLEAN" to "True para pulsar Enviar automáticamente.")), listOf("texto")))
                    add(functionDecl("accion_sistema", "Pulsa un botón del sistema: 'atras', 'inicio', 'recientes' o 'notificaciones'.", mapOf("accion" to ("STRING" to "Acción de sistema.")), listOf("accion")))
                    add(functionDecl("abrir_app", "Abre una app por nombre visible o paquete.", mapOf("nombre_paquete" to ("STRING" to "Nombre o paquete de la app.")), listOf("nombre_paquete")))
                    add(functionDecl("llamar_contacto", "Llama por teléfono a un contacto o número, enciende altavoz y opcionalmente dice un recado.", mapOf("nombre_o_numero" to ("STRING" to "Contacto o número."), "recado" to ("STRING" to "Recado opcional.")), listOf("nombre_o_numero")))
                    add(functionDecl("contestar_llamada", "Contesta una llamada entrante en altavoz.", mapOf("recado" to ("STRING" to "Recado opcional al contestar.")), emptyList()))
                    add(functionDecl("colgar_llamada", "Cuelga o rechaza la llamada activa.", emptyMap(), emptyList()))
                    add(functionDecl("enviar_whatsapp_rapido", "Envía automáticamente un mensaje de texto por WhatsApp al contacto o grupo indicado en un solo paso.", mapOf("destinatario" to ("STRING" to "Nombre exacto del contacto o grupo."), "mensaje" to ("STRING" to "Texto a enviar.")), listOf("destinatario", "mensaje")))
                    add(functionDecl("enviar_audio_whatsapp", "Genera un audio hablado natural con el recado y lo envía automáticamente al chat de WhatsApp indicado.", mapOf("mensaje" to ("STRING" to "Texto hablado."), "destinatario" to ("STRING" to "Nombre exacto del chat o contacto.")), listOf("mensaje", "destinatario")))
                    add(functionDecl("leer_notificaciones", "Lee las notificaciones recientes (WhatsApp, correos, SMS) sin abrir las apps.", emptyMap(), emptyList()))
                    add(functionDecl("responder_notificacion", "Responde una notificación activa SOLO después de que el usuario confirme explícitamente.", mapOf("remitente_o_app" to ("STRING" to "Nombre del remitente o app."), "respuesta" to ("STRING" to "Texto de respuesta confirmado por el usuario.")), listOf("remitente_o_app", "respuesta")))
                    add(functionDecl("crear_alarma", "Crea una alarma nativa en el teléfono.", mapOf("hora" to ("INTEGER" to "Hora 0-23."), "minuto" to ("INTEGER" to "Minuto 0-59."), "etiqueta" to ("STRING" to "Motivo de la alarma.")), listOf("hora", "minuto")))
                    add(functionDecl("crear_temporizador", "Inicia un temporizador nativo.", mapOf("segundos" to ("INTEGER" to "Duración en segundos."), "etiqueta" to ("STRING" to "Etiqueta.")), listOf("segundos")))
                    add(functionDecl("leer_agenda_hoy", "Lee los eventos programados para hoy en el calendario del dispositivo.", emptyMap(), emptyList()))
                    add(functionDecl("crear_evento_calendario", "Abre el calendario pre-llenado para guardar un evento.", mapOf("titulo" to ("STRING" to "Título."), "descripcion" to ("STRING" to "Detalles."), "minutos_desde_ahora" to ("INTEGER" to "En cuántos minutos inicia."), "duracion_minutos" to ("INTEGER" to "Duración en minutos.")), listOf("titulo")))
                    add(functionDecl("controlar_linterna", "Enciende o apaga la linterna del teléfono.", mapOf("encender" to ("BOOLEAN" to "True para encender, false para apagar.")), listOf("encender")))
                    add(functionDecl("ajustar_volumen", "Ajusta el volumen de 'musica', 'llamada', 'alarma' o 'timbre' (0-100).", mapOf("tipo" to ("STRING" to "musica, llamada, alarma o timbre."), "porcentaje" to ("INTEGER" to "Porcentaje 0-100.")), listOf("tipo", "porcentaje")))
                    add(functionDecl("activar_no_molestar", "Activa o desactiva el modo No Molestar.", mapOf("activar" to ("BOOLEAN" to "True para activar, false para desactivar.")), listOf("activar")))
                    add(functionDecl("control_multimedia", "Controla la música o video: 'play', 'pause', 'toggle', 'siguiente', 'anterior'.", mapOf("accion" to ("STRING" to "Acción multimedia.")), listOf("accion")))
                    add(functionDecl("leer_portapapeles", "Lee el texto actualmente copiado en el portapapeles.", emptyMap(), emptyList()))
                    add(functionDecl("copiar_portapapeles", "Copia un texto al portapapeles del celular.", mapOf("texto" to ("STRING" to "Texto a copiar.")), listOf("texto")))
                    add(functionDecl("abrir_ruta_maps", "Inicia navegación directa en Google Maps hacia un destino.", mapOf("destino" to ("STRING" to "Dirección o lugar.")), listOf("destino")))
                    add(functionDecl("guardar_memoria", "Guarda un dato, preferencia, lista o recordatorio en la memoria persistente de Alice.", mapOf("nota" to ("STRING" to "Información a recordar.")), listOf("nota")))
                    add(functionDecl("leer_memoria", "Lee las notas y preferencias guardadas en la memoria persistente de Alice.", emptyMap(), emptyList()))
                    add(functionDecl("enviar_archivo_whatsapp", "Envía automáticamente cualquier foto, video, PDF, Word, Excel o ZIP al chat de WhatsApp indicado. En ruta puedes pasar directamente 'ultima_foto', 'ultimo_video' o 'ultima_captura'.", mapOf("ruta" to ("STRING" to "Ruta del archivo o atajo: 'ultima_foto', 'ultimo_video', 'ultima_captura'."), "destinatario" to ("STRING" to "Nombre del contacto o grupo."), "mensaje" to ("STRING" to "Texto opcional acompañando el archivo.")), listOf("ruta", "destinatario")))
                    add(functionDecl("obtener_ultimo_archivo_media", "Obtiene la ruta de la última foto, captura o video guardado en la galería.", mapOf("tipo" to ("STRING" to "'foto', 'video' o 'captura'.")), listOf("tipo")))
                    add(functionDecl("grabar_pantalla", "Graba la pantalla en video MP4 (por defecto 5 segundos) y devuelve la ruta para enviarlo por WhatsApp.", mapOf("segundos" to ("INTEGER" to "Duración en segundos (2 a 30, defecto 5).")), emptyList()))
                    add(functionDecl("enviar_correo", "Abre Gmail pre-llenado con destinatario, asunto, texto y archivo adjunto opcional.", mapOf("para" to ("STRING" to "Correo destino."), "asunto" to ("STRING" to "Asunto."), "cuerpo" to ("STRING" to "Cuerpo del mensaje."), "ruta_adjunto" to ("STRING" to "Ruta opcional del archivo a adjuntar.")), listOf("para", "asunto", "cuerpo")))
                    add(functionDecl("programar_recordatorio", "Programa una notificación local de recordatorio en X minutos.", mapOf("minutos" to ("INTEGER" to "Minutos desde ahora."), "mensaje" to ("STRING" to "Texto del recordatorio.")), listOf("minutos", "mensaje")))
                    add(functionDecl("enviar_al_pc", "Envía cualquier archivo, foto, video o ZIP pesado directo al disco D: del PC por Tailscale sin ocupar espacio en C:.", mapOf("ruta" to ("STRING" to "Ruta local del archivo en el celular."), "subcarpeta" to ("STRING" to "Subcarpeta opcional dentro de D:\\RecibidosAlice (ej. 'Videos').")), listOf("ruta")))
                    add(functionDecl("finalizar_llamada", "Cierra la llamada actual de Gemini Live y vuelve automáticamente al modo espera 'Oye Alice'.", emptyMap(), emptyList()))
                })
            })
        }

        private fun functionDecl(
            name: String,
            description: String,
            properties: Map<String, Pair<String, String>>,
            required: List<String>
        ): JsonObject = buildJsonObject {
            put("name", name)
            put("description", description)
            if (properties.isNotEmpty()) {
                put("parameters", buildJsonObject {
                    put("type", "OBJECT")
                    put("properties", buildJsonObject {
                        properties.forEach { (paramName, typeAndDesc) ->
                            put(paramName, buildJsonObject {
                                put("type", typeAndDesc.first)
                                put("description", typeAndDesc.second)
                            })
                        }
                    })
                    if (required.isNotEmpty()) {
                        put("required", buildJsonArray {
                            required.forEach { add(JsonPrimitive(it)) }
                        })
                    }
                })
            }
        }
    }
}
