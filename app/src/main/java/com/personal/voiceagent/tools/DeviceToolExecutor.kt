package com.personal.voiceagent.tools

import android.app.KeyguardManager
import android.content.Context
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.service.AssistantAccessibilityService
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class ToolExecutionResult(
    val payload: JsonObject,
    val imageBase64: String? = null,
    val imageMimeType: String? = null
)

class DeviceToolExecutor(
    private val appContext: Context,
    val screenCaptureHelper: ScreenCaptureHelper
) {
    private val appLauncherTool = AppLauncherTool(appContext.applicationContext)
    private val phoneCallTools = PhoneCallTools(
        appContext.applicationContext,
        SecurePrefsManager(appContext.applicationContext)
    )
    private val productivityTools = ProductivityTools(appContext.applicationContext)
    private val mediaAndShareTools = MediaAndShareTools(appContext.applicationContext)

    private fun isDeviceLocked(): Boolean {
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    suspend fun execute(name: String, args: JsonObject): ToolExecutionResult {
        val requiresUnlockedScreen = name in setOf(
            "capturar_pantalla", "tocar_pantalla", "tocar_elemento", "deslizar",
            "escribir_texto", "abrir_app", "enviar_whatsapp_rapido",
            "enviar_audio_whatsapp", "enviar_archivo_whatsapp", "enviar_correo", "grabar_pantalla"
        )
        if (requiresUnlockedScreen && isDeviceLocked()) {
            return errorResult("La pantalla está bloqueada con PIN o huella. Pídele brevemente al usuario que desbloquee el teléfono para ejecutar '$name'.")
        }
        return when (name) {
            "capturar_pantalla" -> handleCaptureScreen()
            "listar_archivos" -> ToolExecutionResult(FileTools.listarArchivos(args.str("ruta")))
            "leer_archivo" -> ToolExecutionResult(FileTools.leerArchivo(args.str("ruta")))
            "escribir_archivo" -> ToolExecutionResult(
                FileTools.escribirArchivo(args.str("ruta"), args.str("contenido"))
            )
            "borrar_archivo" -> ToolExecutionResult(FileTools.borrarArchivo(args.str("ruta")))
            "crear_pdf" -> ToolExecutionResult(
                DocumentTools.crearPdf(args.str("ruta"), args.str("titulo"), args.str("contenido"))
            )
            "crear_docx" -> ToolExecutionResult(
                DocumentTools.crearDocx(args.str("ruta"), args.str("titulo"), args.str("contenido"))
            )
            "crear_xlsx" -> ToolExecutionResult(
                DocumentTools.crearXlsx(args.str("ruta"), args.str("nombre_hoja"), args.str("filas_csv"))
            )
            "comprimir_zip" -> ToolExecutionResult(
                DocumentTools.comprimirZip(args.str("ruta_origen"), args.str("ruta_zip"))
            )
            "tocar_pantalla" -> handleTap(args.int("x"), args.int("y"))
            "deslizar" -> handleSwipe(args.int("x1"), args.int("y1"), args.int("x2"), args.int("y2"))
            "escribir_texto" -> handleInputText(args.str("texto"), args.bool("enviar"))
            "tocar_elemento" -> handleClickElement(args.str("texto"))
            "accion_sistema" -> handleSystemAction(args.str("accion"))
            "abrir_app" -> ToolExecutionResult(appLauncherTool.abrirApp(args.str("nombre_paquete")))
            "llamar_contacto" -> ToolExecutionResult(
                phoneCallTools.llamarContacto(args.str("nombre_o_numero"), args.str("recado"))
            )
            "contestar_llamada" -> ToolExecutionResult(
                phoneCallTools.contestarLlamada(args.str("recado"))
            )
            "colgar_llamada" -> ToolExecutionResult(phoneCallTools.colgarLlamada())
            "enviar_audio_whatsapp" -> ToolExecutionResult(
                phoneCallTools.enviarAudioWhatsapp(args.str("mensaje"), args.str("destinatario"))
            )
            "enviar_whatsapp_rapido" -> ToolExecutionResult(
                phoneCallTools.enviarWhatsappRapido(args.str("destinatario"), args.str("mensaje"))
            )
            "leer_notificaciones" -> ToolExecutionResult(productivityTools.leerNotificaciones())
            "responder_notificacion" -> ToolExecutionResult(
                productivityTools.responderNotificacion(args.str("remitente_o_app"), args.str("respuesta"))
            )
            "crear_alarma" -> ToolExecutionResult(
                productivityTools.crearAlarma(args.int("hora") ?: 8, args.int("minuto") ?: 0, args.str("etiqueta"))
            )
            "crear_temporizador" -> ToolExecutionResult(
                productivityTools.crearTemporizador(args.int("segundos") ?: 60, args.str("etiqueta"))
            )
            "leer_agenda_hoy" -> ToolExecutionResult(productivityTools.leerAgendaHoy())
            "crear_evento_calendario" -> ToolExecutionResult(
                productivityTools.crearEventoCalendario(
                    args.str("titulo"),
                    args.str("descripcion"),
                    args.int("minutos_desde_ahora") ?: 60,
                    args.int("duracion_minutos") ?: 60
                )
            )
            "controlar_linterna" -> ToolExecutionResult(
                productivityTools.controlarLinterna(args.bool("encender"))
            )
            "ajustar_volumen" -> ToolExecutionResult(
                productivityTools.ajustarVolumen(args.str("tipo"), args.int("porcentaje") ?: 50)
            )
            "activar_no_molestar" -> ToolExecutionResult(
                productivityTools.activarNoMolestar(args.bool("activar"))
            )
            "control_multimedia" -> ToolExecutionResult(
                productivityTools.controlMultimedia(args.str("accion"))
            )
            "leer_portapapeles" -> ToolExecutionResult(productivityTools.leerPortapapeles())
            "copiar_portapapeles" -> ToolExecutionResult(
                productivityTools.copiarPortapapeles(args.str("texto"))
            )
            "abrir_ruta_maps" -> ToolExecutionResult(
                productivityTools.abrirRutaMaps(args.str("destino"))
            )
            "guardar_memoria" -> ToolExecutionResult(
                productivityTools.guardarMemoria(args.str("nota"))
            )
            "leer_memoria" -> ToolExecutionResult(productivityTools.leerMemoria())
            "enviar_archivo_whatsapp" -> ToolExecutionResult(
                mediaAndShareTools.enviarArchivoWhatsapp(args.str("ruta"), args.str("destinatario"), args.str("mensaje"))
            )
            "obtener_ultimo_archivo_media" -> ToolExecutionResult(
                mediaAndShareTools.obtenerUltimoArchivoMedia(args.str("tipo"))
            )
            "enviar_correo" -> ToolExecutionResult(
                mediaAndShareTools.enviarCorreo(args.str("para"), args.str("asunto"), args.str("cuerpo"), args.str("ruta_adjunto"))
            )
            "programar_recordatorio" -> ToolExecutionResult(
                mediaAndShareTools.programarRecordatorio(args.int("minutos") ?: 5, args.str("mensaje"))
            )
            "grabar_pantalla" -> handleRecordScreen(args.int("segundos") ?: 5)
            "enviar_al_pc" -> ToolExecutionResult(
                mediaAndShareTools.enviarAlPc(args.str("ruta"), args.str("subcarpeta"))
            )
            else -> ToolExecutionResult(
                buildJsonObject {
                    put("ok", false)
                    put("error", "Herramienta desconocida: $name")
                }
            )
        }
    }

    private suspend fun handleCaptureScreen(): ToolExecutionResult {
        val captured = screenCaptureHelper.captureScreen()
            ?: return errorResult("No se pudo capturar la pantalla. Verifica que el Servicio de Accesibilidad esté activo.")

        return ToolExecutionResult(
            payload = buildJsonObject {
                put("ok", true)
                put("ancho_pantalla_px", captured.screenWidth)
                put("alto_pantalla_px", captured.screenHeight)
                put("resumen_ui", captured.uiSummary)
                put("nota", "La imagen de pantalla se adjunta en este turno para análisis visual.")
            },
            imageBase64 = captured.base64Jpeg,
            imageMimeType = "image/jpeg"
        )
    }

    private suspend fun handleTap(x: Int?, y: Int?): ToolExecutionResult {
        if (x == null || y == null) return errorResult("Faltan coordenadas válidas x, y.")
        val a11y = AssistantAccessibilityService.instance
            ?: return errorResult("El Servicio de Accesibilidad no está activo.")

        val ok = a11y.tap(x, y)
        return ToolExecutionResult(
            buildJsonObject {
                put("ok", ok)
                put("accion", "tocar_pantalla")
                put("x", x)
                put("y", y)
            }
        )
    }

    private suspend fun handleSwipe(x1: Int?, y1: Int?, x2: Int?, y2: Int?): ToolExecutionResult {
        if (x1 == null || y1 == null || x2 == null || y2 == null) {
            return errorResult("Faltan coordenadas válidas x1, y1, x2, y2.")
        }
        val a11y = AssistantAccessibilityService.instance
            ?: return errorResult("El Servicio de Accesibilidad no está activo.")

        val ok = a11y.swipe(x1, y1, x2, y2)
        return ToolExecutionResult(
            buildJsonObject {
                put("ok", ok)
                put("accion", "deslizar")
                put("desde", "$x1,$y1")
                put("hasta", "$x2,$y2")
            }
        )
    }

    private suspend fun handleInputText(texto: String, enviar: Boolean): ToolExecutionResult {
        val a11y = AssistantAccessibilityService.instance
            ?: return errorResult("El Servicio de Accesibilidad no está activo.")

        val ok = a11y.inputText(texto)
        var sentOk = false
        if (ok && enviar) {
            delay(220L)
            sentOk = a11y.clickSendButton()
        }
        return ToolExecutionResult(
            buildJsonObject {
                put("ok", ok)
                put("accion", "escribir_texto")
                put("texto", texto)
                put("enviado", sentOk)
                if (!ok) put("error", "No hay un campo de texto enfocado o editable en la pantalla actual.")
            }
        )
    }

    private fun handleClickElement(texto: String): ToolExecutionResult {
        val a11y = AssistantAccessibilityService.instance
            ?: return errorResult("El Servicio de Accesibilidad no está activo.")
        val ok = a11y.clickElementByLabel(texto)
        return ToolExecutionResult(
            buildJsonObject {
                put("ok", ok)
                put("accion", "tocar_elemento")
                put("elemento", texto)
            }
        )
    }

    private fun handleSystemAction(accion: String): ToolExecutionResult {
        val a11y = AssistantAccessibilityService.instance
            ?: return errorResult("El Servicio de Accesibilidad no está activo.")
        val ok = a11y.performSystemAction(accion)
        return ToolExecutionResult(
            buildJsonObject {
                put("ok", ok)
                put("accion", accion)
                if (!ok) put("error", "Acción de sistema no válida. Usa: atras, inicio, recientes o notificaciones.")
            }
        )
    }

    private suspend fun handleRecordScreen(segundos: Int): ToolExecutionResult {
        if (!screenCaptureHelper.hasMediaProjection()) {
            return errorResult("Falta activar el permiso de Grabación de Pantalla en la pestaña Sistema (toca 'Grabación de pantalla' antes de grabar).")
        }
        val mp4 = screenCaptureHelper.recordScreenMp4(segundos)
            ?: return errorResult("No se pudo grabar la pantalla en MP4.")
        return ToolExecutionResult(
            buildJsonObject {
                put("ok", true)
                put("ruta", mp4.absolutePath)
                put("segundos", segundos.coerceIn(2, 30))
                put("bytes", mp4.length())
                put("nota", "Video MP4 guardado. Puedes enviarlo ahora usando enviar_archivo_whatsapp con esta ruta.")
            }
        )
    }

    private fun errorResult(msg: String) = ToolExecutionResult(
        buildJsonObject {
            put("ok", false)
            put("error", msg)
        }
    )

    private fun JsonObject.str(key: String): String {
        val elem = this[key] as? JsonPrimitive ?: return ""
        return elem.content
    }

    private fun JsonObject.bool(key: String): Boolean {
        val elem = this[key] as? JsonPrimitive ?: return false
        return elem.content.equals("true", ignoreCase = true)
    }

    private fun JsonObject.int(key: String): Int? {
        val elem = this[key] ?: return null
        return elem.jsonPrimitive.intOrNull
            ?: elem.jsonPrimitive.content.toDoubleOrNull()?.toInt()
    }
}
