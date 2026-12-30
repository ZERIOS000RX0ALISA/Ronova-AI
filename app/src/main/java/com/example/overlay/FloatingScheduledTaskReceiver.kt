package com.example.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.domain.overlay.FloatingScheduledAlarmScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives AlarmManager broadcasts for Orb 3 scheduled automated Agent tasks.
 */
class FloatingScheduledTaskReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != FloatingScheduledAlarmScheduler.ACTION_EXECUTE_FLOATING_TASK) return
        val taskId = intent.getStringExtra(FloatingScheduledAlarmScheduler.EXTRA_TASK_ID)?.trim().orEmpty()
        if (taskId.isEmpty()) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                FloatingScheduledAlarmScheduler.executeScheduledTask(appContext, taskId)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
