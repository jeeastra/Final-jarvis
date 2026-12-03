package com.example.service

import android.app.Notification
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.data.JarvisStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class JarvisNotif : NotificationListenerService() {

    data class NotifItem(
        val key: String,
        val pkg: String,
        val app: String,
        val title: String,
        val text: String,
        val postTime: Long,
        val replyAction: Notification.Action?,
        val priority: String
    )

    companion object {
        @Volatile
        var instance: JarvisNotif? = null
            private set

        private val activeMap = ConcurrentHashMap<String, NotifItem>()

        fun getActiveNotificationsJson(): String {
            val arr = JSONArray()
            activeMap.values.sortedByDescending { it.postTime }.take(20).forEach { n ->
                arr.put(JSONObject().apply {
                    put("key", n.key)
                    put("package", n.pkg)
                    put("app", n.app)
                    put("title", n.title)
                    put("text", n.text)
                    put("priority", n.priority)
                    put("canReply", n.replyAction != null)
                })
            }
            return arr.toString()
        }

        fun replyByKey(key: String, replyText: String): Boolean {
            val svc = instance ?: return false
            val item = activeMap[key] ?: return false
            val action = item.replyAction ?: return false
            val remoteInputs = action.remoteInputs ?: return false
            if (remoteInputs.isEmpty()) return false
            val intent = Intent()
            val bundle = Bundle()
            remoteInputs.forEach { ri -> bundle.putCharSequence(ri.resultKey, replyText) }
            RemoteInput.addResultsToIntent(remoteInputs, intent, bundle)
            return runCatching {
                action.actionIntent.send(svc, 0, intent)
                true
            }.getOrDefault(false)
        }

        fun dismissAll() {
            runCatching { instance?.cancelAllNotifications() }
            activeMap.clear()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        instance = this
        activeMap.clear()
        runCatching {
            activeNotifications?.forEach { trackNotification(it, emit = false) }
        }
        JarvisStore.appendActivity("Notification Listener connected")
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null || sbn.packageName == packageName) return
        trackNotification(sbn, emit = true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        if (sbn != null) activeMap.remove(sbn.key)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
    }

    private fun trackNotification(sbn: StatusBarNotification, emit: Boolean) {
        val extras = sbn.notification.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return

        val appName = runCatching {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        }.getOrDefault(sbn.packageName)

        val replyAction = sbn.notification.actions?.firstOrNull { act ->
            act.remoteInputs != null && act.remoteInputs.isNotEmpty()
        }

        val combined = "$appName $title $text".lowercase()
        val priority = when {
            combined.contains("whatsapp") || combined.contains("call") ||
                combined.contains("otp") || combined.contains("bank") ||
                combined.contains("debited") || combined.contains("calendar") -> "high"
            combined.contains("sale") || combined.contains("offer") ||
                combined.contains("promo") || combined.contains("discount") -> "noise"
            else -> "normal"
        }

        val item = NotifItem(sbn.key, sbn.packageName, appName, title, text, sbn.postTime, replyAction, priority)
        activeMap[sbn.key] = item

        if (emit) {
            JarvisService.instance?.dispatchEventToBrain(
                "notification",
                JSONObject().apply {
                    put("key", item.key)
                    put("package", item.pkg)
                    put("app", item.app)
                    put("title", item.title)
                    put("text", item.text)
                    put("priority", item.priority)
                }.toString()
            )
        }
    }
}
