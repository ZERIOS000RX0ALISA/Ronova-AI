package com.example

import android.content.Context
import android.os.Looper
import java.util.concurrent.TimeUnit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Attachment
import com.example.data.model.ConnectionStatus
import com.example.data.model.EndpointProfile
import com.example.data.model.ModelInfo
import com.example.data.model.ProviderType
import com.example.data.model.StreamChunk
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedChatResponse
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.domain.adapter.ModelAdapter
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.queue.PromptQueueStore
import com.example.domain.queue.QueuedPromptItem
import com.example.ui.components.PromptQueueManagementSheet
import com.example.ui.screens.chat.ChatInputBar
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.theme.RonovaTheme
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PromptQueueFeatureTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var convRepo: ConversationRepository
    private lateinit var endpointRepo: EndpointRepository
    private lateinit var profile: EndpointProfile

    private class ControllableAdapter(
        override val endpointProfile: EndpointProfile,
        private val script: suspend (callIndex: Int, request: UnifiedChatRequest, emit: suspend (StreamChunk) -> Unit) -> Unit
    ) : ModelAdapter {
        override val id: String = "controllable-test-adapter"
        val capturedRequests = mutableListOf<UnifiedChatRequest>()
        var callCounter = 0

        override suspend fun listModels(): Result<List<ModelInfo>> = Result.success(emptyList())
        override suspend fun testConnection(): Result<ConnectionStatus> =
            Result.success(ConnectionStatus(isSuccessful = true, latencyMs = 1L, message = "OK"))
        override suspend fun sendMessage(request: UnifiedChatRequest): Result<UnifiedChatResponse> =
            Result.failure(UnsupportedOperationException("Use streamMessage"))
        override fun supportsVision(): Boolean = true
        override fun supportsTools(): Boolean = true
        override fun supportsThinking(): Boolean = true
        override fun supportsStreaming(): Boolean = true

        override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> = flow {
            val idx = callCounter++
            capturedRequests.add(request)
            script(idx, request) { chunk -> emit(chunk) }
        }

        override fun cancel() = Unit
    }

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        convRepo = ConversationRepository.create(db)
        endpointRepo = EndpointRepository(db.endpointProfileDao())
        profile = EndpointProfile(
            id = "queue-test-profile",
            name = "Ronova Queue Test",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "qwen3"
        )
        endpointRepo.saveProfile(profile)
    }

    private val viewModelStore = ViewModelStore()

    @Suppress("UNCHECKED_CAST")
    private fun <T : ViewModel> registerVm(key: String, factory: () -> T): T {
        return ViewModelProvider(
            viewModelStore,
            object : ViewModelProvider.Factory {
                override fun <V : ViewModel> create(modelClass: Class<V>): V = factory() as V
            }
        )[key, ChatViewModel::class.java] as T
    }

    @After
    fun tearDown() {
        viewModelStore.clear()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(80)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        db.close()
    }

    private suspend fun pumpLooper(cycles: Int = 5) {
        repeat(cycles) {
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(20, TimeUnit.MILLISECONDS)
            delay(15)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private suspend fun awaitCondition(
        label: String = "condition",
        maxWaitMs: Long = 2_000L,
        status: () -> String = { "" },
        predicate: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            pumpLooper(1)
        }
        val extra = status().takeIf { it.isNotBlank() }?.let { " [$it]" } ?: ""
        assertTrue("Condition [$label]$extra was not met within ${maxWaitMs}ms", predicate())
    }

    @Test
    fun queueBehavior_whileGenerating_enqueuesChatScoped_andAutoDispatchesAfterSuccess() = runBlocking {
        val convA = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Chat A",
            profileId = profile.id
        )
        val convB = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Chat B",
            profileId = profile.id
        )
        val firstRelease = CompletableDeferred<Unit>()
        val adapter = ControllableAdapter(profile) { idx, _, emit ->
            if (idx == 0) {
                emit(StreamChunk(text = "First partial "))
                firstRelease.await()
                emit(StreamChunk(text = "done.", isFinished = true))
            } else {
                emit(StreamChunk(text = "Second reply complete.", isFinished = true))
            }
        }

        val queueStore = PromptQueueStore()
        val generationManager = RonovaGenerationManager(appContext = context)
        val vmA = registerVm("vmA") {
            ChatViewModel(
                conversationId = convA.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { adapter },
                generationManager = generationManager,
                promptQueueStore = queueStore,
                queueAutoDispatchDelayMs = 40L,
                appContext = context
            )
        }
        val vmB = registerVm("vmB") {
            ChatViewModel(
                conversationId = convB.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { adapter },
                generationManager = generationManager,
                promptQueueStore = queueStore,
                queueAutoDispatchDelayMs = 40L,
                appContext = context
            )
        }

        awaitCondition("profiles loaded") { vmA.uiState.value.currentProfile != null && vmB.uiState.value.currentProfile != null }

        vmA.updateInputText("First prompt")
        vmA.sendMessage()
        awaitCondition("first stream generating") { vmA.uiState.value.isGenerating && adapter.capturedRequests.size == 1 }

        // Submit follow-up with text attachment while first stream is still running
        val textAtt = Attachment(
            name = "snippet.txt",
            mimeType = "text/plain",
            sizeBytes = 12L,
            extractedText = "queue payload",
            isImage = false
        )
        vmA.addAttachment(textAtt)
        vmA.updateInputText("Follow-up prompt")
        vmA.sendMessage()
        pumpLooper(2)

        // Active stream stays intact, queued in Chat A only, composer cleared
        assertTrue(vmA.uiState.value.isGenerating)
        assertEquals(1, adapter.capturedRequests.size)
        assertEquals("", vmA.uiState.value.inputText)
        assertTrue(vmA.uiState.value.attachments.isEmpty())
        assertEquals(1, vmA.uiState.value.queuedPrompts.size)
        assertEquals("Follow-up prompt", vmA.uiState.value.queuedPrompts.first().text)
        assertEquals(1, vmA.uiState.value.queuedPrompts.first().attachments.size)
        assertTrue("Queue must remain scoped per chat", vmB.uiState.value.queuedPrompts.isEmpty())

        // Release first stream -> settle delay -> auto-dispatches queued prompt
        firstRelease.complete(Unit)
        awaitCondition(
            label = "second stream dispatched",
            status = { "reqs=${adapter.capturedRequests.size}, gen=${vmA.uiState.value.isGenerating}, queue=${vmA.uiState.value.queuedPrompts.size}" }
        ) {
            adapter.capturedRequests.size == 2 && !vmA.uiState.value.isGenerating
        }
        awaitCondition("queue empty after dispatch") { vmA.uiState.value.queuedPrompts.isEmpty() }

        val secondReq = adapter.capturedRequests[1]
        val secondReqUserMsg = secondReq.messages.last()
        assertTrue(secondReqUserMsg.content.contains("Follow-up prompt"))
        assertTrue(
            secondReqUserMsg.attachments.any {
                it.name == "snippet.txt" && it.extractedText == "queue payload"
            }
        )
        assertTrue(
            secondReq.attachments.any {
                it.name == "snippet.txt" && it.extractedText == "queue payload"
            }
        )

        val messages = convRepo.getMessagesList(convA.id)
        val assistantContents = messages.filter { it.role == "assistant" }.map { it.content }
        assertTrue(assistantContents.any { it.contains("First partial done.") })
        assertTrue(assistantContents.any { it.contains("Second reply complete.") })
    }

    @Test
    fun autoDispatch_skipsWhenUserNavigatesAwayFromChat() = runBlocking {
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Away Check",
            profileId = profile.id
        )
        val firstRelease = CompletableDeferred<Unit>()
        val adapter = ControllableAdapter(profile) { idx, _, emit ->
            if (idx == 0) {
                firstRelease.await()
                emit(StreamChunk(text = "First done.", isFinished = true))
            } else {
                emit(StreamChunk(text = "Should not run.", isFinished = true))
            }
        }

        val queueStore = PromptQueueStore()
        val vm = registerVm("vm_away") {
            ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { adapter },
                generationManager = RonovaGenerationManager(appContext = context),
                promptQueueStore = queueStore,
                queueAutoDispatchDelayMs = 30L,
                appContext = context
            )
        }
        awaitCondition { vm.uiState.value.currentProfile != null }

        vm.updateInputText("First")
        vm.sendMessage()
        awaitCondition { vm.uiState.value.isGenerating }

        vm.updateInputText("Queued while leaving")
        vm.sendMessage()
        assertEquals(1, vm.uiState.value.queuedPrompts.size)

        // Simulate navigating away from this chat screen before completion
        vm.setScreenActive(false)
        firstRelease.complete(Unit)
        awaitCondition { !vm.uiState.value.isGenerating }
        delay(80)
        pumpLooper(4)

        assertEquals(1, adapter.capturedRequests.size)
        assertEquals(1, vm.uiState.value.queuedPrompts.size)
    }

    @Test
    fun errorAndManualCancel_pauseQueue_andResumeDispatchesRemaining() = runBlocking {
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Pause On Failure",
            profileId = profile.id
        )
        val firstGate = CompletableDeferred<Unit>()
        val cancelGate = CompletableDeferred<Unit>()
        val adapter = ControllableAdapter(profile) { idx, _, emit ->
            when (idx) {
                0 -> {
                    firstGate.await()
                    throw IOException("Server disconnected")
                }
                1 -> {
                    emit(StreamChunk(text = "Second recovered.", isFinished = true))
                }
                else -> {
                    cancelGate.await()
                    emit(StreamChunk(text = "Third finished.", isFinished = true))
                }
            }
        }

        val queueStore = PromptQueueStore()
        val vm = registerVm("vm_pause") {
            ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { adapter },
                generationManager = RonovaGenerationManager(appContext = context),
                promptQueueStore = queueStore,
                queueAutoDispatchDelayMs = 30L,
                appContext = context
            )
        }
        awaitCondition("pause test profile loaded") { vm.uiState.value.currentProfile != null }

        vm.updateInputText("Fail first")
        vm.sendMessage()
        awaitCondition("pause test 1st generating") { vm.uiState.value.isGenerating }

        vm.updateInputText("Queued second")
        vm.sendMessage()
        vm.updateInputText("Queued third")
        vm.sendMessage()
        assertEquals(2, vm.uiState.value.queuedPrompts.size)

        // Failure on stream 1 pauses the queue instead of blindly dispatching
        firstGate.complete(Unit)
        awaitCondition("paused on error") { !vm.uiState.value.isGenerating && vm.uiState.value.isQueuePaused }
        delay(60)
        pumpLooper(3)

        assertEquals(1, adapter.capturedRequests.size)
        assertTrue(vm.uiState.value.isQueuePaused)
        assertEquals(2, vm.uiState.value.queuedPrompts.size)

        // Resume executes second and begins third; user cancels third -> remaining or cancel pause check
        vm.resumePromptQueue()
        awaitCondition(
            label = "resumed 3rd generating",
            status = { "reqs=${adapter.capturedRequests.size}, gen=${vm.uiState.value.isGenerating}, paused=${vm.uiState.value.isQueuePaused}, err=${vm.uiState.value.errorMessage}" }
        ) {
            adapter.capturedRequests.size == 3 && vm.uiState.value.isGenerating
        }
        assertFalse(vm.uiState.value.isQueuePaused)

        // Queue one more item while 3rd is running, then manually cancel 3rd
        vm.updateInputText("Queued fourth")
        vm.sendMessage()
        assertEquals(1, vm.uiState.value.queuedPrompts.size)

        vm.cancelGeneration()
        awaitCondition("paused on manual cancel") { !vm.uiState.value.isGenerating && vm.uiState.value.isQueuePaused }
        delay(60)
        pumpLooper(3)
        assertEquals(3, adapter.capturedRequests.size)
        assertTrue(vm.uiState.value.isQueuePaused)
        assertEquals(1, vm.uiState.value.queuedPrompts.size)
    }

    @Test
    fun queueManagement_moveUpEditRemoveAndClear_behaveAsExpected() = runBlocking {
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Manage Queue",
            profileId = profile.id
        )
        val release = CompletableDeferred<Unit>()
        val adapter = ControllableAdapter(profile) { _, _, emit ->
            release.await()
            emit(StreamChunk(text = "Done", isFinished = true))
        }
        val vm = registerVm("vm_manage") {
            ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { adapter },
                generationManager = RonovaGenerationManager(appContext = context),
                promptQueueStore = PromptQueueStore(),
                appContext = context
            )
        }
        awaitCondition { vm.uiState.value.currentProfile != null }

        vm.updateInputText("Active turn")
        vm.sendMessage()
        awaitCondition { vm.uiState.value.isGenerating }

        vm.updateInputText("Item One")
        vm.sendMessage()
        vm.updateInputText("Item Two")
        vm.sendMessage()
        vm.updateInputText("Item Three")
        vm.sendMessage()

        val initialIds = vm.uiState.value.queuedPrompts.map { it.id }
        assertEquals(listOf("Item One", "Item Two", "Item Three"), vm.uiState.value.queuedPrompts.map { it.text })

        vm.moveQueuedPromptUp(initialIds[2])
        assertEquals(listOf("Item One", "Item Three", "Item Two"), vm.uiState.value.queuedPrompts.map { it.text })

        vm.editQueuedPrompt(initialIds[2])
        assertEquals("Item Three", vm.uiState.value.inputText)
        assertEquals(listOf("Item One", "Item Two"), vm.uiState.value.queuedPrompts.map { it.text })

        vm.removeQueuedPrompt(initialIds[0])
        assertEquals(listOf("Item Two"), vm.uiState.value.queuedPrompts.map { it.text })

        vm.clearPromptQueue()
        assertTrue(vm.uiState.value.queuedPrompts.isEmpty())

        release.complete(Unit)
        awaitCondition { !vm.uiState.value.isGenerating }
    }

    @Test
    fun composeUi_queueBarInputControlsAndManagementSheet_workCorrectly() {
        val convId = "ui-test-conv"
        var queuedPrompts by mutableStateOf(emptyList<QueuedPromptItem>())
        var isPaused by mutableStateOf(false)
        var isGenerating by mutableStateOf(true)
        var inputText by mutableStateOf("Queued follow-up")
        var isSheetOpen by mutableStateOf(false)
        var sendClicks = 0
        var cancelClicks = 0
        var resumeClicks = 0
        var clearClicks = 0
        var movedUpId: String? = null
        var editedId: String? = null
        var removedId: String? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ChatInputBar(
                    inputText = inputText,
                    attachments = emptyList(),
                    pasteNotice = null,
                    onInputChanged = { inputText = it },
                    onSend = { sendClicks++ },
                    onCancel = { cancelClicks++ },
                    onAttachClick = {},
                    onRemoveAttachment = {},
                    onDismissPasteNotice = {},
                    isGenerating = isGenerating,
                    queuedPrompts = queuedPrompts,
                    isQueuePaused = isPaused,
                    onOpenQueueSheet = { isSheetOpen = true },
                    onResumeQueue = { resumeClicks++ },
                    onClearQueue = { clearClicks++ }
                )

                if (isSheetOpen && queuedPrompts.isNotEmpty()) {
                    PromptQueueManagementSheet(
                        items = queuedPrompts,
                        isPaused = isPaused,
                        pauseReason = "Connection lost",
                        onMoveUp = { movedUpId = it },
                        onEdit = { editedId = it },
                        onRemove = { removedId = it },
                        onResume = { resumeClicks++ },
                        onClearAll = { clearClicks++ },
                        onDismiss = { isSheetOpen = false }
                    )
                }
            }
        }

        // Empty queue renders nothing
        assertEquals(0, composeTestRule.onAllNodesWithTag("prompt_queue_bar").fetchSemanticsNodes().size)

        // While generating with draft text: Queue submit + Stop + enabled Attach all visible
        composeTestRule.onNodeWithTag("attach_file_button").assertIsDisplayed().assertIsEnabled()
        composeTestRule.onNodeWithTag("queue_prompt_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("cancel_generation_button").assertIsDisplayed().performClick()
        assertEquals(1, sendClicks)
        assertEquals(1, cancelClicks)

        // Populate 2 queued items -> Queue bar renders cleanly and opens management sheet
        val item1 = QueuedPromptItem(id = "q1", conversationId = convId, text = "First queued item")
        val item2 = QueuedPromptItem(id = "q2", conversationId = convId, text = "Second queued item")
        composeTestRule.runOnUiThread {
            queuedPrompts = listOf(item1, item2)
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("prompt_queue_bar").assertIsDisplayed()
        composeTestRule.onNodeWithText("Queue: 2 pending").assertIsDisplayed()
        composeTestRule.onNodeWithTag("prompt_queue_bar").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("prompt_queue_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("queue_item_move_up_1").performClick()
        assertEquals("q2", movedUpId)
        composeTestRule.onNodeWithTag("queue_item_delete_0").performClick()
        assertEquals("q1", removedId)
        composeTestRule.onNodeWithTag("queue_item_edit_0").performClick()
        composeTestRule.waitForIdle()
        assertEquals("q1", editedId)

        // Paused bar exposes Resume & Clear directly
        composeTestRule.runOnUiThread {
            isSheetOpen = false
            isGenerating = false
            isPaused = true
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Paused (2)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("prompt_queue_resume_button").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("prompt_queue_clear_button").assertIsDisplayed().performClick()
        assertEquals(1, resumeClicks)
        assertEquals(1, clearClicks)
    }
}
