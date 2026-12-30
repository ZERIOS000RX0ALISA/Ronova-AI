package com.example.rotevia

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.agent.RonovaAgentAccessibilityService
import com.example.domain.rotevia.AuditLogEntry
import com.example.domain.rotevia.AuditOutcome
import com.example.domain.rotevia.RoTeViaApiClient
import com.example.domain.rotevia.RoTeViaConstants
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.ScheduledNote
import com.example.domain.rotevia.ScheduledNoteParser
import com.example.domain.rotevia.ShizukuBridge
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar

object RoTeViaScheduler {
    private const val CHANNEL_ID = "ronova_rotevia_schedules"
    private val _pendingApprovalNote = MutableStateFlow<ScheduledNote?>(null)
    val pendingApprovalNote: StateFlow<ScheduledNote?> = _pendingApprovalNote.asStateFlow()

    fun enqueuePendingApproval(note: ScheduledNote) {
        _pendingApprovalNote.value = note
    }

    fun dismissPendingApproval() {
        _pendingApprovalNote.value = null
    }

    fun computeNextTriggerMillis(timeHhMm: String, nowMs: Long = System.currentTimeMillis()): Long? {
        val parts = ScheduledNoteParser.normalizeDigits(timeHhMm.trim()).split(':')
        if (parts.size != 2) return null
        val hour = parts[0].toIntOrNull()?.takeIf { it in 0..23 } ?: return null
        val minute = parts[1].toIntOrNull()?.takeIf { it in 0..59 } ?: return null
        val cal = Calendar.getInstance().apply {
            timeInMillis = nowMs
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= nowMs) {
                add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return cal.timeInMillis
    }

    fun scheduleDeviceNote(context: Context, note: ScheduledNote): Boolean {
        if (note.executionTarget == "server") return false
        val triggerMs = computeNextTriggerMillis(note.timeHhMm) ?: return false
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val pendingIntent = buildPendingIntent(context, note.id)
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

    fun cancelScheduledNote(context: Context, scheduleId: String) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        alarmManager.cancel(buildPendingIntent(context, scheduleId))
    }

    suspend fun syncAndPollSchedules(
        context: Context,
        baseUrl: String,
        username: String,
        pin: String,
        apiClient: RoTeViaApiClient = RoTeViaApiClient()
    ): Result<List<ScheduledNote>> {
        val localStore = RoTeViaLocalStore.getInstance(context)
        val result = apiClient.fetchSchedules(baseUrl, username, pin)
        result.onSuccess { remoteList ->
            localStore.replaceSchedules(remoteList)
            val notified = localStore.getLastNotifiedScheduleReports()
            remoteList.forEach { note ->
                if (note.executionTarget == "device" && note.status.equals("scheduled", ignoreCase = true)) {
                    scheduleDeviceNote(context, note)
                }
                if (note.executionTarget == "server" && !note.lastReport.isNullOrBlank()) {
                    val reportKey = "${note.id}|${note.lastReport.hashCode()}"
                    if (reportKey !in notified) {
                        localStore.markScheduleReportNotified(reportKey)
                        postNotification(
                            context = context,
                            title = "Report ready: ${note.goal.take(40)}",
                            message = note.lastReport.take(180),
                            notificationId = note.id.hashCode()
                        )
                    }
                }
            }
        }
        return result
    }

    suspend fun executeApprovedDeviceNote(context: Context, note: ScheduledNote): String {
        val localStore = RoTeViaLocalStore.getInstance(context)
        val inferredPkg = ScheduledNoteParser.inferTargetPackage(note)
        if (inferredPkg != null && localStore.isPackageBlacklisted(inferredPkg)) {
            localStore.recordLocalAudit(
                AuditLogEntry(
                    layer = "rotevia_schedule",
                    action = "execute_schedule",
                    commandPreview = note.rawNote.take(80),
                    classification = "write",
                    outcome = AuditOutcome.BLOCKED_BLACKLIST,
                    detail = RoTeViaConstants.BLOCKED_BLACKLIST
                )
            )
            return RoTeViaConstants.BLOCKED_BLACKLIST
        }

        val lower = "${note.goal} ${note.rawNote}".lowercase()
        val detail = when {
            lower.contains("call") || lower.contains("اتصل") || lower.contains("مكالمة") -> {
                val phone = note.target?.filter { it.isDigit() || it == '+' }.orEmpty()
                val hasCallPerm = ContextCompat.checkSelfPermission(
                    context,
                    android.Manifest.permission.CALL_PHONE
                ) == PackageManager.PERMISSION_GRANTED
                val action = if (hasCallPerm && phone.isNotEmpty()) Intent.ACTION_CALL else Intent.ACTION_DIAL
                val intent = Intent(action, Uri.parse("tel:$phone")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching {
                    context.startActivity(intent)
                    if (hasCallPerm) "Placed call to $phone" else "Opened dialer for $phone"
                }.getOrElse { it.localizedMessage ?: "Failed to open dialer" }
            }

            inferredPkg == "com.whatsapp" -> {
                val profile = localStore.settings.value.rotevia.calibratedActions["com.whatsapp"]
                val message = note.payload ?: note.goal
                if (profile != null && note.preApproved && localStore.settings.value.rotevia.authorityLayerEnabled) {
                    val service = RonovaAgentAccessibilityService.getInstanceOrNull()
                    val (w, h) = service?.getScreenMetrics() ?: (1080 to 2400)
                    val res = ShizukuBridge.getInstance(context).executeCalibratedSend(
                        context = context,
                        profile = profile,
                        message = message,
                        targetPhoneOrHandle = note.target,
                        screenWidth = w,
                        screenHeight = h,
                        isKeyboardOpen = service?.isSoftKeyboardVisible() ?: false,
                        resolveLiveBoundsByResourceId = { pkg, resId ->
                            service?.findNodeBoundsByResourceId(pkg, resId)
                        }
                    )
                    if (res.isSuccess) "Sent WhatsApp message via calibrated profile"
                    else res.stderr.ifBlank { "WhatsApp send failed" }
                } else {
                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, message)
                        setPackage("com.whatsapp")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    runCatching {
                        context.startActivity(intent)
                        "Opened WhatsApp with pre-filled message"
                    }.getOrElse { it.localizedMessage ?: "Unable to open WhatsApp" }
                }
            }

            lower.contains("sms") || lower.contains("رسالة نصية") -> {
                val target = note.target.orEmpty()
                val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$target")).apply {
                    putExtra("sms_body", note.payload ?: note.goal)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    context.startActivity(intent)
                    "Opened SMS composer"
                }.getOrElse { it.localizedMessage ?: "Unable to open SMS" }
            }

            lower.contains("alarm") || lower.contains("منبه") -> {
                val parts = note.timeHhMm.split(':')
                val h = parts.getOrNull(0)?.toIntOrNull() ?: 7
                val m = parts.getOrNull(1)?.toIntOrNull() ?: 0
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_HOUR, h)
                    putExtra(AlarmClock.EXTRA_MINUTES, m)
                    putExtra(AlarmClock.EXTRA_MESSAGE, note.payload ?: note.goal)
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    context.startActivity(intent)
                    "Opened alarm setup for ${note.timeHhMm}"
                }.getOrElse { it.localizedMessage ?: "Unable to set alarm" }
            }

            else -> {
                postNotification(
                    context = context,
                    title = "Scheduled note (${note.timeHhMm})",
                    message = note.rawNote,
                    notificationId = note.id.hashCode()
                )
                "Displayed reminder notification"
            }
        }

        localStore.recordLocalAudit(
            AuditLogEntry(
                layer = "rotevia_schedule",
                action = "execute_schedule",
                commandPreview = note.rawNote.take(80),
                classification = "write",
                outcome = AuditOutcome.APPROVED,
                detail = detail
            )
        )
        return detail
    }

    fun postNotification(
        context: Context,
        title: String,
        message: String,
        notificationId: Int
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Ronova Scheduled Notes",
                NotificationManager.IMPORTANCE_DEFAULT
            )
            nm.createNotificationChannel(channel)
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(notificationId, notif) }
    }

    private fun buildPendingIntent(context: Context, scheduleId: String): PendingIntent {
        val intent = Intent(context, RoTeViaScheduleReceiver::class.java).apply {
            action = "com.example.rotevia.TRIGGER_SCHEDULE"
            putExtra(RoTeViaScheduleReceiver.EXTRA_SCHEDULE_ID, scheduleId)
        }
        return PendingIntent.getBroadcast(
            context,
            scheduleId.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
