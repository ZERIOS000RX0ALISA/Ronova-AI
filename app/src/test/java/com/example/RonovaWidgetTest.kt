package com.example

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.LayoutInflater
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.example.widget.RonovaWidgetContract
import com.example.widget.RonovaWidgetPreferences
import com.example.widget.RonovaWidgetProvider
import com.example.widget.RonovaWidgetUpdater
import com.example.widget.WidgetConnectionSnapshot
import com.example.widget.WidgetLaunchAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaWidgetTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("ronova_widget_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("ronova_server_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun `preferences persist ready and offline status passively and skip duplicate writes`() {
        // Fallback reads server prefs before any explicit widget write
        context.getSharedPreferences("ronova_server_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("is_connected", true)
            .commit()
        assertTrue(RonovaWidgetPreferences.readSnapshot(context).isReady)
        assertEquals("Ready", RonovaWidgetPreferences.readSnapshot(context).statusText)

        // First explicit write records timestamp & marks changed = true
        assertTrue(RonovaWidgetPreferences.writeStatus(context, isReady = false, nowMs = 1000L))
        val offlineSnap = RonovaWidgetPreferences.readSnapshot(context)
        assertFalse(offlineSnap.isReady)
        assertEquals("Offline", offlineSnap.statusText)
        assertEquals(1000L, offlineSnap.updatedAtMs)

        // Redundant write with same state returns false (no redundant widget redraws)
        assertFalse(RonovaWidgetPreferences.writeStatus(context, isReady = false, nowMs = 2000L))
        assertEquals(1000L, RonovaWidgetPreferences.readSnapshot(context).updatedAtMs)

        // State flip triggers update
        assertTrue(RonovaWidgetPreferences.writeStatus(context, isReady = true, nowMs = 3000L))
        assertTrue(RonovaWidgetPreferences.readSnapshot(context).isReady)
        assertEquals("Ready", RonovaWidgetPreferences.readSnapshot(context).statusText)
    }

    @Test
    fun `contract creates launch intents and consumes action once so rotations do not replay`() {
        WidgetLaunchAction.entries.forEach { expectedAction ->
            val intent = RonovaWidgetContract.createLaunchIntent(context, expectedAction)
            assertEquals(expectedAction, RonovaWidgetContract.extractWidgetAction(intent))

            // Consume removes extra & widget action so configuration changes don't re-trigger
            val consumed = RonovaWidgetContract.consumeWidgetAction(intent)
            assertEquals(expectedAction, consumed)
            assertNull(RonovaWidgetContract.extractWidgetAction(intent))
            assertNull(RonovaWidgetContract.consumeWidgetAction(intent))
        }
    }

    @Test
    fun `pending intents use FLAG_IMMUTABLE and target QuickAskActivity for ask and mic`() {
        val openPi = RonovaWidgetUpdater.buildActionPendingIntent(context, WidgetLaunchAction.OPEN_LAST_CHAT)
        val newChatPi = RonovaWidgetUpdater.buildActionPendingIntent(context, WidgetLaunchAction.NEW_CHAT_FOCUS)
        val voicePi = RonovaWidgetUpdater.buildActionPendingIntent(context, WidgetLaunchAction.VOICE_INPUT)

        assertNotEquals(openPi, newChatPi)
        assertNotEquals(newChatPi, voicePi)

        val shadowOpen = Shadows.shadowOf(openPi)
        val shadowNew = Shadows.shadowOf(newChatPi)
        val shadowVoice = Shadows.shadowOf(voicePi)

        assertTrue((shadowOpen.flags and PendingIntent.FLAG_IMMUTABLE) != 0)
        assertTrue((shadowNew.flags and PendingIntent.FLAG_IMMUTABLE) != 0)
        assertTrue((shadowVoice.flags and PendingIntent.FLAG_IMMUTABLE) != 0)

        assertEquals(
            MainActivity::class.java.name,
            shadowOpen.savedIntent.component?.className
        )
        assertEquals(
            WidgetLaunchAction.OPEN_LAST_CHAT,
            RonovaWidgetContract.extractWidgetAction(shadowOpen.savedIntent)
        )

        assertEquals(
            com.example.widget.QuickAskActivity::class.java.name,
            shadowNew.savedIntent.component?.className
        )
        assertFalse(RonovaWidgetContract.extractAutoStartVoice(shadowNew.savedIntent))

        assertEquals(
            com.example.widget.QuickAskActivity::class.java.name,
            shadowVoice.savedIntent.component?.className
        )
        assertTrue(RonovaWidgetContract.extractAutoStartVoice(shadowVoice.savedIntent))
    }

    @Test
    fun `remote views inflate cleanly and reflect Ready and Offline status`() {
        val parent = FrameLayout(context)
        val readyViews = RonovaWidgetUpdater.buildRemoteViews(
            context,
            WidgetConnectionSnapshot(isReady = true, statusText = "Ready", updatedAtMs = 1L)
        )
        val readyRoot = readyViews.apply(context, parent)
        assertEquals("Ready", readyRoot.findViewById<TextView>(R.id.widget_status_text).text.toString())
        assertEquals("Ask Ronova…", readyRoot.findViewById<TextView>(R.id.widget_ask_prompt_text).text.toString())
        assertNotNull(readyRoot.findViewById<ImageButton>(R.id.widget_voice_button))

        val offlineViews = RonovaWidgetUpdater.buildRemoteViews(
            context,
            WidgetConnectionSnapshot(isReady = false, statusText = "Offline", updatedAtMs = 2L)
        )
        val offlineRoot = offlineViews.apply(context, parent)
        assertEquals("Offline", offlineRoot.findViewById<TextView>(R.id.widget_status_text).text.toString())
    }

    @Test
    fun `layout xml inflates directly and syncConnectionStatus is safe without pinned widgets`() {
        val inflated = LayoutInflater.from(context).inflate(R.layout.ronova_widget_4x1, null)
        assertNotNull(inflated.findViewById(R.id.widget_header_open_chat))
        assertNotNull(inflated.findViewById(R.id.widget_ask_new_chat_bar))
        assertNotNull(inflated.findViewById(R.id.widget_voice_button))

        RonovaWidgetUpdater.syncConnectionStatus(context, isReady = true)
        assertTrue(RonovaWidgetPreferences.readSnapshot(context).isReady)

        Shadows.shadowOf(context.packageManager)
            .setSystemFeature(android.content.pm.PackageManager.FEATURE_APP_WIDGETS, true)
        val manager = AppWidgetManager.getInstance(context)
        if (manager != null) {
            val shadowManager = Shadows.shadowOf(manager)
            val widgetId = shadowManager.createWidget(RonovaWidgetProvider::class.java, R.layout.ronova_widget_4x1)
            val provider = RonovaWidgetProvider()
            provider.onUpdate(context, manager, intArrayOf(widgetId))
            val widgetView = shadowManager.getViewFor(widgetId)
            assertEquals("Ready", widgetView.findViewById<TextView>(R.id.widget_status_text).text.toString())

            RonovaWidgetUpdater.syncConnectionStatus(context, isReady = false)
            val updatedView = shadowManager.getViewFor(widgetId)
            assertEquals("Offline", updatedView.findViewById<TextView>(R.id.widget_status_text).text.toString())
        }
    }
}
