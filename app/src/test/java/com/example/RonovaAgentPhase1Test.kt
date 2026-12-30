package com.example

import android.content.Context
import android.graphics.Rect
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.agent.ActionExecutionOutcome
import com.example.agent.AgentDeviceDriver
import com.example.agent.AgentScreenSnapshot
import com.example.agent.RonovaAgentManager
import com.example.domain.agent.AgentAction
import com.example.domain.agent.AgentApiClient
import com.example.domain.agent.AgentJsonParser
import com.example.domain.agent.AgentSafetyMode
import com.example.domain.agent.AgentSessionUiState
import com.example.domain.agent.AgentStepLogEntry
import com.example.domain.agent.AgentStepStatus
import com.example.domain.agent.CompressedNodeCapture
import com.example.domain.agent.InstalledAppInfo
import com.example.domain.agent.RawUiNode
import com.example.domain.agent.UiTreeCompressor
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.agent.AgentScreen
import com.example.ui.screens.settings.MicLevelMeterController
import com.example.ui.screens.settings.MicLevelReading
import com.example.ui.screens.settings.PermissionsDiagnosticsScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaAgentPhase1Test {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun uiTreeCompressor_filtersOwnPackage_capsAt50_andTriggersVisionOnlyWhenNeeded() {
        val ownPackage = "com.example.ronova"
        val targetPackage = "com.android.settings"

        // Own floating pill overlay window must be strictly excluded
        val ownOverlayRoot = RawUiNode(
            packageName = ownPackage,
            className = "android.widget.LinearLayout",
            text = "STOP",
            contentDescription = "Ronova Agent Kill Switch",
            clickable = true,
            editable = false,
            visibleToUser = true,
            bounds = Rect(20, 40, 400, 120),
            children = listOf(
                RawUiNode(
                    packageName = ownPackage,
                    className = "android.widget.Button",
                    text = "Stop Agent",
                    contentDescription = "Kill Switch",
                    clickable = true,
                    editable = false,
                    visibleToUser = true,
                    bounds = Rect(250, 50, 390, 110)
                )
            )
        )

        // Build 65 visible nodes from target app
        val targetChildren = (1..65).map { idx ->
            val top = (idx * 25) % 1800
            RawUiNode(
                packageName = targetPackage,
                className = if (idx % 5 == 0) "android.widget.EditText" else "android.widget.Button",
                text = "Item $idx",
                contentDescription = "Action $idx",
                clickable = idx <= 55,
                editable = idx % 5 == 0,
                visibleToUser = true,
                bounds = Rect(40, top, 1000, top + 60)
            )
        }
        val targetRoot = RawUiNode(
            packageName = targetPackage,
            className = "android.widget.FrameLayout",
            text = "",
            contentDescription = "",
            clickable = false,
            editable = false,
            visibleToUser = true,
            bounds = Rect(0, 0, 1080, 2400),
            children = targetChildren
        )

        val compressed = UiTreeCompressor.compress(
            roots = listOf(ownOverlayRoot, targetRoot),
            ownPackageName = ownPackage,
            screenWidth = 1080,
            screenHeight = 2400
        )

        assertEquals(targetPackage, compressed.currentPackage)
        assertEquals(50, compressed.nodes.size)
        assertEquals((1..50).toList(), compressed.nodes.map { it.id })
        assertFalse(compressed.nodes.any { it.text.contains("Stop Agent") || it.desc.contains("Kill Switch") })
        assertTrue(compressed.nodes.all { node ->
            node.bounds.size == 4 && node.bounds.all { it in 0..1000 }
        })
        assertFalse(UiTreeCompressor.shouldTriggerVisionFallback(compressed, visionAvailable = true))

        // Sparse screen (< 3 actionable controls) + vision available => triggers vision fallback
        val sparseRoot = RawUiNode(
            packageName = "com.game.canvas",
            className = "android.view.SurfaceView",
            text = "Game Canvas",
            contentDescription = "",
            clickable = false,
            editable = false,
            visibleToUser = true,
            bounds = Rect(0, 0, 1080, 2400)
        )
        val sparseResult = UiTreeCompressor.compress(
            roots = listOf(sparseRoot),
            ownPackageName = ownPackage,
            screenWidth = 1080,
            screenHeight = 2400
        )
        assertFalse(sparseResult.isBlankScreen)
        assertEquals(0, sparseResult.actionableCount)
        assertTrue(UiTreeCompressor.shouldTriggerVisionFallback(sparseResult, visionAvailable = true))
        assertFalse(UiTreeCompressor.shouldTriggerVisionFallback(sparseResult, visionAvailable = false))

        // Completely blank screen must NOT trigger vision fallback
        val blankResult = UiTreeCompressor.compress(
            roots = emptyList(),
            ownPackageName = ownPackage,
            screenWidth = 1080,
            screenHeight = 2400
        )
        assertTrue(blankResult.isBlankScreen)
        assertFalse(UiTreeCompressor.shouldTriggerVisionFallback(blankResult, visionAvailable = true))
    }

    @Test
    fun agentJsonParser_parsesStartAndAllActionVariants() {
        val start = AgentJsonParser.parseStartResponse(
            """{"session_id":"sess-42","vision_available":true,"max_steps":15,"thought":"Ready"}"""
        )
        assertNotNull(start)
        assertEquals("sess-42", start!!.sessionId)
        assertTrue(start.visionAvailable)
        assertEquals(15, start.maxSteps)

        val openApp = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"thought":"Launching Chrome","action":{"type":"open_app","package":"com.android.chrome","app_name":"Chrome"}}""",
            fallbackStepId = 1
        )!!
        assertEquals(AgentAction.OpenApp("com.android.chrome", "Chrome"), openApp.action)

        val alarmIntent = AgentJsonParser.parseStepResponse(
            """{"step_id":2,"thought":"Setting alarm","action":{"type":"intent","kind":"alarm","hour":7,"minute":30,"label":"Wake up"}}""",
            fallbackStepId = 2
        )!!
        val parsedAlarm = alarmIntent.action as AgentAction.NativeIntent
        assertEquals("alarm", parsedAlarm.kind)
        assertEquals(7, parsedAlarm.hour)
        assertEquals(30, parsedAlarm.minute)
        assertEquals("Wake up", parsedAlarm.label)

        val typeAndApproval = AgentJsonParser.parseStepResponse(
            """{"step_id":3,"thought":"Submitting form","requires_approval":true,"approval_reason":"Confirm payment action","action":{"type":"type","id":12,"text":"hello@example.com","submit":true}}""",
            fallbackStepId = 3
        )!!
        assertTrue(typeAndApproval.requiresApproval)
        assertEquals("Confirm payment action", typeAndApproval.approvalReason)
        assertEquals(AgentAction.TypeText(12, "hello@example.com", submit = true), typeAndApproval.action)

        val tapXy = AgentJsonParser.parseStepResponse(
            """{"step_id":4,"thought":"Tapping coordinate","action":{"type":"tap_xy","x":512,"y":340}}""",
            fallbackStepId = 4
        )!!
        assertEquals(AgentAction.TapXy(512, 340), tapXy.action)

        val scroll = AgentJsonParser.parseStepResponse(
            """{"step_id":5,"thought":"Scrolling","action":{"type":"scroll","direction":"down"}}""",
            fallbackStepId = 5
        )!!
        assertEquals(AgentAction.Scroll("down", null), scroll.action)

        val nav = AgentJsonParser.parseStepResponse(
            """{"step_id":6,"thought":"Going back","action":{"type":"nav","target":"back"}}""",
            fallbackStepId = 6
        )!!
        assertEquals(AgentAction.Nav("back"), nav.action)

        val done = AgentJsonParser.parseStepResponse(
            """{"step_id":7,"thought":"Finished","done":true,"final_message":"Alarm created."}""",
            fallbackStepId = 7
        )!!
        assertTrue(done.done)
        assertEquals("Alarm created.", done.finalMessage)
    }

    @Test
    fun agentApiClient_sendsInstalledAppsOnStart_retriesTransientStep_andStopsCleanly() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"session_id":"sess-99","vision_available":true,"max_steps":15}""")
        )
        // First /api/agent/step fails with 503, retry succeeds preserving step_id
        server.enqueue(MockResponse().setResponseCode(503).setBody("Busy"))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"step_id":1,"thought":"Opening app","action":{"type":"wait","ms":200}}""")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"stopped"}"""))
        server.start()

        try {
            val client = AgentApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')

            val startRes = client.startAgent(
                baseUrl = baseUrl,
                goal = "Open Settings",
                safetyMode = AgentSafetyMode.ASK,
                installedApps = listOf(InstalledAppInfo("Settings", "com.android.settings"))
            )
            assertTrue(startRes.isSuccess)
            val startReq = server.takeRequest()
            assertEquals("/api/agent/start", startReq.path)
            val startJson = JSONObject(startReq.body.readUtf8())
            assertEquals("ask", startJson.getString("safety_mode"))
            assertEquals("com.android.settings", startJson.getJSONArray("installed_apps").getJSONObject(0).getString("package"))

            val stepRes = client.stepAgent(
                baseUrl = baseUrl,
                sessionId = "sess-99",
                stepId = 1,
                currentPackage = "com.android.launcher",
                uiTree = emptyList(),
                screenWidth = 1080,
                screenHeight = 2400
            )
            assertTrue(stepRes.isSuccess)
            val attempt1 = server.takeRequest()
            val attempt2 = server.takeRequest()
            assertEquals("/api/agent/step", attempt1.path)
            assertEquals("/api/agent/step", attempt2.path)
            assertEquals(1, JSONObject(attempt2.body.readUtf8()).getInt("step_id"))

            val stopRes = client.stopAgent(baseUrl = baseUrl, sessionId = "sess-99", reason = "kill_switch")
            assertTrue(stopRes.isSuccess)
            val stopReq = server.takeRequest()
            assertEquals("/api/agent/stop", stopReq.path)
            assertEquals("kill_switch", JSONObject(stopReq.body.readUtf8()).getString("reason"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ronovaAgentManager_runsRedListApprovalThenCompletes_andKillSwitchStopsSession() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RonovaServerStore.getInstance(context)
        val server = MockWebServer()
        // Session 1: start -> step 1 (requires_approval) -> step 2 (done)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"session_id":"s-approve","vision_available":false,"max_steps":15}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"step_id":1,"thought":"Tap Confirm Order","requires_approval":true,"approval_reason":"Will submit order","action":{"type":"tap","id":1}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"step_id":2,"thought":"Order confirmed","done":true,"final_message":"Task completed"}"""
            )
        )
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(serverBaseUrl = baseUrl, isConnected = true, catalog = null)

            val fakeDriver = FakeAgentDeviceDriver()
            val manager = RonovaAgentManager(
                ronovaServerStore = store,
                agentApiClient = AgentApiClient(),
                deviceDriver = fakeDriver,
                dispatcher = Dispatchers.Main.immediate,
                settleDelayMs = 10L,
                minimizeLeadDelayMs = 10L
            )

            manager.updateGoal("Confirm action")
            var minimized = false
            manager.startTask(onMinimizeApp = { minimized = true })

            val approvalDeadline = System.currentTimeMillis() + 5_000L
            while (!manager.uiState.value.isWaitingApproval && System.currentTimeMillis() < approvalDeadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
                kotlinx.coroutines.delay(15L)
            }
            assertTrue(minimized)
            assertTrue(fakeDriver.foregroundStarted)
            assertTrue(manager.uiState.value.isWaitingApproval)
            assertEquals("Tap #1", fakeDriver.lastApprovalActionLabel)

            manager.approvePendingAction()

            val doneDeadline = System.currentTimeMillis() + 5_000L
            while (manager.uiState.value.isRunning && System.currentTimeMillis() < doneDeadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
                kotlinx.coroutines.delay(15L)
            }
            assertFalse(manager.uiState.value.isRunning)
            assertEquals("Task completed", manager.uiState.value.finalResult)
            assertTrue(fakeDriver.overlayHidden)
            assertTrue(fakeDriver.foregroundStopped)

            // Verify Kill Switch immediately aborts and triggers /api/agent/stop
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"session_id":"s-kill","vision_available":false,"max_steps":15}"""))
            server.enqueue(
                MockResponse().setResponseCode(200).setBody(
                    """{"step_id":1,"thought":"Waiting user","requires_approval":true,"approval_reason":"Confirm?","action":{"type":"tap","id":1}}"""
                )
            )
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"stopped"}"""))

            manager.updateGoal("Kill switch test")
            manager.startTask()
            val wait2Deadline = System.currentTimeMillis() + 5_000L
            while (!manager.uiState.value.isWaitingApproval && System.currentTimeMillis() < wait2Deadline) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(25, TimeUnit.MILLISECONDS)
                kotlinx.coroutines.delay(15L)
            }
            assertTrue(manager.uiState.value.isRunning)

            manager.stopFromUser("overlay_kill_switch")
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse(manager.uiState.value.isRunning)
            assertEquals("Agent stopped by user", manager.uiState.value.statusMessage)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun permissionsDiagnosticsScreen_rendersThreeLiveAgentRequirementCards() {
        val fakeMeter = object : MicLevelMeterController {
            private val _state = MutableStateFlow(MicLevelReading())
            override val state: StateFlow<MicLevelReading> = _state.asStateFlow()
            override fun start() {}
            override fun stop() {}
            override fun release() {}
        }

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                PermissionsDiagnosticsScreen(
                    onBack = {},
                    micMeterController = fakeMeter
                )
            }
        }

        composeTestRule.onNodeWithTag("perm_card_agent_accessibility").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_agent_accessibility_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_agent_overlay").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_agent_overlay_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_agent_battery").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_agent_battery_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun agentScreen_rendersPreflightBanner_goalControls_andLiveTaskCard() {
        var started = false
        var stopped = false
        var openedPermissions = false
        var latestGoal = ""
        var latestSafety = AgentSafetyMode.ASK

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                AgentScreen(
                    uiState = AgentSessionUiState(
                        goal = "Set alarm for 07:30",
                        safetyMode = AgentSafetyMode.ASK,
                        isRunning = true,
                        currentStep = 2,
                        maxSteps = 15,
                        currentThought = "Tapping alarm button",
                        statusMessage = "Step 2/15 • Tapping alarm button",
                        logs = listOf(
                            AgentStepLogEntry(
                                stepId = 1,
                                thought = "Opened Clock app",
                                actionLabel = "Open Clock",
                                status = AgentStepStatus.SUCCEEDED
                            ),
                            AgentStepLogEntry(
                                stepId = 2,
                                thought = "Tapping alarm button",
                                actionLabel = "Tap #4",
                                status = AgentStepStatus.RUNNING,
                                usedVisionFallback = true
                            )
                        )
                    ),
                    serverState = RonovaServerState(
                        isConnected = true,
                        serverBaseUrl = "http://127.0.0.1:8080"
                    ),
                    onGoalChange = { latestGoal = it },
                    onSafetyModeChange = { latestSafety = it },
                    onStartTask = { started = true },
                    onStopTask = { stopped = true },
                    onApprovePending = {},
                    onDenyPending = {},
                    onDismissError = {},
                    onOpenPermissions = { openedPermissions = true },
                    onOpenChat = {},
                    accessibilityGrantedOverride = false,
                    overlayGrantedOverride = false,
                    batteryExemptOverride = false
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ronova_mode_tab_bar").assertDoesNotExist()
        composeTestRule.onNodeWithTag("agent_preflight_permissions_banner").assertIsDisplayed()
        composeTestRule.onNodeWithTag("agent_open_permissions_button").performClick()
        assertTrue(openedPermissions)

        composeTestRule.onNodeWithTag("agent_screen_scroll_list")
            .performScrollToNode(hasTestTag("agent_live_task_card"))
        composeTestRule.onNodeWithTag("agent_live_task_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("agent_step_counter").assertIsDisplayed()
        composeTestRule.onNodeWithText("Step 2 / 15").assertIsDisplayed()
        composeTestRule.onNodeWithTag("agent_stop_button").performClick()
        assertTrue(stopped)
        assertFalse(started)
        assertEquals("", latestGoal)
        assertEquals(AgentSafetyMode.ASK, latestSafety)

        composeTestRule.onNodeWithTag("agent_screen_scroll_list")
            .performScrollToNode(hasTestTag("agent_step_log_1"))
        composeTestRule.onNodeWithTag("agent_step_log_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("agent_screen_scroll_list")
            .performScrollToNode(hasTestTag("agent_step_log_2"))
        composeTestRule.onNodeWithTag("agent_step_log_2").assertIsDisplayed()
    }

    @Test
    fun agentScreen_idleGoalInputAndSafetyToggleDispatchCallbacks() {
        var goalValue = ""
        var selectedMode = AgentSafetyMode.ASK
        var runClicked = false

        var backToChatClicked = false

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                AgentScreen(
                    uiState = AgentSessionUiState(
                        goal = "Check Wi-Fi",
                        safetyMode = AgentSafetyMode.ASK,
                        isRunning = false
                    ),
                    serverState = RonovaServerState(isConnected = true, serverBaseUrl = "http://127.0.0.1:8080"),
                    onGoalChange = { goalValue = it },
                    onSafetyModeChange = { selectedMode = it },
                    onStartTask = { runClicked = true },
                    onStopTask = {},
                    onApprovePending = {},
                    onDenyPending = {},
                    onDismissError = {},
                    onOpenPermissions = {},
                    onOpenChat = { backToChatClicked = true },
                    accessibilityGrantedOverride = true,
                    overlayGrantedOverride = true,
                    batteryExemptOverride = true
                )
            }
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("agent_top_nav_button").performClick()
        assertTrue(backToChatClicked)

        composeTestRule.onNodeWithTag("agent_safety_auto").performClick()
        assertEquals(AgentSafetyMode.AUTO, selectedMode)

        composeTestRule.onNodeWithTag("agent_goal_input").performTextInput(" status")
        assertTrue(goalValue.contains("status"))

        composeTestRule.onNodeWithTag("agent_start_button").performClick()
        assertTrue(runClicked)
    }

    private class FakeAgentDeviceDriver : AgentDeviceDriver {
        var foregroundStarted = false
        var foregroundStopped = false
        var overlayHidden = false
        var lastApprovalActionLabel: String? = null

        override fun isAccessibilityReady(): Boolean = true

        override fun collectInstalledApps(): List<InstalledAppInfo> {
            return listOf(InstalledAppInfo("Settings", "com.android.settings"))
        }

        override fun captureScreen(): AgentScreenSnapshot {
            val roots = listOf(
                RawUiNode(
                    packageName = "com.android.settings",
                    className = "android.widget.Button",
                    text = "Confirm",
                    contentDescription = "Confirm",
                    clickable = true,
                    editable = false,
                    visibleToUser = true,
                    bounds = Rect(100, 100, 400, 220)
                ),
                RawUiNode(
                    packageName = "com.android.settings",
                    className = "android.widget.Button",
                    text = "Cancel",
                    contentDescription = "Cancel",
                    clickable = true,
                    editable = false,
                    visibleToUser = true,
                    bounds = Rect(450, 100, 750, 220)
                ),
                RawUiNode(
                    packageName = "com.android.settings",
                    className = "android.widget.EditText",
                    text = "",
                    contentDescription = "Search",
                    clickable = true,
                    editable = true,
                    visibleToUser = true,
                    bounds = Rect(100, 260, 900, 360)
                )
            )
            val compressed = UiTreeCompressor.compress(
                roots = roots,
                ownPackageName = "com.example",
                screenWidth = 1080,
                screenHeight = 2400
            )
            return AgentScreenSnapshot(compressed, 1080, 2400)
        }

        override suspend fun captureVisionFallbackScreenshot(): String? = null

        override suspend fun executeAction(
            action: AgentAction,
            capturesById: Map<Int, CompressedNodeCapture>,
            screenWidth: Int,
            screenHeight: Int
        ): ActionExecutionOutcome {
            return ActionExecutionOutcome(true, "Executed ${action.displayLabel()}")
        }

        override fun startForegroundService(statusText: String) {
            foregroundStarted = true
        }

        override fun updateForegroundService(statusText: String) {}

        override fun stopForegroundService() {
            foregroundStopped = true
        }

        override fun setOverlayCallbacks(onStop: () -> Unit, onApprove: () -> Unit, onDeny: () -> Unit) {}

        override fun showOverlayPill(statusText: String) {}

        override fun showOverlayApproval(actionLabel: String, reason: String) {
            lastApprovalActionLabel = actionLabel
        }

        override fun hideOverlay() {
            overlayHidden = true
        }
    }
}
