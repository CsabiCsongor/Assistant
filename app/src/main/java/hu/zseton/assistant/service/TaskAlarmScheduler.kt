package hu.zseton.assistant.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import hu.zseton.assistant.AssistantApplication
import hu.zseton.assistant.data.TaskEntity
import hu.zseton.assistant.data.TriggerTypes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Calendar

object TaskAlarmScheduler {
    const val ACTION_RUN_SCHEDULED_TASK = "hu.zseton.assistant.ACTION_RUN_SCHEDULED_TASK"
    const val EXTRA_TASK_ID = "extra_scheduled_task_id"

    suspend fun scheduleAll(context: Context) {
        val app = context.applicationContext as? AssistantApplication ?: return
        val tasks = app.container.db.taskDao().getEnabled()
        for (task in tasks) {
            scheduleTask(context, task)
        }
    }

    fun scheduleTask(context: Context, task: TaskEntity) {
        if (!task.enabled) {
            cancelTask(context, task.id)
            return
        }
        val triggerAtMs = computeNextTriggerMs(task) ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = buildPendingIntent(context, task.id)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            }
        } catch (_: Exception) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pi)
            } catch (_: Exception) {
            }
        }
    }

    fun cancelTask(context: Context, taskId: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        am.cancel(buildPendingIntent(context, taskId))
    }

    private fun buildPendingIntent(context: Context, taskId: Long): PendingIntent {
        val intent = Intent(context, ScheduledTaskReceiver::class.java).apply {
            action = ACTION_RUN_SCHEDULED_TASK
            putExtra(EXTRA_TASK_ID, taskId)
        }
        return PendingIntent.getBroadcast(
            context,
            (taskId % Int.MAX_VALUE).toInt(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun computeNextTriggerMs(task: TaskEntity, nowMs: Long = System.currentTimeMillis()): Long? {
        val cfg = TaskTriggerEvaluator.parseConfig(task.triggerConfigJson)
        return when (task.triggerType) {
            TriggerTypes.SCHEDULE_ONCE -> {
                val atMs = cfg.optLong("trigger_at_ms", -1L)
                if (atMs > 0 && task.lastTriggeredAt == null) {
                    if (atMs <= nowMs) nowMs + 1_000L else atMs
                } else null
            }
            TriggerTypes.SCHEDULE_DAILY -> {
                val h = cfg.optInt("hour", -1)
                val m = cfg.optInt("minute", -1)
                if (h !in 0..23 || m !in 0..59) return null
                val cal = Calendar.getInstance().apply {
                    timeInMillis = nowMs
                    set(Calendar.HOUR_OF_DAY, h)
                    set(Calendar.MINUTE, m)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                if (cal.timeInMillis <= nowMs) {
                    cal.add(Calendar.DAY_OF_YEAR, 1)
                }
                cal.timeInMillis
            }
            TriggerTypes.SCHEDULE_INTERVAL -> {
                val mins = cfg.optInt("interval_minutes", 60).coerceAtLeast(1)
                val base = task.lastTriggeredAt ?: task.createdAt
                val next = base + mins * 60_000L
                if (next <= nowMs) nowMs + 5_000L else next
            }
            else -> null
        }
    }
}

class ScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TaskAlarmScheduler.ACTION_RUN_SCHEDULED_TASK) return
        val taskId = intent.getLongExtra(TaskAlarmScheduler.EXTRA_TASK_ID, -1L)
        if (taskId <= 0L) return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as AssistantApplication
                val task = app.container.db.taskDao().getById(taskId) ?: return@launch
                if (!task.enabled) return@launch

                if (task.triggerType == TriggerTypes.SCHEDULE_ONCE) {
                    app.container.db.taskDao().setEnabled(task.id, false)
                }
                app.container.agent.executeAutonomousTask(task, "Időzített feladat")

                // Reschedule recurring tasks for next occurrence
                if (task.triggerType == TriggerTypes.SCHEDULE_DAILY || task.triggerType == TriggerTypes.SCHEDULE_INTERVAL) {
                    val refreshed = app.container.db.taskDao().getById(taskId)
                    if (refreshed != null && refreshed.enabled) {
                        TaskAlarmScheduler.scheduleTask(context.applicationContext, refreshed)
                    }
                }
                AssistantMonitorService.syncWithTasks(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
