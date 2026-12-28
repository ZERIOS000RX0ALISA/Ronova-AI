package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProviderType
import com.example.data.model.ReasoningMode
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.export.ConversationExporter
import com.example.domain.export.ExportFormat
import com.example.domain.export.ExportTraceData
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.RonovaToolParser
import com.example.domain.ronova.RonovaToolState
import com.example.ui.screens.chat.ThinkingBox
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaToolStreamTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun ronovaToolParser_parsesAllStatesAndFields() {
        val running = RonovaToolParser.parseJson(
            """{"tool":"miyo_search","state":"running","backend":"fts5","scope":"current_chat","query":"shader uniforms"}"""
        )
        assertNotNull(running)
        assertEquals("miyo_search", running!!.tool)
        assertEquals(RonovaToolState.RUNNING, running.state)
        assertEquals("fts5", running.backend)
        assertEquals("current_chat", running.scope)
        assertEquals("shader uniforms", running.query)
        assertTrue(running.state.isNonTerminal)

        val escalated = RonovaToolParser.parseJson(
            """{"tool":"miyo_search","state":"escalated","backend":"vector_archive","scope":"archive","query":"shader uniforms"}"""
        )
        assertEquals(RonovaToolState.ESCALATED, escalated!!.state)
        assertTrue(escalated.state.isNonTerminal)

        val success = RonovaToolParser.parseJson(
            """{"tool":"miyo_search","state":"success","backend":"vector_archive","scope":"archive","query":"shader uniforms","hits":4,"sources":["BS-04",{"title":"Pipeline Spec"}]}"""
        )
        assertEquals(RonovaToolState.SUCCESS, success!!.state)
        assertFalse(success.state.isNonTerminal)
        assertEquals(4, success.hits)
        assertEquals(listOf("BS-04", "Pipeline Spec"), success.sources)

        val failed = RonovaToolParser.parseJson(
            """{"tool":"miyo_search","state":"failed","backend":"vector_archive","scope":"archive","reason":"Index locked"}"""
        )
        assertEquals(RonovaToolState.FAILED, failed!!.state)
        assertEquals("Index locked", failed.reason)
        assertTrue(failed.formatSummaryLine().contains("Index locked"))

        val frozen = RonovaToolParser.parseJson(
            """{"tool":"miyo_archiver","state":"frozen","backend":"miyo_worker","scope":"archive","reason":"RAM swap stalled >30s"}"""
        )
        assertEquals(RonovaToolState.FROZEN, frozen!!.state)
        assertTrue(frozen.formatSummaryLine().contains("freeze", ignoreCase = true))
        assertTrue(frozen.formatSummaryLine().contains("intervened", ignoreCase = true))
    }

    @Test
    fun openAiCompatibleAdapter_infiniteTimeouts_heartbeatsAndNonTerminalToolWaitUntilDone() = runBlocking {
        // Base client intentionally has a tiny 150ms read timeout to verify streamingClient overrides it to infinite (0)
        val tinyTimeoutClient = OkHttpClient.Builder()
            .readTimeout(150, TimeUnit.MILLISECONDS)
            .callTimeout(150, TimeUnit.MILLISECONDS)
            .build()

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("event: ronova_tool\n")
                        writeUtf8("data: {\"tool\":\"miyo_search\",\"state\":\"running\",\"backend\":\"fts5\",\"scope\":\"current_chat\",\"query\":\"BS-04\"}\n\n")
                        writeUtf8(": keep-alive\n\n")
                        writeUtf8("event: ronova_tool\n")
                        writeUtf8("data: {\"tool\":\"miyo_search\",\"state\":\"escalated\",\"backend\":\"archive\",\"scope\":\"archive\",\"query\":\"BS-04\"}\n\n")
                        writeUtf8(": keep-alive\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\n")
                        writeUtf8("event: ronova_tool\n")
                        writeUtf8("data: {\"tool\":\"miyo_search\",\"state\":\"failed\",\"backend\":\"archive\",\"scope\":\"archive\",\"reason\":\"Timeout\"}\n\n")
                        writeUtf8("event: ronova_tool\n")
                        writeUtf8("data: {\"tool\":\"miyo_search\",\"state\":\"running\",\"backend\":\"fallback_fts\",\"scope\":\"archive\",\"query\":\"BS-04\"}\n\n")
                        writeUtf8("event: ronova_tool\n")
                        writeUtf8("data: {\"tool\":\"miyo_search\",\"state\":\"success\",\"backend\":\"fallback_fts\",\"scope\":\"archive\",\"hits\":2,\"sources\":[\"BS-04\",\"Notes\"]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"1. **Check BS-04:** Found 2 hits\"}}]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"Final grounded answer.\"}}]}\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
                // Throttle slightly across chunks (>250ms total) to prove infinite streaming timeout does not abort
                .throttleBody(128, 35, TimeUnit.MILLISECONDS)
        )
        server.start()

        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                selectedModel = "qwen3-35b"
            )
            val adapter = OpenAICompatibleAdapter(profile, client = tinyTimeoutClient, isRonovaServer = true)
            assertEquals(0, adapter.getStreamingClient().readTimeoutMillis)
            assertEquals(0, adapter.getStreamingClient().callTimeoutMillis)

            val chunks = adapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Summarize BS-04")),
                    model = "qwen3-35b",
                    isRonovaServer = true,
                    reasoningMode = ReasoningMode.MEDIUM
                )
            ).toList()

            assertEquals(2, chunks.count { it.isHeartbeat })
            val toolStates = chunks.mapNotNull { it.toolEvent?.state }
            assertEquals(
                listOf(
                    RonovaToolState.RUNNING,
                    RonovaToolState.ESCALATED,
                    RonovaToolState.FAILED,
                    RonovaToolState.RUNNING,
                    RonovaToolState.SUCCESS
                ),
                toolStates
            )
            // Stream did NOT finish early on finish_reason="tool_calls" while non-terminal tool was active
            val finishChunks = chunks.filter { it.isFinished }
            assertEquals(1, finishChunks.size)
            assertEquals("stop", finishChunks.first().finishReason)
            assertTrue(chunks.any { it.text == "Final grounded answer." })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun generationManager_persistsToolEventsAcrossCompletionAndSupportsImmediateStop() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_tool_stream_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = RonovaServerStore(prefs)
        val convRepo = ConversationRepository.create(db)
        val manager = RonovaGenerationManager(dispatcher = Dispatchers.Unconfined)

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: ronova_tool\n" +
                        "data: {\"tool\":\"miyo_search\",\"state\":\"running\",\"backend\":\"fts5\",\"scope\":\"current_chat\",\"query\":\"memory\"}\n\n" +
                        ": keep-alive\n\n" +
                        ": keep-alive\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"tool\":\"miyo_search\",\"state\":\"success\",\"backend\":\"fts5\",\"scope\":\"current_chat\",\"query\":\"memory\",\"hits\":3,\"sources\":[\"Session 1\",\"Notes\"]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"1. **Review Memory:** using 3 hits\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Here is the answer.\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val conv = convRepo.createConversation("ws-1", "Tool Test", RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID)
            val userMsg = convRepo.createUserMessageWithAttachments(
                conversationId = conv.id,
                content = "Check memory",
                generationStatus = MessageGenerationStatus.GENERATING
            )
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "qwen3"
            )
            val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)

            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = userMsg.id,
                questionVersion = userMsg.effectiveQuestionVersions.first(),
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Check memory")),
                    model = "qwen3",
                    isRonovaServer = true
                ),
                adapter = adapter,
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = true
            )

            // Wait briefly for IO stream to finish
            val deadline = System.currentTimeMillis() + 5_000L
            while (manager.state.value.isGenerating && System.currentTimeMillis() < deadline) {
                delay(20)
            }
            assertFalse(manager.state.value.isGenerating)

            val msgs = convRepo.getMessagesList(conv.id)
            val assistantMsg = msgs.last { it.role == "assistant" }
            assertEquals("Here is the answer.", assistantMsg.content)
            assertEquals("1. **Review Memory:** using 3 hits", assistantMsg.reasoningContent)

            val storedEvents = store.toolEventsForMessage(assistantMsg.id)
            assertEquals(2, storedEvents.size)
            assertEquals(RonovaToolState.RUNNING, storedEvents[0].state)
            assertEquals(RonovaToolState.SUCCESS, storedEvents[1].state)
            assertEquals(3, storedEvents[1].hits)
            assertEquals(listOf("Session 1", "Notes"), storedEvents[1].sources)

            // Verify reload from SharedPreferences preserves tool events
            val reloadedStore = RonovaServerStore(prefs)
            assertEquals(2, reloadedStore.toolEventsForMessage(assistantMsg.id).size)

            // Verify manual Stop immediately cancels a pending slow/heartbeat stream
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody("event: ronova_tool\ndata: {\"tool\":\"miyo_search\",\"state\":\"running\",\"scope\":\"archive\"}\n\n: keep-alive\n\n")
                    .setBodyDelay(500, TimeUnit.MILLISECONDS)
            )
            val userMsg2 = convRepo.createUserMessageWithAttachments(
                conversationId = conv.id,
                content = "Slow query",
                generationStatus = MessageGenerationStatus.GENERATING
            )
            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = userMsg2.id,
                questionVersion = userMsg2.effectiveQuestionVersions.first(),
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Slow query")),
                    model = "qwen3",
                    isRonovaServer = true
                ),
                adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true),
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = true
            )
            assertTrue(manager.state.value.isGenerating)
            delay(50)
            manager.cancelGeneration()
            assertFalse(manager.state.value.isGenerating)
            delay(600)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun thinkingBox_rendersExplicitRonovaToolStatesAndFallbackRecoveryUnderCollapsedHeader() {
        var events by mutableStateOf(
            listOf(
                RonovaToolEvent(
                    tool = "miyo_search",
                    state = RonovaToolState.RUNNING,
                    backend = "fts5",
                    scope = "current_chat",
                    query = "auth flow"
                )
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ThinkingBox(
                    reasoningContent = "1. **Inspect Context:** reading chat history",
                    isLive = true,
                    initiallyExpanded = false,
                    toolEvents = events
                )
            }
        }

        composeTestRule.onNodeWithTag("ronova_tool_state_running").assertIsDisplayed()
        composeTestRule.onNodeWithText("Searching current chat…").assertIsDisplayed()

        // Escalate to archive
        events = events + RonovaToolEvent(
            tool = "miyo_search",
            state = RonovaToolState.ESCALATED,
            backend = "vector",
            scope = "archive",
            query = "auth flow"
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ronova_tool_state_escalated").assertIsDisplayed()
        composeTestRule.onNodeWithText("Expanding to archive…").assertIsDisplayed()

        // Failed warning shows brief reason
        events = events + RonovaToolEvent(
            tool = "miyo_search",
            state = RonovaToolState.FAILED,
            backend = "vector",
            scope = "archive",
            reason = "Vector index busy"
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ronova_tool_state_failed").assertIsDisplayed()
        composeTestRule.onNodeWithText("SilverPlace Search failed: Vector index busy").assertIsDisplayed()

        // Automatic fallback running -> success shows Recovered badge + hits + sources
        events = events + RonovaToolEvent(
            tool = "miyo_search",
            state = RonovaToolState.RUNNING,
            backend = "fallback_fts",
            scope = "archive",
            query = "auth flow"
        ) + RonovaToolEvent(
            tool = "miyo_search",
            state = RonovaToolState.SUCCESS,
            backend = "fallback_fts",
            scope = "archive",
            hits = 2,
            sources = listOf("Auth Spec", "Session Notes")
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ronova_tool_state_success").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ronova_tool_name_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("SilverPlace Search").assertIsDisplayed()
        composeTestRule.onNodeWithText("2 hits • Auth Spec, Session Notes").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ronova_tool_fallback_badge").assertIsDisplayed()

        // Verify SilverPlace Map & SilverPlace Read badges
        events = listOf(
            RonovaToolEvent(
                tool = "silverplace_map",
                state = RonovaToolState.SUCCESS,
                scope = "archive",
                hits = 5
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SilverPlace Map").assertIsDisplayed()

        events = listOf(
            RonovaToolEvent(
                tool = "silverplace_read",
                state = RonovaToolState.SUCCESS,
                scope = "archive",
                hits = 1
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SilverPlace Read").assertIsDisplayed()

        // Frozen state shows distinct controller freeze/recovery indicator
        events = listOf(
            RonovaToolEvent(
                tool = "miyo_archiver",
                state = RonovaToolState.FROZEN,
                backend = "miyo_worker",
                scope = "archive",
                reason = "Worker heartbeat lost"
            )
        )
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ronova_tool_state_frozen").assertIsDisplayed()
        composeTestRule.onNodeWithText("Archiver freeze detected — controller intervened (Worker heartbeat lost)")
            .assertIsDisplayed()
    }

    @Test
    fun conversationExporter_recordsRonovaToolTracesInMarkdownAndHtml() {
        val conv = Conversation(
            id = "conv-tool-exp",
            workspaceId = "ws-1",
            title = "Miyo Trace",
            endpointProfileId = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
        )
        val userMsg = Message(
            id = "u-1",
            conversationId = conv.id,
            role = "user",
            content = "Find old notes",
            createdAt = 1_700_000_000_000L
        )
        val assistantMsg = Message(
            id = "a-1",
            conversationId = conv.id,
            role = "assistant",
            content = "Recovered from archive.",
            reasoningContent = "1. **Search Archive:** checked Miyo",
            thoughtDurationSeconds = 5,
            createdAt = 1_700_000_005_000L
        )
        val toolEvents = mapOf(
            assistantMsg.id to listOf(
                RonovaToolEvent(
                    tool = "miyo_search",
                    state = RonovaToolState.FROZEN,
                    backend = "miyo_worker",
                    scope = "archive",
                    reason = "Swap stall"
                ),
                RonovaToolEvent(
                    tool = "miyo_search",
                    state = RonovaToolState.SUCCESS,
                    backend = "fallback_fts",
                    scope = "archive",
                    query = "old notes",
                    hits = 1,
                    sources = listOf("Design Log")
                )
            )
        )

        val md = ConversationExporter.export(
            data = ExportTraceData(
                conversation = conv,
                messages = listOf(userMsg, assistantMsg),
                modelName = "qwen3-35b",
                toolEventsByMessageId = toolEvents
            ),
            format = ExportFormat.MARKDOWN
        ).content

        assertTrue(md.contains("[ronova_tool] tool=miyo_search state=frozen backend=miyo_worker scope=archive reason=\"Swap stall\""))
        assertTrue(md.contains("[ronova_tool] tool=miyo_search state=success backend=fallback_fts scope=archive query=\"old notes\" hits=1 sources=[Design Log]"))

        val html = ConversationExporter.export(
            data = ExportTraceData(
                conversation = conv,
                messages = listOf(userMsg, assistantMsg),
                modelName = "qwen3-35b",
                toolEventsByMessageId = toolEvents
            ),
            format = ExportFormat.HTML
        ).content

        assertTrue(html.contains("<details class=\"tool-block\">"))
        assertTrue(html.contains("tool-pill frozen"))
        assertTrue(html.contains("Archiver freeze detected"))
        assertTrue(html.contains("1 hit • Design Log"))
    }
}
