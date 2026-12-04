package com.personal.voiceagent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.text.Normalizer
import kotlin.coroutines.resume

class AssistantAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "AssistantAccessibilityService conectado")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        Log.w(TAG, "AssistantAccessibilityService interrumpido")
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    suspend fun tap(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = 350L): Boolean {
        val path = Path().apply {
            moveTo(x1.toFloat(), y1.toFloat())
            lineTo(x2.toFloat(), y2.toFloat())
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(100L, 2000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureAwait(gesture)
    }

    fun inputText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false

        // 1. Priorizar el campo de mensaje de WhatsApp (:id/entry) si estamos dentro de un chat
        val waEntry = findNode(root) { node ->
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            node.isVisibleToUser && node.isEditable && (
                id.endsWith(":id/entry") || id.endsWith(":id/search_src_text")
            )
        }
        val targetNode = waEntry
            ?: root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            ?: findFirstEditableNode(root)
            ?: return false

        // Asegurar foco antes de escribir
        targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        targetNode.performAction(AccessibilityNodeInfo.ACTION_CLICK)

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }

        // Fallback: pegar desde portapapeles si ACTION_SET_TEXT fue rechazado por la app
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("AliceText", text))
            targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Exception) {
            false
        }
    }

    fun clickSendButton(): Boolean {
        val root = rootInActiveWindow ?: return false
        val sendNode = findNode(root) { node ->
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            val desc = normalizeText(node.contentDescription?.toString().orEmpty())
            val txt = normalizeText(node.text?.toString().orEmpty())
            node.isVisibleToUser && (
                id.endsWith(":id/send") ||
                id.contains("send_button") ||
                id.contains("btn_send") ||
                desc == "enviar" ||
                desc == "send" ||
                txt == "enviar" ||
                txt == "send"
            )
        }
        if (sendNode != null && clickClickableAncestor(sendNode)) return true

        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditableNode(root)
        return focused?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
    }

    fun clickElementByLabel(query: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val needle = normalizeText(query)
        if (needle.isEmpty()) return false

        val match = findNode(root) { node ->
            val txt = normalizeText(node.text?.toString().orEmpty())
            val desc = normalizeText(node.contentDescription?.toString().orEmpty())
            node.isVisibleToUser && (txt.contains(needle) || desc.contains(needle))
        } ?: return false

        return clickClickableAncestor(match)
    }

    suspend fun completeWhatsappShareToContact(destinatario: String): Boolean {
        val target = destinatario.trim()
        if (target.isEmpty()) return false

        delay(900L)
        openWhatsappSearchAndType(target)
        delay(800L)

        val contactNode = findWhatsappContactRow(target) ?: return false
        if (!clickClickableAncestor(contactNode)) return false
        delay(550L)

        val firstSend = clickSendButton()
        delay(850L)
        val secondSend = clickSendButton()
        return firstSend || secondSend
    }

    suspend fun searchChatAndSendText(destinatario: String, mensaje: String): Boolean {
        val target = destinatario.trim()
        if (target.isEmpty() || mensaje.isBlank()) return false

        delay(950L)
        openWhatsappSearchAndType(target)
        delay(850L)

        val chatRow = findWhatsappContactRow(target) ?: return false
        if (!clickClickableAncestor(chatRow)) return false
        delay(700L)

        val typed = inputText(mensaje)
        if (!typed) return false
        delay(350L)
        return clickSendButton()
    }

    private suspend fun openWhatsappSearchAndType(query: String) {
        val root = rootInActiveWindow ?: return
        val searchNode = findNode(root) { node ->
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            val desc = normalizeText(node.contentDescription?.toString().orEmpty())
            val txt = normalizeText(node.text?.toString().orEmpty())
            node.isVisibleToUser && (
                id.endsWith(":id/menuitem_search") ||
                id.contains("my_search_bar") ||
                id.contains("search_bar") ||
                id.contains("search_button") ||
                desc == "buscar" ||
                desc == "search" ||
                txt.contains("meta ai") ||
                txt == "buscar" ||
                txt == "search"
            )
        }
        if (searchNode != null) {
            clickClickableAncestor(searchNode)
            delay(500L)
        }
        inputText(query)
    }

    private fun findWhatsappContactRow(target: String): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val needle = normalizeText(target)
        return findNode(root) { node ->
            val id = node.viewIdResourceName?.lowercase().orEmpty()
            val txt = normalizeText(node.text?.toString().orEmpty())
            node.isVisibleToUser &&
                !node.isEditable &&
                txt.contains(needle) &&
                (id.contains("contactpicker_row_name") ||
                    id.contains("conversations_row_contact_name") ||
                    id.contains("name") ||
                    txt.length <= needle.length + 32)
        } ?: findNode(root) { node ->
            val txt = normalizeText(node.text?.toString().orEmpty())
            node.isVisibleToUser && !node.isEditable && txt.contains(needle)
        }
    }

    fun performSystemAction(actionName: String): Boolean {
        val actionId = when (normalizeText(actionName)) {
            "atras", "back", "volver" -> GLOBAL_ACTION_BACK
            "inicio", "home" -> GLOBAL_ACTION_HOME
            "recientes", "recents", "apps" -> GLOBAL_ACTION_RECENTS
            "notificaciones", "notifications" -> GLOBAL_ACTION_NOTIFICATIONS
            else -> return false
        }
        return performGlobalAction(actionId)
    }

    suspend fun captureScreenshotBitmap(): Bitmap? {
        return withTimeoutOrNull(4000L) {
            suspendCancellableCoroutine { continuation ->
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val bitmap = try {
                                    Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                        ?.copy(Bitmap.Config.ARGB_8888, false)
                                } catch (e: Exception) {
                                    Log.e(TAG, "Error convirtiendo HardwareBuffer a Bitmap", e)
                                    null
                                } finally {
                                    buffer.close()
                                }
                                if (continuation.isActive) continuation.resume(bitmap)
                            }

                            override fun onFailure(errorCode: Int) {
                                Log.e(TAG, "takeScreenshot falló con código: $errorCode")
                                if (continuation.isActive) continuation.resume(null)
                            }
                        }
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Excepción al invocar takeScreenshot", e)
                    if (continuation.isActive) continuation.resume(null)
                }
            }
        }
    }

    fun dumpUiHierarchySummary(maxNodes: Int = 55): String {
        val root = rootInActiveWindow ?: return "Sin ventana activa accesible."
        val lines = mutableListOf<String>()
        val rect = Rect()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || lines.size >= maxNodes || depth > 14) return
            val label = node.text?.toString()?.trim().orEmpty()
                .ifEmpty { node.contentDescription?.toString()?.trim().orEmpty() }

            if (label.isNotEmpty() || node.isClickable || node.isEditable) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 0 && rect.height() > 0) {
                    val cx = rect.centerX()
                    val cy = rect.centerY()
                    val flags = buildList {
                        if (node.isClickable) add("click")
                        if (node.isEditable) add("input")
                        if (node.isScrollable) add("scroll")
                    }.joinToString(",")
                    val shortLabel = label.take(60)
                    if (shortLabel.isNotEmpty() || flags.isNotEmpty()) {
                        lines.add("[$flags] \"$shortLabel\" @ ($cx,$cy)")
                    }
                }
            }

            for (i in 0 until node.childCount) {
                traverse(node.getChild(i), depth + 1)
                if (lines.size >= maxNodes) break
            }
        }

        traverse(root, 0)
        return if (lines.isEmpty()) "No se detectaron nodos interactivos." else lines.joinToString("\n")
    }

    private fun findNode(
        node: AccessibilityNodeInfo?,
        predicate: (AccessibilityNodeInfo) -> Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) {
            val found = findNode(node.getChild(i), predicate)
            if (found != null) return found
        }
        return null
    }

    private fun clickClickableAncestor(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable) {
                return current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            current = current.parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun findFirstEditableNode(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val found = findFirstEditableNode(node.getChild(i))
            if (found != null) return found
        }
        return null
    }

    private fun normalizeText(raw: String): String {
        val decomposed = Normalizer.normalize(raw.lowercase().trim(), Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
        return withTimeoutOrNull(3000L) {
            suspendCancellableCoroutine { continuation ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (continuation.isActive) continuation.resume(true)
                        }
                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    },
                    null
                )
                if (!dispatched && continuation.isActive) continuation.resume(false)
            }
        } ?: false
    }

    companion object {
        private const val TAG = "AssistantA11yService"

        @Volatile
        var instance: AssistantAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null
    }
}
