package com.example.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.R

class RonovaAgentForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_AGENT) {
            RonovaAgentManager.getInstanceOrNull()?.stopFromUser("notification_stop")
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        val statusDetail = intent?.getStringExtra(EXTRA_STATUS_TEXT)
            ?.takeIf { it.isNotBlank() }
            ?: "Running device automation task..."
        ensureNotificationChannel()
        val notification = buildNotification(statusDetail)
        runCatching {
            val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, fgType)
        }
        return START_NOT_STICKY
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "Ronova Agent Active",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps Ronova Agent running reliably across apps with an instant tap-to-stop switch."
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        manager.createNotificationChannel(channel)
    }

    internal fun buildNotification(statusText: String): Notification {
        val stopIntent = Intent(this, RonovaAgentForegroundService::class.java).apply {
            action = ACTION_STOP_AGENT
        }
        val stopPendingIntent = PendingIntent.getService(
            this,
            REQUEST_CODE_STOP,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_ronova_emblem)
            .setContentTitle("Ronova Agent Active • Tap to Stop")
            .setContentText(statusText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(stopPendingIntent)
            .addAction(0, "Stop", stopPendingIntent)
            .build()
    }

    private fun stopForegroundCompat() {
        runCatching {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    companion object {
        const val CHANNEL_ID = "ronova_agent_channel"
        const val NOTIFICATION_ID = 4119
        const val ACTION_START_AGENT = "com.example.agent.ACTION_START_AGENT"
        const val ACTION_UPDATE_AGENT = "com.example.agent.ACTION_UPDATE_AGENT"
        const val ACTION_STOP_AGENT = "com.example.agent.ACTION_STOP_AGENT"
        const val EXTRA_STATUS_TEXT = "extra_agent_status_text"
        private const val REQUEST_CODE_STOP = 2101

        fun startOrUpdate(context: Context, statusText: String) {
            runCatching {
                val appCtx = context.applicationContext
                val intent = Intent(appCtx, RonovaAgentForegroundService::class.java).apply {
                    action = ACTION_START_AGENT
                    putExtra(EXTRA_STATUS_TEXT, statusText)
                }
                ContextCompat.startForegroundService(appCtx, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val appCtx = context.applicationContext
                appCtx.stopService(Intent(appCtx, RonovaAgentForegroundService::class.java))
            }
        }
    }
}
