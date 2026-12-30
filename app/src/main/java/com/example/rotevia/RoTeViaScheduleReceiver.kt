package com.example.rotevia

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.domain.rotevia.AuditLogEntry
import com.example.domain.rotevia.AuditOutcome
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.ScheduledNoteParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class RoTeViaScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val scheduleId = intent.getStringExtra(EXTRA_SCHEDULE_ID) ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val localStore = RoTeViaLocalStore.getInstance(context.applicationContext)
                val note = localStore.schedules.value.firstOrNull { it.id == scheduleId } ?: return@launch
                val inferredPkg = ScheduledNoteParser.inferTargetPackage(note)
                if (inferredPkg != null && localStore.isPackageBlacklisted(inferredPkg)) {
                    localStore.recordLocalAudit(
                        AuditLogEntry(
                            layer = "rotevia_schedule",
                            action = "execute_schedule",
                            commandPreview = note.rawNote.take(80),
                            classification = "write",
                            outcome = AuditOutcome.BLOCKED_BLACKLIST,
                            detail = "Blocked package: $inferredPkg"
                        )
                    )
                    RoTeViaScheduler.postNotification(
                        context = context,
                        title = "Scheduled note blocked",
                        message = "Blocked by App Blacklist ($inferredPkg).",
                        notificationId = scheduleId.hashCode()
                    )
                    return@launch
                }

                if (note.executionTarget == "server") {
                    RoTeViaScheduler.postNotification(
                        context = context,
                        title = "Server task due (${note.timeHhMm})",
                        message = note.goal,
                        notificationId = scheduleId.hashCode()
                    )
                    return@launch
                }

                if (!note.preApproved) {
                    RoTeViaScheduler.enqueuePendingApproval(note)
                    RoTeViaScheduler.postNotification(
                        context = context,
                        title = "Approval required (${note.timeHhMm})",
                        message = "${note.goal}${note.target?.let { " -> $it" }.orEmpty()}",
                        notificationId = scheduleId.hashCode()
                    )
                    localStore.recordLocalAudit(
                        AuditLogEntry(
                            layer = "rotevia_schedule",
                            action = "due_requires_approval",
                            commandPreview = note.rawNote.take(80),
                            classification = "write",
                            outcome = AuditOutcome.AUTO_READ,
                            detail = "Waiting for user approval"
                        )
                    )
                } else {
                    RoTeViaScheduler.executeApprovedDeviceNote(context.applicationContext, note)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_SCHEDULE_ID = "extra_rotevia_schedule_id"
    }
}
