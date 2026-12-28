package hu.zseton.assistant.tools

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.content.ContextCompat
import hu.zseton.assistant.MainActivity
import hu.zseton.assistant.R
import hu.zseton.assistant.service.DynamicIslandOverlay
import hu.zseton.assistant.service.NotificationActionReceiver
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

object NotificationHelper {
    const val CHANNEL_MONITOR = "assistant_monitor_channel"
    const val CHANNEL_TASK_ALERTS = "assistant_task_alerts"
    const val CHANNEL_GENERAL = "assistant_general"
    const val MONITOR_NOTIFICATION_ID = 1001
    const val KEY_TEXT_REPLY = "key_assistant_direct_reply"

    private val nextAlertId = AtomicInteger(2000)

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val monitor = NotificationChannel(
                CHANNEL_MONITOR,
                "Háttérfigyelés",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Folyamatos háttérfigyelés az aktív feladatokhoz."
                setShowBadge(false)
            }

            val alerts = NotificationChannel(
                CHANNEL_TASK_ALERTS,
                "Asszisztens értesítések",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Interaktív értesítések és aktív feladatok riasztásai."
                enableVibration(true)
            }

            val general = NotificationChannel(
                CHANNEL_GENERAL,
                "Általános értesítések",
                NotificationManager.IMPORTANCE_DEFAULT
            )

            nm.createNotificationChannels(listOf(monitor, alerts, general))
        }
    }

    fun buildMonitorNotification(context: Context, statusText: String): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_MONITOR)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Asszisztens")
            .setContentText(statusText)
            .setOngoing(true)
            .setContentIntent(pi)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    /**
     * Posts an interactive Android notification with:
     * - Inline Direct Reply ("Válasz")
     * - Optional Pause Task action ("Szüneteltetés")
     * - Dismiss action ("Kész")
     * - Xiaomi HyperOS Focus / Hyper Island metadata extras
     * - Interactive top Dynamic Island overlay pill (if overlay permission is granted)
     */
    fun showInteractiveAlert(
        context: Context,
        title: String,
        message: String,
        taskId: Long? = null,
        notificationId: Int? = null,
        showIsland: Boolean = true
    ): Int {
        ensureChannels(context)
        val notifId = notificationId ?: nextAlertId.incrementAndGet()

        if (showIsland) {
            DynamicIslandOverlay.show(
                context = context,
                title = title,
                message = message,
                taskId = taskId,
                notificationId = notifId,
                expandedInitially = true
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return notifId
        }

        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("open_tab", "chat")
        }
        val openPi = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 1. Direct Reply action ("Válasz")
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Válasz az Asszisztensnek...")
            .build()

        val replyIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_DIRECT_REPLY
            putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
            putExtra(NotificationActionReceiver.EXTRA_TITLE, title)
            if (taskId != null) putExtra(NotificationActionReceiver.EXTRA_TASK_ID, taskId)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPi = PendingIntent.getBroadcast(context, notifId * 10 + 1, replyIntent, replyFlags)
        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Válasz",
            replyPi
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()

        // 2. Dismiss action ("Kész")
        val dismissIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_DISMISS
            putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
        }
        val dismissPi = PendingIntent.getBroadcast(
            context,
            notifId * 10 + 2,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_TASK_ALERTS)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(message.lines().firstOrNull() ?: message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(openPi)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .addAction(replyAction)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Kész", dismissPi)
            .addExtras(buildXiaomiHyperIslandExtras(title, message))

        // 3. Pause task action if tied to a background task
        if (taskId != null && taskId > 0) {
            val pauseIntent = Intent(context, NotificationActionReceiver::class.java).apply {
                action = NotificationActionReceiver.ACTION_PAUSE_TASK
                putExtra(NotificationActionReceiver.EXTRA_NOTIF_ID, notifId)
                putExtra(NotificationActionReceiver.EXTRA_TASK_ID, taskId)
            }
            val pausePi = PendingIntent.getBroadcast(
                context,
                notifId * 10 + 3,
                pauseIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_media_pause, "Szünet", pausePi)
        }

        NotificationManagerCompat.from(context).notify(notifId, builder.build())
        return notifId
    }

    /**
     * Attaches Xiaomi HyperOS Focus Notification / Hyper Island payload extras.
     */
    private fun buildXiaomiHyperIslandExtras(title: String, message: String): Bundle {
        val shortMsg = message.replace("\n", " ").take(48)
        val paramJson = JSONObject().apply {
            put("param_v2", JSONObject().apply {
                put("business", "assistant")
                put("ticker", title.take(28))
                put("enableFloat", true)
                put("updatable", true)
                put("islandFirstFloat", true)
                put("baseInfo", JSONObject().apply {
                    put("type", 1)
                    put("title", title.take(36))
                    put("content", shortMsg)
                    put("subTitle", "Asszisztens")
                })
                put("param_island", JSONObject().apply {
                    put("islandProperty", 1)
                    put("smallIslandArea", JSONObject().apply {
                        put("title", title.take(18))
                    })
                    put("bigIslandArea", JSONObject().apply {
                        put("fixedWidthDigitInfo", JSONObject().apply {
                            put("title", title.take(24))
                            put("content", shortMsg)
                        })
                    })
                })
            })
        }
        return Bundle().apply {
            putBoolean("miui.focus.enable", true)
            putString("miui.focus.param", paramJson.toString())
        }
    }
}

class TtsManager(context: Context) {
    private var tts: TextToSpeech? = null
    @Volatile
    private var ready = false
    private var pendingText: String? = null

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val hu = Locale("hu", "HU")
                val res = tts?.setLanguage(hu)
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
                ready = true
                pendingText?.let {
                    pendingText = null
                    speak(it)
                }
            }
        }
    }

    fun speak(text: String) {
        val clean = text
            .replace(Regex("[*_#`~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(1000)
        if (clean.isBlank()) return
        if (!ready) {
            pendingText = clean
            return
        }
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "assistant_tts_${System.currentTimeMillis()}")
    }

    fun stop() {
        tts?.stop()
    }
}
