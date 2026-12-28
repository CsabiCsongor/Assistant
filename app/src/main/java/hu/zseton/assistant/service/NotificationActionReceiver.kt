package hu.zseton.assistant.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import hu.zseton.assistant.AssistantApplication
import hu.zseton.assistant.tools.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        val taskId = intent.getLongExtra(EXTRA_TASK_ID, -1L)

        when (action) {
            ACTION_DISMISS -> {
                if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
                DynamicIslandOverlay.dismiss()
            }
            ACTION_PAUSE_TASK -> {
                if (notifId > 0) NotificationManagerCompat.from(context).cancel(notifId)
                DynamicIslandOverlay.dismiss()
                if (taskId > 0) {
                    val pending = goAsync()
                    CoroutineScope(Dispatchers.IO).launch {
                        try {
                            val app = context.applicationContext as AssistantApplication
                            app.container.db.taskDao().setEnabled(taskId, false)
                            AssistantMonitorService.syncWithTasks(context.applicationContext)
                        } finally {
                            pending.finish()
                        }
                    }
                }
            }
            ACTION_DIRECT_REPLY -> {
                val results = RemoteInput.getResultsFromIntent(intent) ?: return
                val replyText = results.getCharSequence(NotificationHelper.KEY_TEXT_REPLY)?.toString()?.trim()
                if (replyText.isNullOrBlank()) return

                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val app = context.applicationContext as AssistantApplication
                        val result = app.container.agent.handleUserMessage(replyText)
                        NotificationHelper.showInteractiveAlert(
                            context = context.applicationContext,
                            title = "Asszisztens",
                            message = result.replyText,
                            taskId = if (taskId > 0) taskId else null,
                            notificationId = if (notifId > 0) notifId else null,
                            showIsland = true
                        )
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_DIRECT_REPLY = "hu.zseton.assistant.ACTION_DIRECT_REPLY"
        const val ACTION_PAUSE_TASK = "hu.zseton.assistant.ACTION_PAUSE_TASK"
        const val ACTION_DISMISS = "hu.zseton.assistant.ACTION_DISMISS"
        const val EXTRA_NOTIF_ID = "extra_notif_id"
        const val EXTRA_TASK_ID = "extra_task_id"
        const val EXTRA_TITLE = "extra_title"
    }
}
