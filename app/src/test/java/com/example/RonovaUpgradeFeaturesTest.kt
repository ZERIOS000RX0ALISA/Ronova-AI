package com.example

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.AppSettings
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProfileCapabilities
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.QuestionVersion
import com.example.data.model.ReasoningMode
import com.example.data.model.StreamChunk
import com.example.data.model.StreamUsageMetrics
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedChatResponse
import com.example.data.model.UnifiedMessage
import com.example.data.model.Workspace
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.adapter.ModelAdapter
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.generation.GenerationServiceController
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaUsageTelemetry
import com.example.domain.ronova.RonovaUserSelection
import com.example.service.RonovaGenerationService
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.ConnectionHealthStatus
import com.example.ui.screens.chat.ModelPickerBottomSheet
import com.example.ui.screens.chat.RonovaEmptyChatHero
import com.example.ui.screens.chat.RonovaNavigationDrawerSheet
import com.example.ui.screens.chat.RonovaSessionModelState
import com.example.ui.screens.chat.RonovaTopBar
import com.example.ui.screens.chat.ServerStatusBottomSheet
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.UsageAndContextScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaUpgradeFeaturesTest {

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
    fun openAiCompatibleAdapter_streamingClientUsesInfiniteReadAndCallTimeout() {
        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://127.0.0.1:1234/v1",
            selectedModel = "qwen3-coder"
        )
        val adapter = OpenAICompatibleAdapter(profile)
        val streamClient = adapter.getStreamingClient()

        assertEquals(15_000, streamClient.connectTimeoutMillis)
        assertEquals(0, streamClient.readTimeoutMillis)
        assertEquals(0, streamClient.callTimeoutMillis)
    }

    @Test
    fun openAiCompatibleAdapter_ronovaReasoningPayload_handlesAllLevelsAndExternalEndpoints() {
        val ronovaProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://127.0.0.1:1234/v1",
            selectedModel = "qwen3"
        )
        val ronovaAdapter = OpenAICompatibleAdapter(ronovaProfile, isRonovaServer = true)

        val baseRequest = UnifiedChatRequest(
            messages = listOf(UnifiedMessage("user", "Quick answer")),
            model = "qwen3",
            temperature = 0.65,
            thinkingEnabled = false,
            isRonovaServer = true
        )

        // Legacy fallback when reasoningMode is null
        val payloadLegacyOff = ronovaAdapter.buildStreamingRequestPayload(baseRequest)
        assertEquals("none", payloadLegacyOff.getString("reasoning_effort"))
        assertEquals(0, payloadLegacyOff.getInt("reasoning_budget"))
        assertFalse(payloadLegacyOff.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        val payloadLegacyOn = ronovaAdapter.buildStreamingRequestPayload(baseRequest.copy(thinkingEnabled = true))
        assertFalse(payloadLegacyOn.has("reasoning_effort"))
        assertTrue(payloadLegacyOn.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        // Explicit Multi-Level Reasoning Payloads
        val pOff = ronovaAdapter.buildStreamingRequestPayload(baseRequest.copy(reasoningMode = ReasoningMode.OFF))
        assertEquals("none", pOff.getString("reasoning_effort"))
        assertEquals(0, pOff.getInt("reasoning_budget"))
        assertFalse(pOff.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        val pLow = ronovaAdapter.buildStreamingRequestPayload(baseRequest.copy(reasoningMode = ReasoningMode.LOW))
        assertEquals("low", pLow.getString("reasoning_effort"))
        assertEquals(512, pLow.getInt("reasoning_budget"))
        assertTrue(pLow.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        val pMed = ronovaAdapter.buildStreamingRequestPayload(baseRequest.copy(reasoningMode = ReasoningMode.MEDIUM))
        assertEquals("medium", pMed.getString("reasoning_effort"))
        assertEquals(2048, pMed.getInt("reasoning_budget"))
        assertTrue(pMed.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        val pHigh = ronovaAdapter.buildStreamingRequestPayload(baseRequest.copy(reasoningMode = ReasoningMode.HIGH))
        assertEquals("high", pHigh.getString("reasoning_effort"))
        assertEquals(8192, pHigh.getInt("reasoning_budget"))
        assertTrue(pHigh.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        val pXHigh = ronovaAdapter.buildStreamingRequestPayload(baseRequest.copy(reasoningMode = ReasoningMode.XHIGH))
        assertEquals("high", pXHigh.getString("reasoning_effort"))
        assertEquals(-1, pXHigh.getInt("reasoning_budget"))
        assertTrue(pXHigh.getJSONObject("chat_template_kwargs").getBoolean("enable_thinking"))

        // External OpenAI-compatible endpoints must NOT receive chat_template_kwargs or reasoning_budget
        val externalProfile = EndpointProfile(
            id = "ext-openai",
            name = "OpenAI",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "https://api.openai.com/v1",
            selectedModel = "gpt-4o"
        )
        val externalAdapter = OpenAICompatibleAdapter(externalProfile)
        val extPayload = externalAdapter.buildStreamingRequestPayload(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "Hi")),
                model = "gpt-4o",
                thinkingEnabled = false,
                isRonovaServer = false,
                reasoningMode = ReasoningMode.HIGH
            )
        )
        assertFalse(extPayload.has("chat_template_kwargs"))
        assertFalse(extPayload.has("reasoning_budget"))
        assertFalse(extPayload.has("reasoning_effort"))
        assertTrue(extPayload.getJSONObject("stream_options").getBoolean("include_usage"))
    }

    @Test
    fun openAiCompatibleAdapter_parsesUsageAndTimingsFromEmptyChoicesSseChunk() = runBlocking {
        val server = MockWebServer()
        val sseBody = buildString {
            append("data: {\"id\":\"1\",\"choices\":[{\"delta\":{\"content\":\"Hello\"},\"finish_reason\":null}]}\n\n")
            append("data: {\"id\":\"1\",\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
            append("data: {\"id\":\"1\",\"choices\":[],\"usage\":{\"prompt_tokens\":1200,\"completion_tokens\":260,\"total_tokens\":1460},\"timings\":{\"prompt_per_second\":310.5,\"predicted_per_second\":44.2}}\n\n")
            append("data: [DONE]\n\n")
        }
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(sseBody)
        )
        server.start()
        try {
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().removeSuffix("/"),
                selectedModel = "qwen3"
            )
            val adapter = OpenAICompatibleAdapter(profile, OkHttpClient(), isRonovaServer = true)
            val chunks = adapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Hi")),
                    model = "qwen3",
                    thinkingEnabled = true,
                    isRonovaServer = true
                )
            ).toList()

            val usageChunk = chunks.firstOrNull { it.usageMetrics != null }
            assertNotNull(usageChunk)
            assertEquals(1200, usageChunk!!.usageMetrics!!.promptTokens)
            assertEquals(260, usageChunk.usageMetrics!!.completionTokens)
            assertEquals(1460, usageChunk.usageMetrics!!.totalTokens)
            assertEquals(44.2, usageChunk.usageMetrics!!.predictedPerSecond!!, 0.01)
            assertEquals(310.5, usageChunk.usageMetrics!!.promptPerSecond!!, 0.01)

            val recordedRequest = server.takeRequest()
            val sentJson = JSONObject(recordedRequest.body.readUtf8())
            assertTrue(sentJson.getJSONObject("stream_options").getBoolean("include_usage"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ronovaServerClient_parsesContextSizeAndModelContextsFromSettingTxt() {
        val rawWithContext = """
            [SERVER]
            controller_port = 1234
            port_model = 5000
            CONTEXT_SIZE = 65536
            [LLM_MODELS]
            qwen3-coder | /models/qwen3-coder.gguf
            llama-fast | /models/llama-fast.gguf
            [MODEL_CONTEXTS]
            qwen3-coder = 131072
            llama-fast | 32768
        """.trimIndent()
        val parsed = RonovaServerClient.parseSettingTxt(rawWithContext)
        assertEquals(65536, parsed.contextSize)
        assertEquals(1234, parsed.controllerPort)
        assertEquals(5000, parsed.portModel)
        assertEquals(131072, parsed.contextSizeForModel("qwen3-coder"))
        assertEquals(32768, parsed.contextSizeForModel("llama-fast"))
        assertEquals(65536, parsed.contextSizeForModel("other-model"))

        val rawWithoutContext = """
            [SERVER]
            controller_port = 1234
            [LLM_MODELS]
            qwen3 | /models/qwen3.gguf
        """.trimIndent()
        val parsedFallback = RonovaServerClient.parseSettingTxt(rawWithoutContext)
        assertEquals(RonovaServerCatalog.DEFAULT_CONTEXT_SIZE, parsedFallback.contextSize)
        assertEquals(RonovaServerCatalog.DEFAULT_CONTEXT_SIZE, parsedFallback.contextSizeForModel("qwen3"))
    }

    @Test
    fun ronovaServerStore_persistsPerModelTelemetryAndDefaultReasoningMode() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("ronova_upgrade_store_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val store = RonovaServerStore(prefs)
        store.saveConnection(
            serverBaseUrl = "http://192.168.1.50:1234",
            isConnected = true,
            catalog = RonovaServerCatalog(
                contextSize = 120_000,
                modelContextSizes = mapOf("qwen3-coder" to 131_072, "llama-fast" to 32_768),
                llmModels = listOf(CatalogEntry("qwen3-coder", "/a"), CatalogEntry("llama-fast", "/b"))
            )
        )
        store.togglePinConversation("conv-a")
        store.togglePinConversation("conv-b")
        store.togglePinConversation("conv-a")
        assertFalse(store.isConversationPinned("conv-a"))
        assertTrue(store.isConversationPinned("conv-b"))

        store.saveGenerationPreferences(
            temperature = 0.45f,
            autoTierReasoningDefaults = false,
            defaultReasoningMode = ReasoningMode.HIGH
        )
        assertEquals(0.45f, store.state.value.generationTemperature, 0.001f)
        assertFalse(store.state.value.autoTierReasoningDefaults)
        assertEquals(ReasoningMode.HIGH, store.state.value.defaultReasoningMode)

        store.recordTurnUsage(
            metrics = StreamUsageMetrics(
                promptTokens = 1000,
                completionTokens = 460,
                totalTokens = 1460,
                promptPerSecond = 210.0,
                predictedPerSecond = 38.4
            ),
            modelName = "qwen3-coder"
        )
        store.recordTurnUsage(
            metrics = StreamUsageMetrics(
                promptTokens = 600,
                completionTokens = 200,
                totalTokens = 800,
                promptPerSecond = 320.0,
                predictedPerSecond = 62.0
            ),
            modelName = "llama-fast"
        )

        // Reload fresh instance from SharedPreferences
        val reloaded = RonovaServerStore(prefs)
        assertTrue(reloaded.isConversationPinned("conv-b"))
        assertEquals(0.45f, reloaded.state.value.generationTemperature, 0.001f)
        assertEquals(ReasoningMode.HIGH, reloaded.state.value.defaultReasoningMode)
        assertEquals(131_072, reloaded.state.value.catalog?.contextSizeForModel("qwen3-coder"))

        val qwenTelemetry = reloaded.state.value.telemetryForModel("qwen3-coder")
        assertEquals(131_072, qwenTelemetry.contextSizeLimit)
        assertEquals(1460, qwenTelemetry.contextUsedTokens)
        assertEquals(1, qwenTelemetry.totalTurnsRecorded)

        val llamaTelemetry = reloaded.state.value.telemetryForModel("llama-fast")
        assertEquals(32_768, llamaTelemetry.contextSizeLimit)
        assertEquals(800, llamaTelemetry.contextUsedTokens)
        assertEquals(62.0, llamaTelemetry.lastPredictedTokensPerSecond, 0.01)

        // Reset single model preserves the other model
        reloaded.resetSessionUsage("llama-fast")
        assertEquals(0, reloaded.state.value.telemetryForModel("llama-fast").contextUsedTokens)
        assertEquals(1460, reloaded.state.value.telemetryForModel("qwen3-coder").contextUsedTokens)

        // Reset all
        reloaded.resetSessionUsage()
        assertEquals(0, reloaded.state.value.usageTelemetry.contextUsedTokens)
        assertTrue(reloaded.state.value.perModelTelemetry.isEmpty())
    }

    @Test
    fun ronovaGenerationManager_survivesNavigationAndStopsForegroundService() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val convRepo = ConversationRepository.create(db)
        val wsRepo = WorkspaceRepository(db.workspaceDao())
        val ws = wsRepo.ensureDefaultWorkspace()
        val conv = convRepo.createConversation(ws.id, "Background Gen Test", "p-1")
        val userMsg = convRepo.createUserMessageWithAttachments(
            conversationId = conv.id,
            content = "Run background task",
            generationStatus = MessageGenerationStatus.GENERATING
        )
        val qv = userMsg.effectiveQuestionVersions.first()
        val profile = EndpointProfile(
            id = "p-1",
            name = "Ronova",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "qwen3-coder"
        )

        var startCalls = 0
        var stopCalls = 0
        var startedModel = ""
        val serviceHooks = object : GenerationServiceController {
            override fun startForeground(modelName: String) {
                startCalls++
                startedModel = modelName
            }

            override fun stopForeground() {
                stopCalls++
            }
        }
        val manager = RonovaGenerationManager(serviceController = serviceHooks, dispatcher = testDispatcher)

        val gate = CompletableDeferred<Unit>()
        val fakeAdapter = object : ModelAdapter {
            override val id: String = "fake"
            override val endpointProfile: EndpointProfile = profile
            override suspend fun listModels() = Result.success(emptyList<com.example.data.model.ModelInfo>())
            override suspend fun testConnection() = Result.success(com.example.data.model.ConnectionStatus(true, 1, "ok"))
            override suspend fun sendMessage(request: UnifiedChatRequest) = Result.success(UnifiedChatResponse("1", "ok"))
            override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> = flow {
                emit(StreamChunk(text = "Part 1 ", isFinished = false))
                gate.await()
                emit(StreamChunk(text = "Part 2", isFinished = true, finishReason = "stop"))
            }
            override fun supportsVision() = false
            override fun supportsTools() = false
            override fun supportsThinking() = true
            override fun supportsStreaming() = true
            override fun cancel() {}
        }

        manager.startGeneration(
            conversationId = conv.id,
            userMessageId = userMsg.id,
            questionVersion = qv,
            profile = profile,
            request = UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "Run background task")),
                model = profile.selectedModel
            ),
            adapter = fakeAdapter,
            conversationRepository = convRepo,
            ronovaServerStore = null,
            acceptReasoningChunks = true
        )

        // Advance until gate awaits
        advanceUntilIdle()
        assertEquals(1, startCalls)
        assertEquals("qwen3-coder", startedModel)
        assertTrue(manager.state.value.isGenerating)
        assertEquals("Part 1 ", manager.state.value.streamingAnswerContent)

        // Finish stream even after simulated screen navigation away
        gate.complete(Unit)
        val deadline = System.currentTimeMillis() + 3000L
        while ((manager.state.value.isGenerating || stopCalls == 0) && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            Thread.sleep(15)
        }
        advanceUntilIdle()

        assertFalse(manager.state.value.isGenerating)
        assertTrue(stopCalls >= 1)
        val savedMessages = convRepo.getMessagesList(conv.id)
        val assistantMsg = savedMessages.firstOrNull { it.role == "assistant" }
        assertNotNull(assistantMsg)
        assertEquals("Part 1 Part 2", assistantMsg!!.content)

        db.close()
    }

    @Test
    fun ronovaGenerationService_buildsSilentNotificationWithStopAction() {
        val controller = Robolectric.buildService(
            RonovaGenerationService::class.java,
            Intent(ApplicationProvider.getApplicationContext(), RonovaGenerationService::class.java).apply {
                action = RonovaGenerationService.ACTION_START
                putExtra(RonovaGenerationService.EXTRA_MODEL_NAME, "qwen3-coder")
            }
        ).create().startCommand(0, 0)

        val service = controller.get()
        val notification = service.buildNotification("qwen3-coder")
        assertEquals(
            "Ronova AI • Generating response...",
            notification.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
        )
        assertEquals(1, notification.actions?.size ?: 0)
        assertEquals("Stop", notification.actions[0].title.toString())

        // Trigger ACTION_STOP cleanly
        service.onStartCommand(
            Intent(ApplicationProvider.getApplicationContext(), RonovaGenerationService::class.java).apply {
                action = RonovaGenerationService.ACTION_STOP
            },
            0,
            1
        )
    }

    @Test
    fun chatViewModel_hybridReasoningTierDefaultsAndManualOverride_plusUsageRecording() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_vm_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        val serverStore = RonovaServerStore(prefs)
        serverStore.saveConnection(
            serverBaseUrl = "http://192.168.1.50:1234",
            isConnected = true,
            catalog = RonovaServerCatalog(
                controllerPort = 1234,
                portModel = 5000,
                contextSize = 120_000,
                llmModels = listOf(CatalogEntry("qwen3-think", "/m/q3"))
            )
        )

        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val workspaceRepo = WorkspaceRepository(db.workspaceDao())
        val convRepo = ConversationRepository.create(db)

        val ws = workspaceRepo.ensureDefaultWorkspace()
        val ronovaProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            category = ProfileCategory.ASTRA,
            baseUrl = "http://192.168.1.50:1234/v1",
            selectedModel = "qwen3-think",
            capabilities = ProfileCapabilities(thinking = true)
        )
        endpointRepo.saveProfile(ronovaProfile)
        val conv = convRepo.createConversation(ws.id, "Hybrid Test", ronovaProfile.id)

        val capturedRequests = mutableListOf<UnifiedChatRequest>()
        val fakeAdapter = object : ModelAdapter {
            override val id: String = "fake"
            override val endpointProfile: EndpointProfile = ronovaProfile
            override suspend fun listModels() = Result.success(emptyList<com.example.data.model.ModelInfo>())
            override suspend fun testConnection() = Result.success(
                com.example.data.model.ConnectionStatus(true, 1, "ok")
            )
            override suspend fun sendMessage(request: UnifiedChatRequest): Result<UnifiedChatResponse> =
                Result.success(UnifiedChatResponse("1", "ok"))
            override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> = flow {
                capturedRequests.add(request)
                emit(StreamChunk(text = "Done", isFinished = true, finishReason = "stop"))
                emit(
                    StreamChunk(
                        text = "",
                        isFinished = false,
                        usageMetrics = StreamUsageMetrics(
                            promptTokens = 1100,
                            completionTokens = 360,
                            totalTokens = 1460,
                            predictedPerSecond = 52.5
                        )
                    )
                )
            }
            override fun supportsVision() = false
            override fun supportsTools() = false
            override fun supportsThinking() = true
            override fun supportsStreaming() = true
            override fun cancel() {}
        }

        val genManager = RonovaGenerationManager(dispatcher = testDispatcher)
        val vm = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            adapterFactory = { fakeAdapter },
            ronovaServerStore = serverStore,
            generationManager = genManager
        )

        suspend fun awaitCondition(timeoutMs: Long = 3000L, predicate: () -> Boolean) {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (!predicate() && System.currentTimeMillis() < deadline) {
                advanceUntilIdle()
                Thread.sleep(15)
            }
            advanceUntilIdle()
            assertTrue("Timed out waiting for ChatViewModel state condition", predicate())
        }

        awaitCondition { vm.uiState.value.currentProfile != null }

        // Cold-start defaults to Flash • Low
        assertEquals(ProfileCategory.FLASH, vm.uiState.value.activeCategory)
        assertTrue(vm.uiState.value.isReasoningEnabled)
        assertEquals(ReasoningMode.LOW, vm.uiState.value.selectedReasoningMode)
        assertEquals(ReasoningMode.LOW, vm.uiState.value.effectiveReasoningMode)

        // Manual override XHigh while on Flash
        vm.setReasoningMode(ReasoningMode.XHIGH)
        assertTrue(vm.uiState.value.isReasoningEnabled)
        assertEquals(ReasoningMode.XHIGH, vm.uiState.value.effectiveReasoningMode)

        // Send message on Flash with manual XHigh -> request.reasoningMode must be XHIGH
        vm.updateInputText("Hello")
        vm.sendMessage()
        awaitCondition { capturedRequests.size == 1 && serverStore.state.value.usageTelemetry.contextUsedTokens == 1460 }

        assertEquals(1, capturedRequests.size)
        assertTrue(capturedRequests[0].thinkingEnabled)
        assertEquals(ReasoningMode.XHIGH, capturedRequests[0].reasoningMode)
        assertTrue(capturedRequests[0].isRonovaServer)
        assertEquals(1460, serverStore.state.value.usageTelemetry.contextUsedTokens)
        assertEquals(52.5, serverStore.state.value.usageTelemetry.lastPredictedTokensPerSecond, 0.01)

        // Switch to Think preserves current session Effort, then manual override LOW
        vm.switchCategory(ProfileCategory.SYSTEM)
        awaitCondition { vm.uiState.value.activeCategory == ProfileCategory.SYSTEM }
        assertEquals(ReasoningMode.XHIGH, vm.uiState.value.effectiveReasoningMode)
        vm.setReasoningMode(ReasoningMode.LOW)
        assertEquals(ReasoningMode.LOW, vm.uiState.value.effectiveReasoningMode)

        vm.updateInputText("Quick check")
        vm.sendMessage()
        awaitCondition { capturedRequests.size == 2 }
        assertEquals(2, capturedRequests.size)
        assertEquals(ReasoningMode.LOW, capturedRequests[1].reasoningMode)

        db.close()
    }

    @Test
    fun settingsScreen_rendersFullRowTitlesAndGenerationReasoningModes() {
        var openedProfile = false
        var openedUsage = false
        var openedServer = false

        val serverState = RonovaServerState(
            serverBaseUrl = "http://192.168.1.50:1234",
            isConnected = true,
            username = "Sovereign",
            catalog = RonovaServerCatalog(contextSize = 120_000),
            usageTelemetry = RonovaUsageTelemetry(
                contextSizeLimit = 120_000,
                lastPromptTokens = 1200,
                lastCompletionTokens = 260,
                lastTotalTokens = 1460,
                lastPredictedTokensPerSecond = 48.6,
                cumulativePromptTokens = 2400L,
                cumulativeCompletionTokens = 520L,
                totalTurnsRecorded = 2
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = serverState,
                    onOpenLocalProfile = { openedProfile = true },
                    onOpenUsageAndContext = { openedUsage = true },
                    onOpenRonovaServer = { openedServer = true },
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Ronova Server & Models").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Generation & Reasoning").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Appearance & Language").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Skills & Plugins").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_row_local_profile").performScrollTo().performClick()
        assertTrue(openedProfile)

        composeTestRule.onNodeWithTag("settings_row_usage_context").performScrollTo().performClick()
        assertTrue(openedUsage)

        composeTestRule.onNodeWithTag("settings_row_ronova_server").performScrollTo().performClick()
        assertTrue(openedServer)

        composeTestRule.onNodeWithTag("settings_row_generation_reasoning").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("generation_reasoning_mode_XHIGH").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Infinite Stream Timeout (∞)").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Cancel").performClick()
    }

    @Test
    fun usageAndContextScreen_switchesModelsAndRendersAllModelsOverview() {
        var resetModelArg: String? = "UNSET"
        val qwenTelemetry = RonovaUsageTelemetry(
            contextSizeLimit = 131_072,
            lastPromptTokens = 1200,
            lastCompletionTokens = 260,
            lastTotalTokens = 1460,
            lastPredictedTokensPerSecond = 48.6,
            cumulativePromptTokens = 2400L,
            cumulativeCompletionTokens = 520L,
            totalTurnsRecorded = 2
        )
        val llamaTelemetry = RonovaUsageTelemetry(
            contextSizeLimit = 32_768,
            lastPromptTokens = 500,
            lastCompletionTokens = 300,
            lastTotalTokens = 800,
            lastPredictedTokensPerSecond = 71.2,
            cumulativePromptTokens = 500L,
            cumulativeCompletionTokens = 300L,
            totalTurnsRecorded = 1
        )
        val serverState = RonovaServerState(
            catalog = RonovaServerCatalog(
                contextSize = 120_000,
                modelContextSizes = mapOf("qwen3-coder" to 131_072, "llama-fast" to 32_768),
                llmModels = listOf(CatalogEntry("qwen3-coder", "/a"), CatalogEntry("llama-fast", "/b"))
            ),
            usageTelemetry = qwenTelemetry,
            perModelTelemetry = mapOf("qwen3-coder" to qwenTelemetry, "llama-fast" to llamaTelemetry),
            lastActiveModelName = "qwen3-coder"
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                UsageAndContextScreen(
                    telemetry = qwenTelemetry,
                    catalogContextSize = 131_072,
                    serverState = serverState,
                    activeModelName = "qwen3-coder",
                    onResetModelUsage = { resetModelArg = it },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("usage_model_chip_qwen3-coder").assertIsDisplayed()
        composeTestRule.onNodeWithTag("usage_model_chip_llama-fast").assertIsDisplayed()
        composeTestRule.onNodeWithTag("usage_context_ratio_text").assertIsDisplayed().assertTextEquals("1.46K / 131.07K")
        composeTestRule.onNodeWithTag("usage_all_models_overview_card").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("usage_models_selector_row").performScrollTo()
        composeTestRule.onNodeWithTag("usage_model_chip_llama-fast").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("usage_context_ratio_text").performScrollTo().assertIsDisplayed().assertTextEquals("800 / 32.77K")
        composeTestRule.onNodeWithText("71.2 t/s").performScrollTo().assertIsDisplayed()

        composeTestRule.onNodeWithTag("usage_context_reset_button").performClick()
        assertEquals("llama-fast", resetModelArg)
    }

    @Test
    fun navigationDrawer_searchFiltersAndPinningGroupsAtTop() {
        val ws = Workspace(id = "ws-1", name = "Main")
        val conv1 = Conversation(id = "c-1", workspaceId = "ws-1", title = "Alpha Architecture", endpointProfileId = "p-1")
        val conv2 = Conversation(id = "c-2", workspaceId = "ws-1", title = "Beta Shaders", endpointProfileId = "p-1")
        var toggledPinId: String? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaNavigationDrawerSheet(
                    currentConversationId = "c-1",
                    currentProfile = null,
                    totalEndpointsCount = 1,
                    workspaces = listOf(ws),
                    currentWorkspace = ws,
                    conversations = listOf(conv1, conv2),
                    pinnedConversationIds = setOf("c-2"),
                    onCloseDrawer = {},
                    onNewChat = {},
                    onSelectConversation = {},
                    onRenameConversation = {},
                    onDeleteConversation = {},
                    onTogglePinConversation = { toggledPinId = it },
                    onSelectWorkspace = {},
                    onOpenCreateWorkspace = {},
                    onNavigateToAddModel = {},
                    onOpenSettings = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("drawer_lazy_list").performScrollToKey("pinned_chats_dropdown_header")
        composeTestRule.onNodeWithText("Pinned (1)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_lazy_list").performScrollToKey("recent_chats_group_label")
        composeTestRule.onNodeWithText("Chats").assertIsDisplayed()

        composeTestRule.onNodeWithTag("drawer_lazy_list").performScrollToKey("c-1")
        composeTestRule.onNodeWithTag("drawer_conversation_c-1").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("drawer_pin_conversation_c-1").performClick()
        assertEquals("c-1", toggledPinId)

        composeTestRule.onNodeWithTag("drawer_search_toggle_button").performClick()
        composeTestRule.onNodeWithTag("drawer_search_input").performTextInput("Shaders")
        composeTestRule.onNodeWithTag("drawer_lazy_list").performScrollToKey("pinned_c-2")
        composeTestRule.onNodeWithText("Beta Shaders").assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("Alpha Architecture").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun chatScreen_composerShowsMultiLevelReasoningSelectorAndUpdatesMode() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val workspaceRepo = WorkspaceRepository(db.workspaceDao())
        val convRepo = ConversationRepository.create(db)
        val ws = workspaceRepo.ensureDefaultWorkspace()
        val profile = EndpointProfile(
            id = "p-astra",
            name = "Astra",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "model-a"
        )
        endpointRepo.saveProfile(profile)
        val conv = convRepo.createConversation(ws.id, "Composer Test", profile.id)

        val vm = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            generationManager = RonovaGenerationManager(dispatcher = testDispatcher)
        )
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.currentProfile == null && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            Thread.sleep(15)
        }
        advanceUntilIdle()
        assertNotNull(vm.uiState.value.currentProfile)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ChatScreen(
                    viewModel = vm,
                    onBack = {},
                    onNavigateToAddModel = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("composer_model_switcher_pill").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Flash • Low").assertIsDisplayed()
        composeTestRule.onNodeWithTag("composer_model_switcher_pill").performClick()

        composeTestRule.onNodeWithTag("select_model_bottom_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("effort_option_HIGH").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription("Flash • High").assertIsDisplayed()

        composeTestRule.onNodeWithTag("select_tier_item_ASTRA").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription("Astra • High").assertIsDisplayed()

        composeTestRule.onNodeWithTag("composer_model_switcher_pill").performClick()
        composeTestRule.onNodeWithTag("effort_option_OFF").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithContentDescription("Astra • Off").assertIsDisplayed()

        db.close()
    }

    @Test
    fun ronovaTopBar_displaysServerStatusPortTierAndConnectionHealthDot() {
        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "Qwen3.5-35B-A3B-Q4_K_M"
        )
        var health by mutableStateOf(ConnectionHealthStatus.CONNECTED_STRONG)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaTopBar(
                    currentProfile = profile,
                    activeCategory = ProfileCategory.ASTRA,
                    isTransparentBackground = true,
                    ronovaServerState = RonovaServerState(
                        isConnected = true,
                        serverBaseUrl = "http://localhost:1234"
                    ),
                    isRonovaServerActive = true,
                    connectionHealth = health,
                    onOpenDrawer = {},
                    onOpenServerStatus = {},
                    onNewChat = {}
                )
            }
        }

        composeTestRule.onNodeWithText("Ronova Server").assertIsDisplayed()
        composeTestRule.onNodeWithText("Connected • :1234").assertIsDisplayed()
        composeTestRule.onNodeWithTag("topbar_tier_tag", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Astra", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("topbar_connection_dot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Connected", useUnmergedTree = true).assertIsDisplayed()

        health = ConnectionHealthStatus.WEAK_OR_CONNECTING
        composeTestRule.onNodeWithText("Connecting • :1234").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Connecting or weak connection", useUnmergedTree = true).assertIsDisplayed()

        health = ConnectionHealthStatus.DISCONNECTED
        composeTestRule.onNodeWithText("Offline • :1234").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Disconnected", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun serverStatusBottomSheet_opensFromTopBarAndTriggersReconnectAndSettings() {
        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "Qwen3.5-35B-A3B-Q4_K_M"
        )
        var showSheet by mutableStateOf(false)
        var reconnectClicks = 0
        var settingsClicks = 0

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaTopBar(
                    currentProfile = profile,
                    activeCategory = ProfileCategory.ASTRA,
                    isTransparentBackground = true,
                    ronovaServerState = RonovaServerState(
                        isConnected = true,
                        serverBaseUrl = "http://localhost:1234"
                    ),
                    isRonovaServerActive = true,
                    connectionHealth = ConnectionHealthStatus.CONNECTED_STRONG,
                    onOpenDrawer = {},
                    onOpenServerStatus = { showSheet = true },
                    onNewChat = {}
                )
                if (showSheet) {
                    ServerStatusBottomSheet(
                        currentProfile = profile,
                        activeCategory = ProfileCategory.ASTRA,
                        ronovaServerState = RonovaServerState(
                            isConnected = true,
                            serverBaseUrl = "http://localhost:1234"
                        ),
                        isRonovaServerActive = true,
                        connectionHealth = ConnectionHealthStatus.CONNECTED_STRONG,
                        isRefreshing = false,
                        statusFeedback = "Connected to http://localhost:1234",
                        onReconnect = { reconnectClicks++ },
                        onOpenServerSettings = { settingsClicks++ },
                        onDismiss = { showSheet = false }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("open_server_status_header").performClick()
        composeTestRule.onNodeWithTag("server_status_bottom_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithText("Connected • Port 1234").assertIsDisplayed()
        composeTestRule.onNodeWithText("http://localhost:1234").assertIsDisplayed()
        composeTestRule.onNodeWithText("Qwen3.5-35B-A3B-Q4_K_M").assertIsDisplayed()
        composeTestRule.onNodeWithTag("server_status_reconnect_button").performClick()
        assertEquals(1, reconnectClicks)

        composeTestRule.onNodeWithTag("server_status_settings_button").performClick()
        assertEquals(1, settingsClicks)
    }

    @Test
    fun ronovaEmptyChatHero_removesTierCardsAndDisplaysEnglishGreeting() {
        val profile = EndpointProfile(
            id = "p-1",
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "model-a"
        )
        var layoutDir by mutableStateOf(LayoutDirection.Ltr)

        composeTestRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
                RonovaTheme(darkTheme = true) {
                    RonovaEmptyChatHero(
                        profile = profile,
                        activeCategory = ProfileCategory.ASTRA,
                        onSelectTier = {},
                        onNavigateToAddModel = {}
                    )
                }
            }
        }

        composeTestRule.onNodeWithText("RONOVA AI").assertIsDisplayed()
        composeTestRule.onNodeWithTag("empty_hero_greeting").assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("Deep Reasoning").fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Astra Local Engine").fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Fast Flash Response").fetchSemanticsNodes().isEmpty())

        val englishPhrases = setOf(
            "A new day's idea.",
            "Lunch suggestions?",
            "Discuss a project?",
            "Good afternoon, let's begin."
        )
        assertTrue(
            englishPhrases.any { phrase ->
                composeTestRule.onAllNodesWithText(phrase).fetchSemanticsNodes().isNotEmpty()
            }
        )

        layoutDir = LayoutDirection.Rtl
        composeTestRule.waitForIdle()
        assertTrue(
            englishPhrases.any { phrase ->
                composeTestRule.onAllNodesWithText(phrase).fetchSemanticsNodes().isNotEmpty()
            }
        )
        val arabicPhrases = setOf(
            "فكرة يوم جديد",
            "اقتراحات لوجبة الغداء",
            "مناقشة مشروع",
            "مساء الخير، لنبدأ"
        )
        assertTrue(
            arabicPhrases.none { phrase ->
                composeTestRule.onAllNodesWithText(phrase).fetchSemanticsNodes().isNotEmpty()
            }
        )
    }

    @Test
    fun modelPickerBottomSheet_listsCompactTiersEffortAndManageEndpoints() {
        val ronovaProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "model-flash"
        )
        val cloudProfile = EndpointProfile(
            id = "cloud-1",
            name = "Claude Cloud",
            providerType = ProviderType.ANTHROPIC,
            category = ProfileCategory.SYSTEM,
            baseUrl = "https://api.anthropic.com/v1",
            selectedModel = "claude-sonnet"
        )
        val serverState = RonovaServerState(
            isConnected = true,
            serverBaseUrl = "http://localhost:1234",
            catalog = RonovaServerCatalog(
                llmModels = listOf(
                    CatalogEntry("model-astra", "/models/astra.gguf"),
                    CatalogEntry("model-think", "/models/think.gguf"),
                    CatalogEntry("model-flash", "/models/flash.gguf")
                )
            ),
            selection = RonovaUserSelection(
                astra = "model-astra",
                flash = "model-flash",
                think = "model-think"
            )
        )
        var pickedTier: String? = null
        var pickedEffort: ReasoningMode? = null
        var openedManage = false

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ModelPickerBottomSheet(
                    profiles = listOf(ronovaProfile, cloudProfile),
                    selectedProfileId = ronovaProfile.id,
                    activeModelName = "model-flash",
                    activeCategory = ProfileCategory.FLASH,
                    selectedReasoningMode = ReasoningMode.LOW,
                    effectiveReasoningMode = ReasoningMode.LOW,
                    ronovaServerState = serverState,
                    isRonovaServerActive = true,
                    onSelectTier = { pickedTier = it },
                    onSelectReasoningMode = { pickedEffort = it },
                    onSelect = {},
                    onDismiss = {},
                    onAddNew = {},
                    onOpenRonovaServerPanel = { openedManage = true }
                )
            }
        }

        composeTestRule.onNodeWithText("Select model").assertIsDisplayed()
        composeTestRule.onNodeWithTag("select_tier_item_FLASH").assertIsDisplayed()
        composeTestRule.onNodeWithTag("select_tier_item_SYSTEM").assertIsDisplayed()
        composeTestRule.onNodeWithTag("select_tier_item_ASTRA").assertIsDisplayed()
        composeTestRule.onNodeWithText("model-flash").assertIsDisplayed()
        composeTestRule.onNodeWithText("model-think").assertIsDisplayed()
        composeTestRule.onNodeWithText("model-astra").assertIsDisplayed()
        assertTrue(
            composeTestRule.onAllNodesWithTag("select_model_item_profile_cloud-1").fetchSemanticsNodes().isEmpty()
        )

        composeTestRule.onNodeWithTag("select_tier_item_ASTRA").performClick()
        assertEquals(ProfileCategory.ASTRA, pickedTier)

        composeTestRule.onNodeWithTag("effort_option_MEDIUM").assertIsDisplayed().performClick()
        assertEquals(ReasoningMode.MEDIUM, pickedEffort)

        composeTestRule.onNodeWithTag("sheet_manage_endpoints_button").assertIsDisplayed().performClick()
        assertTrue(openedManage)
    }

    @Test
    fun chatViewModel_selectRonovaModelUpdatesActiveModelAndConnectionHealth() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_model_health_${System.nanoTime()}", Context.MODE_PRIVATE)
        val serverStore = RonovaServerStore(prefs)
        serverStore.saveConnection(
            serverBaseUrl = "http://localhost:1234",
            isConnected = true,
            catalog = RonovaServerCatalog(
                llmModels = listOf(
                    CatalogEntry("model-astra", "/astra.gguf"),
                    CatalogEntry("model-flash", "/flash.gguf")
                )
            )
        )
        serverStore.saveSelection(
            RonovaUserSelection(
                astra = "model-astra",
                flash = "model-flash",
                think = "model-astra"
            )
        )
        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val workspaceRepo = WorkspaceRepository(db.workspaceDao())
        val convRepo = ConversationRepository.create(db)
        val ws = workspaceRepo.ensureDefaultWorkspace()
        val ronovaProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "model-astra"
        )
        endpointRepo.saveProfile(ronovaProfile)
        endpointRepo.setActiveProfileForCategory(ProfileCategory.ASTRA, ronovaProfile.id)
        val conv = convRepo.createConversation(ws.id, "Health Test", ronovaProfile.id)

        val vm = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            ronovaServerStore = serverStore,
            generationManager = RonovaGenerationManager(dispatcher = testDispatcher),
            workspaceRepository = workspaceRepo
        )
        val deadline = System.currentTimeMillis() + 3000L
        while (vm.uiState.value.currentProfile == null && System.currentTimeMillis() < deadline) {
            advanceUntilIdle()
            Thread.sleep(15)
        }
        advanceUntilIdle()

        assertEquals(ConnectionHealthStatus.CONNECTED_STRONG, vm.uiState.value.connectionHealth)
        assertEquals(ProfileCategory.FLASH, vm.uiState.value.activeCategory)
        assertEquals(ReasoningMode.LOW, vm.uiState.value.selectedReasoningMode)
        assertEquals("model-flash", vm.uiState.value.currentProfile?.selectedModel)

        vm.switchCategory(ProfileCategory.ASTRA)
        advanceUntilIdle()
        assertEquals("model-astra", vm.uiState.value.currentProfile?.selectedModel)

        vm.selectRonovaModel("model-flash")
        advanceUntilIdle()
        assertEquals("model-flash", vm.uiState.value.currentProfile?.selectedModel)
        // Store's tier mapping remains preserved
        assertEquals("model-astra", serverStore.state.value.selection.astra)

        // Marking server disconnected flips top-bar dot health to DISCONNECTED
        serverStore.markDisconnected()
        advanceUntilIdle()
        assertEquals(ConnectionHealthStatus.DISCONNECTED, vm.uiState.value.connectionHealth)

        db.close()
    }

    @Test
    fun ronovaSessionModelState_defaultsToFlashLowAndPersistsAcrossActiveSessionChats() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_session_tier_${System.nanoTime()}", Context.MODE_PRIVATE)
        val serverStore = RonovaServerStore(prefs)
        serverStore.saveConnection(
            serverBaseUrl = "http://localhost:1234",
            isConnected = true,
            catalog = RonovaServerCatalog(
                llmModels = listOf(
                    CatalogEntry("model-flash", "/flash.gguf"),
                    CatalogEntry("model-think", "/think.gguf"),
                    CatalogEntry("model-astra", "/astra.gguf")
                )
            )
        )
        serverStore.saveSelection(
            RonovaUserSelection(
                flash = "model-flash",
                think = "model-think",
                astra = "model-astra"
            )
        )
        serverStore.saveGenerationPreferences(
            temperature = 0.7f,
            autoTierReasoningDefaults = true,
            defaultReasoningMode = ReasoningMode.AUTO
        )
        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val workspaceRepo = WorkspaceRepository(db.workspaceDao())
        val convRepo = ConversationRepository.create(db)
        val ws = workspaceRepo.ensureDefaultWorkspace()
        val ronovaProfile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "model-astra"
        )
        endpointRepo.saveProfile(ronovaProfile)
        val chat1 = convRepo.createConversation(ws.id, "Chat 1", ronovaProfile.id)
        val chat2 = convRepo.createConversation(ws.id, "Chat 2", ronovaProfile.id)

        val sessionState = RonovaSessionModelState()
        val vm1 = ChatViewModel(
            conversationId = chat1.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            ronovaServerStore = serverStore,
            generationManager = RonovaGenerationManager(dispatcher = testDispatcher),
            workspaceRepository = workspaceRepo,
            sessionModelState = sessionState
        )
        val deadline1 = System.currentTimeMillis() + 3000L
        while (vm1.uiState.value.currentProfile == null && System.currentTimeMillis() < deadline1) {
            advanceUntilIdle()
            Thread.sleep(15)
        }
        advanceUntilIdle()

        // Cold start defaults to Flash • Low
        assertEquals(ProfileCategory.FLASH, vm1.uiState.value.activeCategory)
        assertEquals(ReasoningMode.LOW, vm1.uiState.value.selectedReasoningMode)
        assertEquals(ReasoningMode.LOW, vm1.uiState.value.effectiveReasoningMode)
        assertEquals("model-flash", vm1.uiState.value.currentProfile?.selectedModel)

        // User switches tier and effort during active session
        vm1.switchCategory(ProfileCategory.ASTRA)
        vm1.setReasoningMode(ReasoningMode.HIGH)
        advanceUntilIdle()
        assertEquals(ProfileCategory.ASTRA, vm1.uiState.value.activeCategory)
        assertEquals(ReasoningMode.HIGH, vm1.uiState.value.effectiveReasoningMode)
        assertEquals("model-astra", vm1.uiState.value.currentProfile?.selectedModel)

        // Opening another chat in the same active session keeps Astra • High
        val vm2 = ChatViewModel(
            conversationId = chat2.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            ronovaServerStore = serverStore,
            generationManager = RonovaGenerationManager(dispatcher = testDispatcher),
            workspaceRepository = workspaceRepo,
            sessionModelState = sessionState
        )
        val deadline2 = System.currentTimeMillis() + 3000L
        while (vm2.uiState.value.currentProfile == null && System.currentTimeMillis() < deadline2) {
            advanceUntilIdle()
            Thread.sleep(15)
        }
        advanceUntilIdle()
        assertEquals(ProfileCategory.ASTRA, vm2.uiState.value.activeCategory)
        assertEquals(ReasoningMode.HIGH, vm2.uiState.value.effectiveReasoningMode)
        assertEquals("model-astra", vm2.uiState.value.currentProfile?.selectedModel)

        // Fresh cold-start session resets back to Flash • Low
        val coldStartSession = RonovaSessionModelState()
        val vmCold = ChatViewModel(
            conversationId = chat2.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            ronovaServerStore = serverStore,
            generationManager = RonovaGenerationManager(dispatcher = testDispatcher),
            workspaceRepository = workspaceRepo,
            sessionModelState = coldStartSession
        )
        val deadline3 = System.currentTimeMillis() + 3000L
        while (vmCold.uiState.value.currentProfile == null && System.currentTimeMillis() < deadline3) {
            advanceUntilIdle()
            Thread.sleep(15)
        }
        advanceUntilIdle()
        assertEquals(ProfileCategory.FLASH, vmCold.uiState.value.activeCategory)
        assertEquals(ReasoningMode.LOW, vmCold.uiState.value.effectiveReasoningMode)
        assertEquals("model-flash", vmCold.uiState.value.currentProfile?.selectedModel)

        db.close()
    }

    @Test
    fun ronovaAppNavigation_coldStartOpensNewEmptyWelcomeWhenLatestChatHasMessages() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_coldstart_${System.nanoTime()}", Context.MODE_PRIVATE)
        val serverStore = RonovaServerStore(prefs)
        serverStore.saveUserProfile(
            username = "tester",
            pin = "1234",
            age = "25",
            email = "",
            avatarIndex = 0,
            personaTraits = setOf("Concise"),
            markOnboarded = true
        )
        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val workspaceRepo = WorkspaceRepository(db.workspaceDao())
        val attachmentRepo = AttachmentRepository.forApp(context, db)
        val convRepo = ConversationRepository.create(db, attachmentRepository = attachmentRepo)
        val settingsRepo = SettingsRepository(db.settingsDao())
        val ws = workspaceRepo.ensureDefaultWorkspace()
        val profile = EndpointProfile(
            id = "p-1",
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "model-a"
        )
        endpointRepo.saveProfile(profile)
        val oldChat = convRepo.createConversation(ws.id, "Previous Session", profile.id)
        convRepo.addMessage(
            conversationId = oldChat.id,
            role = "user",
            content = "Hello from previous session"
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaAppNavigation(
                    endpointRepository = endpointRepo,
                    workspaceRepository = workspaceRepo,
                    conversationRepository = convRepo,
                    attachmentRepository = attachmentRepo,
                    settingsRepository = settingsRepo,
                    ronovaServerStore = serverStore,
                    generationManager = RonovaGenerationManager(dispatcher = testDispatcher)
                )
            }
        }
        val deadline = System.currentTimeMillis() + 5000L
        while (
            composeTestRule.onAllNodesWithTag("empty_hero_greeting").fetchSemanticsNodes().isEmpty() &&
            System.currentTimeMillis() < deadline
        ) {
            advanceUntilIdle()
            composeTestRule.waitForIdle()
            Thread.sleep(20)
        }

        // Cold start creates a brand-new empty chat and renders the welcome hero instead of old messages
        composeTestRule.onNodeWithTag("empty_hero_greeting").performScrollTo().assertIsDisplayed()
        assertTrue(
            composeTestRule.onAllNodesWithText("Hello from previous session").fetchSemanticsNodes().isEmpty()
        )
        val latestConv = runBlocking { db.conversationDao().getLatestConversation() }
        assertNotNull(latestConv)
        assertTrue(latestConv!!.id != oldChat.id)

        db.close()
    }
}

