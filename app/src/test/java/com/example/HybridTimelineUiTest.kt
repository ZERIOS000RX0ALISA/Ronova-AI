package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaStepNote
import com.example.domain.ronova.RonovaStepNoteParser
import com.example.domain.ronova.RonovaTimelineEntry
import com.example.domain.ronova.RonovaTimelineOrganizer
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.RonovaToolState
import com.example.localization.LocalAppStrings
import com.example.localization.RonovaLocalization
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
class HybridTimelineUiTest {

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
    fun ronovaStepNoteParser_parsesJsonAndPlainTextAndArabicRtl() {
        val jsonNote = RonovaStepNoteParser.parsePayload(
            """{"text":"سأبحث الآن في سجل المحادثات...","step_index":1}"""
        )
        assertNotNull(jsonNote)
        assertEquals("سأبحث الآن في سجل المحادثات...", jsonNote!!.text)
        assertEquals(1, jsonNote.stepIndex)

        val messageFieldNote = RonovaStepNoteParser.parsePayload(
            """{"message":"Reading matching file","step":2}"""
        )
        assertNotNull(messageFieldNote)
        assertEquals("Reading matching file", messageFieldNote!!.text)
        assertEquals(2, messageFieldNote.stepIndex)

        val plainNote = RonovaStepNoteParser.parsePayload("Checking workspace map...")
        assertNotNull(plainNote)
        assertEquals("Checking workspace map...", plainNote!!.text)
    }

