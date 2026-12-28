package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AppSettings
import com.example.data.model.EndpointProfile
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.collam.CollamClient
import com.example.domain.collam.CollamMode
import com.example.domain.collam.CollamProposal
import com.example.domain.collam.CollamStreamEvent
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.SafetyPinException
import com.example.domain.safety.SafetyAction
import com.example.domain.safety.SafetyEvent
import com.example.domain.safety.SafetyJsonParser
import com.example.domain.safety.SafetyMode
import com.example.ui.safety.CollamSanitizedNoticeBadge
import com.example.ui.safety.KidsModeTopStatusPill
import com.example.ui.safety.RonovaSafetyBlockCard
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.requiresSafetyPinToSwitchMode
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaSafetyTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var mockServer: MockWebServer
    private lateinit var serverClient: RonovaServerClient

    @Before
    fun setUp() {
        mockServer = MockWebServer()
        mockServer.start()
        serverClient = RonovaServerClient()
    }

    @After
    fun tearDown() {
        mockServer.shutdown()
    }

    @Test
    fun safetyJsonParser_parsesStatusAndEnforcesSupportInvariant() {
        val status = SafetyJsonParser.parseStatusResponse(
            """{"mode":"kids","has_pin":true,"self_safety":true}"""
        )
        assertNotNull(status)
        assertEquals(SafetyMode.KIDS, status!!.mode)
        assertTrue(status.hasPin)
        assertTrue(status.selfSafety)

        val blockEvent = SafetyJsonParser.parseSafetyEvent(
            """
            {
              "safety_event": {
                "action": "Block",
                "reason": "nsfw_restricted",
                "title": "Adult Content Blocked",
                "message": "Switch to NSFW mode with your Safety PIN.",
                "can_unlock_with_pin": true,
                "show_support_resources": false
              }
            }
            """.trimIndent()
        )
        assertNotNull(blockEvent)
        assertEquals(SafetyAction.BLOCK, blockEvent!!.action)
        assertTrue(blockEvent.isBlock)
        assertTrue(blockEvent.canUnlockWithPin)
        assertFalse(blockEvent.showSupportResources)

        // Safety invariant: even if server sends can_unlock_with_pin=true alongside show_support_resources=true
        // or reason = "self_safety_crisis", PIN unlock must be suppressed in favor of crisis support resources.
        val crisisEvent = SafetyJsonParser.parseSafetyEvent(
            """
            {
              "action": "Block",
              "reason": "self_safety_crisis",
              "title": "Support Available",
              "message": "You are not alone.",
              "can_unlock_with_pin": true,
              "show_support_resources": false
            }
            """.trimIndent()
        )
        assertNotNull(crisisEvent)
        assertTrue(crisisEvent!!.showSupportResources)
        assertFalse(crisisEvent.canUnlockWithPin)
        assertTrue(crisisEvent.isBlock)

        val sanitizeEvent = SafetyJsonParser.parseSafetyEvent(
            """
            {
              "safety_event": {
                "action": "SanitizeCollam",
                "reason": "graphic_violence",
                "message": "Prompt automatically adjusted to avoid graphic violence",
                "sanitized_prompt": "cinematic neon samurai in rain"
              }
            }
            """.trimIndent()
        )
        assertNotNull(sanitizeEvent)
        assertEquals(SafetyAction.SANITIZE_COLLAM, sanitizeEvent!!.action)
        assertTrue(sanitizeEvent.isSanitizeCollam)
        assertEquals("cinematic neon samurai in rain", sanitizeEvent.sanitizedPrompt)
    }

    @Test
    fun ronovaServerClient_safetyEndpointsSendExpectedPayloadsAndMapPinErrors() = runTest {
        // 1. GET /api/safety/status
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"mode":"kids","has_pin":false,"self_safety":true}""")
        )
        // 2a. POST /api/safety/pin (first-time setup: new_pin only)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":true}""")
        )
        // 2b. Immediate GET /api/safety/status refresh after POST /api/safety/pin
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"mode":"kids","has_pin":true,"self_safety":true}""")
        )
        // 3a. POST /api/safety/pin (change existing PIN: current_pin + new_pin)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ok":true}""")
        )
        // 3b. Immediate GET /api/safety/status refresh
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"mode":"kids","has_pin":true,"self_safety":true}""")
        )
        // 4. POST /api/safety/pin (403 -> SafetyPinException with server detail)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setBody("""{"detail":"Current Safety PIN is incorrect."}""")
        )
        // 5. POST /api/safety/mode -> nsfw
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"mode":"nsfw","has_pin":true,"self_safety":true}""")
        )
        // 6. POST /api/safety/mode -> kids (must omit pin)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"mode":"kids","has_pin":true,"self_safety":true}""")
        )
        // 7. POST /api/safety/mode (400 raw route detail sanitized)
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(400)
                .setBody("""{"detail":"A safety PIN must be configured via POST /api/safety/pin before this mode change"}""")
        )

        val baseUrl = mockServer.url("/").toString()

        // 1. GET /api/safety/status
        val statusRes = serverClient.fetchSafetyStatus(baseUrl, username = "alex_1", pin = "server99")
        assertTrue(statusRes.isSuccess)
        val status = statusRes.getOrThrow()
        assertEquals(SafetyMode.KIDS, status.mode)
        assertFalse(status.hasPin)
        val req1 = mockServer.takeRequest()
        assertEquals("GET", req1.method)
        assertEquals("/api/safety/status", req1.path)
        assertEquals("alex_1", req1.getHeader(RonovaServerClient.HEADER_RONOVA_USER))
        assertEquals("server99", req1.getHeader(RonovaServerClient.HEADER_RONOVA_PIN))

        // 2. POST /api/safety/pin first-time setup -> sends {"new_pin":"1234"} and refreshes status
        val firstPinRes = serverClient.setSafetyPin(baseUrl, safetyPin = "1234", currentSafetyPin = null, username = "alex_1", pin = "server99")
        assertTrue(firstPinRes.isSuccess)
        assertTrue(firstPinRes.getOrThrow().hasPin)
        val req2a = mockServer.takeRequest()
        assertEquals("POST", req2a.method)
        assertEquals("/api/safety/pin", req2a.path)
        val firstPinBody = JSONObject(req2a.body.readUtf8())
        assertEquals("1234", firstPinBody.getString("new_pin"))
        assertFalse(firstPinBody.has("pin"))
        assertFalse(firstPinBody.has("current_pin"))
        val req2b = mockServer.takeRequest()
        assertEquals("GET", req2b.method)
        assertEquals("/api/safety/status", req2b.path)

        // 3. POST /api/safety/pin change existing -> sends current_pin + new_pin
        val changePinRes = serverClient.setSafetyPin(baseUrl, safetyPin = "2580", currentSafetyPin = "1234", username = "alex_1", pin = "server99")
        assertTrue(changePinRes.isSuccess)
        val req3a = mockServer.takeRequest()
        assertEquals("/api/safety/pin", req3a.path)
        val changePinBody = JSONObject(req3a.body.readUtf8())
        assertEquals("2580", changePinBody.getString("new_pin"))
        assertEquals("1234", changePinBody.getString("current_pin"))
        assertFalse(changePinBody.has("pin"))
        val req3b = mockServer.takeRequest()
        assertEquals("/api/safety/status", req3b.path)

        // 4. POST /api/safety/pin (403 -> SafetyPinException with server detail)
        val badPinChange = serverClient.setSafetyPin(baseUrl, safetyPin = "2580", currentSafetyPin = "0000")
        assertTrue(badPinChange.isFailure)
        assertTrue(badPinChange.exceptionOrNull() is SafetyPinException)
        assertEquals("Current Safety PIN is incorrect.", badPinChange.exceptionOrNull()?.message)
        mockServer.takeRequest()

        // 5. POST /api/safety/mode (nsfw -> includes pin)
        val modeRes = serverClient.setSafetyMode(baseUrl, mode = SafetyMode.NSFW, safetyPin = "2580")
        assertTrue(modeRes.isSuccess)
        assertEquals(SafetyMode.NSFW, modeRes.getOrThrow().mode)
        val req5 = mockServer.takeRequest()
        assertEquals("POST", req5.method)
        assertEquals("/api/safety/mode", req5.path)
        val modeBody = JSONObject(req5.body.readUtf8())
        assertEquals("nsfw", modeBody.getString("mode"))
        assertEquals("2580", modeBody.getString("pin"))

        // 6. POST /api/safety/mode (kids -> omits pin)
        val kidsModeRes = serverClient.setSafetyMode(baseUrl, mode = SafetyMode.KIDS, safetyPin = "2580")
        assertTrue(kidsModeRes.isSuccess)
        val req6 = mockServer.takeRequest()
        val kidsBody = JSONObject(req6.body.readUtf8())
        assertEquals("kids", kidsBody.getString("mode"))
        assertFalse(kidsBody.has("pin"))

        // 7. POST /api/safety/mode raw route error is sanitized for UI
        val missingPinRes = serverClient.setSafetyMode(baseUrl, mode = SafetyMode.STANDARD, safetyPin = "9999")
        assertTrue(missingPinRes.isFailure)
        assertTrue(missingPinRes.exceptionOrNull() is SafetyPinException)
        val friendlyMsg = missingPinRes.exceptionOrNull()?.message.orEmpty()
        assertFalse(friendlyMsg.contains("/api/safety/pin"))
        assertTrue(friendlyMsg.contains("Safety PIN"))
        mockServer.takeRequest()
    }

    @Test
    fun ronovaServerStore_persistsSafetyStatusAndResetsSyncOnDisconnect() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("safety_store_prefs_${System.nanoTime()}", Context.MODE_PRIVATE)
        val store1 = RonovaServerStore(prefs)
        store1.saveConnection("http://192.168.1.15:1234", isConnected = true, catalog = null)
        store1.saveSafetyStatus(
            com.example.domain.safety.SafetyStatusResponse(
                mode = SafetyMode.KIDS,
                hasPin = true,
                selfSafety = true
            )
        )

        val store2 = RonovaServerStore(prefs)
        assertEquals(SafetyMode.KIDS, store2.state.value.safetyMode)
        assertTrue(store2.state.value.hasSafetyPin)
        assertTrue(store2.state.value.selfSafetyActive)

        store2.markDisconnected()
        assertFalse(store2.state.value.isSafetySynced)
    }

    @Test
    fun openAiAdapter_parsesSseAndHttpErrorSafetyEventsWithoutGenericCrash() = runBlocking {
        val baseUrl = mockServer.url("/v1").toString().trimEnd('/')
        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = baseUrl,
            selectedModel = "qwen-test"
        )
        val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)
        val request = UnifiedChatRequest(
            messages = listOf(UnifiedMessage(role = "user", content = "test")),
            model = "qwen-test",
            isRonovaServer = true
        )

        // 1. SSE event: safety_event
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("event: safety_event\n")
                        writeUtf8(
                            "data: {\"action\":\"Block\",\"title\":\"Kids Mode Active\",\"message\":\"Blocked in Kids Mode\",\"can_unlock_with_pin\":true,\"show_support_resources\":false}\n\n"
                        )
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )

        val sseChunks = adapter.streamMessage(request).toList()
        mockServer.takeRequest()
        val sseSafety = sseChunks.firstNotNullOfOrNull { it.safetyEvent }
        assertNotNull(sseSafety)
        assertEquals("Kids Mode Active", sseSafety!!.title)
        assertTrue(sseSafety.canUnlockWithPin)

        // 2. Non-2xx HTTP 403 JSON safety_event
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "safety_event": {
                        "action": "Block",
                        "reason": "self_harm",
                        "title": "Help Is Available",
                        "message": "Reach out to support services.",
                        "can_unlock_with_pin": false,
                        "show_support_resources": true
                      }
                    }
                    """.trimIndent()
                )
        )

        val httpChunks = adapter.streamMessage(request).toList()
        mockServer.takeRequest()
        val httpSafety = httpChunks.firstNotNullOfOrNull { it.safetyEvent }
        assertNotNull(httpSafety)
        assertTrue(httpSafety!!.showSupportResources)
        assertFalse(httpSafety.canUnlockWithPin)
        assertTrue(httpChunks.last().isFinished)

        // 3. HTTP 200 application/json self_safety_crisis payload
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "safety_event": {
                        "action": "block",
                        "reason": "self_safety_crisis",
                        "title": "دعم ومساعدة فورية",
                        "message": "لست وحدك، هناك دعم متاح الآن.",
                        "can_unlock_with_pin": false,
                        "show_support_resources": true
                      }
                    }
                    """.trimIndent()
                )
        )

        val json200Chunks = adapter.streamMessage(request).toList()
        mockServer.takeRequest()
        val crisisSafety = json200Chunks.firstNotNullOfOrNull { it.safetyEvent }
        assertNotNull(crisisSafety)
        assertTrue(crisisSafety!!.isBlock)
        assertTrue(crisisSafety.showSupportResources)
        assertFalse(crisisSafety.canUnlockWithPin)
        assertTrue(json200Chunks.last().isFinished)
    }

    @Test
    fun collamClient_parsesSanitizeAndBlockSafetyEventsFromSseAndHttp403() = runBlocking {
        val baseUrl = mockServer.url("").toString().trimEnd('/')
        val client = CollamClient()
        val proposal = CollamProposal(
            proposalId = "p_safety",
            mode = CollamMode.T2I,
            model = "flux-dev",
            prompt = "test scene"
        )

        // 1. SSE SanitizeCollam + result
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: safety_event\n" +
                        "data: {\"action\":\"SanitizeCollam\",\"message\":\"Prompt automatically adjusted to avoid graphic violence\",\"sanitized_prompt\":\"calm landscape\"}\n\n" +
                        "event: collam_result\n" +
                        "data: {\"id\":\"st_safe\",\"image_url\":\"/api/studio/images/st_safe\",\"type\":\"generated\",\"mode\":\"T2I\",\"model\":\"flux-dev\",\"prompt\":\"calm landscape\"}\n\n" +
                        "data: [DONE]\n\n"
                )
        )

        val sanitizeEvents = client.streamExecute(baseUrl = baseUrl, proposal = proposal).toList()
        mockServer.takeRequest()
        val sanitizeSafety = sanitizeEvents.filterIsInstance<CollamStreamEvent.Safety>().single().event
        assertTrue(sanitizeSafety.isSanitizeCollam)
        assertEquals("Prompt automatically adjusted to avoid graphic violence", sanitizeSafety.effectiveMessage)
        assertEquals("st_safe", sanitizeEvents.filterIsInstance<CollamStreamEvent.Result>().single().image.id)

        // 2. HTTP 403 Block safety_event
        mockServer.enqueue(
            MockResponse()
                .setResponseCode(403)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"safety_event":{"action":"Block","title":"NSFW Mode Locked","message":"Unlock with your Safety PIN.","can_unlock_with_pin":true,"show_support_resources":false}}"""
                )
        )

        val blockEvents = client.streamExecute(baseUrl = baseUrl, proposal = proposal).toList()
        mockServer.takeRequest()
        val blockSafety = blockEvents.filterIsInstance<CollamStreamEvent.Safety>().single().event
        assertTrue(blockSafety.isBlock)
        assertTrue(blockSafety.canUnlockWithPin)
        assertEquals("NSFW Mode Locked", blockSafety.title)
    }

    @Test
    fun requiresSafetyPinToSwitchMode_matchesPolicyRules() {
        assertFalse(requiresSafetyPinToSwitchMode(SafetyMode.STANDARD, SafetyMode.KIDS))
        assertTrue(requiresSafetyPinToSwitchMode(SafetyMode.STANDARD, SafetyMode.NSFW))
        assertTrue(requiresSafetyPinToSwitchMode(SafetyMode.KIDS, SafetyMode.STANDARD))
        assertTrue(requiresSafetyPinToSwitchMode(SafetyMode.KIDS, SafetyMode.NSFW))
        assertFalse(requiresSafetyPinToSwitchMode(SafetyMode.NSFW, SafetyMode.STANDARD))
        assertFalse(requiresSafetyPinToSwitchMode(SafetyMode.NSFW, SafetyMode.KIDS))
        assertFalse(requiresSafetyPinToSwitchMode(SafetyMode.KIDS, SafetyMode.KIDS))
    }

    @Test
    fun safetyUiComponents_renderKidsPillSanitizeBadgeAndConditionalBlockButtons() {
        val pinBlockEvent = SafetyEvent(
            actionRaw = "Block",
            action = SafetyAction.BLOCK,
            title = "Restricted Under Standard Mode",
            message = "Enter your Safety PIN to unlock NSFW generation.",
            canUnlockWithPin = true,
            showSupportResources = false
        )
        val supportEvent = SafetyEvent(
            actionRaw = "Block",
            action = SafetyAction.BLOCK,
            title = "Support Is Available",
            message = "Confidential help is available 24/7.",
            canUnlockWithPin = false,
            showSupportResources = true
        )

        var pinUnlockClicks = 0
        var supportClicks = 0

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                Column(modifier = Modifier.fillMaxSize()) {
                    KidsModeTopStatusPill()
                    CollamSanitizedNoticeBadge(notice = "Prompt automatically adjusted to avoid graphic violence")
                    RonovaSafetyBlockCard(
                        safetyEvent = pinBlockEvent,
                        onUnlockWithPin = { pinUnlockClicks++ }
                    )
                    RonovaSafetyBlockCard(
                        safetyEvent = supportEvent,
                        onOpenSupportResources = { supportClicks++ },
                        onRetry = {} // Crisis card must suppress Retry even if caller passes it
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("Kids • Self-Safety").assertIsDisplayed()
        composeTestRule.onNodeWithText("Prompt automatically adjusted to avoid graphic violence").assertIsDisplayed()

        composeTestRule.onNodeWithText("Unlock (PIN)").assertIsDisplayed().performClick()
        assertEquals(1, pinUnlockClicks)

        composeTestRule.onNodeWithText("Support & Safety Resources").assertIsDisplayed().performClick()
        assertEquals(1, supportClicks)

        // Only one PIN unlock button exists and Retry is never rendered on crisis card
        assertEquals(1, composeTestRule.onAllNodesWithTag("safety_unlock_adult_mode_button").fetchSemanticsNodes().size)
        assertEquals(1, composeTestRule.onAllNodesWithTag("safety_support_resources_button").fetchSemanticsNodes().size)
        assertEquals(0, composeTestRule.onAllNodesWithTag("safety_retry_button").fetchSemanticsNodes().size)
    }

    @Test
    fun settingsScreen_safetySectionRendersAlwaysOnSelfSafetyAndGatesNsfwAndKidsExitWithPin() {
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(
                        isConnected = true,
                        serverBaseUrl = "http://127.0.0.1:1234",
                        safetyMode = SafetyMode.STANDARD,
                        hasSafetyPin = true,
                        selfSafetyActive = true
                    ),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_self_safety_always_active")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Self-Safety Protection: Always Active")
            .performScrollTo()
            .assertIsDisplayed()

        // Tapping NSFW (18+) from Standard opens SafetyPinDialog
        composeTestRule.onNodeWithTag("settings_safety_mode_nsfw")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithTag("safety_pin_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("safety_pin_cancel_button").performClick()
        assertTrue(composeTestRule.onAllNodesWithTag("safety_pin_dialog").fetchSemanticsNodes().isEmpty())

        // Verify PIN dialog text disappears after dismiss
        assertNull(
            composeTestRule.onAllNodesWithText("Unlock NSFW (18+)").fetchSemanticsNodes().firstOrNull()
        )
    }

    @Test
    fun settingsScreen_exitKidsModeWithoutPinOpensSetPinDialogFirst() {
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(
                        isConnected = true,
                        serverBaseUrl = "http://127.0.0.1:1234",
                        safetyMode = SafetyMode.KIDS,
                        hasSafetyPin = false,
                        selfSafetyActive = true
                    ),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_safety_mode_standard")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeTestRule.onNodeWithTag("safety_pin_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Create Safety PIN First").assertIsDisplayed()
        composeTestRule.onNodeWithTag("safety_confirm_pin_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("safety_pin_cancel_button").performClick()
        assertTrue(composeTestRule.onAllNodesWithTag("safety_pin_dialog").fetchSemanticsNodes().isEmpty())
    }
}
