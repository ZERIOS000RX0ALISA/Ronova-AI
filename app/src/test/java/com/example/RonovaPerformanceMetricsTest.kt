package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.LayoutDirection
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.AnswerVersion
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProviderType
import com.example.data.model.QuestionVersion
import com.example.data.model.ReasoningMode
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.ronova.MessagePerformanceMetrics
import com.example.domain.ronova.PerformanceMetricsCalculator
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.screens.chat.ChatMessageItem
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaPerformanceMetricsTest {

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
    fun calculator_prefersServerPredictedPerSecondAndFormatsLatinDigitsEvenUnderArabicLocale() {
        val originalLocale = Locale.getDefault()
        try {
            Locale.setDefault(Locale("ar", "SA"))

            val tps = PerformanceMetricsCalculator.computeTokensPerSecond(
                serverPredictedPerSecond = 18.6,
                charCount = 400,
                firstTokenTimeMs = 1000L,
                endTimeMs = 3000L
            )
            assertEquals(18.6, tps!!, 0.001)
            assertEquals("12.4s", PerformanceMetricsCalculator.formatElapsedSeconds(12400L))
            assertEquals("18.6 t/s", PerformanceMetricsCalculator.formatTokensPerSecond(tps))
        } finally {
            Locale.setDefault(originalLocale)
        }
    }

    @Test
    fun calculator_fallsBackToLocalEstimationWhenServerTimingsAbsent() {
        val tps = PerformanceMetricsCalculator.computeTokensPerSecond(
            serverPredictedPerSecond = null,
            charCount = 400, // 400 / 4.0 = 100.0 tokens
            firstTokenTimeMs = 1000L,
            endTimeMs = 6000L // 5.0 seconds -> 20.0 t/s
        )
        assertNotNull(tps)
        assertEquals(20.0, tps!!, 0.001)

        // Single-chunk zero-delta guard: uses streamStartTimeMs instead of dividing by zero
        val singleChunkTps = PerformanceMetricsCalculator.computeTokensPerSecond(
            serverPredictedPerSecond = null,
            charCount = 80, // 20.0 tokens
            firstTokenTimeMs = 5000L,
            endTimeMs = 5000L,
            streamStartTimeMs = 4000L // 1.0 second -> 20.0 t/s
        )
        assertNotNull(singleChunkTps)
        assertEquals(20.0, singleChunkTps!!, 0.001)
    }

    @Test
    fun generationManager_persistsTrailingServerTimingsAcrossStoreReload() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_perf_metrics_test_1", Context.MODE_PRIVATE)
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
                    Buffer().apply {
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"world!\"}}]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n")
                        writeUtf8("data: {\"choices\":[],\"timings\":{\"predicted_per_second\":27.4},\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":24,\"total_tokens\":36}}\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
                .throttleBody(64, 25, TimeUnit.MILLISECONDS)
        )
        server.start()

        try {
            val conv = convRepo.createConversation("ws-1", "Metrics Test", RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID)
            val userMsg = convRepo.createUserMessageWithAttachments(conv.id, "Say hello")
            val qv = userMsg.effectiveQuestionVersions.first()
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "qwen3-8b"
            )
            val adapter = OpenAICompatibleAdapter(profile, client = OkHttpClient(), isRonovaServer = true)

            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = userMsg.id,
                questionVersion = qv,
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Say hello")),
                    model = "qwen3-8b",
                    isRonovaServer = true,
                    reasoningMode = ReasoningMode.OFF
                ),
                adapter = adapter,
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = false
            )

            var waited = 0
            while (waited < 40) {
                val msgs = convRepo.getMessagesList(conv.id)
                val assistant = msgs.firstOrNull { it.role == "assistant" }
                val resolved = assistant?.let {
                    PerformanceMetricsCalculator.resolveForAssistantMessage(
                        store.state.value.messagePerformanceMetrics,
                        it
                    )
                }
                if (assistant != null && resolved?.tokensPerSecond != null && kotlin.math.abs(resolved.tokensPerSecond!! - 27.4) < 0.01) {
                    break
                }
                delay(50)
                waited++
            }

            // Simulate app restart / reopening old chat with a fresh RonovaServerStore instance
            val reloadedStore = RonovaServerStore(prefs)
            val assistantMsg = convRepo.getMessagesList(conv.id).first { it.role == "assistant" }
            val reloadedMetrics = reloadedStore.state.value.let {
                PerformanceMetricsCalculator.resolveForAssistantMessage(it.messagePerformanceMetrics, assistantMsg)
            }
            assertNotNull(reloadedMetrics)
            assertTrue((reloadedMetrics!!.totalDurationMs ?: 0L) > 0L)
            assertEquals(27.4, reloadedMetrics.tokensPerSecond!!, 0.01)
            assertEquals("qwen3-8b", reloadedMetrics.modelName)
            assertEquals("qwen3-8b", assistantMsg.modelName)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun generationManager_computesLocalFallbackWhenTimingsOmitted_andSkipsSafetyOrCancelledStreams() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("ronova_perf_metrics_test_2", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val store = RonovaServerStore(prefs)
        val convRepo = ConversationRepository.create(db)
        val manager = RonovaGenerationManager(dispatcher = Dispatchers.Unconfined)

        val server = MockWebServer()
        // 1) Normal stream without server timings
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"First chunk of response text \"}}]}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"and final chunk of response text.\"},\"finish_reason\":\"stop\"}]}\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
                .throttleBody(40, 40, TimeUnit.MILLISECONDS)
        )
        // 2) Safety block stream
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("event: safety_event\n")
                        writeUtf8("data: {\"action\":\"block\",\"reason\":\"self_harm\",\"title\":\"Support\",\"message\":\"Help is available\",\"can_unlock_with_pin\":false,\"show_support_resources\":true}\n\n")
                    }
                )
        )
        server.start()

        try {
            val conv = convRepo.createConversation("ws-1", "Fallback & Safety", RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID)
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = server.url("/v1").toString().trimEnd('/'),
                selectedModel = "qwen3-8b"
            )
            val adapter = OpenAICompatibleAdapter(profile, client = OkHttpClient(), isRonovaServer = true)

            // 1) Verify local fallback calculation
            val user1 = convRepo.createUserMessageWithAttachments(conv.id, "Explain gravity")
            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = user1.id,
                questionVersion = user1.effectiveQuestionVersions.first(),
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Explain gravity")),
                    model = "qwen3-8b",
                    isRonovaServer = true,
                    reasoningMode = ReasoningMode.OFF
                ),
                adapter = adapter,
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = false
            )

            var waited = 0
            while (waited < 40 && manager.state.value.isGenerating) {
                delay(50)
                waited++
            }
            val assistant1 = convRepo.getMessagesList(conv.id).firstOrNull { it.role == "assistant" }
            assertNotNull(assistant1)
            val fallbackMetrics = PerformanceMetricsCalculator.resolveForAssistantMessage(
                store.state.value.messagePerformanceMetrics,
                assistant1!!
            )
            assertNotNull(fallbackMetrics)
            assertTrue((fallbackMetrics!!.totalDurationMs ?: 0L) > 0L)
            assertTrue((fallbackMetrics.tokensPerSecond ?: 0.0) > 0.0)

            val savedCountAfterFirst = store.state.value.messagePerformanceMetrics.size

            // 2) Safety block must NOT persist any performance metrics
            val user2 = convRepo.createUserMessageWithAttachments(conv.id, "unsafe")
            manager.startGeneration(
                conversationId = conv.id,
                userMessageId = user2.id,
                questionVersion = user2.effectiveQuestionVersions.first(),
                profile = profile,
                request = UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "unsafe")),
                    model = "qwen3-8b",
                    isRonovaServer = true,
                    reasoningMode = ReasoningMode.OFF
                ),
                adapter = adapter,
                conversationRepository = convRepo,
                ronovaServerStore = store,
                acceptReasoningChunks = false
            )
            waited = 0
            while (waited < 40 && manager.state.value.isGenerating) {
                delay(50)
                waited++
            }
            assertNotNull(manager.state.value.activeSafetyEvent)
            assertEquals(savedCountAfterFirst, store.state.value.messagePerformanceMetrics.size)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun chatMessageItem_rendersMetricsWhenPresent_hidesWhenNullOrNonCompleted_andPreservesLtrInRtl() {
        val completedWithMetrics = Message(
            id = "msg-ok",
            conversationId = "conv-1",
            role = "assistant",
            content = "Here is a concise explanation.",
            generationStatus = MessageGenerationStatus.COMPLETED,
            modelName = "Qwen3-8B",
            answerHistory = listOf(
                AnswerVersion(
                    answerId = "msg-ok_av_0",
                    questionVersionId = "q-1",
                    content = "Here is a concise explanation.",
                    modelName = "Qwen3-8B"
                )
            )
        )
        val olderWithoutMetrics = Message(
            id = "msg-legacy",
            conversationId = "conv-1",
            role = "assistant",
            content = "Older archived answer.",
            generationStatus = MessageGenerationStatus.COMPLETED
        )
        val cancelledMsg = Message(
            id = "msg-cancelled",
            conversationId = "conv-1",
            role = "assistant",
            content = "Partial cancelled text",
            generationStatus = MessageGenerationStatus.CANCELLED
        )
        val failedMsg = Message(
            id = "msg-failed",
            conversationId = "conv-1",
            role = "assistant",
            content = "Partial failed text",
            generationStatus = MessageGenerationStatus.FAILED
        )

        val metricsOk = MessagePerformanceMetrics(
            totalDurationMs = 12400L,
            tokensPerSecond = 18.6,
            modelName = "Qwen3-8B"
        )

        composeTestRule.setContent {
            RonovaTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Column {
                        ChatMessageItem(
                            message = completedWithMetrics,
                            performanceMetrics = metricsOk
                        )
                        ChatMessageItem(
                            message = olderWithoutMetrics,
                            performanceMetrics = null
                        )
                        ChatMessageItem(
                            message = cancelledMsg,
                            performanceMetrics = metricsOk
                        )
                        ChatMessageItem(
                            message = failedMsg,
                            performanceMetrics = metricsOk
                        )
                    }
                }
            }
        }

        // Completed message with metrics renders model name, elapsed duration, and generation speed in Latin digits
        composeTestRule.onNodeWithTag("assistant_message_model_msg-ok").assertIsDisplayed()
        composeTestRule.onNodeWithText("Qwen3-8B").assertIsDisplayed()
        composeTestRule.onNodeWithTag("assistant_message_duration_msg-ok").assertIsDisplayed()
        composeTestRule.onNodeWithText("12.4s").assertIsDisplayed()
        composeTestRule.onNodeWithTag("assistant_message_tps_msg-ok").assertIsDisplayed()
        composeTestRule.onNodeWithText("18.6 t/s").assertIsDisplayed()

        // Older message without metrics hides duration and t/s
        composeTestRule.onNodeWithTag("assistant_message_duration_msg-legacy").assertDoesNotExist()
        composeTestRule.onNodeWithTag("assistant_message_tps_msg-legacy").assertDoesNotExist()

        // Cancelled & failed messages hide metrics even if passed
        composeTestRule.onNodeWithTag("assistant_message_duration_msg-cancelled").assertDoesNotExist()
        composeTestRule.onNodeWithTag("assistant_message_tps_msg-cancelled").assertDoesNotExist()
        composeTestRule.onNodeWithTag("assistant_message_duration_msg-failed").assertDoesNotExist()
        composeTestRule.onNodeWithTag("assistant_message_tps_msg-failed").assertDoesNotExist()
    }
}
