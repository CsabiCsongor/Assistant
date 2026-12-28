package hu.zseton.assistant.service

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.util.concurrent.CopyOnWriteArrayList

data class CapturedNotification(
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val timestamp: Long
)

class AssistantNotificationListener : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        isConnected = true
        try {
            activeNotifications?.forEach { record(it, emit = false) }
        } catch (_: Exception) {
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        isConnected = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return // Ignore our own notifications
        record(sbn, emit = true)
    }

    private fun record(sbn: StatusBarNotification, emit: Boolean) {
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString()?.trim() ?: ""
        if (title.isBlank() && text.isBlank()) return

        val appName = try {
            val ai = packageManager.getApplicationInfo(sbn.packageName, 0)
            packageManager.getApplicationLabel(ai).toString()
        } catch (_: Exception) {
            sbn.packageName
        }

        val item = CapturedNotification(
            packageName = sbn.packageName,
            appName = appName,
            title = title,
            text = text,
            timestamp = sbn.postTime
        )

        recent.add(0, item)
        while (recent.size > 50) {
            recent.removeAt(recent.lastIndex)
        }
        if (emit) {
            _events.tryEmit(item)
        }
    }

    companion object {
        @Volatile
        var isConnected: Boolean = false
            private set

        private val recent = CopyOnWriteArrayList<CapturedNotification>()
        private val _events = MutableSharedFlow<CapturedNotification>(extraBufferCapacity = 32)
        val events: SharedFlow<CapturedNotification> = _events.asSharedFlow()

        fun getRecent(limit: Int = 20): List<CapturedNotification> = recent.take(limit)
    }
}
