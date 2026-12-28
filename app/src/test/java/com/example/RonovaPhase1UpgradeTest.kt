package com.example

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.AppSettings
import com.example.data.model.Attachment
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.QuestionVersion
import com.example.data.model.ReasoningMode
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.ronova.ReasoningHeadlineExtractor
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.screens.chat.ChatOptionsBottomSheet
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.ThinkingBox
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
class RonovaPhase1UpgradeTest {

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

    private fun awaitRecordedRequest(server: MockWebServer, timeoutMs: Long = 5_000L): RecordedRequest {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.advanceUntilIdle()
            val req = server.takeRequest(40, TimeUnit.MILLISECONDS)
            if (req != null) return req
        }
        throw AssertionError("Timed out waiting for MockWebServer request")
    }

    @Test
    fun conversationRepository_autoTitleAndManualRename_deduplicatesCaseInsensitively() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val ws = wsRepo.ensureDefaultWorkspace()
            val convRepo = ConversationRepository.create(db)

            val c1 = convRepo.createConversation(ws.id, "New Chat", "p1")
            val c2 = convRepo.createConversation(ws.id, "New Chat", "p1")
            val c3 = convRepo.createConversation(ws.id, "New Chat", "p1")
            val c4 = convRepo.createConversation(ws.id, "New Chat", "p1")

            convRepo.createUserMessageWithAttachments(c1.id, "Hi")
            convRepo.createUserMessageWithAttachments(c2.id, "hi")
            convRepo.createUserMessageWithAttachments(c3.id, "HI")

            assertEquals("Hi", convRepo.getConversation(c1.id)?.title)
            assertEquals("hi(1)", convRepo.getConversation(c2.id)?.title)
            assertEquals("HI(2)", convRepo.getConversation(c3.id)?.title)

            // Manual rename collision -> hi(3)
            val renamedC4 = convRepo.updateTitle(c4.id, "  hi  ")
            assertEquals("hi(3)", renamedC4)
            assertEquals("hi(3)", convRepo.getConversation(c4.id)?.title)

            // Renaming c1 to its own title "Hi" must NOT self-collide
            val selfRenamed = convRepo.updateTitle(c1.id, "Hi")
            assertEquals("Hi", selfRenamed)
        } finally {
            db.close()
        }
    }

    @Test
    fun homeViewModelAndChatViewModel_renameAndMemorySync_postsChatMetaToRonovaServer() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("test_phase1_sync_${System.nanoTime()}", Context.MODE_PRIVATE)
        val store = RonovaServerStore(prefs)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/api/workspaces" -> MockResponse().setResponseCode(200).setBody("{\"workspaces\":[]}")
                    else -> MockResponse().setResponseCode(200).setBody("{\"ok\":true}")
                }
            }
        }
        server.start()

        fun awaitChatMetaRequest(): RecordedRequest {
            val deadline = System.currentTimeMillis() + 5_000L
            while (System.currentTimeMillis() < deadline) {
                val req = awaitRecordedRequest(server)
                if (req.path == "/api/v1/memory/chat-meta") return req
            }
            throw AssertionError("Timed out waiting for /api/v1/memory/chat-meta request")
        }

        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveUserProfile("alice_01", "9876", "", "", 0, setOf("Concise"), markOnboarded = true)
            store.saveConnection(baseUrl, isConnected = true, catalog = null)

            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val ws = wsRepo.ensureDefaultWorkspace()
            val convRepo = ConversationRepository.create(db)
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            val c1 = convRepo.createConversation(ws.id, "Original", "p1")

            val homeVm = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store,
                ronovaServerClient = RonovaServerClient()
            )
            testDispatcher.scheduler.advanceUntilIdle()

            homeVm.openRenameConversationDialog(c1)
            homeVm.updateNewConversationTitle("Renamed Alpha")
            homeVm.saveRenamedConversation()

            val req1 = awaitChatMetaRequest()
            assertEquals("POST", req1.method)
            assertEquals("/api/v1/memory/chat-meta", req1.path)
            assertEquals("alice_01", req1.getHeader("X-Ronova-User"))
            assertEquals("9876", req1.getHeader("X-Ronova-Pin"))
            val body1 = JSONObject(req1.body.readUtf8())
            assertEquals(c1.id, body1.getString("chat_id"))
            assertEquals("Renamed Alpha", body1.getString("title"))
            assertEquals(ws.name, body1.getString("workspace"))
            assertFalse(body1.getBoolean("exclude_from_memory"))
            assertEquals("", body1.getString("pinned_note"))

            val chatVm = ChatViewModel(
                conversationId = c1.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store,
                workspaceRepository = wsRepo,
                ronovaServerClient = RonovaServerClient()
            )
            val convLoadDeadline = System.currentTimeMillis() + 3_000L
            while (chatVm.uiState.value.conversation == null && System.currentTimeMillis() < convLoadDeadline) {
                testDispatcher.scheduler.advanceUntilIdle()
                Thread.sleep(20)
            }

            chatVm.updateChatMemorySettings(
                excludeFromMemory = true,
                pinnedNote = "Always output concise Kotlin."
            )

            val req2 = awaitChatMetaRequest()
            assertEquals("/api/v1/memory/chat-meta", req2.path)
            val body2 = JSONObject(req2.body.readUtf8())
            assertEquals(c1.id, body2.getString("chat_id"))
            assertEquals("Renamed Alpha", body2.getString("title"))
            assertTrue(body2.getBoolean("exclude_from_memory"))
            assertEquals("Always output concise Kotlin.", body2.getString("pinned_note"))
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun contextWindowBuilder_slicesTurns_stripsThinking_compactsOlderAttachments() {
        val history = mutableListOf<Message>()
        for (turn in 1..8) {
            val att = if (turn == 6) {
                listOf(
                    Attachment(
                        id = "att-$turn",
                        name = "spec_$turn.pdf",
                        mimeType = "application/pdf",
                        base64Data = "HEAVY_BASE64_SHOULD_NOT_BE_SENT"
                    )
                )
            } else {
                emptyList()
            }
            history.add(
                Message(
                    id = "u-$turn",
                    conversationId = "c1",
                    role = "user",
                    content = "Question $turn",
                    attachments = att
                )
            )
            history.add(
                Message(
                    id = "a-$turn",
                    conversationId = "c1",
                    role = "assistant",
                    content = "<think>Secret step for $turn</think>\nFinal Answer $turn"
                )
            )
        }

        val currentImg = Attachment(
            id = "att-current",
            name = "diagram.png",
            mimeType = "image/png",
            base64Data = "ACTIVE_BASE64_PAYLOAD"
        )

        // Default N = 5 turns -> 10 history messages + 1 current turn + 1 system message = 12 messages
        val built5 = RonovaContextWindowBuilder.buildOutgoingMessages(
            historyBeforeCurrent = history,
            currentUserPrompt = "Current Question 9",
            currentTurnAttachments = listOf(currentImg),
            contextWindowTurns = 5,
            personaTraits = setOf("Technical", "Concise"),
            pinnedNote = "Keep code minimal."
        )

        assertEquals(12, built5.size)
        assertEquals("system", built5.first().role)
        assertTrue(built5.first().content.contains("Technical, Concise"))
        assertTrue(built5.first().content.contains("Keep code minimal."))

        // Turns 1..3 excluded, turns 4..8 included
        assertEquals("Question 4", built5[1].content)
        assertEquals("Final Answer 4", built5[2].content)
        assertFalse(built5[2].content.contains("<think>"))

        // Older turn 6 attachment compacted to [attachment: spec_6.pdf] with empty attachment list
        val turn6UserMsg = built5.first { it.content.startsWith("Question 6") }
        assertTrue(turn6UserMsg.content.contains("[attachment: spec_6.pdf]"))
        assertTrue(turn6UserMsg.attachments.isEmpty())

        // Current turn keeps full hydrated attachment
        val lastMsg = built5.last()
        assertEquals("Current Question 9", lastMsg.content)
        assertEquals(1, lastMsg.attachments.size)
        assertEquals("ACTIVE_BASE64_PAYLOAD", lastMsg.attachments.first().base64Data)

        // N = 0 ("All") sends all 16 history messages + current + system = 18
        val builtAll = RonovaContextWindowBuilder.buildOutgoingMessages(
            historyBeforeCurrent = history,
            currentUserPrompt = "Current Question 9",
            currentTurnAttachments = listOf(currentImg),
            contextWindowTurns = 0,
            personaTraits = setOf("Concise")
        )
        assertEquals(18, builtAll.size)
        assertEquals("Question 1", builtAll[1].content)
    }

    @Test
    fun openAiCompatibleAdapter_ronovaHeadersAndJson_onlyForRonovaServer_andSafeForArabicTitles() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    ": keep-alive\n\n" +
                        "event: ronova_status\n" +
                        "data: {\"status\":\"Checking current chat memory...\"}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"World\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val ronovaProfile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                selectedModel = "qwen3"
            )
            val ronovaAdapter = OpenAICompatibleAdapter(ronovaProfile, isRonovaServer = true)
            val ronovaChunks = ronovaAdapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "مرحبا")),
                    model = "qwen3",
                    isRonovaServer = true,
                    reasoningMode = ReasoningMode.MEDIUM,
                    ronovaChatId = "chat-arabic-1",
                    ronovaChatTitle = "محادثة جديدة",
                    ronovaWorkspace = "مساحة العمل",
                    ronovaMaxTurns = 5,
                    ronovaMiyoEnabled = true,
                    ronovaExcludeMemory = false,
                    ronovaPinnedNote = "Remember context"
                )
            ).toList()

            assertTrue(ronovaChunks.any { it.statusMessage == "Checking current chat memory..." })
            assertTrue(ronovaChunks.any { it.text == "Hello" })

            val ronovaHttpReq = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertEquals("chat-arabic-1", ronovaHttpReq.getHeader(RonovaServerClient.HEADER_CHAT_ID))
            assertFalse(ronovaHttpReq.getHeader(RonovaServerClient.HEADER_CHAT_TITLE).isNullOrBlank())
            assertFalse(ronovaHttpReq.getHeader(RonovaServerClient.HEADER_WORKSPACE).isNullOrBlank())
            val ronovaJson = JSONObject(ronovaHttpReq.body.readUtf8())
            assertEquals(5, ronovaJson.getInt("ronova_max_turns"))
            assertTrue(ronovaJson.getBoolean("ronova_miyo_enabled"))
            assertFalse(ronovaJson.getBoolean("ronova_exclude_memory"))
            assertEquals("Remember context", ronovaJson.getString("ronova_pinned_note"))

            // External OpenAI-compatible provider must NEVER receive ronova_* JSON keys or X-Ronova-Chat-* headers
            val externalProfile = EndpointProfile(
                id = "external-openai",
                name = "OpenAI",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                apiKey = "sk-test",
                selectedModel = "gpt-4o"
            )
            val externalAdapter = OpenAICompatibleAdapter(externalProfile, isRonovaServer = false)
            externalAdapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Hello")),
                    model = "gpt-4o",
                    isRonovaServer = false,
                    ronovaChatId = "should-not-leak",
                    ronovaChatTitle = "Secret",
                    ronovaWorkspace = "WS",
                    ronovaMaxTurns = 5,
                    ronovaMiyoEnabled = true,
                    ronovaExcludeMemory = true,
                    ronovaPinnedNote = "Secret note"
                )
            ).toList()

            val extHttpReq = server.takeRequest(5, TimeUnit.SECONDS)!!
            assertNull(extHttpReq.getHeader(RonovaServerClient.HEADER_CHAT_ID))
            assertNull(extHttpReq.getHeader(RonovaServerClient.HEADER_CHAT_TITLE))
            assertNull(extHttpReq.getHeader(RonovaServerClient.HEADER_WORKSPACE))
            val extJson = JSONObject(extHttpReq.body.readUtf8())
            assertFalse(extJson.has("ronova_max_turns"))
            assertFalse(extJson.has("ronova_miyo_enabled"))
            assertFalse(extJson.has("ronova_exclude_memory"))
            assertFalse(extJson.has("ronova_pinned_note"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun generationManager_exposesLiveMiyoStatusAndDoesNotPersistStatusIntoMessage() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    ": keep-alive\n\n" +
                        "event: ronova_status\n" +
                        "data: {\"status\":\"Checking current chat memory...\"}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"reasoning_content\":\"**Analyzing request**\\nStep body\"}}]}\n\n" +
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Clean Answer\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val ws = WorkspaceRepository(db.workspaceDao()).ensureDefaultWorkspace()
            val convRepo = ConversationRepository.create(db)
            val conv = convRepo.createConversation(ws.id, "Test Chat", "p1")
            val userMsg = convRepo.createUserMessageWithAttachments(conv.id, "Hello")
            val qv = userMsg.effectiveQuestionVersions.last()

            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "qwen3"
            )
            val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)
            val manager = RonovaGenerationManager(dispatcher = Dispatchers.Unconfined)

            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = userMsg.id,
                questionVersion = qv,
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Hello")),
                    model = "qwen3",
                    isRonovaServer = true
                ),
                adapter = adapter,
                conversationRepository = convRepo,
                ronovaServerStore = null,
                acceptReasoningChunks = true
            )

            // Wait for persistence completion
            val deadline = System.currentTimeMillis() + 5_000L
            while (manager.state.value.isGenerating && System.currentTimeMillis() < deadline) {
                Thread.sleep(25)
            }

            val messages = convRepo.getMessagesList(conv.id)
            val assistantMsg = messages.last { it.role == "assistant" }
            assertEquals("Clean Answer", assistantMsg.content)
            assertFalse(assistantMsg.content.contains("Checking current chat memory"))
            assertTrue(assistantMsg.reasoningContent?.contains("Analyzing request") == true)
            assertNull(manager.state.value.liveStatusMessage)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun reasoningHeadlineExtractor_handlesEnglishAndArabicHeadings() {
        val sample = """
            Let's begin.
            **User request analysis**
            Inspecting the parameters.
            ### Defining the requirements
            Checking edge cases.
            تحليل الطلب:
            خطوة التحقق من المعطيات.
            Formulating the answer:
            Finalizing output.
        """.trimIndent()

        val all = ReasoningHeadlineExtractor.extractAllHeadlines(sample)
        assertEquals(
            listOf(
                "User request analysis",
                "Defining the requirements",
                "تحليل الطلب",
                "Formulating the answer"
            ),
            all
        )
        assertEquals("Formulating the answer", ReasoningHeadlineExtractor.extractLatestHeadline(sample))
    }

    @Test
    fun reasoningHeadlineExtractor_dynamicLiveSteps_ignoresGenericHeadersAndNestedItalics() {
        // 1. Only generic filler headers / prose so far -> falls back to "Thinking Process"
        val stage0 = """
            Thinking Process:
            Let me carefully examine what the user wants.
            **Chain of Thought:**
            ### Reasoning
        """.trimIndent()
        assertEquals(emptyList<String>(), ReasoningHeadlineExtractor.extractAllHeadlines(stage0))
        assertEquals("Thinking Process", ReasoningHeadlineExtractor.extractLatestHeadline(stage0))

        // 2. First numbered bold step with inline prose arrives -> overrides "Thinking Process"
        val stage1 = stage0 + "\n1.  **Analyze the Request:** The user asked for a dark theme update."
        assertEquals("Analyze the Request", ReasoningHeadlineExtractor.extractLatestHeadline(stage1))

        // 3. Nested single-asterisk italic item must be ignored (stay on "Analyze the Request")
        val stage1Nested = stage1 + "\n    *   *Option 1:* Keep existing palette"
        assertEquals("Analyze the Request", ReasoningHeadlineExtractor.extractLatestHeadline(stage1Nested))

        // 4. Subsequent numbered bold step updates live headline to the latest step
        val stage2 = stage1Nested + "\n2. **Determine Persona:** Match sovereign dark tone."
        assertEquals("Determine Persona", ReasoningHeadlineExtractor.extractLatestHeadline(stage2))

        // 5. Standalone bold step with colon & markdown heading step update sequentially
        val stage3 = stage2 + "\n**Formulate the Response:**"
        assertEquals("Formulate the Response", ReasoningHeadlineExtractor.extractLatestHeadline(stage3))

        val stage4 = stage3 + "\n### Defining the requirements\n**Thought Process:** wrapping up"
        assertEquals("Defining the requirements", ReasoningHeadlineExtractor.extractLatestHeadline(stage4))
        assertEquals(
            listOf(
                "Analyze the Request",
                "Determine Persona",
                "Formulate the Response",
                "Defining the requirements"
            ),
            ReasoningHeadlineExtractor.extractAllHeadlines(stage4)
        )
    }

    @Test
    fun thinkingBox_liveStreaming_dynamicallyUpdatesCollapsedStepHeadline() {
        val reasoningState = mutableStateOf("Thinking Process:\nStarting evaluation...")

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ThinkingBox(
                    reasoningContent = reasoningState.value,
                    isLive = true,
                    initiallyExpanded = false,
                    liveStatusMessage = null
                )
            }
        }

        // Initially falls back to Thinking Process while no real step exists
        composeTestRule.onNodeWithText("Thinking Process").assertIsDisplayed()

        // Step 1 streams in -> dynamically updates to "Analyze the Request"
        composeTestRule.runOnIdle {
            reasoningState.value += "\n1.  **Analyze the Request:** Checking Kotlin files."
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Analyze the Request").assertIsDisplayed()

        // Nested single-asterisk item arrives -> keeps "Analyze the Request"
        composeTestRule.runOnIdle {
            reasoningState.value += "\n    *   *Option 1:* Use regex"
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Analyze the Request").assertIsDisplayed()

        // Step 2 streams in -> dynamically updates to "Determine Persona"
        composeTestRule.runOnIdle {
            reasoningState.value += "\n2. **Determine Persona:** Concise technical style."
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Determine Persona").assertIsDisplayed()
    }

    @Test
    fun ronovaServerStore_persistsContextWindowTurnsMiyoAndPerChatMemorySettings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_phase1_store_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val store1 = RonovaServerStore(prefs)

        // Verify Phase 1 defaults
        assertEquals(5, store1.state.value.contextWindowTurns)
        assertTrue(store1.state.value.miyoEnabled)
        assertFalse(store1.memorySettingsForChat("chat-1").excludeFromMemory)
        assertEquals("", store1.memorySettingsForChat("chat-1").pinnedNote)

        store1.saveContextWindowTurns(10)
        store1.setMiyoEnabled(false)
        store1.saveChatMemorySettings("chat-1", excludeFromMemory = true, pinnedNote = "Keep short")

        // Reload fresh instance from same SharedPreferences
        val store2 = RonovaServerStore(context.getSharedPreferences(prefsName, Context.MODE_PRIVATE))
        assertEquals(10, store2.state.value.contextWindowTurns)
        assertFalse(store2.state.value.miyoEnabled)
        assertTrue(store2.memorySettingsForChat("chat-1").excludeFromMemory)
        assertEquals("Keep short", store2.memorySettingsForChat("chat-1").pinnedNote)
    }

    @Test
    fun settingsScreen_contextWindowTurnsAndMiyoToggle_updateCallbacks() {
        var savedTurns = -1
        var toggledMiyo: Boolean? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveContextWindowTurns = { savedTurns = it },
                    onToggleMiyoEnabled = { toggledMiyo = it },
                    onSaveAppSettings = {},
                    onBack = {}
                )
            }
        }

        // Context Window Turns selection
        composeTestRule.onNodeWithTag("settings_row_generation_reasoning").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("generation_context_turns_10").performScrollTo().performClick()
        composeTestRule.onNodeWithText("Save").performClick()
        composeTestRule.waitForIdle()
        assertEquals(10, savedTurns)

        // SilverPlace toggle inside Skills & Plugins
        composeTestRule.onNodeWithTag("settings_row_skills_plugins").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("skills_silverplace_toggle").performClick()
        composeTestRule.waitForIdle()
        assertEquals(false, toggledMiyo)
    }

    @Test
    fun chatScreen_thinkingBox_startsCollapsedWithHeadline_andExpandsOnTap() {
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ThinkingBox(
                    reasoningContent = "**User request analysis**\nDetailed hidden reasoning trace line.",
                    isLive = true,
                    initiallyExpanded = false,
                    liveStatusMessage = null
                )
            }
        }

        // Starts collapsed during live streaming, showing step headline
        composeTestRule.onNodeWithText("Thinking...").assertIsDisplayed()
        composeTestRule.onNodeWithText("User request analysis").assertIsDisplayed()
        assertTrue(
            composeTestRule.onAllNodesWithText(
                "Detailed hidden reasoning trace line.",
                substring = true
            ).fetchSemanticsNodes().isEmpty()
        )

        // Tapping header expands full reasoning trace
        composeTestRule.onNodeWithTag("thinking_box_header").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText(
            "Detailed hidden reasoning trace line.",
            substring = true
        ).assertIsDisplayed()
    }

    @Test
    fun chatOptionsBottomSheet_savesExcludeAndPinnedNote() {
        var savedExclude: Boolean? = null
        var savedNote: String? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ChatOptionsBottomSheet(
                    conversationTitle = "Hi(1)",
                    initialExcludeFromMemory = false,
                    initialPinnedNote = "",
                    onSave = { exclude, note ->
                        savedExclude = exclude
                        savedNote = note
                    },
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("chat_exclude_memory_toggle").performClick()
        composeTestRule.onNodeWithTag("chat_pinned_note_input").performTextInput("Focus on Kotlin tests")
        composeTestRule.onNodeWithTag("chat_memory_save_button").performClick()
        composeTestRule.waitForIdle()

        assertEquals(true, savedExclude)
        assertEquals("Focus on Kotlin tests", savedNote)
    }
}
