package com.example

import android.app.AlarmManager
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AppSettings
import com.example.data.model.ReasoningMode
import com.example.domain.overlay.ChibiSpriteRegistry
import com.example.domain.overlay.ChibiStateSlot
import com.example.domain.overlay.CompanionState
import com.example.domain.overlay.FloatingOverlayMode
import com.example.domain.overlay.FloatingOverlayPreferencesStore
import com.example.domain.overlay.FloatingOverlaySettings
import com.example.domain.overlay.FloatingScheduledAlarmScheduler
import com.example.domain.overlay.FloatingScheduledTask
import com.example.domain.overlay.OverlayAiFacade
import com.example.domain.overlay.QuickChatThinkingLevel
import com.example.domain.overlay.RadialArcLayoutCalculator
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.screens.settings.PermissionsDiagnosticsScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FloatingOverlayPhase3Test {

    @get:Rule
    val composeTestRule = createComposeRule()

    @After
    fun tearDown() {
        ChibiSpriteRegistry.clearCustomSlots()
    }

    @Test
    fun radialArcLayout_curvesInwardFromBothEdges_andQuickChatCardStrictlyUnderHalfWidth() {
        val leftSnap = RadialArcLayoutCalculator.snapToEdge(
            orbLeftX = 240,
            orbSizePx = 140,
            screenWidthPx = 1080,
            edgeMarginPx = 12
        )
        assertTrue(leftSnap.isDockedLeft)
        assertEquals(12, leftSnap.snappedX)

        val rightSnap = RadialArcLayoutCalculator.snapToEdge(
            orbLeftX = 760,
            orbSizePx = 140,
            screenWidthPx = 1080,
            edgeMarginPx = 12
        )
        assertFalse(rightSnap.isDockedLeft)
        assertEquals(1080 - 140 - 12, rightSnap.snappedX)

        val leftArc = RadialArcLayoutCalculator.computeMainArcPositions(
            isDockedLeft = true,
            anchorCenterX = 80,
            anchorCenterY = 1000,
            radiusPx = 280f
        )
        assertEquals(5, leftArc.size)
        assertTrue(leftArc.all { it.centerX > 80 })
        assertTrue(leftArc.first().centerY < 1000 && leftArc.last().centerY > 1000)

        val rightArc = RadialArcLayoutCalculator.computeMainArcPositions(
            isDockedLeft = false,
            anchorCenterX = 1000,
            anchorCenterY = 1000,
            radiusPx = 280f
        )
        assertEquals(5, rightArc.size)
        assertTrue(rightArc.all { it.centerX < 1000 })

        val subArc = RadialArcLayoutCalculator.computeSubArcPositions(
            isDockedLeft = true,
            parentCenterX = 360,
            parentCenterY = 850,
            radiusPx = 200f
        )
        assertEquals(3, subArc.size)
        assertTrue(subArc.all { it.centerX > 360 })

        listOf(720, 1080, 1440, 2200).forEach { width ->
            val cardW = RadialArcLayoutCalculator.computeQuickChatCardWidthPx(width)
            assertTrue("Expected $cardW < ${width / 2}", cardW * 2 < width)
        }
    }

    @Test
    fun chibiSpriteRegistry_supportsCustomDrawableAndSpeakingFrameSlots() {
        val defaultSpeaking = ChibiSpriteRegistry.slotFor(CompanionState.SPEAKING)
        assertNull(defaultSpeaking.baseDrawableRes)
        assertEquals("♪", defaultSpeaking.badgeText)

        ChibiSpriteRegistry.registerSlot(
            ChibiStateSlot(
                state = CompanionState.SPEAKING,
                baseDrawableRes = 101,
                mouthFrames = listOf(201, 202, 203),
                handFrames = listOf(301, 302),
                accentTintArgb = 0xFFDC143C.toInt(),
                haloAlpha = 1.0f
            )
        )
        val plugged = ChibiSpriteRegistry.slotFor(CompanionState.SPEAKING)
        assertEquals(101, plugged.baseDrawableRes)
        assertEquals(3, plugged.mouthFrames.size)
        assertEquals(2, plugged.handFrames.size)
    }

    @Test
    fun overlayStoreAndScheduler_persistTasksNormalizeDigits_andScheduleAlarmManager() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = FloatingOverlayPreferencesStore(context)

        store.setFloatingMode(FloatingOverlayMode.CHIBI_COMPANION)
        store.setQuickChatModel("qwen-3-8b")
        store.setQuickChatThinkingLevel(QuickChatThinkingLevel.HIGH)

        val reloaded = FloatingOverlayPreferencesStore(context)
        assertEquals(FloatingOverlayMode.CHIBI_COMPANION, reloaded.settings.value.floatingMode)
        assertEquals("qwen-3-8b", reloaded.settings.value.quickChatModel)
        assertEquals(QuickChatThinkingLevel.HIGH, reloaded.settings.value.quickChatThinkingLevel)
        assertEquals(ReasoningMode.HIGH, reloaded.settings.value.quickChatThinkingLevel.reasoningMode)

        val savedTask = store.upsertScheduledTask(
            FloatingScheduledTask(
                id = "task_morning",
                timeHhMm = "٠٨:٣٠",
                prompt = "Open mail and summarize inbox",
                enabled = true
            )
        )
        assertEquals("08:30", savedTask.timeHhMm)

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = Shadows.shadowOf(alarmManager)

        val scheduledOk = FloatingScheduledAlarmScheduler.scheduleTaskAlarm(context, savedTask)
        assertTrue(scheduledOk)
        assertNotNull(shadowAlarm.nextScheduledAlarm)

        FloatingScheduledAlarmScheduler.cancelTaskAlarm(context, savedTask.id)
        store.deleteScheduledTask(savedTask.id)
        assertTrue(store.scheduledTasks.value.isEmpty())
    }

    @Test
    fun overlayAiFacade_resolvesConfiguredQuickChatModelAndServerEndpoint() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("ronova_test_server_overlay", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val serverStore = RonovaServerStore(prefs)
        serverStore.saveConnection(
            serverBaseUrl = "http://192.168.1.55:1234",
            isConnected = true,
            catalog = RonovaServerCatalog(
                llmModels = listOf(
                    CatalogEntry("gemma-3-4b", "models/gemma-3-4b"),
                    CatalogEntry("qwen-3-14b", "models/qwen-3-14b")
                )
            )
        )

        val overlayStore = FloatingOverlayPreferencesStore(context)
        overlayStore.setQuickChatModel("qwen-3-14b")
        overlayStore.setQuickChatThinkingLevel(QuickChatThinkingLevel.LOW)

        val facade = OverlayAiFacade(
            context = context,
            serverStore = serverStore,
            overlayStore = overlayStore
        )
        val resolved = facade.resolveQuickChatEndpointAndModel()
        assertNotNull(resolved)
        assertEquals("http://192.168.1.55:1234/v1", resolved!!.first.baseUrl)
        assertEquals("qwen-3-14b", resolved.second)
        facade.release()
    }

    @Test
    fun settingsScreen_floatingAssistantDialog_updatesModeModelAndThinkingLevel() {
        var currentOverlay = FloatingOverlaySettings()
        var selectedMode = currentOverlay.floatingMode
        var selectedModel = currentOverlay.quickChatModel
        var selectedThinking = currentOverlay.quickChatThinkingLevel

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(
                        isConnected = true,
                        serverBaseUrl = "http://127.0.0.1:1234",
                        catalog = RonovaServerCatalog(
                            llmModels = listOf(
                                CatalogEntry("ronova-flash-3b", "models/flash"),
                                CatalogEntry("ronova-think-8b", "models/think")
                            )
                        )
                    ),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    floatingOverlaySettings = currentOverlay,
                    onSelectFloatingMode = {
                        selectedMode = it
                        currentOverlay = currentOverlay.copy(floatingMode = it)
                    },
                    onSelectQuickChatModel = {
                        selectedModel = it
                        currentOverlay = currentOverlay.copy(quickChatModel = it)
                    },
                    onSelectQuickChatThinking = {
                        selectedThinking = it
                        currentOverlay = currentOverlay.copy(quickChatThinkingLevel = it)
                    },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_row_floating_assistant").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("floating_mode_chibi_companion").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(FloatingOverlayMode.CHIBI_COMPANION, selectedMode)

        composeTestRule.onNodeWithTag("floating_thinking_high").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(QuickChatThinkingLevel.HIGH, selectedThinking)

        composeTestRule.onNodeWithTag("floating_quick_chat_model_selector").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("floating_model_option_ronova-think-8b").performClick()
        assertEquals("ronova-think-8b", selectedModel)
    }

    @Test
    fun permissionsDiagnostics_displaysExactAlarmsAndScreenCaptureCards() {
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                PermissionsDiagnosticsScreen(onBack = {})
            }
        }

        composeTestRule.onNodeWithTag("perm_card_agent_overlay").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_exact_alarms").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_exact_alarms_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_screen_capture").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_screen_capture_button").performScrollTo().assertIsDisplayed()
    }
}
