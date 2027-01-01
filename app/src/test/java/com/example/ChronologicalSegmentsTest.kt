package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.export.ConversationExporter
import com.example.domain.export.ExportFormat
import com.example.domain.export.ExportTraceData
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.ronova.AssistantMessageSegment
import com.example.domain.ronova.AssistantSegmentAccumulator
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.RonovaToolState
import com.example.domain.ronova.SegmentToolState
import com.example.ui.screens.chat.AssistantStreamingBubble
import com.example.ui.screens.chat.ChatMessageItem
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ChronologicalSegmentsTest {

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
    fun accumulator_interleavesMultiCycleSegments_updatesToolsInPlace_andRoundTripsJson() {
        var segs = emptyList<AssistantMessageSegment>()
        segs = AssistantSegmentAccumulator.appendThinking(segs, "First ", nowMs = 1_000L)
        segs = AssistantSegmentAccumulator.appendThinking(segs, "thought.", nowMs = 1_500L)
        assertEquals(1, segs.size)
        assertTrue((segs[0] as AssistantMessageSegment.Thinking).isOpen)

        segs = AssistantSegmentAccumulator.appendText(segs, "Let me search first.", nowMs = 3_000L)
        assertEquals(2, segs.size)
        val firstThink = segs[0] as AssistantMessageSegment.Thinking
        assertFalse(firstThink.isOpen)
        assertEquals(2_000L, firstThink.durationMs)

        segs = AssistantSegmentAccumulator.applyToolEvent(
            segments = segs,
            event = RonovaToolEvent(
                tool = "silverplace_search",
                state = RonovaToolState.RUNNING,
                backend = "fts5",
                query = "alpha",
                id = "call_1"
            ),
            fallbackId = "tool_0",
            nowMs = 3_200L
        )
        segs = AssistantSegmentAccumulator.applyToolEvent(
            segments = segs,
            event = RonovaToolEvent(
                tool = "silverplace_search",
                state = RonovaToolState.SUCCESS,
                backend = "fts5",
                query = "alpha",
                hits = 3,
                sources = listOf("Spec.md", "Notes.md"),
                id = "call_1"
            ),
            fallbackId = "tool_1",
            nowMs = 4_000L
        )
        assertEquals(3, segs.size)
        val firstTool = segs[2] as AssistantMessageSegment.Tool
        assertEquals("call_1", firstTool.id)
        assertEquals(SegmentToolState.SUCCESS, firstTool.state)
        assertEquals(3, firstTool.hits)
        assertEquals(listOf("Spec.md", "Notes.md"), firstTool.sources)

        segs = AssistantSegmentAccumulator.appendThinking(segs, "Second thought.", nowMs = 4_500L)
        segs = AssistantSegmentAccumulator.appendText(segs, "Reading file now.", nowMs = 5_600L)
        segs = AssistantSegmentAccumulator.applyToolEvent(
            segments = segs,
            event = RonovaToolEvent(
                tool = "silverplace_read",
                state = RonovaToolState.RUNNING,
                query = "Spec.md"
            ),
            fallbackId = "tool_2",
            nowMs = 5_700L
        )
        segs = AssistantSegmentAccumulator.applyToolEvent(
            segments = segs,
            event = RonovaToolEvent(
                tool = "silverplace_read",
                state = RonovaToolState.FAILED,
                reason = "Permission denied"
            ),
            fallbackId = "tool_3",
            nowMs = 6_000L
        )
        segs = AssistantSegmentAccumulator.appendThinking(segs, "Final reflection.", nowMs = 6_200L)
        segs = AssistantSegmentAccumulator.appendText(segs, "Final answer ready.", nowMs = 7_500L)
        segs = AssistantSegmentAccumulator.finalizeSegments(segs, nowMs = 7_600L)

        assertEquals(
            listOf("thinking", "text", "tool", "thinking", "text", "tool", "thinking", "text"),
            segs.map { it.type }
        )
        assertEquals("Let me search first.", (segs[1] as AssistantMessageSegment.Text).content)
        assertEquals("Reading file now.", (segs[4] as AssistantMessageSegment.Text).content)
        assertEquals(SegmentToolState.ERROR, (segs[5] as AssistantMessageSegment.Tool).state)
        assertEquals("Final answer ready.", (segs[7] as AssistantMessageSegment.Text).content)

        val decoded = AssistantMessageSegment.decodeList(AssistantMessageSegment.encodeList(segs))
        assertEquals(segs.size, decoded.size)
        assertEquals(segs.map { it.type }, decoded.map { it.type })
        assertEquals((segs[2] as AssistantMessageSegment.Tool).sources, (decoded[2] as AssistantMessageSegment.Tool).sources)
        assertEquals((segs[0] as AssistantMessageSegment.Thinking).durationMs, (decoded[0] as AssistantMessageSegment.Thinking).durationMs)
    }

    @Test
    fun generationManager_persistsInterleavedSegmentsAcrossStoreReload() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsName = "chronological_segments_test_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store = RonovaServerStore(prefs)
        val convRepo = ConversationRepository.create(db)
        val manager = RonovaGenerationManager(dispatcher = Dispatchers.Unconfined)

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Analyzing user request.\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"I will search your notes.\"}}]}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"id\":\"t1\",\"tool\":\"silverplace_search\",\"state\":\"running\",\"backend\":\"fts5\",\"query\":\"roadmap\"}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"id\":\"t1\",\"tool\":\"silverplace_search\",\"state\":\"success\",\"backend\":\"fts5\",\"query\":\"roadmap\",\"hits\":2,\"sources\":[\"Roadmap.md\"]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"Synthesizing findings.\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Here is the roadmap summary.\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val conv = convRepo.createConversation("ws-1", "Segments Test", RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID)
            val userMsg = convRepo.createUserMessageWithAttachments(
                conversationId = conv.id,
                content = "Check roadmap",
                generationStatus = MessageGenerationStatus.GENERATING
            )
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "qwen3"
            )
            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = userMsg.id,
                questionVersion = userMsg.effectiveQuestionVersions.first(),
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Check roadmap")),
                    model = "qwen3",
                    isRonovaServer = true
                ),
                adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true),
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = true
            )

            val deadline = System.currentTimeMillis() + 5_000L
            while (manager.state.value.isGenerating && System.currentTimeMillis() < deadline) {
                delay(20)
            }
            assertFalse(manager.state.value.isGenerating)

            val assistantMsg = convRepo.getMessagesList(conv.id).last { it.role == "assistant" }
            val answerId = assistantMsg.effectiveAnswerHistory.firstOrNull()?.answerId

            val reloadedStore = RonovaServerStore(context.getSharedPreferences(prefsName, Context.MODE_PRIVATE))
            val persisted = reloadedStore.segmentsForMessage(assistantMsg.id, answerId)
            assertEquals(
                listOf("thinking", "text", "tool", "thinking", "text"),
                persisted.map { it.type }
            )
            assertEquals("I will search your notes.", (persisted[1] as AssistantMessageSegment.Text).content)
            val toolSeg = persisted[2] as AssistantMessageSegment.Tool
            assertEquals(SegmentToolState.SUCCESS, toolSeg.state)
            assertEquals(2, toolSeg.hits)
            assertEquals("Here is the roadmap summary.", (persisted[4] as AssistantMessageSegment.Text).content)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun streamingBubble_showsThinkingLive_autoCollapsesWhenTextArrives_andMaintainsChronologicalOrder() {
        var streamingSegments by mutableStateOf<List<AssistantMessageSegment>>(
            listOf(
                AssistantMessageSegment.Thinking(
                    content = "Step 1: planning search",
                    durationMs = null,
                    isOpen = true,
                    startedAtMs = 1_000L
                )
            )
        )

        composeTestRule.setContent {
            RonovaTheme {
                AssistantStreamingBubble(
                    isWaitingForFirstToken = false,
                    isReasoningActive = true,
                    streamingReasoningContent = "Step 1: planning search",
                    streamingAnswerContent = "",
                    thoughtDurationSeconds = null,
                    streamingSegments = streamingSegments
                )
            }
        }

        composeTestRule.onNodeWithTag("thinking_segment_pill_0").assertIsDisplayed()
        composeTestRule.onNodeWithText("Thinking...").assertIsDisplayed()
        composeTestRule.onNodeWithTag("thinking_segment_content_0").assertIsDisplayed()

        // Advance stream: first thinking finishes, intent text + tool + second thinking + final answer arrive
        streamingSegments = listOf(
            AssistantMessageSegment.Thinking(
                content = "Step 1: planning search",
                durationMs = 2_000L,
                isOpen = false
            ),
            AssistantMessageSegment.Text("I will search memory."),
            AssistantMessageSegment.Tool(
                id = "tool_1",
                tool = "silverplace_search",
                state = SegmentToolState.SUCCESS,
                query = "alpha",
                hits = 3
            ),
            AssistantMessageSegment.Thinking(
                content = "Step 2: reviewing hits",
                durationMs = 1_000L,
                isOpen = false
            ),
            AssistantMessageSegment.Text("Final answer based on hits.")
        )
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Thought for 2s").assertIsDisplayed()
        composeTestRule.onNodeWithText("Thought for 1s").assertIsDisplayed()
        // Auto-collapsed once next segments started
        composeTestRule.onNodeWithTag("thinking_segment_content_0").assertDoesNotExist()
        composeTestRule.onNodeWithTag("thinking_segment_content_3").assertDoesNotExist()

        // Verify strict top-to-bottom chronological ordering
        val top0 = composeTestRule.onNodeWithTag("thinking_segment_pill_0").fetchSemanticsNode().boundsInRoot.top
        val top1 = composeTestRule.onNodeWithTag("text_segment_1").fetchSemanticsNode().boundsInRoot.top
        val top2 = composeTestRule.onNodeWithTag("tool_segment_2").fetchSemanticsNode().boundsInRoot.top
        val top3 = composeTestRule.onNodeWithTag("thinking_segment_pill_3").fetchSemanticsNode().boundsInRoot.top
        val top4 = composeTestRule.onNodeWithTag("text_segment_4").fetchSemanticsNode().boundsInRoot.top
        assertTrue("Expected thinking_0 < text_1 < tool_2 < thinking_3 < text_4", top0 < top1 && top1 < top2 && top2 < top3 && top3 < top4)

        // Independent per-pill toggle: expanding pill 0 leaves pill 3 collapsed
        composeTestRule.onNodeWithTag("thinking_segment_header_0").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("thinking_segment_content_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("thinking_segment_content_3").assertDoesNotExist()
    }

    @Test
    fun chatMessageItem_fallsBackGracefullyForLegacyMessagesWithoutSegments() {
        val legacyMsg = Message(
            id = "legacy-a1",
            conversationId = "conv-legacy",
            role = "assistant",
            content = "Legacy final answer",
            reasoningContent = "Legacy reasoning notes",
            thoughtDurationSeconds = 5,
            generationStatus = MessageGenerationStatus.COMPLETED
        )
        val legacyTools = listOf(
            RonovaToolEvent(
                tool = "silverplace_search",
                state = RonovaToolState.SUCCESS,
                query = "legacy",
                hits = 1
            )
        )

        composeTestRule.setContent {
            RonovaTheme {
                ChatMessageItem(
                    message = legacyMsg,
                    toolEvents = legacyTools
                )
            }
        }

        composeTestRule.onNodeWithTag("thinking_segment_pill_0").assertIsDisplayed()
        composeTestRule.onNodeWithText("Thought for 5s").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tool_segment_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("text_segment_2").assertIsDisplayed()
        composeTestRule.onNodeWithText("Legacy final answer").assertIsDisplayed()
    }

    @Test
    fun conversationExporter_preservesChronologicalSegmentOrderInMarkdownAndHtml() {
        val conv = Conversation(
            id = "conv-exp-segs",
            workspaceId = "ws-1",
            title = "Chronological Export",
            endpointProfileId = "ep-1"
        )
        val userMsg = Message(
            id = "u-1",
            conversationId = conv.id,
            role = "user",
            content = "Analyze timeline",
            createdAt = 1_000L
        )
        val segments = listOf(
            AssistantMessageSegment.Thinking("First thinking block", durationMs = 2_000L),
            AssistantMessageSegment.Text("Intent statement before tool."),
            AssistantMessageSegment.Tool(
                id = "tool_1",
                tool = "silverplace_search",
                state = SegmentToolState.SUCCESS,
                backend = "fts5",
                query = "timeline",
                hits = 2,
                sources = listOf("DocA")
            ),
            AssistantMessageSegment.Thinking("Second thinking block", durationMs = 1_000L),
            AssistantMessageSegment.Text("Final chronological answer.")
        )
        val assistantMsg = Message(
            id = "a-1",
            conversationId = conv.id,
            role = "assistant",
            content = "Intent statement before tool.\n\nFinal chronological answer.",
            createdAt = 2_000L,
            generationStatus = MessageGenerationStatus.COMPLETED,
            segments = segments
        )
        val traceData = ExportTraceData(
            conversation = conv,
            messages = listOf(userMsg, assistantMsg),
            modelName = "qwen3"
        )

        val md = ConversationExporter.export(traceData, ExportFormat.MARKDOWN).content
        val iThink1 = md.indexOf("First thinking block")
        val iIntent = md.indexOf("Intent statement before tool.")
        val iTool = md.indexOf("tool=silverplace_search")
        val iThink2 = md.indexOf("Second thinking block")
        val iFinal = md.indexOf("Final chronological answer.")
        assertTrue(iThink1 in 0 until iIntent)
        assertTrue(iIntent < iTool)
        assertTrue(iTool < iThink2)
        assertTrue(iThink2 < iFinal)

        val html = ConversationExporter.export(traceData, ExportFormat.HTML).content
        val hThink1 = html.indexOf("First thinking block")
        val hIntent = html.indexOf("Intent statement before tool.")
        val hTool = html.indexOf("tool=silverplace_search")
        val hThink2 = html.indexOf("Second thinking block")
        val hFinal = html.indexOf("Final chronological answer.")
        assertTrue(hThink1 in 0 until hIntent)
        assertTrue(hIntent < hTool)
        assertTrue(hTool < hThink2)
        assertTrue(hThink2 < hFinal)
    }
}
