package com.example.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.example.R

class RonovaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val snapshot = RonovaWidgetPreferences.readSnapshot(context)
        val views = RonovaWidgetUpdater.buildRemoteViews(context, snapshot)
        appWidgetIds.forEach { widgetId ->
            appWidgetManager.updateAppWidget(widgetId, views)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val snapshot = RonovaWidgetPreferences.readSnapshot(context)
        val views = RonovaWidgetUpdater.buildRemoteViews(context, snapshot)
        appWidgetManager.updateAppWidget(appWidgetId, views)
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        RonovaWidgetUpdater.refreshAllWidgets(context)
    }
}

object RonovaWidgetUpdater {

    fun buildRemoteViews(
        context: Context,
        snapshot: WidgetConnectionSnapshot = RonovaWidgetPreferences.readSnapshot(context)
    ): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.ronova_widget_4x1)

        val statusLabel = if (snapshot.isReady) {
            context.getString(R.string.widget_status_ready)
        } else {
            context.getString(R.string.widget_status_offline)
        }
        val statusColor = ContextCompat.getColor(
            context,
            if (snapshot.isReady) R.color.widget_status_ready else R.color.widget_status_offline
        )
        val dotDrawable = if (snapshot.isReady) {
            R.drawable.bg_ronova_widget_dot_ready
        } else {
            R.drawable.bg_ronova_widget_dot_offline
        }

        views.setTextViewText(R.id.widget_status_text, statusLabel)
        views.setTextColor(R.id.widget_status_text, statusColor)
        views.setImageViewResource(R.id.widget_status_dot, dotDrawable)

        views.setOnClickPendingIntent(
            R.id.widget_header_open_chat,
            buildActionPendingIntent(context, WidgetLaunchAction.OPEN_LAST_CHAT)
        )
        views.setOnClickPendingIntent(
            R.id.widget_ask_new_chat_bar,
            buildActionPendingIntent(context, WidgetLaunchAction.NEW_CHAT_FOCUS)
        )
        views.setOnClickPendingIntent(
            R.id.widget_voice_button,
            buildActionPendingIntent(context, WidgetLaunchAction.VOICE_INPUT)
        )
        return views
    }

    fun buildActionPendingIntent(
        context: Context,
        action: WidgetLaunchAction
    ): PendingIntent {
        val intent = when (action) {
            WidgetLaunchAction.OPEN_LAST_CHAT ->
                RonovaWidgetContract.createLaunchIntent(context, action)
            WidgetLaunchAction.NEW_CHAT_FOCUS ->
                RonovaWidgetContract.createQuickAskIntent(context, autoStartVoice = false)
            WidgetLaunchAction.VOICE_INPUT ->
                RonovaWidgetContract.createQuickAskIntent(context, autoStartVoice = true)
        }
        return PendingIntent.getActivity(
            context,
            action.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun syncConnectionStatus(
        context: Context,
        isReady: Boolean,
        forceRefresh: Boolean = false
    ) {
        val appContext = context.applicationContext ?: context
        val changed = RonovaWidgetPreferences.writeStatus(appContext, isReady)
        if (!changed && !forceRefresh) return
        pushWidgetUpdate(appContext)
    }

    fun refreshAllWidgets(context: Context) {
        val appContext = context.applicationContext ?: context
        pushWidgetUpdate(appContext)
    }

    private fun pushWidgetUpdate(context: Context) {
        runCatching {
            val manager = AppWidgetManager.getInstance(context) ?: return@runCatching
            val componentName = ComponentName(context, RonovaWidgetProvider::class.java)
            val widgetIds = manager.getAppWidgetIds(componentName)
            if (widgetIds == null || widgetIds.isEmpty()) return@runCatching
            val views = buildRemoteViews(context, RonovaWidgetPreferences.readSnapshot(context))
            widgetIds.forEach { widgetId ->
                manager.updateAppWidget(widgetId, views)
            }
        }
    }
}
