package com.example.domain.overlay

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.agent.RonovaAgentManager
import com.example.domain.ronova.RonovaServerStore
import com.example.overlay.FloatingScheduledTaskReceiver
import com.example.rotevia.RoTeViaScheduler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Schedules and triggers Orb 3 automated Agent tasks via exact [AlarmManager] alarms.
 */
object FloatingScheduledAlarmScheduler {

    const val ACTION_EXECUTE_FLOATING_TASK = "com.example.action.EXECUTE_FLOATING_SCHEDULED_TASK"
    const val EXTRA_TASK_ID = "extra_floating_task_id"
    private const val CHANNEL_ID = "ronova_floating_scheduled_tasks"

    fun scheduleTaskAlarm(
        context: Context,
        task: FloatingScheduledTask,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (!task.enabled) {
            cancelTaskAlarm(context, task.id)
            return false
        }
        val triggerMs = RoTeViaScheduler.computeNextTriggerMillis(task.timeHhMm, nowMs) ?: return false
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val pendingIntent = buildPendingIntent(context, task.id)
        return runCatching {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
            if (canExact) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMs, pendingIntent)
            }
            true
        }.getOrDefault(false)
    }

    fun cancelTaskAlarm(context: Context, taskId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarmManager.cancel(buildPendingIntent(context, taskId))
        }
    }

    fun rescheduleAllEnabled(context: Context, nowMs: Long = System.currentTimeMillis()): Int {
        val store = FloatingOverlayPreferencesStore.getInstance(context)
        var scheduledCount = 0
        store.scheduledTasks.value.forEach { task ->
            if (task.enabled) {
                if (scheduleTaskAlarm(context, task, nowMs)) {
                    scheduledCount += 1
                }
            } else {
                cancelTaskAlarm(context, task.id)
            }
        }
        return scheduledCount
    }

    suspend fun executeScheduledTask(context: Context, taskId: String): Boolean {
        val appCtx = context.applicationContext
        val store = FloatingOverlayPreferencesStore.getInstance(appCtx)
        val task = store.scheduledTasks.value.firstOrNull { it.id == taskId } ?: return false
        if (!task.enabled) return false

        // Schedule next day's recurrence first so it never drifts or drops.
        scheduleTaskAlarm(appCtx, task, System.currentTimeMillis() + 61_000L)

        val serverStore = RonovaServerStore.getInstance(appCtx)
        val server = serverStore.state.value
        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
            store.markTaskExecuted(task.id, "Skipped: Server disconnected")
            postNotification(
                appCtx,
                title = "Scheduled Task Skipped",
                message = "Connect to Ronova Server to run \"${task.prompt.take(50)}\".",
                notificationId = task.id.hashCode()
            )
            return false
        }

        val agentManager = RonovaAgentManager.getInstance(appCtx, serverStore)
        withContext(Dispatchers.Main) {
            store.setCompanionState(CompanionState.ACTION)
            agentManager.startTask(goalOverride = task.prompt)
        }
        store.markTaskExecuted(task.id, "Triggered at ${task.timeHhMm}")
        postNotification(
            appCtx,
            title = "Ronova Scheduled Agent",
            message = "${task.timeHhMm} • ${task.prompt.take(80)}",
            notificationId = task.id.hashCode()
        )
        return true
    }

    fun postNotification(
        context: Context,
        title: String,
        message: String,
        notificationId: Int
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "Ronova Scheduled Agent Tasks",
                        NotificationManager.IMPORTANCE_DEFAULT
                    )
                )
            }
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(notificationId, notif) }
    }

    private fun buildPendingIntent(context: Context, taskId: String): PendingIntent {
        val intent = Intent(context.applicationContext, FloatingScheduledTaskReceiver::class.java).apply {
            action = ACTION_EXECUTE_FLOATING_TASK
            putExtra(EXTRA_TASK_ID, taskId)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(
            context.applicationContext,
            taskId.hashCode(),
            intent,
            flags
        )
    }
}
