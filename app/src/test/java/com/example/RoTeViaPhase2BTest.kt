package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.agent.AgentAction
import com.example.domain.agent.AgentApiClient
import com.example.domain.agent.AgentJsonParser
import com.example.domain.agent.InstalledAppInfo
import com.example.domain.agent.RawUiNode
import com.example.domain.agent.UiTreeCompressor
import com.example.domain.rotevia.ApproveResult
import com.example.domain.rotevia.AuditLogEntry
import com.example.domain.rotevia.AuditOutcome
import com.example.domain.rotevia.BlacklistedByServerException
import com.example.domain.rotevia.CalibratedSendProfile
import com.example.domain.rotevia.HybridOcrEngine
import com.example.domain.rotevia.RoTeViaApiClient
import com.example.domain.rotevia.RoTeViaConstants
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.RoTeViaNativeHandlers
import com.example.domain.rotevia.RoTeViaResult
import com.example.domain.rotevia.RonovaSettings
import com.example.domain.rotevia.ScheduledNoteParser
import com.example.domain.rotevia.ShizukuBridge
import com.example.domain.rotevia.ShizukuStatus
import com.example.domain.rotevia.WaitingApprovalPayload
import com.example.domain.rotevia.isLocalHomeNetworkUrl
import com.example.rotevia.CapturedNotification
import com.example.rotevia.RoTeViaNotificationListenerService
import com.example.ui.rotevia.AddScheduledNoteDialog
import com.example.ui.rotevia.RoTeViaAuditLogScreen
import com.example.ui.rotevia.RoTeViaWriteApprovalCard
import com.example.ui.rotevia.RonovaSettingsScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RoTeViaPhase2BTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun uiTreeCompressor_preservesResourceId_andBlocksBlacklistedPackages() {
        val root = RawUiNode(
            packageName = "com.whatsapp",
            className = "android.widget.ImageButton",
            text = "",
            contentDescription = "Send",
            viewIdResourceName = "com.whatsapp:id/send",
            clickable = true,
            editable = false,
            visibleToUser = true,
            bounds = Rect(900, 2100, 1050, 2250)
        )

        val allowed = UiTreeCompressor.compress(
            roots = listOf(root),
            ownPackageName = "com.aistudio.ronovaai.qkrvmp",
            screenWidth = 1080,
            screenHeight = 2400
        )
        assertFalse(allowed.blockedByBlacklist)
        assertEquals(1, allowed.nodes.size)
        assertEquals("com.whatsapp:id/send", allowed.nodes[0].resourceId)
        assertEquals("com.whatsapp:id/send", allowed.nodes[0].toJsonObject().getString("resource_id"))

        val blocked = UiTreeCompressor.compress(
            roots = listOf(root),
            ownPackageName = "com.aistudio.ronovaai.qkrvmp",
            screenWidth = 1080,
            screenHeight = 2400,
            blacklistPackages = setOf("com.whatsapp")
        )
        assertTrue(blocked.blockedByBlacklist)
        assertTrue(blocked.nodes.isEmpty())
    }

    @Test
    fun notificationListener_filtersOutBlacklistedPackages() {
        RoTeViaNotificationListenerService.clearBuffer()
        RoTeViaNotificationListenerService.recordNotification(
            CapturedNotification("com.bank.app", "OTP", "123456", 1L)
        )
        RoTeViaNotificationListenerService.recordNotification(
            CapturedNotification("com.example.news", "News", "Headline", 2L)
        )
        val filtered = RoTeViaNotificationListenerService.getRecentNotificationsFiltered(setOf("com.bank.app"))
        assertEquals(1, filtered.size)
        assertEquals("com.example.news", filtered[0].packageName)
        RoTeViaNotificationListenerService.clearBuffer()
    }

    @Test
    fun shizukuBridge_blocksDisabledLayerAndBlacklistedPackage() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RoTeViaLocalStore.getInstance(context)
        val bridge = ShizukuBridge(store)

        // Authority disabled by default
        store.updateSettings(RonovaSettings())
        val disabledRes = bridge.executeShellCommand("input tap 100 200", targetPackage = "com.whatsapp")
        assertEquals(RoTeViaConstants.LAYER_DISABLED, disabledRes.blockedReason)

        // Enable authority layer, blacklist package
        val s = store.settings.value
        store.updateSettings(
            s.copy(
                rotevia = s.rotevia.copy(
                    authorityLayerEnabled = true,
                    appBlacklist = setOf("com.secret.bank")
                )
            )
        )
        val blockedRes = bridge.executeShellCommand("am start com.secret.bank/.MainActivity")
        assertEquals(RoTeViaConstants.BLOCKED_BLACKLIST, blockedRes.blockedReason)
    }

    @Test
    fun hybridOcrEngine_computesBottomThirdCropAndFallbackDecisions() {
        val rect = HybridOcrEngine.bottomThirdCropRect(1080, 2400)
        assertEquals(0, rect.left)
        assertEquals(1600, rect.top)
        assertEquals(1080, rect.right)
        assertEquals(2400, rect.bottom)

        val src = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val cropped = HybridOcrEngine.cropBitmapSafely(src, rect)
        assertEquals(1080, cropped.width)
        assertEquals(800, cropped.height)
        cropped.recycle()
        src.recycle()

        assertTrue(HybridOcrEngine.needsServerFallback("", targetArabic = false, eyeIconEnabled = false))
        assertTrue(HybridOcrEngine.needsServerFallback("Hello", targetArabic = true, eyeIconEnabled = false))
        assertTrue(HybridOcrEngine.needsServerFallback("Hello", targetArabic = false, eyeIconEnabled = true))
        assertFalse(HybridOcrEngine.needsServerFallback("Game text", targetArabic = false, eyeIconEnabled = false))
    }

    @Test
    fun scheduledNoteParser_handlesArabicUnicodeAndDigits() {
        val ar = ScheduledNoteParser.parse("13:50 اكتب رسالة لصديقي في واتساب اسمه \$عمر\$ و فيها #كيف حالك#")
        assertNotNull(ar)
        assertEquals("13:50", ar!!.timeHhMm)
        assertEquals("عمر", ar.target)
        assertEquals("كيف حالك", ar.payload)
        assertEquals("device", ar.inferredExecutionTarget)

        val serverNote = ScheduledNoteParser.parse("٢٢:٠٠ ملخص البريد اليومي IMAP")
        assertNotNull(serverNote)
        assertEquals("22:00", serverNote!!.timeHhMm)
        assertEquals("server", serverNote.inferredExecutionTarget)

        assertNull(ScheduledNoteParser.parse("not a valid schedule"))
    }

    @Test
    fun localHomeNetworkUrlCheck_allowsLanAndBlocksPublicHosts() {
        assertTrue(isLocalHomeNetworkUrl("http://127.0.0.1:8080"))
        assertTrue(isLocalHomeNetworkUrl("http://localhost:8080"))
        assertTrue(isLocalHomeNetworkUrl("http://192.168.1.42:8080"))
        assertTrue(isLocalHomeNetworkUrl("http://10.0.0.5:8080"))
        assertTrue(isLocalHomeNetworkUrl("http://172.16.4.2:8080"))
        assertTrue(isLocalHomeNetworkUrl("http://ronova-host.local:8080"))

        assertFalse(isLocalHomeNetworkUrl("https://api.example.com"))
        assertFalse(isLocalHomeNetworkUrl("http://8.8.8.8:8080"))
    }

    @Test
    fun roteviaApiClient_handlesApprove409KillSwitch_settings_audit_and403Blacklist() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"status":"cancelled"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"approved"}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"ronova":{"brain":{"context_size":12000,"auto_compaction":true},"rotevia":{"native_layer_enabled":true,"read_layer_enabled":true,"authority_layer_enabled":true,"buffer_threshold_chars":2500,"app_blacklist":["com.bank.app"]},"bridges":{"imap_read_only_enabled":true,"web_tools_enabled":true,"mcp_enabled":false},"safety":{"autonomy_mode":"ask","require_write_approval":true}}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"entries":[{"id":"a1","timestamp":"2026-12-30T10:00:00Z","layer":"rotevia_shell","action":"shell","command_preview":"input tap 10 20","classification":"write","outcome":"approved"}]}"""
            )
        )
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"BLOCKED_BLACKLIST"}"""))
        server.start()

        try {
            val client = RoTeViaApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')

            val killed = client.submitApproval(baseUrl, "ap-1", approved = true)
            assertTrue(killed is ApproveResult.CancelledByKillSwitch)

            val ok = client.submitApproval(baseUrl, "ap-2", approved = true)
            assertTrue(ok is ApproveResult.Decided && ok.approved)

            val settings = client.fetchSettings(baseUrl).getOrThrow()
            assertEquals(12000, settings.brain.contextSize)
            assertTrue(settings.rotevia.authorityLayerEnabled)
            assertEquals(setOf("com.bank.app"), settings.rotevia.appBlacklist)
            assertTrue(settings.bridges.imapReadOnlyEnabled)

            val audit = client.fetchAuditLog(baseUrl).getOrThrow()
            assertEquals(1, audit.size)
            assertEquals(AuditOutcome.APPROVED, audit[0].outcome)

            val blockedRes = client.fetchSettings(baseUrl)
            assertTrue(blockedRes.exceptionOrNull() is BlacklistedByServerException)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun agentJsonParser_parsesWaitingApprovalAndRoTeViaActions() {
        val waitingStep = AgentJsonParser.parseStepResponse(
            """{"step_id":3,"thought":"Need tap","waiting_approval":{"approval_id":"ap-99","layer":"rotevia_shell","command":"input tap 500 900","classification":"write","reason":"Send WhatsApp message"},"action":{"type":"rotevia_shell","command":"input tap 500 900","target_package":"com.whatsapp"}}""",
            fallbackStepId = 3
        )!!
        assertTrue(waitingStep.requiresApproval)
        assertNotNull(waitingStep.waitingApproval)
        assertEquals("ap-99", waitingStep.waitingApproval!!.approvalId)
        assertEquals("rotevia_shell", waitingStep.waitingApproval!!.layer)
        assertTrue(waitingStep.action is AgentAction.RoTeViaShell)

        val nativeStep = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"action":{"type":"rotevia_native","action":"battery_status"}}""",
            fallbackStepId = 1
        )!!
        assertEquals(AgentAction.RoTeViaNative("battery_status", """{"type":"rotevia_native","action":"battery_status"}"""), nativeStep.action)
    }

    @Test
    fun openAiAdapter_parsesCompactingStatusEvent() {
        assertEquals(
            "Compacting context… • Handoff #2",
            OpenAICompatibleAdapter.parseCompactingStatusEvent("""{"type":"status","state":"compacting","handoff":2}""")
        )
        assertEquals(
            "Compacting context…",
            OpenAICompatibleAdapter.parseCompactingStatusEvent("""{"type":"status","state":"compacting"}""")
        )
        assertNull(OpenAICompatibleAdapter.parseCompactingStatusEvent("""{"type":"other","state":"idle"}"""))
    }

    @Test
    fun calibratedSendProfile_selectsKeyboardAwareCoordinates() {
        val profile = CalibratedSendProfile(
            packageName = "com.whatsapp",
            appLabel = "WhatsApp",
            resourceId = "com.whatsapp:id/send",
            relX = 0.91f,
            relY = 0.93f,
            kbOpenRelX = 0.90f,
            kbOpenRelY = 0.57f
        )
        assertEquals(0.91f to 0.93f, profile.resolveNormalizedPoint(isKeyboardOpen = false))
        assertEquals(0.90f to 0.57f, profile.resolveNormalizedPoint(isKeyboardOpen = true))
    }

    @Test
    fun composeUi_rendersApprovalCard_auditLog_scheduleDialog_andRonovaSettings() {
        var approvedClicked = false
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RoTeViaWriteApprovalCard(
                    payload = WaitingApprovalPayload(
                        approvalId = "ap-10",
                        layer = "rotevia_shell",
                        command = "input tap 950 2150",
                        classification = "write",
                        reason = "Send calibrated message"
                    ),
                    onApprove = { approvedClicked = true },
                    onReject = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("rotevia_write_approval_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("rotevia_approval_command_text").assertIsDisplayed()
        composeTestRule.onNodeWithTag("rotevia_approval_approve_button").performClick()
        assertTrue(approvedClicked)
    }

    @Test
    fun composeUi_auditLogScreenAndScheduleDialog() {
        val sampleEntries = listOf(
            AuditLogEntry(
                id = "e1",
                timestamp = "12:00",
                layer = "rotevia_read",
                action = "read",
                commandPreview = "com.bank.app",
                classification = "read",
                outcome = AuditOutcome.BLOCKED_BLACKLIST
            )
        )
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RoTeViaAuditLogScreen(
                    initialEntries = sampleEntries,
                    onFetchAudit = { Result.success(sampleEntries) },
                    onBack = {}
                )
            }
        }
        composeTestRule.onNodeWithText("RoTeVia Audit Log").assertIsDisplayed()
        composeTestRule.onNodeWithText("Blocked (Blacklist)").assertIsDisplayed()
    }

    @Test
    fun composeUi_addScheduledNoteDialogParsesArabicAndSaves() {
        var savedRaw = ""
        var savedTarget = ""
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                AddScheduledNoteDialog(
                    onSave = { raw, _, target ->
                        savedRaw = raw
                        savedTarget = target
                    },
                    onDismiss = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("schedule_note_input")
            .performTextInput("13:50 اكتب رسالة \$عمر\$ #مرحبا#")
        composeTestRule.onNodeWithTag("schedule_note_preview").assertIsDisplayed()
        composeTestRule.onNodeWithTag("schedule_save_button").performClick()
        assertTrue(savedRaw.contains("عمر"))
        assertEquals("device", savedTarget)
    }

    @Test
    fun composeUi_ronovaSettingsRendersFourSections() {
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaSettingsScreen(
                    initialSettings = RonovaSettings(),
                    serverBaseUrl = "http://192.168.1.20:8080",
                    shizukuStatus = ShizukuStatus(isBinderAlive = false, isPermissionGranted = false),
                    installedApps = listOf(InstalledAppInfo("WhatsApp", "com.whatsapp")),
                    schedules = emptyList(),
                    hasStoredAutoUnlockPin = false,
                    onSyncSettings = { Result.success(RonovaSettings()) },
                    onSaveSettings = { Result.success(it) },
                    onRequestShizukuPermission = {},
                    onSaveAutoUnlockPin = { true },
                    onClearAutoUnlockPin = {},
                    onCreateSchedule = { _, _, _ -> Result.failure(IllegalStateException("unused")) },
                    onDeleteSchedule = { Result.success(Unit) },
                    onTriggerKillSwitch = {},
                    onOpenAuditLog = {},
                    onBack = {}
                )
            }
        }
        composeTestRule.onNodeWithTag("ronova_section_brain").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ronova_section_rotevia").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("rotevia_agent_timeout_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Agent Timeout (seconds)").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("0 = Unlimited").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("rotevia_add_calibration_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ronova_section_bridges").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ronova_section_safety").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun saveAndFetchSettings_usesTopLevelSnakeCaseRoteviaJson_andPreservesAcrossResponses() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RoTeViaLocalStore.getInstance(context)
        val server = MockWebServer()
        // 1) POST returns echoed top-level snake_case settings matching ronova-server contract
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"brain":{"context_size":8000},"rotevia":{"native_layer_enabled":true,"read_layer_enabled":true,"authority_layer_enabled":true,"buffer_threshold_chars":4200,"app_blacklist":["com.fawazapp.blackhole"],"calibrated_actions":{},"agent_timeout_secs":240},"bridges":{"imap_read_only_enabled":false,"web_tools_enabled":true,"mcp_enabled":false},"safety":{"autonomy_mode":"ask","require_write_approval":true}}"""
            )
        )
        // 2) POST returns {"status":"ok"} ack (must still preserve submitted values)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        // 3) POST returns partial response omitting app_blacklist & agent_timeout_secs
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"safety":{"autonomy_mode":"auto"}}"""
            )
        )
        // 4) GET returns partial response omitting app_blacklist & agent_timeout_secs
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"brain":{"context_size":16384},"rotevia":{"read_layer_enabled":true}}"""
            )
        )
        server.start()

        try {
            val client = RoTeViaApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')
            val initial = RonovaSettings(
                rotevia = RonovaSettings().rotevia.copy(
                    authorityLayerEnabled = true,
                    bufferThresholdChars = 4200,
                    appBlacklist = setOf("com.fawazapp.blackhole"),
                    agentTimeoutSecs = 240
                )
            )
            store.updateSettings(initial)

            // 1) Verify exact top-level nested snake_case JSON sent in POST body (NO outer "ronova" wrapper)
            val savedEcho = client.saveSettings(baseUrl, initial).getOrThrow()
            assertTrue(savedEcho.rotevia.authorityLayerEnabled)
            assertEquals(4200, savedEcho.rotevia.bufferThresholdChars)
            assertEquals(setOf("com.fawazapp.blackhole"), savedEcho.rotevia.appBlacklist)
            assertEquals(240, savedEcho.rotevia.agentTimeoutSecs)

            val postReq = server.takeRequest()
            val sentJson = JSONObject(postReq.body.readUtf8())
            assertFalse(sentJson.has("ronova"))
            assertTrue(sentJson.has("rotevia"))
            assertTrue(sentJson.has("brain"))
            assertTrue(sentJson.has("bridges"))
            assertTrue(sentJson.has("safety"))
            val sentRotevia = sentJson.getJSONObject("rotevia")
            assertTrue(sentRotevia.getBoolean("native_layer_enabled"))
            assertTrue(sentRotevia.getBoolean("read_layer_enabled"))
            assertTrue(sentRotevia.getBoolean("authority_layer_enabled"))
            assertEquals(4200, sentRotevia.getInt("buffer_threshold_chars"))
            assertEquals("com.fawazapp.blackhole", sentRotevia.getJSONArray("app_blacklist").getString(0))
            assertTrue(sentRotevia.has("calibrated_actions"))
            assertEquals(240, sentRotevia.getInt("agent_timeout_secs"))

            // 2) Ack {"status":"ok"} must preserve com.fawazapp.blackhole, Layer 3, buffer threshold & timeout
            val saved1 = client.saveSettings(baseUrl, initial).getOrThrow()
            assertTrue(saved1.rotevia.authorityLayerEnabled)
            assertEquals(4200, saved1.rotevia.bufferThresholdChars)
            assertEquals(setOf("com.fawazapp.blackhole"), saved1.rotevia.appBlacklist)
            assertEquals(240, saved1.rotevia.agentTimeoutSecs)
            server.takeRequest()

            // 3) Partial POST echo must preserve rotevia fields while applying returned safety field
            val saved2 = client.saveSettings(baseUrl, initial).getOrThrow()
            assertEquals(setOf("com.fawazapp.blackhole"), saved2.rotevia.appBlacklist)
            assertEquals(240, saved2.rotevia.agentTimeoutSecs)
            assertEquals("auto", saved2.safety.autonomyMode)
            server.takeRequest()

            // 4) Partial GET sync with fallback must preserve local blacklist & timeout
            val synced = client.fetchSettings(baseUrl, fallback = initial).getOrThrow()
            assertEquals(setOf("com.fawazapp.blackhole"), synced.rotevia.appBlacklist)
            assertEquals(240, synced.rotevia.agentTimeoutSecs)
            assertEquals(16384, synced.brain.contextSize)
        } finally {
            store.updateSettings(RonovaSettings())
            server.shutdown()
        }
    }

    @Test
    fun agentApiClient_configuresReadAndCallTimeoutsAndFixed15sConnectTimeout() {
        val client = AgentApiClient()

        val unlimitedClient = client.clientWithAgentTimeout(0)
        assertEquals(15_000, unlimitedClient.connectTimeoutMillis)
        assertEquals(0, unlimitedClient.readTimeoutMillis)
        assertEquals(0, unlimitedClient.callTimeoutMillis)

        val boundedClient = client.clientWithAgentTimeout(180)
        assertEquals(15_000, boundedClient.connectTimeoutMillis)
        assertEquals(180_000, boundedClient.readTimeoutMillis)
        assertEquals(180_000, boundedClient.callTimeoutMillis)

        val negativeClamped = client.clientWithAgentTimeout(-5)
        assertEquals(15_000, negativeClamped.connectTimeoutMillis)
        assertEquals(0, negativeClamped.readTimeoutMillis)
        assertEquals(0, negativeClamped.callTimeoutMillis)
    }

    @Test
    fun composeUi_blacklistSelection_layer3Toggle_andAgentTimeoutPersistInSettingsScreen() {
        val server = MockWebServer()
        // 3 POST calls: Layer 3 toggle, Blacklist save, Agent Timeout apply
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"rotevia":{"native_layer_enabled":true,"read_layer_enabled":true,"authority_layer_enabled":true,"buffer_threshold_chars":2000,"app_blacklist":[],"calibrated_actions":{}}}"""
            )
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        server.start()

        try {
            val apiClient = RoTeViaApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')
            var latestSaved: RonovaSettings? = null
            var shizukuPermRequested = false

            composeTestRule.setContent {
                RonovaTheme(darkTheme = true) {
                    RonovaSettingsScreen(
                        initialSettings = RonovaSettings(),
                        serverBaseUrl = baseUrl,
                        shizukuStatus = ShizukuStatus(isBinderAlive = true, isPermissionGranted = false),
                        installedApps = listOf(InstalledAppInfo("BlackHole", "com.fawazapp.blackhole")),
                        schedules = emptyList(),
                        hasStoredAutoUnlockPin = false,
                        onSyncSettings = { Result.success(RonovaSettings()) },
                        onSaveSettings = { updated ->
                            apiClient.saveSettings(baseUrl, updated).onSuccess { latestSaved = it }
                        },
                        onRequestShizukuPermission = { shizukuPermRequested = true },
                        onSaveAutoUnlockPin = { true },
                        onClearAutoUnlockPin = {},
                        onCreateSchedule = { _, _, _ -> Result.failure(IllegalStateException("unused")) },
                        onDeleteSchedule = { Result.success(Unit) },
                        onTriggerKillSwitch = {},
                        onOpenAuditLog = {},
                        onBack = {}
                    )
                }
            }

            // Toggle Layer 3 ON when Shizuku binder is alive without permission yet -> requests permission & persists true
            composeTestRule.onNodeWithTag("rotevia_toggle_authority").performScrollTo().performClick()
            composeTestRule.waitForIdle()
            assertTrue(shizukuPermRequested)
            composeTestRule.waitUntil(timeoutMillis = 3000L) {
                latestSaved?.rotevia?.authorityLayerEnabled == true
            }
            assertEquals(true, latestSaved?.rotevia?.authorityLayerEnabled)

            // Select com.fawazapp.blackhole in App Blacklist dialog and tap Save
            composeTestRule.onNodeWithTag("rotevia_open_blacklist_button").performScrollTo().performClick()
            composeTestRule.onNodeWithTag("blacklist_app_com.fawazapp.blackhole").performClick()
            composeTestRule.onNodeWithTag("blacklist_save_button").performClick()
            composeTestRule.waitForIdle()

            // Must retain 1 blocked instead of reverting to 0 blocked
            composeTestRule.onNodeWithText("  App Blacklist (1 blocked)").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText("Saved to Ronova").assertIsDisplayed()
            composeTestRule.waitUntil(timeoutMillis = 3000L) {
                latestSaved?.rotevia?.appBlacklist == setOf("com.fawazapp.blackhole")
            }
            assertEquals(setOf("com.fawazapp.blackhole"), latestSaved?.rotevia?.appBlacklist)

            // Update Agent Timeout (seconds) to 300 and tap Apply
            composeTestRule.onNodeWithTag("rotevia_agent_timeout_input").performScrollTo().performTextClearance()
            composeTestRule.onNodeWithTag("rotevia_agent_timeout_input").performTextInput("300")
            composeTestRule.onNodeWithTag("rotevia_agent_timeout_apply_button").performScrollTo().performClick()
            composeTestRule.waitForIdle()

            composeTestRule.waitUntil(timeoutMillis = 3000L) {
                latestSaved?.rotevia?.agentTimeoutSecs == 300
            }
            assertEquals(300, latestSaved?.rotevia?.agentTimeoutSecs)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun roteviaNative_resolvesActionFromAllServerFields_andLogsUnrecognizedRawStepJson() {
        // 1) native_action + params
        val nativeActionStep = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"action":{"type":"rotevia_native","native_action":"set_alarm_or_timer","params":{"kind":"timer","seconds":90}}}""",
            fallbackStepId = 1
        )!!
        assertEquals("set_alarm_or_timer", (nativeActionStep.action as AgentAction.RoTeViaNative).action)
        assertTrue(nativeActionStep.rawStepJson!!.contains("set_alarm_or_timer"))

        // 2) tool + args
        val toolStep = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"action":{"type":"rotevia_native","tool":"set_alarm_or_timer","args":{"hour":7,"minute":30}}}""",
            fallbackStepId = 1
        )!!
        assertEquals("set_alarm_or_timer", (toolStep.action as AgentAction.RoTeViaNative).action)

        // 3) name + action="rotevia_native" (must skip "rotevia_native" and pick "name")
        val nameStep = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"action":{"action":"rotevia_native","name":"set_alarm_or_timer","params":{"kind":"alarm","hour":8,"minute":0}}}""",
            fallbackStepId = 1
        )!!
        assertEquals("set_alarm_or_timer", (nameStep.action as AgentAction.RoTeViaNative).action)

        // 4) nested params.action
        val nestedParamsStep = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"action":{"type":"rotevia_native","params":{"action":"read_notifications"}}}""",
            fallbackStepId = 1
        )!!
        assertEquals("read_notifications", (nestedParamsStep.action as AgentAction.RoTeViaNative).action)

        // 5) Direct RoTeViaNativeHandlers.execute fallback resolution when passed empty action + nested params
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RoTeViaLocalStore.getInstance(context)
        store.updateSettings(RonovaSettings())
        val handlers = RoTeViaNativeHandlers(context, store)

        val batteryFromNested = handlers.execute(
            "",
            JSONObject("""{"params":{"native_action":"battery_status"}}""")
        )
        assertTrue(batteryFromNested is RoTeViaResult.Success)

        val timerFromNested = handlers.execute(
            "",
            JSONObject("""{"tool":"set_alarm_or_timer","args":{"kind":"timer","seconds":60}}""")
        )
        assertTrue(timerFromNested is RoTeViaResult.Success)
        assertEquals("timer", (timerFromNested as RoTeViaResult.Success).data.getString("kind"))

        // 6) Unrecognized action returns clean error and records debug log without crashing
        com.example.diagnostics.RonovaLogManager.init(context)
        val unknownRes = handlers.execute("", JSONObject("""{"params":{"unknown":"x"}}"""))
        assertTrue(unknownRes is RoTeViaResult.Error)
        assertTrue((unknownRes as RoTeViaResult.Error).message.startsWith("Unsupported rotevia_native action:"))
    }

    @Test
    fun roteviaNative_openApp_matchesLaunchableApps_respectsBlacklist_andReturnsJson() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RoTeViaLocalStore.getInstance(context)
        store.updateSettings(RonovaSettings())
        val handlers = RoTeViaNativeHandlers(context, store)

        // Missing / unmatched app returns clean JSON {"status":"not_found","app_name":"..."}
        val notFound = handlers.execute(
            "open_app",
            JSONObject("""{"app_name":"DefinitelyMissingAppXYZ"}""")
        ) as RoTeViaResult.Success
        assertEquals("not_found", notFound.data.getString("status"))
        assertEquals("DefinitelyMissingAppXYZ", notFound.data.getString("app_name"))

        // Register launchable app in Robolectric ShadowPackageManager
        val pm = context.packageManager
        val shadowPm = org.robolectric.Shadows.shadowOf(pm)
        val pkgName = "com.example.musicplayer"
        val activityComponent = android.content.ComponentName(pkgName, "$pkgName.MainActivity")
        val appInfo = android.content.pm.ApplicationInfo().apply {
            packageName = pkgName
            name = "YouTube Music"
        }
        val actInfo = android.content.pm.ActivityInfo().apply {
            packageName = pkgName
            name = activityComponent.className
            applicationInfo = appInfo
        }
        val pkgInfo = android.content.pm.PackageInfo().apply {
            packageName = pkgName
            applicationInfo = appInfo
            activities = arrayOf(actInfo)
        }
        shadowPm.installPackage(pkgInfo)
        val launcherIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            setPackage(pkgName)
        }
        val resolveInfo = android.content.pm.ResolveInfo().apply {
            activityInfo = actInfo
            nonLocalizedLabel = "YouTube Music"
        }
        shadowPm.addResolveInfoForIntent(launcherIntent, resolveInfo)
        val genericLauncher = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        shadowPm.addResolveInfoForIntent(genericLauncher, resolveInfo)

        // 1) Case-insensitive partial match succeeds and returns {"status":"launched","package":"..."}
        val launched = handlers.execute(
            "open_app",
            JSONObject("""{"app_name":"youtube music"}""")
        ) as RoTeViaResult.Success
        assertEquals("launched", launched.data.getString("status"))
        assertEquals(pkgName, launched.data.getString("package"))

        // 2) Blacklisted package must be skipped -> returns not_found instead of launching
        val s = store.settings.value
        store.updateSettings(s.copy(rotevia = s.rotevia.copy(appBlacklist = setOf(pkgName))))
        val blocked = handlers.execute(
            "open_app",
            JSONObject("""{"app_name":"YouTube Music"}""")
        ) as RoTeViaResult.Success
        assertEquals("not_found", blocked.data.getString("status"))
        store.updateSettings(RonovaSettings())

        // 3) Pure matcher tests
        val candidates = listOf("YouTube" to "com.google.android.youtube", "Settings" to "com.android.settings")
        assertEquals("com.google.android.youtube", RoTeViaNativeHandlers.matchLaunchableApp("youtube", candidates)?.second)
        assertEquals("com.android.settings", RoTeViaNativeHandlers.matchLaunchableApp("set", candidates)?.second)
        assertNull(RoTeViaNativeHandlers.matchLaunchableApp("Spotify", candidates))
    }

    @Test
    fun roteviaUi_parsesAllOps_computesSwipeCoordinates_andMapsGlobalActions() {
        val clickStep = AgentJsonParser.parseStepResponse(
            """{"step_id":1,"action":{"type":"rotevia_ui","op":"click","id":7}}""",
            fallbackStepId = 1
        )!!
        val clickAct = clickStep.action as AgentAction.RoTeViaUi
        assertEquals("click", clickAct.op)
        assertEquals(7, clickAct.id)
        assertEquals("UI: Click #7", clickAct.displayLabel())

        val typeStep = AgentJsonParser.parseStepResponse(
            """{"step_id":2,"action":{"type":"rotevia_ui","op":"type","id":3,"text":"Lo-Fi Beats"}}""",
            fallbackStepId = 2
        )!!
        val typeAct = typeStep.action as AgentAction.RoTeViaUi
        assertEquals("type", typeAct.op)
        assertEquals(3, typeAct.id)
        assertEquals("Lo-Fi Beats", typeAct.text)
        assertEquals("UI: Type \"Lo-Fi Beats\" into #3", typeAct.displayLabel())

        val swipeStep = AgentJsonParser.parseStepResponse(
            """{"step_id":3,"action":{"type":"rotevia_ui","op":"swipe","direction":"up"}}""",
            fallbackStepId = 3
        )!!
        val swipeAct = swipeStep.action as AgentAction.RoTeViaUi
        assertEquals("swipe", swipeAct.op)
        assertEquals("up", swipeAct.direction)
        assertEquals("UI: Swipe up", swipeAct.displayLabel())

        val globalStep = AgentJsonParser.parseStepResponse(
            """{"step_id":4,"action":{"type":"rotevia_ui","op":"global","action":"back"}}""",
            fallbackStepId = 4
        )!!
        val globalAct = globalStep.action as AgentAction.RoTeViaUi
        assertEquals("global", globalAct.op)
        assertEquals("back", globalAct.action)
        assertEquals("UI: Back", globalAct.displayLabel())

        // Verify exact swipe geometry percentages
        val up = com.example.agent.RonovaAgentAccessibilityService.computeSwipeCoordinates("up", 1000, 2000)!!
        assertEquals(500f, up.first.first, 0.01f)
        assertEquals(1560f, up.first.second, 0.01f)
        assertEquals(500f, up.second.first, 0.01f)
        assertEquals(440f, up.second.second, 0.01f)

        val left = com.example.agent.RonovaAgentAccessibilityService.computeSwipeCoordinates("left", 1000, 2000)!!
        assertEquals(800f, left.first.first, 0.01f)
        assertEquals(1000f, left.first.second, 0.01f)
        assertEquals(200f, left.second.first, 0.01f)
        assertEquals(1000f, left.second.second, 0.01f)

        // Verify global action IDs
        assertEquals(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK,
            com.example.agent.RonovaAgentAccessibilityService.resolveGlobalActionId("back")
        )
        assertEquals(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME,
            com.example.agent.RonovaAgentAccessibilityService.resolveGlobalActionId("home")
        )
        assertEquals(
            android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS,
            com.example.agent.RonovaAgentAccessibilityService.resolveGlobalActionId("recents")
        )
        assertNull(com.example.agent.RonovaAgentAccessibilityService.resolveGlobalActionId("unknown"))
    }

    @Test
    fun askAndAutoSafetyModes_sendModeField_andBypassOverlayInAutoExceptDangerousCommands() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = com.example.domain.ronova.RonovaServerStore.getInstance(context)
        val server = MockWebServer()

        // Session in AUTO mode:
        // Step 1: rotevia_native open_app with requires_approval=true (MUST execute immediately without popup)
        // Step 2: rotevia_ui click with requires_approval=true (MUST execute immediately without popup)
        // Step 3: rotevia_ui click with dangerous=true (MUST show approval popup!)
        // Step 4: done
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"session_id":"s-auto","vision_available":false,"max_steps":10}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"step_id":1,"thought":"Opening app","requires_approval":true,"action":{"type":"rotevia_native","action":"open_app","app_name":"Settings"}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"step_id":2,"thought":"Clicking item","requires_approval":true,"action":{"type":"rotevia_ui","op":"click","id":1}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"step_id":3,"thought":"Deleting item","dangerous":true,"approval_reason":"Dangerous command","action":{"type":"rotevia_ui","op":"click","id":2}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"step_id":4,"thought":"All done","done":true,"final_message":"Auto finished"}"""
            )
        )
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(serverBaseUrl = baseUrl, isConnected = true, catalog = null)

            val executedLabels = mutableListOf<String>()
            var approvalPopupsShown = 0
            val driver = object : com.example.agent.AgentDeviceDriver {
                override fun isAccessibilityReady(): Boolean = true
                override fun collectInstalledApps(): List<InstalledAppInfo> =
                    listOf(InstalledAppInfo("Settings", "com.android.settings"))
                override fun captureScreen(): com.example.agent.AgentScreenSnapshot {
                    val compressed = UiTreeCompressor.compress(
                        roots = listOf(
                            RawUiNode(
                                packageName = "com.android.settings",
                                className = "android.widget.Button",
                                text = "OK",
                                contentDescription = "",
                                clickable = true,
                                editable = false,
                                visibleToUser = true,
                                bounds = Rect(10, 10, 200, 100)
                            )
                        ),
                        ownPackageName = "com.example",
                        screenWidth = 1080,
                        screenHeight = 2400
                    )
                    return com.example.agent.AgentScreenSnapshot(compressed, 1080, 2400)
                }
                override suspend fun captureVisionFallbackScreenshot(): String? = null
                override suspend fun executeAction(
                    action: AgentAction,
                    capturesById: Map<Int, com.example.domain.agent.CompressedNodeCapture>,
                    screenWidth: Int,
                    screenHeight: Int
                ): com.example.agent.ActionExecutionOutcome {
                    executedLabels.add(action.displayLabel())
                    return com.example.agent.ActionExecutionOutcome(true, """{"status":"ok"}""")
                }
                override fun startForegroundService(statusText: String) {}
                override fun updateForegroundService(statusText: String) {}
                override fun stopForegroundService() {}
                override fun setOverlayCallbacks(onStop: () -> Unit, onApprove: () -> Unit, onDeny: () -> Unit) {}
                override fun showOverlayPill(statusText: String) {}
                override fun showOverlayApproval(actionLabel: String, reason: String) {
                    approvalPopupsShown++
                }
                override fun hideOverlay() {}
            }

            val manager = com.example.agent.RonovaAgentManager(
                ronovaServerStore = store,
                agentApiClient = AgentApiClient(),
                deviceDriver = driver,
                dispatcher = kotlinx.coroutines.Dispatchers.Main.immediate,
                settleDelayMs = 5L,
                minimizeLeadDelayMs = 5L
            )
            manager.setSafetyMode(com.example.domain.agent.AgentSafetyMode.AUTO)
            manager.updateGoal("Run auto test")
            manager.startTask()

            // Wait until the dangerous Step 3 triggers approval popup (Steps 1 & 2 ran without popup)
            val deadline = System.currentTimeMillis() + 5_000L
            while (!manager.uiState.value.isWaitingApproval && System.currentTimeMillis() < deadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                kotlinx.coroutines.delay(15L)
            }

            // Assert /api/agent/start explicitly sent "mode": "auto"
            val startReqJson = JSONObject(server.takeRequest().body.readUtf8())
            assertEquals("auto", startReqJson.getString("mode"))
            assertEquals("auto", startReqJson.getString("safety_mode"))

            assertTrue(manager.uiState.value.isWaitingApproval)
            assertEquals(1, approvalPopupsShown) // ONLY dangerous Step 3 triggered popup
            assertEquals(listOf("Open Settings", "UI: Click #1"), executedLabels)

            // Approve dangerous step 3 and let session finish
            manager.approvePendingAction()
            val doneDeadline = System.currentTimeMillis() + 5_000L
            while (manager.uiState.value.isRunning && System.currentTimeMillis() < doneDeadline) {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(20, java.util.concurrent.TimeUnit.MILLISECONDS)
                kotlinx.coroutines.delay(15L)
            }
            assertFalse(manager.uiState.value.isRunning)
            assertEquals("Auto finished", manager.uiState.value.finalResult)
            assertEquals(listOf("Open Settings", "UI: Click #1", "UI: Click #2"), executedLabels)
        } finally {
            server.shutdown()
        }
    }
}
