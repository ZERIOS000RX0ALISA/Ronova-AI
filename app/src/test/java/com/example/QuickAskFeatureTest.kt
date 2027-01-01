package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.ConnectionStatus
import com.example.data.model.EndpointProfile
import com.example.data.model.ModelInfo
import com.example.data.model.StreamChunk
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedChatResponse
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.adapter.ModelAdapter
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.screens.chat.RonovaSessionModelState
import com.example.ui.theme.RonovaTheme
import com.example.widget.QuickAskScreen
import com.example.widget.QuickAskViewModel
import com.example.widget.RonovaWidgetContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

private class FakeStreamingAdapter(
    override val endpointProfile: EndpointProfile,
    private val chunkSequences: List<List<StreamChunk>>
) : ModelAdapter {
    override val id: String = "fake-streaming"
    val capturedRequests = mutableListOf<UnifiedChatRequest>()
    val cancelled = AtomicBoolean(false)
    private val callIndex = AtomicInteger(0)

    override suspend fun listModels(): Result<List<ModelInfo>> = Result.success(emptyList())
    override suspend fun testConnection(): Result<ConnectionStatus> =
        Result.success(ConnectionStatus(isSuccessful = true, latencyMs = 10L, message = "OK"))
    override suspend fun sendMessage(request: UnifiedChatRequest): Result<UnifiedChatResponse> =
        Result.failure(UnsupportedOperationException())

    override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> {
        capturedRequests.add(request)
        val idx = callIndex.getAndIncrement().coerceAtMost(chunkSequences.lastIndex)
        val chunks = chunkSequences[idx]
        return flow {
            chunks.forEach { emit(it) }
        }
    }

    override fun supportsVision(): Boolean = true
    override fun supportsTools(): Boolean = true
    override fun supportsThinking(): Boolean = true
    override fun supportsStreaming(): Boolean = true
    override fun cancel() {
        cancelled.set(true)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class QuickAskFeatureTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var serverStore: RonovaServerStore
    private lateinit var endpointRepo: EndpointRepository
    private lateinit var workspaceRepo: WorkspaceRepository
    private lateinit var conversationRepo: ConversationRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val prefs = context.getSharedPreferences("quick_ask_test_server_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        serverStore = RonovaServerStore(prefs)
        serverStore.saveConnection(
            serverBaseUrl = "http://127.0.0.1:8080",
            isConnected = true,
            catalog = null
        )

        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        endpointRepo = EndpointRepository(db.endpointProfileDao())
        workspaceRepo = WorkspaceRepository(db.workspaceDao())
        conversationRepo = ConversationRepository.create(db)
    }

    @After
    fun tearDown() {
        Thread.sleep(80)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    @Test
    fun `contract consumes autoStartVoice and openConversationId extras once`() {
        val voiceIntent = RonovaWidgetContract.createQuickAskIntent(context, autoStartVoice = true)
        assertTrue(RonovaWidgetContract.extractAutoStartVoice(voiceIntent))
        assertTrue(RonovaWidgetContract.consumeAutoStartVoice(voiceIntent))
        assertFalse(RonovaWidgetContract.extractAutoStartVoice(voiceIntent))

        val openIntent = RonovaWidgetContract.createOpenConversationIntent(context, "conv-123")
        assertEquals("conv-123", RonovaWidgetContract.extractOpenConversationId(openIntent))
        assertEquals("conv-123", RonovaWidgetContract.consumeOpenConversationId(openIntent))
        assertNull(RonovaWidgetContract.extractOpenConversationId(openIntent))
    }

    @Test
    fun `quick ask streams multi-turn replies and lazily persists without duplicates on continue`() = runBlocking {
        var fakeAdapterRef: FakeStreamingAdapter? = null
        val vm = QuickAskViewModel(
            ronovaServerStore = serverStore,
            endpointRepository = endpointRepo,
            conversationRepository = conversationRepo,
            workspaceRepository = workspaceRepo,
            sessionModelState = RonovaSessionModelState(),
            adapterFactory = { profile ->
                fakeAdapterRef ?: FakeStreamingAdapter(
                    endpointProfile = profile,
                    chunkSequences = listOf(
                        listOf(
                            StreamChunk(text = "Hello "),
                            StreamChunk(text = "world!", isFinished = true)
                        ),
                        listOf(
                            StreamChunk(text = "مرحبا "),
                            StreamChunk(text = "بك!", isFinished = true)
                        )
                    )
                ).also { fakeAdapterRef = it }
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        // First prompt
        vm.updateInputText("Say hi")
        vm.submitPrompt()
        awaitCondition { !vm.uiState.value.isStreaming }

        assertEquals(2, vm.uiState.value.turns.size)
        assertEquals("Hello world!", vm.uiState.value.latestAssistantTurn?.content)
        assertFalse(vm.uiState.value.isStreaming)
        // Not persisted yet before Continue in App
        assertNull(vm.uiState.value.persistedConversationId)

        // Follow-up prompt in same card includes previous turn in outgoing history
        vm.updateInputText("Now reply in Arabic")
        vm.submitPrompt()
        awaitCondition { !vm.uiState.value.isStreaming && vm.uiState.value.turns.size == 4 }

        assertEquals(4, vm.uiState.value.turns.size)
        assertEquals("مرحبا بك!", vm.uiState.value.latestAssistantTurn?.content)
        val secondReq = fakeAdapterRef!!.capturedRequests[1]
        assertTrue(secondReq.messages.any { it.role == "user" && it.content == "Say hi" })
        assertTrue(secondReq.messages.any { it.role == "assistant" && it.content == "Hello world!" })

        // Continue in App persists all 4 turns exactly once
        var handedOffConvId: String? = null
        vm.persistAndContinueInApp { convId -> handedOffConvId = convId }
        awaitCondition { handedOffConvId != null }

        assertNotNull(handedOffConvId)
        val savedMessages = conversationRepo.getMessagesList(handedOffConvId!!)
        assertEquals(4, savedMessages.size)
        assertEquals("Say hi", savedMessages[0].content)
        assertEquals("Hello world!", savedMessages[1].content)
        assertEquals("Now reply in Arabic", savedMessages[2].content)
        assertEquals("مرحبا بك!", savedMessages[3].content)

        // Calling Continue in App again reuses same conversation without duplicating messages
        var secondHandoffDone = false
        vm.persistAndContinueInApp { secondHandoffDone = true }
        awaitCondition { secondHandoffDone }
        assertEquals(4, conversationRepo.getMessagesList(handedOffConvId!!).size)
    }

    @Test
    fun `quick ask screen renders streamed reply, action buttons, and dismisses cleanly`() {
        val vm = QuickAskViewModel(
            ronovaServerStore = serverStore,
            endpointRepository = endpointRepo,
            conversationRepository = conversationRepo,
            workspaceRepository = workspaceRepo,
            sessionModelState = RonovaSessionModelState(),
            adapterFactory = { profile ->
                FakeStreamingAdapter(
                    endpointProfile = profile,
                    chunkSequences = listOf(
                        listOf(
                            StreamChunk(text = "Answer: 42"),
                            StreamChunk(isFinished = true)
                        )
                    )
                )
            },
            ioDispatcher = Dispatchers.Unconfined
        )

        var dismissed = false
        var continuedId: String? = null

        composeRule.setContent {
            RonovaTheme(darkTheme = true) {
                QuickAskScreen(
                    viewModel = vm,
                    autoStartVoice = false,
                    focusRequestNonce = 1,
                    onDismiss = { dismissed = true },
                    onContinueToConversation = { id -> continuedId = id }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_ask_card").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_ask_input_field").performTextInput("What is the answer?")
        composeRule.onNodeWithTag("quick_ask_send_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            !vm.uiState.value.isStreaming && vm.uiState.value.latestAssistantTurn?.content == "Answer: 42"
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Answer: 42").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_ask_copy_button").assertIsDisplayed()
        composeRule.onNodeWithTag("quick_ask_continue_button").assertIsDisplayed()

        composeRule.onNodeWithTag("quick_ask_copy_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Copied").assertIsDisplayed()

        composeRule.onNodeWithTag("quick_ask_close_button").performClick()
        composeRule.waitForIdle()
        assertTrue(dismissed)
        assertNull(continuedId)
    }

    private fun awaitCondition(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(15)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not met within ${timeoutMs}ms", condition())
    }
}
