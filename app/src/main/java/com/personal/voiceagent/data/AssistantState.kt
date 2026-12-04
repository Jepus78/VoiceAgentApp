package com.personal.voiceagent.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

enum class AssistantStatus(val displayName: String) {
    IDLE("Inactivo"),
    LISTENING("Escuchando"),
    THINKING("Pensando"),
    SPEAKING("Hablando")
}

data class ChatMessage(
    val id: Long,
    val isUser: Boolean,
    val text: String,
    val timestamp: Long = System.currentTimeMillis()
)

object AssistantState {

    private val idGenerator = AtomicLong(1L)

    private val _status = MutableStateFlow(AssistantStatus.IDLE)
    val status: StateFlow<AssistantStatus> = _status.asStateFlow()

    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _lastTranscript = MutableStateFlow("")
    val lastTranscript: StateFlow<String> = _lastTranscript.asStateFlow()

    private val _statusDetail = MutableStateFlow("Listo")
    val statusDetail: StateFlow<String> = _statusDetail.asStateFlow()

    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    fun setStatus(newStatus: AssistantStatus, detail: String = newStatus.displayName) {
        _status.value = newStatus
        _statusDetail.value = detail
    }

    fun setServiceRunning(running: Boolean) {
        _isServiceRunning.value = running
        if (!running) {
            _isMuted.value = false
            _status.value = AssistantStatus.IDLE
            _statusDetail.value = "Servicio detenido"
        }
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
    }

    fun setLastTranscript(text: String) {
        _lastTranscript.value = text
    }

    fun addMessage(isUser: Boolean, text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        val msg = ChatMessage(
            id = idGenerator.getAndIncrement(),
            isUser = isUser,
            text = cleaned
        )
        _messages.update { current -> (current + msg).takeLast(30) }
    }

    fun clearMessages() {
        _messages.value = emptyList()
    }
}
