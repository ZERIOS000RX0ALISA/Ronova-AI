package com.example.domain.notifications

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class CompletionTaskKind(
    val notificationId: Int,
    val notificationTitle: String,
    val notificationBody: String
) {
    CHAT_REPLY(
        notificationId = 5101,
        notificationTitle = "Ronova AI — Response ready",
        notificationBody = "Tap to view your completed response."
    ),
    IMAGE_GENERATION(
        notificationId = 5102,
        notificationTitle = "Ronova AI — Image generation ready",
        notificationBody = "Tap to view your generated image."
    ),
    MUSIC_GENERATION(
        notificationId = 5103,
        notificationTitle = "Ronova AI — Music generation ready",
        notificationBody = "Tap to listen to your generated track."
    )
}

enum class CompletionAlertOutcome {
    SKIPPED_DISABLED,
    SKIPPED_UNDER_THRESHOLD,
    SKIPPED_NO_CONTEXT,
    SKIPPED_MISSING_PERMISSION,
    FOREGROUND_HAPTIC,
    BACKGROUND_NOTIFICATION
}

object GenerationCompletionNotifier {
    const val COMPLETION_ALERT_MIN_DURATION_MS = 8_000L
    const val CHANNEL_ID = "ronova_completion_alerts"
    private const val PREFS_NAME = "ronova_completion_alerts_prefs"
    private const val KEY_ENABLED = "completion_alerts_enabled"

    private val lifecycleRegistered = AtomicBoolean(false)
    private val startedActivities = AtomicInteger(0)

    @Volatile
    private var foregroundOverrideForTesting: Boolean? = null

    private val _alertsEnabledFlow = MutableStateFlow(true)

    fun alertsEnabledFlow(context: Context): StateFlow<Boolean> {
        val current = isCompletionAlertsEnabled(context)
        if (_alertsEnabledFlow.value != current) {
            _alertsEnabledFlow.value = current
        }
        return _alertsEnabledFlow.asStateFlow()
    }

    fun isCompletionAlertsEnabled(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, true)
        if (_alertsEnabledFlow.value != enabled) {
            _alertsEnabledFlow.value = enabled
        }
        return enabled
    }

    fun setCompletionAlertsEnabled(context: Context, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
        _alertsEnabledFlow.value = enabled
    }

    fun registerLifecycleObserver(context: Context) {
        val application = context.applicationContext as? Application ?: return
        if (!lifecycleRegistered.compareAndSet(false, true)) return

        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) {
                    startedActivities.incrementAndGet()
                }

                override fun onActivityStopped(activity: Activity) {
                    startedActivities.updateAndGet { count -> (count - 1).coerceAtLeast(0) }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            }
        )
    }

    fun isAppInForeground(): Boolean {
        foregroundOverrideForTesting?.let { return it }
        return startedActivities.get() > 0
    }

    internal fun setForegroundOverrideForTesting(inForeground: Boolean?) {
        foregroundOverrideForTesting = inForeground
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun notifyIfEligible(
        context: Context?,
        taskKind: CompletionTaskKind,
        elapsedMs: Long,
        detailText: String? = null
    ): CompletionAlertOutcome {
        if (context == null) return CompletionAlertOutcome.SKIPPED_NO_CONTEXT
        val appCtx = context.applicationContext ?: context
        if (!isCompletionAlertsEnabled(appCtx)) {
            return CompletionAlertOutcome.SKIPPED_DISABLED
        }
        if (elapsedMs <= COMPLETION_ALERT_MIN_DURATION_MS) {
            return CompletionAlertOutcome.SKIPPED_UNDER_THRESHOLD
        }

        return if (isAppInForeground()) {
            triggerGentleHaptic(appCtx)
            CompletionAlertOutcome.FOREGROUND_HAPTIC
        } else {
            val posted = postCompletionNotification(appCtx, taskKind, detailText)
            if (posted) {
                CompletionAlertOutcome.BACKGROUND_NOTIFICATION
            } else {
                CompletionAlertOutcome.SKIPPED_MISSING_PERMISSION
            }
        }
    }

    private fun triggerGentleHaptic(context: Context) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            } ?: return
            if (!vibrator.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createOneShot(25L, 90))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(25L)
            }
        }
    }

    private fun postCompletionNotification(
        context: Context,
        taskKind: CompletionTaskKind,
        detailText: String?
    ): Boolean {
        if (!hasNotificationPermission(context)) {
            return false
        }
        return runCatching {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            ensureChannel(manager)

            val launchIntent = (context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?: Intent(context, MainActivity::class.java)).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val contentIntent = PendingIntent.getActivity(
                context,
                taskKind.notificationId,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val body = detailText?.trim()?.takeIf { it.isNotEmpty() } ?: taskKind.notificationBody
            val notification = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_ronova_emblem)
                .setContentTitle(taskKind.notificationTitle)
                .setContentText(body)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setCategory(NotificationCompat.CATEGORY_STATUS)
                .setContentIntent(contentIntent)
                .build()

            manager.notify(taskKind.notificationId, notification)
            true
        }.getOrDefault(false)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Completion Alerts",
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = "Notifies when long-running replies, images, or music tracks finish in the background."
            setShowBadge(true)
        }
        manager.createNotificationChannel(channel)
    }
}
