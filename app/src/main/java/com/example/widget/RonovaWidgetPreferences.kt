package com.example.widget

import android.content.Context

data class WidgetConnectionSnapshot(
    val isReady: Boolean,
    val statusText: String,
    val updatedAtMs: Long
)

object RonovaWidgetPreferences {
    private const val PREFS_NAME = "ronova_widget_prefs"
    private const val SERVER_PREFS_NAME = "ronova_server_prefs"
    private const val KEY_HAS_STATUS = "has_status"
    private const val KEY_IS_READY = "is_ready"
    private const val KEY_UPDATED_AT_MS = "updated_at_ms"
    private const val KEY_SERVER_IS_CONNECTED = "is_connected"

    fun readSnapshot(context: Context): WidgetConnectionSnapshot {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val isReady = if (prefs.getBoolean(KEY_HAS_STATUS, false)) {
            prefs.getBoolean(KEY_IS_READY, false)
        } else {
            context.getSharedPreferences(SERVER_PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_SERVER_IS_CONNECTED, false)
        }
        val updatedAtMs = prefs.getLong(KEY_UPDATED_AT_MS, 0L)
        return WidgetConnectionSnapshot(
            isReady = isReady,
            statusText = if (isReady) "Ready" else "Offline",
            updatedAtMs = updatedAtMs
        )
    }

    fun writeStatus(
        context: Context,
        isReady: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hadStatus = prefs.getBoolean(KEY_HAS_STATUS, false)
        val prevReady = prefs.getBoolean(KEY_IS_READY, false)
        if (hadStatus && prevReady == isReady) {
            return false
        }
        prefs.edit()
            .putBoolean(KEY_HAS_STATUS, true)
            .putBoolean(KEY_IS_READY, isReady)
            .putLong(KEY_UPDATED_AT_MS, nowMs)
            .apply()
        return true
    }
}
