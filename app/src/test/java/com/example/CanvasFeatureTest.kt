package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.ConnectionStatus
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ModelInfo
import com.example.data.model.ProviderType
import com.example.data.model.StreamChunk
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedChatResponse
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.domain.adapter.ModelAdapter
import com.example.domain.canvas.CanvasArtifact
import com.example.domain.canvas.CanvasArtifactDetector
import com.example.domain.canvas.CanvasArtifactKind
import com.example.domain.canvas.CanvasArtifactLanguageHelper
import com.example.domain.canvas.CanvasDraftState
import com.example.domain.canvas.CanvasDraftStore
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.queue.PromptQueueStore
import com.example.ui.components.CanvasArtifactModal
import com.example.ui.renderer.MessageParser
import com.example.ui.screens.chat.ChatMessageItem
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CanvasFeatureTest {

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
        override val id: String = "canvas-test-adapter"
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

    @Before
    fun setUp() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        convRepo = ConversationRepository.create(db)
        endpointRepo = EndpointRepository(db.endpointProfileDao())
        profile = EndpointProfile(
            id = "canvas-test-profile",
            name = "Ronova Canvas Test",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "qwen3"
        )
        endpointRepo.saveProfile(profile)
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
        label: String,
        timeoutMs: Long = 5_000L,
        predicate: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (predicate()) return
            pumpLooper(1)
        }
        assertTrue("Timed out waiting for: $label", predicate())
    }

    @Test
    fun artifactDetector_distinguishesShortReplies_codeBlocks_andLongDocuments() {
        val shortText = "Sure! Here is a quick answer:\n```kotlin\nprintln(\"hi\")\n```"
        val shortBlocks = MessageParser.parse(shortText)
        assertFalse(CanvasArtifactDetector.shouldOfferCanvas(shortText, shortBlocks))
        assertNull(CanvasArtifactDetector.extractPrimaryArtifact("m1", 0, shortText, shortBlocks))

        val rustCode = (1..10).joinToString("\n") { idx -> "    let x$idx = $idx * 2;" }
        val codeMessage = "Here is the Rust implementation:\n```rust\nfn main() {\n$rustCode\n}\n```"
        val codeBlocks = MessageParser.parse(codeMessage)
        val codeArtifact = CanvasArtifactDetector.extractPrimaryArtifact("m2", 0, codeMessage, codeBlocks)
        assertNotNull(codeArtifact)
        assertEquals(CanvasArtifactKind.CODE, codeArtifact!!.kind)
        assertEquals("Rust", codeArtifact.languageBadge)
        val (rsFile, _) = CanvasArtifactLanguageHelper.suggestFileNameAndMime(
            title = codeArtifact.title,
            kind = codeArtifact.kind,
            languageTag = codeArtifact.languageTag
        )
        assertEquals("Rust.rs", rsFile)

        val longDoc = buildString {
            appendLine("# Architecture Overview")
            appendLine()
            appendLine("## Core Pipeline")
            appendLine("This document explains the end-to-end streaming and tool pipeline in detail across multiple components and persistence layers.")
            appendLine()
            appendLine("## Checklist")
            appendLine("- [x] Stream chunks incrementally")
            appendLine("- [ ] Persist artifacts safely")
            appendLine()
            appendLine("Additional detailed notes covering memory scoping, offline storage, performance tuning, and responsive rendering across mobile devices.")
        }
        val docBlocks = MessageParser.parse(longDoc)
        val docArtifact = CanvasArtifactDetector.extractPrimaryArtifact("m3", 0, longDoc, docBlocks)
        assertNotNull(docArtifact)
        assertEquals(CanvasArtifactKind.MARKDOWN, docArtifact!!.kind)
        assertEquals("Architecture Overview", docArtifact.title)
        assertEquals("Markdown / Document", docArtifact.languageBadge)
    }

    @Test
    fun draftPreservation_andRefinementLoop_respectSessionAndQueue() = runBlocking {
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Canvas Flow",
            profileId = profile.id
        )
        val firstRelease = CompletableDeferred<Unit>()
        val adapter = ControllableAdapter(profile) { idx, _, emit ->
            if (idx == 0) {
                firstRelease.await()
                emit(StreamChunk(text = "Active stream finished.", isFinished = true))
            } else {
                emit(StreamChunk(text = "Refinement applied.", isFinished = true))
            }
        }
        val draftStore = CanvasDraftStore()
        val queueStore = PromptQueueStore()
        val genManager = RonovaGenerationManager()

        val vm = registerVm("canvas_vm") {
            ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { adapter },
                generationManager = genManager,
                promptQueueStore = queueStore,
                queueAutoDispatchDelayMs = 20L,
                canvasDraftStore = draftStore
            )
        }
        vm.setScreenActive(true)
        awaitCondition("profile loaded") { vm.uiState.value.currentProfile != null }

        val artifact = CanvasArtifact(
            artifactKey = "msg:a1:ans:0:code:0",
            messageId = "a1",
            answerIndex = 0,
            kind = CanvasArtifactKind.CODE,
            languageTag = "python",
            title = "Python",
            originalContent = "def greet():\n    return 'hello'"
        )

        // Open, edit, close, reopen -> edits preserved in active session
        vm.openCanvasArtifact(artifact)
        vm.updateActiveCanvasDraft(title = "greeter.py", content = "def greet(name):\n    return f'hello {name}'")
        pumpLooper(2)
        val editedDraft = vm.uiState.value.canvasDraftsByArtifactKey[artifact.artifactKey]
        assertNotNull(editedDraft)
        assertTrue(editedDraft!!.isDirty)
        assertEquals("greeter.py", editedDraft.title)

        vm.closeCanvasArtifact()
        assertNull(vm.uiState.value.activeCanvasArtifact)

        vm.openCanvasArtifact(artifact)
        val reopenedDraft = vm.uiState.value.canvasDraftsByArtifactKey[artifact.artifactKey]
        assertEquals("def greet(name):\n    return f'hello {name}'", reopenedDraft?.content)
        assertTrue(reopenedDraft?.isDirty == true)

        // Start a normal chat stream, then submit Canvas refinement while busy -> queued cleanly!
        vm.updateInputText("Start initial task")
        vm.sendMessage()
        awaitCondition("first stream running") {
            vm.uiState.value.isGenerating && adapter.capturedRequests.size == 1
        }

        vm.submitCanvasRefinement(
            instruction = "Add type hints",
            currentTitle = "greeter.py",
            currentContent = "def greet(name):\n    return f'hello {name}'"
        )
        pumpLooper(2)

        assertNull("Canvas must close on refinement submit", vm.uiState.value.activeCanvasArtifact)
        assertEquals(1, vm.uiState.value.queuedPrompts.size)
        assertEquals("Add type hints", vm.uiState.value.queuedPrompts.first().text)
        assertEquals("greeter.py", vm.uiState.value.queuedPrompts.first().attachments.first().name)

        // Release first stream -> queued refinement dispatches automatically with edited Canvas content
        firstRelease.complete(Unit)
        awaitCondition("queued refinement dispatched") {
            adapter.capturedRequests.size == 2 && !vm.uiState.value.isGenerating
        }

        val secondReqUserMsg = adapter.capturedRequests[1].messages.last()
        assertEquals("Add type hints", secondReqUserMsg.content)
        assertTrue(
            secondReqUserMsg.attachments.any {
                it.name == "greeter.py" && it.extractedText == "def greet(name):\n    return f'hello {name}'"
            }
        )
    }

    @Test
    fun composeUi_entryPointsAndCanvasModal_previewEditAndRefinementWork() {
        val shortMsg = Message(
            id = "short_1",
            conversationId = "conv_ui",
            role = "assistant",
            content = "All done!",
            generationStatus = MessageGenerationStatus.COMPLETED
        )
        val rustBody = (1..10).joinToString("\n") { i -> "    println!(\"line $i\");" }
        val longCodeMsg = Message(
            id = "code_1",
            conversationId = "conv_ui",
            role = "assistant",
            content = "```rust\nfn main() {\n$rustBody\n}\n```",
            generationStatus = MessageGenerationStatus.COMPLETED
        )

        var openedArtifact by mutableStateOf<CanvasArtifact?>(null)
        val draftStore = CanvasDraftStore()
        var submittedInstruction by mutableStateOf<String?>(null)
        var submittedContent by mutableStateOf<String?>(null)

        composeTestRule.setContent {
            RonovaTheme {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    ChatMessageItem(
                        message = shortMsg,
                        onOpenInCanvas = { openedArtifact = it }
                    )
                    ChatMessageItem(
                        message = longCodeMsg,
                        onOpenInCanvas = { openedArtifact = it }
                    )
                }
                openedArtifact?.let { artifact ->
                    val allDrafts by draftStore.drafts.collectAsState()
                    val draft = allDrafts["conv_ui::${artifact.artifactKey}"]
                        ?: CanvasDraftState(
                            title = artifact.title,
                            content = artifact.originalContent,
                            isDirty = false
                        )
                    CanvasArtifactModal(
                        artifact = artifact,
                        draftState = draft,
                        onDraftChange = { title, content ->
                            draftStore.updateDraft("conv_ui", artifact, title, content)
                        },
                        onResetDraft = {
                            draftStore.resetDraft("conv_ui", artifact.artifactKey)
                        },
                        onSubmitRefinement = { instruction, _, content ->
                            submittedInstruction = instruction
                            submittedContent = content
                            openedArtifact = null
                        },
                        onDismiss = { openedArtifact = null }
                    )
                }
            }
        }

        composeTestRule.waitForIdle()
        // Short message has no Open in Canvas chip; qualifying code message does
        assertEquals(0, composeTestRule.onAllNodesWithTag("open_in_canvas_chip_short_1").fetchSemanticsNodes().size)
        composeTestRule.onNodeWithTag("open_in_canvas_chip_code_1")
            .performScrollTo()
            .assertIsDisplayed()

        // Open Canvas -> Preview mode shows language badge & code preview list
        composeTestRule.onNodeWithTag("open_in_canvas_chip_code_1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("canvas_modal_root").assertIsDisplayed()
        composeTestRule.onNodeWithTag("canvas_language_badge").assertIsDisplayed()
        composeTestRule.onNodeWithTag("canvas_language_badge").assertTextEquals("Rust")
        composeTestRule.onNodeWithTag("canvas_code_preview_list").assertIsDisplayed()

        // Switch to Edit mode, modify text -> Edited badge appears
        composeTestRule.onNodeWithTag("canvas_mode_edit_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("canvas_editor_field").assertIsDisplayed()
        composeTestRule.onNodeWithTag("canvas_editor_field").performTextInput("// edited header\n")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("canvas_edited_badge").assertIsDisplayed()

        // Submit bottom refinement instruction -> closes modal & delivers edited content
        composeTestRule.onNodeWithTag("canvas_refinement_input").performTextInput("Optimize loop")
        composeTestRule.onNodeWithTag("canvas_refinement_send_button").performClick()
        composeTestRule.waitForIdle()

        assertNull(openedArtifact)
        assertEquals("Optimize loop", submittedInstruction)
        assertTrue(submittedContent?.contains("// edited header") == true)
    }
}
