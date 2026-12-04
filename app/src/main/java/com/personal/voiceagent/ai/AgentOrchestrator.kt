package com.personal.voiceagent.ai

import android.util.Log
import com.personal.voiceagent.data.AssistantState
import com.personal.voiceagent.data.AssistantStatus
import com.personal.voiceagent.data.SecurePrefsManager
import com.personal.voiceagent.tools.DeviceToolExecutor
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgentOrchestrator(
    private val prefsManager: SecurePrefsManager,
    private val geminiApiClient: GeminiApiClient,
    private val toolExecutor: DeviceToolExecutor
) {
    private val mutex = Mutex()
    private val conversationHistory = mutableListOf<JsonObject>()

    suspend fun processUserCommand(
        userText: String,
        onFinalResponse: (spokenText: String, expectFollowUp: Boolean) -> Unit
    ) = mutex.withLock {
        val cleanedInput = userText.trim()
        if (cleanedInput.isEmpty()) return@withLock

        AssistantState.setLastTranscript(cleanedInput)
        AssistantState.addMessage(isUser = true, text = cleanedInput)
        AssistantState.setStatus(AssistantStatus.THINKING, "Pensando...")

        val apiKey = prefsManager.getApiKey()
        if (apiKey.isBlank()) {
            val msg = "No tienes configurada tu API Key de Google AI Studio. Ábreme en la pantalla principal para guardarla."
            AssistantState.addMessage(isUser = false, text = msg)
            onFinalResponse(msg, false)
            return@withLock
        }

        val model = prefsManager.getModelName()
        conversationHistory.add(buildUserTextTurn(cleanedInput))
        trimHistoryIfNeeded()

        try {
            var iteration = 0
            while (iteration < MAX_TOOL_ITERATIONS) {
                iteration++
                val turnResult = geminiApiClient.generateContent(
                    apiKey = apiKey,
                    model = model,
                    contents = conversationHistory.toList()
                )

                conversationHistory.add(turnResult.rawModelContent)

                if (turnResult.functionCalls.isNotEmpty()) {
                    val toolParts = buildJsonArray {
                        for (call in turnResult.functionCalls) {
                            AssistantState.setStatus(
                                AssistantStatus.THINKING,
                                "Ejecutando ${call.name}..."
                            )
                            val execResult = toolExecutor.execute(call.name, call.args)

                            add(buildJsonObject {
                                put("functionResponse", buildJsonObject {
                                    put("name", call.name)
                                    put("response", execResult.payload)
                                })
                            })

                            if (!execResult.imageBase64.isNullOrBlank()) {
                                add(buildJsonObject {
                                    put("inlineData", buildJsonObject {
                                        put("mimeType", execResult.imageMimeType ?: "image/jpeg")
                                        put("data", execResult.imageBase64)
                                    })
                                })
                            }
                        }
                    }

                    conversationHistory.add(buildJsonObject {
                        put("role", "user")
                        put("parts", toolParts)
                    })
                    continue
                }

                val finalReply = sanitizeReply(
                    turnResult.text ?: "Listo, tarea completada."
                )
                AssistantState.addMessage(isUser = false, text = finalReply)
                val expectFollowUp = finalReply.trim().endsWith("?")
                onFinalResponse(finalReply, expectFollowUp)
                return@withLock
            }

            val limitMsg = "Alcancé el límite de pasos automáticos para esta orden. ¿Quieres que intente otra acción?"
            AssistantState.addMessage(isUser = false, text = limitMsg)
            onFinalResponse(limitMsg, true)
        } catch (e: Exception) {
            Log.e(TAG, "Error en el ciclo agéntico", e)
            val errMsg = "Ocurrió un error al comunicarme con Gemini: ${e.message ?: "error desconocido"}."
            AssistantState.addMessage(isUser = false, text = errMsg)
            onFinalResponse(errMsg, false)
        }
    }

    fun resetConversation() {
        conversationHistory.clear()
        AssistantState.clearMessages()
    }

    private fun buildUserTextTurn(text: String): JsonObject = buildJsonObject {
        put("role", "user")
        put("parts", buildJsonArray {
            add(buildJsonObject {
                put("text", text)
            })
        })
    }

    private fun trimHistoryIfNeeded() {
        while (conversationHistory.size > MAX_HISTORY_TURNS) {
            conversationHistory.removeAt(0)
        }
    }

    private fun sanitizeReply(raw: String): String {
        return raw
            .replace(Regex("[*_`#]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    companion object {
        private const val TAG = "AgentOrchestrator"
        private const val MAX_TOOL_ITERATIONS = 8
        private const val MAX_HISTORY_TURNS = 16
    }
}
