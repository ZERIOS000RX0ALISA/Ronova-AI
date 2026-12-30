package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.AppSettings
import com.example.data.model.ClientToolCall
import com.example.data.model.DiagramKind
import com.example.data.model.EndpointProfile
import com.example.data.model.MessageBlock
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.overlay.OverlayKeyboardCalculator
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.uitools.ChecklistStateStore
import com.example.domain.uitools.ClientUiToolsConfig
import com.example.domain.uitools.ClientUiToolsPreferencesStore
import com.example.domain.uitools.ClientUiToolsProtocol
import com.example.domain.uitools.LocalUiSpecLoader
import com.example.domain.uitools.UiToolComponent
import com.example.ui.renderer.ChecklistBlockView
import com.example.ui.renderer.MessageParser
import com.example.ui.renderer.MessageRenderer
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ClientUiToolsAndChecklistTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun localUiSpecLoader_loadsAllSpecsFromAssetsAndRespectsDisabledToggles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fullConfig = ClientUiToolsConfig()

        for (component in UiToolComponent.entries) {
            val loaded = LocalUiSpecLoader.loadSpec(context, component, fullConfig)
            assertTrue("Expected spec for ${component.wireName}", loaded.isSuccess)
            val text = loaded.getOrThrow()
            assertTrue("Spec text for ${component.wireName} should not be blank", text.isNotBlank())
        }

        val chartSpec = LocalUiSpecLoader.loadSpec(context, UiToolComponent.CHART, fullConfig).getOrThrow()
        assertTrue(chartSpec.contains("```chart"))

        val disabledConfig = fullConfig.withComponentEnabled(UiToolComponent.MERMAID, false)
        val disabledResult = LocalUiSpecLoader.loadSpec(context, UiToolComponent.MERMAID, disabledConfig)
        assertTrue(disabledResult.isFailure)

        val (ok, responseJson) = ClientUiToolsProtocol.resolveLocalToolResponse(
            context = context,
            argumentsJson = """{"component":"svg"}""",
            config = disabledConfig
        )
        assertTrue(ok)
        val parsed = JSONObject(responseJson)
        assertEquals("ok", parsed.getString("status"))
        assertEquals("svg", parsed.getString("component"))
        assertTrue(parsed.getString("spec").contains("```svg"))
    }

    @Test
    fun clientUiToolsStore_defaultsAllEnabledAndPersistsToggles() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("ui_tools_store_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val store = ClientUiToolsPreferencesStore.forTesting(prefs)
        assertEquals(ClientUiToolsConfig(true, true, true, true), store.config.value)

        store.setComponentEnabled(UiToolComponent.SVG, false)
        store.setComponentEnabled(UiToolComponent.CHECKLIST, false)

        val reloaded = ClientUiToolsPreferencesStore.forTesting(prefs).config.value
        assertTrue(reloaded.chartsEnabled)
        assertTrue(reloaded.mermaidEnabled)
        assertFalse(reloaded.svgEnabled)
        assertFalse(reloaded.checklistEnabled)
    }

    @Test
    fun openAiAdapter_attachesFilteredToolsWithoutPromptBloat_andSerializesToolMessages() {
        val profile = EndpointProfile(
            name = "Test Endpoint",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:8080/v1",
            selectedModel = "gpt-test"
        )
        val adapter = OpenAICompatibleAdapter(profile)

        val baseSystemPrompt = "You are a helpful assistant."
        val partialConfig = ClientUiToolsConfig(
            chartsEnabled = true,
            mermaidEnabled = false,
            svgEnabled = false,
            checklistEnabled = true
        )
        val payload = adapter.buildStreamingRequestPayload(
            UnifiedChatRequest(
                messages = listOf(
                    UnifiedMessage("system", baseSystemPrompt),
                    UnifiedMessage("user", "Show sales chart"),
                    UnifiedMessage(
                        role = "assistant",
                        content = "",
                        toolCalls = listOf(
                            ClientToolCall(
                                id = "call_1",
                                name = "get_ui_spec",
                                argumentsJson = """{"component":"chart"}"""
                            )
                        )
                    ),
                    UnifiedMessage(
                        role = "tool",
                        content = """{"status":"ok","component":"chart"}""",
                        name = "get_ui_spec",
                        toolCallId = "call_1"
                    )
                ),
                model = "gpt-test",
                clientUiToolsConfig = partialConfig
            )
        )

        val messagesArr = payload.getJSONArray("messages")
        assertEquals(baseSystemPrompt, messagesArr.getJSONObject(0).getString("content"))
        val assistantMsg = messagesArr.getJSONObject(2)
        assertTrue(assistantMsg.has("tool_calls"))
        assertEquals("call_1", assistantMsg.getJSONArray("tool_calls").getJSONObject(0).getString("id"))
        val toolMsg = messagesArr.getJSONObject(3)
        assertEquals("tool", toolMsg.getString("role"))
        assertEquals("call_1", toolMsg.getString("tool_call_id"))

        val toolsArr = payload.optJSONArray("tools")
        assertNotNull(toolsArr)
        assertEquals(1, toolsArr!!.length())
        val fnObj = toolsArr.getJSONObject(0).getJSONObject("function")
        assertEquals("get_ui_spec", fnObj.getString("name"))
        val enumArr = fnObj.getJSONObject("parameters")
            .getJSONObject("properties")
            .getJSONObject("component")
            .getJSONArray("enum")
        assertEquals(2, enumArr.length())
        assertEquals("chart", enumArr.getString(0))
        assertEquals("checklist", enumArr.getString(1))

        val allDisabledPayload = adapter.buildStreamingRequestPayload(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "Hi")),
                model = "gpt-test",
                clientUiToolsConfig = ClientUiToolsConfig(false, false, false, false)
            )
        )
        assertNull(allDisabledPayload.optJSONArray("tools"))
    }

    @Test
    fun generationManager_interceptsGetUiSpecToolCallLocally_andStreamsFollowUpResponse() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ui_tools_gen_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = RonovaServerStore(prefs)
        val convRepo = ConversationRepository.create(db)
        val manager = RonovaGenerationManager(
            dispatcher = Dispatchers.Unconfined,
            appContext = context
        )

        val server = MockWebServer()
        // Turn 1: model emits a streamed tool call for get_ui_spec("chart")
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_ui_1\",\"type\":\"function\",\"function\":{\"name\":\"get_ui_spec\",\"arguments\":\"{\\\"component\\\":\"}}]}}]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"\\\"chart\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )
        // Turn 2: model consumes local tool response and streams final chart answer
        val finalAnswer = "Here is the chart:\n\n```chart\n{\"type\":\"bar\",\"labels\":[\"Q1\",\"Q2\"],\"datasets\":[{\"label\":\"Sales\",\"data\":[10,25]}]}\n```"
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"Here is the chart:\\n\\n```chart\\n{\\\"type\\\":\\\"bar\\\",\\\"labels\\\":[\\\"Q1\\\",\\\"Q2\\\"],\\\"datasets\\\":[{\\\"label\\\":\\\"Sales\\\",\\\"data\\\":[10,25]}]}\\n```\"}}]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )
        server.start()

        try {
            val conv = convRepo.createConversation("ws-1", "UI Tools Chat", "ep-1")
            val userMsg = convRepo.createUserMessageWithAttachments(conv.id, "Make a sales chart")
            val qv = userMsg.effectiveQuestionVersions.first()
            val profile = EndpointProfile(
                id = "ep-1",
                name = "Mock OpenAI",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "gpt-test"
            )
            val adapter = OpenAICompatibleAdapter(profile, client = OkHttpClient(), isRonovaServer = false)

            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = userMsg.id,
                questionVersion = qv,
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Make a sales chart")),
                    model = "gpt-test",
                    clientUiToolsConfig = ClientUiToolsConfig()
                ),
                adapter = adapter,
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = true
            )

            // Wait briefly for IO coroutine to complete both HTTP turns
            var attempts = 0
            while (manager.state.value.isGenerating && attempts < 100) {
                delay(50)
                attempts++
            }
            assertFalse("Generation should finish", manager.state.value.isGenerating)
            assertEquals(2, server.requestCount)

            val turn1Body = JSONObject(server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())
            assertTrue(turn1Body.has("tools"))

            val turn2Body = JSONObject(server.takeRequest(2, TimeUnit.SECONDS)!!.body.readUtf8())
            val turn2Msgs = turn2Body.getJSONArray("messages")
            assertEquals("assistant", turn2Msgs.getJSONObject(1).getString("role"))
            assertEquals("tool", turn2Msgs.getJSONObject(2).getString("role"))
            assertEquals("call_ui_1", turn2Msgs.getJSONObject(2).getString("tool_call_id"))
            assertTrue(turn2Msgs.getJSONObject(2).getString("content").contains("```chart"))

            val savedMessages = convRepo.getMessagesList(conv.id)
            val assistantSaved = savedMessages.last { it.role == "assistant" }
            assertEquals(finalAnswer, assistantSaved.content)

            val parsedBlocks = MessageParser.parse(assistantSaved.content)
            assertTrue(parsedBlocks.any { it is MessageBlock.Diagram && it.kind == DiagramKind.CHART })
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun messageParser_parsesTaskListsFencedChecklistsAndInlineWebImages() {
        val raw = """
            Intro text before inline image: ![Architecture](https://example.com/arch.png) and after text.

            - Normal bullet stays markdown
            * Another normal bullet

            - [ ] First unchecked task
            - [x] Second checked task

            ```checklist
            # Release Gate
            - [ ] Run unit tests
            - [X] Publish APK
            ```

            ![Standalone Photo](https://example.com/photo.jpg)
        """.trimIndent()

        val blocks = MessageParser.parse(raw)

        val images = blocks.filterIsInstance<MessageBlock.ImageBlock>()
        assertEquals(2, images.size)
        assertEquals("https://example.com/arch.png", images[0].url)
        assertEquals("Architecture", images[0].caption)
        assertEquals("https://example.com/photo.jpg", images[1].url)
        assertEquals("Standalone Photo", images[1].caption)

        val markdownBlocks = blocks.filterIsInstance<MessageBlock.Markdown>()
        assertTrue(markdownBlocks.any { it.content.contains("Normal bullet stays markdown") })
        assertTrue(markdownBlocks.any { it.content.contains("Intro text before inline image:") })
        assertTrue(markdownBlocks.any { it.content.contains("and after text.") })

        val checklists = blocks.filterIsInstance<MessageBlock.Checklist>()
        assertEquals(2, checklists.size)
        assertEquals(2, checklists[0].items.size)
        assertFalse(checklists[0].items[0].checked)
        assertTrue(checklists[0].items[1].checked)

        assertEquals("Release Gate", checklists[1].title)
        assertEquals(2, checklists[1].items.size)
        assertFalse(checklists[1].items[0].checked)
        assertTrue(checklists[1].items[1].checked)
    }

    @Test
    fun checklistBlockView_togglesPersistAcrossRecomposition_andProgressUpdates() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("checklist_ui_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = ChecklistStateStore.forTesting(prefs)

        val block = MessageParser.parse(
            """
            ```checklist
            # Morning Prep
            - [ ] Brew coffee
            - [x] Check calendar
            ```
            """.trimIndent()
        ).filterIsInstance<MessageBlock.Checklist>().first()

        var showChecklist by mutableStateOf(true)
        composeTestRule.setContent {
            RonovaTheme {
                if (showChecklist) {
                    ChecklistBlockView(
                        block = block,
                        messageKey = "msg_123_0",
                        blockIndex = 0,
                        stateStore = store
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("ui_checklist_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("checklist_progress_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("1/2 completed").assertIsDisplayed()

        composeTestRule.onNodeWithTag("checklist_item_row_0").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("2/2 completed").assertIsDisplayed()

        // Simulate LazyColumn scroll off-screen and back on-screen
        showChecklist = false
        composeTestRule.waitForIdle()
        showChecklist = true
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("2/2 completed").assertIsDisplayed()
    }

    @Test
    fun imageBlockView_tapOpensWebImageViewerDialog() {
        val blocks = MessageParser.parse("Preview: ![Sample Banner](https://example.com/banner.png)")
        composeTestRule.setContent {
            RonovaTheme {
                MessageRenderer(blocks = blocks)
            }
        }

        composeTestRule.onNodeWithTag("inline_markdown_image").assertIsDisplayed()
        composeTestRule.onNodeWithTag("inline_markdown_image").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("web_image_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("web_image_viewer_close").performClick()
        composeTestRule.waitForIdle()
    }

    @Test
    fun settingsScreen_rendersUiToolsTogglesAndDispatchesUpdates() {
        var config by mutableStateOf(ClientUiToolsConfig())

        composeTestRule.setContent {
            RonovaTheme {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    clientUiToolsConfig = config,
                    onToggleUiTool = { component, enabled ->
                        config = config.withComponentEnabled(component, enabled)
                    },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_section_ui_tools").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ui_tool_toggle_chart").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ui_tool_toggle_mermaid").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ui_tool_toggle_svg").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("ui_tool_toggle_checklist").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("ui_tool_toggle_chart").performClick()
        composeTestRule.waitForIdle()
        assertFalse(config.chartsEnabled)
        assertTrue(config.mermaidEnabled)
    }

    @Test
    fun overlayKeyboardCalculator_computesOffsetAboveImeAndClampsSafely() {
        // IME closed
        val closedOffset = OverlayKeyboardCalculator.computeBottomPanelOffsetPx(
            screenHeightPx = 2400,
            visibleFrameBottomPx = 2400,
            imeInsetBottomPx = 0,
            navInsetBottomPx = 48,
            baseMarginPx = 32,
            panelHeightPx = 180
        )
        assertEquals(80, closedOffset)

        // IME open via visibleDisplayFrame shrinking while imeInset is still 0 (common in overlay windows)
        val openViaVisibleFrame = OverlayKeyboardCalculator.computeBottomPanelOffsetPx(
            screenHeightPx = 2400,
            visibleFrameBottomPx = 1500,
            imeInsetBottomPx = 0,
            navInsetBottomPx = 48,
            baseMarginPx = 32,
            panelHeightPx = 180,
            topSafeMarginPx = 64
        )
        assertEquals(932, openViaVisibleFrame)

        // Both imeInset and visibleFrame active -> uses max without double-counting
        val openBoth = OverlayKeyboardCalculator.computeBottomPanelOffsetPx(
            screenHeightPx = 2400,
            visibleFrameBottomPx = 1500,
            imeInsetBottomPx = 880,
            navInsetBottomPx = 48,
            baseMarginPx = 32,
            panelHeightPx = 180,
            topSafeMarginPx = 64
        )
        assertEquals(932, openBoth)

        // Huge keyboard in landscape clamps safely below top margin
        val clampedLandscape = OverlayKeyboardCalculator.computeBottomPanelOffsetPx(
            screenHeightPx = 1080,
            visibleFrameBottomPx = 100,
            imeInsetBottomPx = 980,
            navInsetBottomPx = 0,
            baseMarginPx = 24,
            panelHeightPx = 200,
            topSafeMarginPx = 60
        )
        assertEquals(820, clampedLandscape)
    }
}
