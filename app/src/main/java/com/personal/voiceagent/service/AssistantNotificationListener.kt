package com.personal.voiceagent.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.CopyOnWriteArrayList

data class CapturedNotification(
    val key: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val timestamp: Long,
    val replyAction: Notification.Action?,
    val remoteInput: RemoteInput?
)

class AssistantNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        refreshActiveNotifications()
        Log.i(TAG, "AssistantNotificationListener conectado")
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return // Ignorar nuestra propia notificación
        if (sbn.isOngoing) return

        val parsed = parseSbn(sbn) ?: return
        recentNotifications.removeAll { it.key == parsed.key }
        recentNotifications.add(0, parsed)
        while (recentNotifications.size > 25) {
            recentNotifications.removeAt(recentNotifications.lastIndex)
        }

        // Avisar al servicio activo (solo para notificarle al usuario, NUNCA responder automáticamente)
        onIncomingNotification?.invoke(parsed)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn == null) return
        recentNotifications.removeAll { it.key == sbn.key }
    }

    fun refreshActiveNotifications(): List<CapturedNotification> {
        val active = try {
            activeNotifications.orEmpty()
        } catch (_: Exception) {
            emptyArray()
        }
        val parsed = active
            .filter { !it.isOngoing && it.packageName != packageName }
            .mapNotNull { parseSbn(it) }
            .sortedByDescending { it.timestamp }
            .take(20)

        recentNotifications.clear()
        recentNotifications.addAll(parsed)
        return parsed
    }

    fun replyToNotification(query: String, replyText: String): Boolean {
        val needle = query.trim().lowercase()
        val match = recentNotifications.firstOrNull { notif ->
            notif.replyAction != null && notif.remoteInput != null && (
                needle.isEmpty() ||
                    notif.title.lowercase().contains(needle) ||
                    notif.appName.lowercase().contains(needle) ||
                    notif.packageName.lowercase().contains(needle)
            )
        } ?: return false

        val action = match.replyAction ?: return false
        val remoteInput = match.remoteInput ?: return false

        return try {
            val intent = Intent()
            val bundle = Bundle().apply {
                putCharSequence(remoteInput.resultKey, replyText)
            }
            RemoteInput.addResultsToIntent(arrayOf(remoteInput), intent, bundle)
            action.actionIntent.send(this, 0, intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Error enviando RemoteInput a ${match.appName}", e)
            false
        }
    }

    private fun parseSbn(sbn: StatusBarNotification): CapturedNotification? {
        val extras = sbn.notification.extras ?: return null
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim().orEmpty()
            .ifEmpty { extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty() }

        if (title.isEmpty() && text.isEmpty()) return null

        val appName = try {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            sbn.packageName
        }

        var replyAction: Notification.Action? = null
        var remoteInput: RemoteInput? = null
        sbn.notification.actions?.forEach { act ->
            val ri = act.remoteInputs?.firstOrNull()
            if (ri != null && replyAction == null) {
                replyAction = act
                remoteInput = ri
            }
        }

        return CapturedNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appName = appName,
            title = title,
            text = text,
            timestamp = sbn.postTime,
            replyAction = replyAction,
            remoteInput = remoteInput
        )
    }

    companion object {
        private const val TAG = "AssistantNotifListener"

        @Volatile
        var instance: AssistantNotificationListener? = null
            private set

        val recentNotifications = CopyOnWriteArrayList<CapturedNotification>()

        @Volatile
        var onIncomingNotification: ((CapturedNotification) -> Unit)? = null

        fun isConnected(): Boolean = instance != null
    }
}