    @Test
    fun sseStream_parsesInterleavedStepNotesAndToolEventsInChronologicalOrder() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: ronova_step_note\n" +
                        "data: {\"text\":\"سأبحث الآن...\",\"step_index\":1}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"tool\":\"silverplace_search\",\"state\":\"running\",\"scope\":\"current_chat\",\"query\":\"notes\"}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"tool\":\"silverplace_search\",\"state\":\"success\",\"scope\":\"current_chat\",\"hits\":3,\"sources\":[\"Spec\",\"Log\"]}\n\n" +
                        "event: ronova_step_note\n" +
                        "data: {\"note\":\"سأقرأ التفاصيل الآن...\",\"step_index\":2}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"tool\":\"silverplace_read\",\"state\":\"success\",\"scope\":\"archive\",\"hits\":1,\"sources\":[\"Spec\"]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"تم العثور على التفاصيل.\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "qwen3"
            )
            val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)
            val chunks = adapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "ابحث في الملاحظات")),
                    model = "qwen3",
                    isRonovaServer = true
                )
            ).toList()

            val orderedKinds = chunks.mapNotNull { chunk ->
                when {
                    chunk.stepNote != null -> "note:${chunk.stepNote!!.text}"
                    chunk.toolEvent != null -> "tool:${chunk.toolEvent!!.tool}:${chunk.toolEvent!!.state.code}"
                    chunk.text.isNotEmpty() -> "answer:${chunk.text}"
                    else -> null
                }
            }
            assertEquals(
                listOf(
                    "note:سأبحث الآن...",
                    "tool:silverplace_search:running",
                    "tool:silverplace_search:success",
                    "note:سأقرأ التفاصيل الآن...",
                    "tool:silverplace_read:success",
                    "answer:تم العثور على التفاصيل."
                ),
                orderedKinds
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun generationManager_persistsInterleavedTimelineAcrossStoreReload() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("hybrid_timeline_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val store = RonovaServerStore(prefs)
        val convRepo = ConversationRepository.create(db)
        val manager = RonovaGenerationManager(dispatcher = Dispatchers.Unconfined)

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: ronova_step_note\n" +
                        "data: {\"text\":\"سأبحث الآن...\",\"step_index\":1}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"tool\":\"silverplace_search\",\"state\":\"running\",\"scope\":\"current_chat\",\"query\":\"alpha\"}\n\n" +
                        "event: ronova_tool\n" +
                        "data: {\"tool\":\"silverplace_search\",\"state\":\"success\",\"scope\":\"current_chat\",\"hits\":2,\"sources\":[\"Alpha\"]}\n\n" +
                        "event: ronova_step_note\n" +
                        "data: {\"text\":\"Analyzing results...\",\"step_index\":2}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Final markdown answer.\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val conv = convRepo.createConversation("ws-1", "Timeline Test", RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID)
            val userMsg = convRepo.createUserMessageWithAttachments(
                conversationId = conv.id,
                content = "Check alpha",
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
                    messages = listOf(UnifiedMessage("user", "Check alpha")),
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
            assertEquals("Final markdown answer.", assistantMsg.content)

            val savedTimeline = store.timelineForMessage(assistantMsg.id)
            assertEquals(4, savedTimeline.size)
            assertTrue(savedTimeline[0] is RonovaTimelineEntry.StepNote)
            assertEquals("سأبحث الآن...", (savedTimeline[0] as RonovaTimelineEntry.StepNote).note.text)
            assertTrue(savedTimeline[1] is RonovaTimelineEntry.ToolEvent)
            assertEquals(RonovaToolState.RUNNING, (savedTimeline[1] as RonovaTimelineEntry.ToolEvent).event.state)
            assertTrue(savedTimeline[2] is RonovaTimelineEntry.ToolEvent)
            assertEquals(RonovaToolState.SUCCESS, (savedTimeline[2] as RonovaTimelineEntry.ToolEvent).event.state)
            assertTrue(savedTimeline[3] is RonovaTimelineEntry.StepNote)
            assertEquals("Analyzing results...", (savedTimeline[3] as RonovaTimelineEntry.StepNote).note.text)

            val reloaded = RonovaServerStore(prefs)
            assertEquals(4, reloaded.timelineForMessage(assistantMsg.id).size)

            val displayItems = RonovaTimelineOrganizer.buildDisplayItems(reloaded.timelineForMessage(assistantMsg.id))
            assertEquals(3, displayItems.size) // Note 1 -> merged ToolCard 1 -> Note 2
            assertEquals(2, RonovaTimelineOrganizer.countLogicalSteps(displayItems))
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun timelineDrawer_liveExpandedWhileWorking_autoCollapsesOnAnswerStart_andExpandsOnTap() {
        var isLive by mutableStateOf(true)
        var hasAnswerStarted by mutableStateOf(false)
        val entries = listOf(
            RonovaTimelineEntry.StepNote(RonovaStepNote("سأبحث الآن...", stepIndex = 1)),
            RonovaTimelineEntry.ToolEvent(
                RonovaToolEvent(
                    tool = "silverplace_search",
                    state = RonovaToolState.SUCCESS,
                    scope = "current_chat",
                    hits = 3,
                    sources = listOf("Notes", "Spec")
                )
            ),
            RonovaTimelineEntry.StepNote(RonovaStepNote("سأقرأ الملف المطابق...", stepIndex = 2)),
            RonovaTimelineEntry.ToolEvent(
                RonovaToolEvent(
                    tool = "silverplace_read",
                    state = RonovaToolState.SUCCESS,
                    scope = "archive",
                    hits = 1,
                    sources = listOf("Spec")
                )
            ),
            RonovaTimelineEntry.StepNote(RonovaStepNote("تجميع الإجابة النهائية...", stepIndex = 3))
        )

        composeTestRule.setContent {
            CompositionLocalProvider(LocalAppStrings provides RonovaLocalization.englishStrings()) {
                RonovaTheme(darkTheme = true) {
                    ThinkingBox(
                        reasoningContent = "",
                        isLive = isLive,
                        timelineEntries = entries,
                        hasAnswerStarted = hasAnswerStarted,
                        timelineKey = "msg-hybrid-1"
                    )
                }
            }
        }

        // 1. Live before final answer: timeline drawer is expanded automatically showing step notes + tool cards
        composeTestRule.onNodeWithTag("timeline_drawer_header").assertIsDisplayed()
        composeTestRule.onNodeWithText("سأبحث الآن...").assertIsDisplayed()
        composeTestRule.onNodeWithText("3 hits • Notes, Spec").assertIsDisplayed()
        composeTestRule.onNodeWithText("سأقرأ الملف المطابق...").assertIsDisplayed()
        composeTestRule.onNodeWithText("تجميع الإجابة النهائية...").assertIsDisplayed()

        // 2. Final answer starts streaming -> timeline smoothly auto-collapses into compact drawer
        composeTestRule.runOnIdle {
            hasAnswerStarted = true
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("timeline_drawer_header").assertIsDisplayed()
        composeTestRule.onNodeWithText("3 steps completed · Tap to view timeline").assertIsDisplayed()
        assertTrue(
            composeTestRule.onAllNodesWithText("سأبحث الآن...").fetchSemanticsNodes().isEmpty()
        )

        // 3. Finish generation -> still collapsed
        composeTestRule.runOnIdle {
            isLive = false
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("3 steps completed · Tap to view timeline").assertIsDisplayed()

        // 4. User taps collapsed drawer -> chronological sequence expands cleanly
        composeTestRule.onNodeWithTag("timeline_drawer_header").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("3 steps completed · Tap to collapse").assertIsDisplayed()
        composeTestRule.onNodeWithText("سأبحث الآن...").assertIsDisplayed()
        composeTestRule.onNodeWithText("3 hits • Notes, Spec").assertIsDisplayed()
        composeTestRule.onNodeWithText("سأقرأ الملف المطابق...").assertIsDisplayed()
        composeTestRule.onNodeWithText("تجميع الإجابة النهائية...").assertIsDisplayed()
    }

    @Test
    fun conversationExporter_preservesStepNotesToolTracesAndFinalMarkdown() {
        val conv = Conversation(
            id = "conv-hybrid-exp",
            workspaceId = "ws-1",
            title = "Hybrid Timeline Export",
            endpointProfileId = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
        )
        val userMsg = Message(
            id = "u-1",
            conversationId = conv.id,
            role = "user",
            content = "Summarize findings",
            createdAt = 1_700_000_000_000L
        )
        val assistantMsg = Message(
            id = "a-1",
            conversationId = conv.id,
            role = "assistant",
            content = "Here is the **Markdown** answer with `code()`.",
            createdAt = 1_700_000_005_000L
        )
        val timeline = listOf(
            RonovaTimelineEntry.StepNote(RonovaStepNote("سأبحث الآن...", stepIndex = 1)),
            RonovaTimelineEntry.ToolEvent(
                RonovaToolEvent(
                    tool = "silverplace_search",
                    state = RonovaToolState.SUCCESS,
                    scope = "current_chat",
                    hits = 2,
                    sources = listOf("Notes")
                )
            )
        )

        val md = ConversationExporter.export(
            data = ExportTraceData(
                conversation = conv,
                messages = listOf(userMsg, assistantMsg),
                modelName = "qwen3",
                toolEventsByMessageId = mapOf(assistantMsg.id to listOf((timeline[1] as RonovaTimelineEntry.ToolEvent).event)),
                timelinesByMessageId = mapOf(assistantMsg.id to timeline)
            ),
            format = ExportFormat.MARKDOWN
        ).content

        assertTrue(md.contains("[ronova_step_note #1] سأبحث الآن..."))
        assertTrue(md.contains("[ronova_tool] tool=silverplace_search state=success scope=current_chat hits=2 sources=[Notes]"))
        assertTrue(md.contains("Here is the **Markdown** answer with `code()`."))
    }
}
