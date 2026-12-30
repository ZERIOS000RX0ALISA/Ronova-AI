package com.example.overlay

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.example.domain.overlay.FloatingOverlayPreferencesStore
import com.example.domain.overlay.FloatingScheduledAlarmScheduler

/**
 * Restores scheduled exact alarms and restarts the Floating Overlay Service (if previously enabled)
 * after device reboot or app package update.
 */
class FloatingOverlayBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val appContext = context.applicationContext
        FloatingScheduledAlarmScheduler.rescheduleAllEnabled(appContext)
        val settings = FloatingOverlayPreferencesStore.getInstance(appContext).settings.value
        if (settings.overlayEnabled && Settings.canDrawOverlays(appContext)) {
            RonovaFloatingOverlayService.start(appContext)
        }
    }
}
