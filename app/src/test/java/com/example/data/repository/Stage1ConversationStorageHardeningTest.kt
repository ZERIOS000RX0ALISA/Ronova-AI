package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.util.Base64
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.AttachmentDao
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentLifecycleState
import com.example.data.local.AttachmentMediaCategory
import com.example.data.local.DraftAttachmentDao
import com.example.data.local.MessageEntity
import com.example.data.local.QuestionVersionEntity
import com.example.data.model.Attachment
import com.example.data.model.ConnectionStatus
import com.example.data.model.EndpointProfile
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ModelInfo
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.StreamChunk
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedChatResponse
import com.example.data.storage.AttachmentImportRequest
import com.example.data.storage.AttachmentStorageManager
import com.example.data.storage.AttachmentStorageResult
import com.example.data.storage.DefaultAttachmentContentAccess
import com.example.data.storage.LocalAttachmentStorageManager
import com.example.data.storage.StoredAttachment
import com.example.domain.adapter.ModelAdapter
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.ImageViewerContentState
import com.example.ui.screens.chat.resolveImageAttachmentContentFromBytes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Stage 1: Conversation Storage Hardening test suite.
 *
 * Covers:
 * - Transaction integrity & non-destructive idempotency (user/assistant messages, rollback, active pointers).
 * - Multi-coroutine concurrency (parallel conversation writes, version creation, draft promotion,
 *   GC vs re-reference DELETING lock, concurrent import vs orphan scan).
 * - Cancellation & recovery (pre-commit vs post-commit cancellation, fail-closed journal read,
 *   interrupted GENERATING recovery, empty completion handling, retry without duplicate/destructive side effects).
 * - Historical v7 compatibility (non-active version deletion preserves active pointer, reconcile syncs content).
 * - Image persistence continuity (persist image without Room Base64, reload into ChatViewModel,
 *   verify image viewer + provider send hydration, verify ordinary documents are NOT permanently copied).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Stage1ConversationStorageHardeningTest {

    private lateinit var context: Context
    private lateinit var tempFilesDir: File
    private lateinit var db: AppDatabase
    private lateinit var storageManager: LocalAttachmentStorageManager
    private lateinit var contentAccess: DefaultAttachmentContentAccess
    private lateinit var attachmentRepository: AttachmentRepository
    private lateinit var conversationRepository: ConversationRepository
    private lateinit var endpointRepository: EndpointRepository
    private val clockNow = AtomicLong(1_760_000_000_000L)

    // Minimal valid 1x1 PNG bytes
    private val samplePngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
        0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
        0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4.toByte(),
        0x89.toByte(), 0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41,
        0x54, 0x78, 0x9C.toByte(), 0x63, 0x00, 0x01, 0x00, 0x00,
        0x05, 0x00, 0x01, 0x0D, 0x0A, 0x2D, 0xB4.toByte(), 0x00,
        0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE.toByte(),
        0x42, 0x60, 0x82.toByte()
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempFilesDir = File(context.cacheDir, "stage1_hardening_${UUID.randomUUID()}").apply { mkdirs() }
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storageManager = LocalAttachmentStorageManager(tempFilesDir, Dispatchers.IO)
        contentAccess = DefaultAttachmentContentAccess(storageManager)
        attachmentRepository = AttachmentRepository(
            attachmentDao = db.attachmentDao(),
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = storageManager,
            contentAccess = contentAccess,
            migrationIssueDao = db.migrationIssueDao(),
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.getAndAdd(100L) }
        )
        conversationRepository = ConversationRepository.create(
            database = db,
            attachmentRepository = attachmentRepository,
            clock = { clockNow.getAndAdd(100L) }
        )
        endpointRepository = EndpointRepository(db.endpointProfileDao())
    }

    @After
    fun tearDown() {
        db.close()
        tempFilesDir.deleteRecursively()
    }

    private suspend fun pumpMainLooper() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        delay(20)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    // -------------------------------------------------------------------------
    // 1. Transaction Integrity & Non-Destructive Idempotency
    // -------------------------------------------------------------------------

    @Test
    fun testCreateAssistantMessage_isAtomicAndNonDestructiveOnIdCollisionOrValidationFailure() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "Atomic Assistant", "p-1")
        val userMsg = conversationRepository.createUserMessageWithAttachments(conv.id, "Hello")
        val qvId = userMsg.activeQuestionVersionId!!

        // Create initial assistant message with answer v0
        val created = conversationRepository.createAssistantMessage(
            conversationId = conv.id,
            parentUserMessageId = userMsg.id,
            content = "Answer 0",
            questionVersionId = qvId,
            messageId = "asst-atomic-1",
            initialAnswerId = "ans-0"
        )
        assertNotNull(created)
        assertEquals(1, created!!.answerHistory.size)

        // Append answer v1
        val v1 = conversationRepository.addAnswerVersion(
            conversationId = conv.id,
            assistantMessageId = "asst-atomic-1",
            content = "Answer 1",
            questionVersionId = qvId,
            answerId = "ans-1"
        )
        assertNotNull(v1)

        // Colliding call with existing assistant messageId + invalid questionVersionId MUST fail
        // cleanly AND MUST NOT destructively delete the existing assistant message or its history!
        val failedCollision = conversationRepository.createAssistantMessage(
            conversationId = conv.id,
            parentUserMessageId = userMsg.id,
            content = "Bad retry",
            questionVersionId = "nonexistent-qv-id",
            messageId = "asst-atomic-1",
            initialAnswerId = "ans-new"
        )
        assertNull(failedCollision)

        val preserved = conversationRepository.getMessageById("asst-atomic-1")
        assertNotNull("Pre-existing assistant message must NEVER be deleted on failed retry", preserved)
        assertEquals(2, preserved!!.answerHistory.size)
        assertEquals("Answer 1", preserved.content)

        // Colliding call targeting an existing USER messageId MUST be rejected without touching the user message
        val userCollision = conversationRepository.createAssistantMessage(
            conversationId = conv.id,
            parentUserMessageId = null,
            content = "Overwrite user attempt",
            messageId = userMsg.id,
            initialAnswerId = "ans-bad"
        )
        assertNull(userCollision)
        val preservedUser = conversationRepository.getMessageById(userMsg.id)
        assertNotNull(preservedUser)
        assertEquals("user", preservedUser!!.role)
        assertEquals("Hello", preservedUser.content)

        // Colliding initialAnswerId belonging to another assistant message MUST leave zero partial assistant row
        val answerIdCollision = conversationRepository.createAssistantMessage(
            conversationId = conv.id,
            parentUserMessageId = userMsg.id,
            content = "Should roll back",
            questionVersionId = qvId,
            messageId = "asst-should-not-exist",
            initialAnswerId = "ans-0"
        )
        assertNull(answerIdCollision)
        assertNull(conversationRepository.getMessageById("asst-should-not-exist"))
    }

    @Test
    fun testCreateUserMessage_rejectsRoleCollisionAndInvalidLifecycleAttachmentsAtomically() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "User Integrity", "p-1")
        val asst = conversationRepository.createAssistantMessage(
            conversationId = conv.id,
            content = "Existing assistant",
            messageId = "shared-id-1"
        )
        assertNotNull(asst)

        // Attempt to create user message reusing assistant message ID must throw and preserve assistant
        var failedOnRoleCollision = false
        try {
            conversationRepository.createUserMessageWithAttachments(
                conversationId = conv.id,
                content = "Overwrite attempt",
                messageId = "shared-id-1"
            )
        } catch (_: IllegalArgumentException) {
            failedOnRoleCollision = true
        }
        assertTrue(failedOnRoleCollision)
        assertEquals("assistant", conversationRepository.getMessageById("shared-id-1")!!.role)

        // Linking a PENDING_DELETE or DELETING attachment must be rejected atomically with zero partial message
        val imported = attachmentRepository.importAttachment(
            ByteArrayInputStream("dying".toByteArray()),
            AttachmentImportRequest("dying.txt", "text/plain")
        ).getOrNull()!!
        assertTrue(db.attachmentDao().markPendingDeleteIfUnreferenced(imported.attachmentId))

        var failedOnPendingDelete = false
        try {
            conversationRepository.createUserMessageWithAttachments(
                conversationId = conv.id,
                content = "Should roll back",
                explicitAttachmentIds = listOf(imported.attachmentId),
                promoteDraftAttachments = false,
                messageId = "user-rollback-1"
            )
        } catch (_: IllegalArgumentException) {
            failedOnPendingDelete = true
        }
        assertTrue(failedOnPendingDelete)
        assertNull("Rolled-back user message must not exist", conversationRepository.getMessageById("user-rollback-1"))
        assertEquals(
            "Conversation title must not be mutated on rolled-back first user message",
            "User Integrity",
            conversationRepository.getConversation(conv.id)!!.title
        )
    }

    @Test
    fun testQuestionVersionDelete_preservesActivePointerWhenNonActiveDeletedAndReconcileSyncsContent() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "QV Active", "p-1")
        val u = conversationRepository.createUserMessageWithAttachments(conv.id, "Q0")
        val qv0 = u.activeQuestionVersionId!!
        val qv1 = conversationRepository.editQuestionCreateVersion(conv.id, u.id, "Q1")!!.versionId
        val qv2 = conversationRepository.editQuestionCreateVersion(conv.id, u.id, "Q2")!!.versionId

        // Select qv1 as active
        assertTrue(conversationRepository.selectQuestionVersion(conv.id, u.id, qv1))
        assertEquals(qv1, conversationRepository.getMessageById(u.id)!!.activeQuestionVersionId)

        // Delete non-active qv2 -> active pointer MUST stay on qv1 (NOT jump to lastOrNull!)
        assertTrue(conversationRepository.deleteQuestionVersion(qv2))
        val afterDeleteNonActive = conversationRepository.getMessageById(u.id)!!
        assertEquals(qv1, afterDeleteNonActive.activeQuestionVersionId)
        assertEquals("Q1", afterDeleteNonActive.content)

        // Corrupt active pointer to nonexistent version and invoke reconcileActiveVersions -> must sync both pointer and content
        db.messageDao().updateActiveQuestionVersionIdRaw(u.id, "missing-qv")
        db.messageDao().reconcileActiveVersions(u.id)
        val reconciled = conversationRepository.getMessageById(u.id)!!
        assertEquals(qv1, reconciled.activeQuestionVersionId)
        assertEquals("Q1", reconciled.content)
        assertNotNull(qv0)
    }

    // -------------------------------------------------------------------------
    // 2. Multi-Coroutine Concurrency
    // -------------------------------------------------------------------------

    @Test
    fun testConcurrency_parallelVersionCreationAndConversationUpdatesPreserveIntegrity() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "Concurrency", "p-1")
        val userMsg = conversationRepository.createUserMessageWithAttachments(conv.id, "Base Q0")
        val qv0 = userMsg.activeQuestionVersionId!!
        val assistantMsg = conversationRepository.createAssistantMessage(
            conversationId = conv.id,
            parentUserMessageId = userMsg.id,
            content = "Base A0",
            questionVersionId = qv0
        )!!

        // Launch 8 concurrent question edits + 8 concurrent answer appends across IO threads
        val qEdits = (1..8).map { i ->
            async(Dispatchers.IO) {
                conversationRepository.editQuestionCreateVersion(
                    conversationId = conv.id,
                    messageId = userMsg.id,
                    newContent = "Concurrent Q$i"
                )
            }
        }
        val aAppends = (1..8).map { i ->
            async(Dispatchers.IO) {
                conversationRepository.addAnswerVersion(
                    conversationId = conv.id,
                    assistantMessageId = assistantMsg.id,
                    content = "Concurrent A$i",
                    questionVersionId = qv0
                )
            }
        }

        val createdQvs = qEdits.awaitAll().filterNotNull()
        val createdAvs = aAppends.awaitAll().filterNotNull()
        assertEquals(8, createdQvs.size)
        assertEquals(8, createdAvs.size)

        val finalUser = conversationRepository.getMessageById(userMsg.id)!!
        val finalAssistant = conversationRepository.getMessageById(assistantMsg.id)!!

        assertEquals(9, finalUser.questionVersions.size)
        assertTrue(finalUser.questionVersions.any { it.versionId == finalUser.activeQuestionVersionId })
        assertEquals(9, finalAssistant.answerHistory.size)
        val activeAnsId = conversationRepository.getActiveAnswerId(assistantMsg.id)
        assertNotNull(activeAnsId)
        assertEquals(
            finalAssistant.answerHistory.indexOfFirst { it.answerId == activeAnsId },
            finalAssistant.activeAnswerIndex
        )
    }

    @Test
    fun testConcurrency_gcDeletingClaimEliminatesToctouAndProtectsInFlightImportFromOrphanScan() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "GC Race", "p-1")

        // Part A: Concurrent import vs orphan scan with orphanBlobMinAgeMs = 0L
        val importStarted = CompletableDeferred<Unit>()
        val allowDbCommit = CompletableDeferred<Unit>()

        val gatingAttachmentDao = object : AttachmentDao by db.attachmentDao() {
            override suspend fun upsertAttachment(attachment: AttachmentEntity) {
                importStarted.complete(Unit)
                allowDbCommit.await()
                db.attachmentDao().upsertAttachment(attachment)
            }
        }
        val gatedRepo = AttachmentRepository(
            attachmentDao = gatingAttachmentDao,
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = storageManager,
            contentAccess = contentAccess,
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.get() }
        )

        val importJob = async(Dispatchers.IO) {
            gatedRepo.importAttachment(
                inputStream = ByteArrayInputStream("in-flight payload".toByteArray()),
                request = AttachmentImportRequest("inflight.png", "image/png")
            )
        }

        // Wait until physical blob is finalized in blobs/ BEFORE Room commit completes
        importStarted.await()

        // Run orphan GC aggressively with orphanBlobMinAgeMs = 0L while import is in flight!
        val gcReport = gatedRepo.runGarbageCollection(
            cleanupStaging = false,
            unreferencedSweepGracePeriodMs = null,
            reconcileOrphanBlobs = true,
            orphanBlobMinAgeMs = 0L
        )
        assertEquals("In-flight import blob MUST NOT be deleted by concurrent orphan scan", 0, gcReport.orphanBlobsDeleted)
        assertTrue(gcReport.orphanBlobsSkippedGracePeriod >= 1)

        // Release DB commit and verify committed blob is intact and readable
        allowDbCommit.complete(Unit)
        val importResult = importJob.await()
        assertTrue(importResult is AttachmentRepositoryResult.Success)
        val importedId = importResult.getOrNull()!!.attachmentId
        assertEquals(true, storageManager.exists(importedId).getOrNull())
        assertArrayEquals("in-flight payload".toByteArray(), gatedRepo.readImageBytes(importedId))

        // Part B: Concurrent GC vs re-reference race under real multi-coroutine execution
        val raceAtt = attachmentRepository.importAttachment(
            ByteArrayInputStream("gc-vs-attach".toByteArray()),
            AttachmentImportRequest("gc_race.txt", "text/plain")
        ).getOrNull()!!.attachmentId
        assertTrue(db.attachmentDao().markPendingDeleteIfUnreferenced(raceAtt))

        val gcTask = async(Dispatchers.IO) {
            attachmentRepository.deleteCandidateAttachmentsSafely(listOf(raceAtt))
        }
        val attachTask = async(Dispatchers.IO) {
            attachmentRepository.attachExistingToDraft(conv.id, raceAtt)
        }

        gcTask.await()
        val attachWon = attachTask.await()

        // Invariant: Either attach won BEFORE DELETING claim (so BOTH metadata & physical blob exist),
        // OR GC won the DELETING claim (so attach returned false AND no draft link points to missing blob)!
        if (attachWon) {
            assertNotNull("Metadata must exist if attach succeeded", attachmentRepository.getAttachmentMetadata(raceAtt))
            assertEquals("Physical blob must exist if attach succeeded", true, storageManager.exists(raceAtt).getOrNull())
            assertTrue(db.draftAttachmentDao().isAttachedToDraft(conv.id, raceAtt))
        } else {
            assertFalse("No draft link may exist when attach lost to GC", db.draftAttachmentDao().isAttachedToDraft(conv.id, raceAtt))
            assertNull("Metadata must be cleaned when GC won", attachmentRepository.getAttachmentMetadata(raceAtt))
            assertEquals("Physical blob must be cleaned when GC won", false, storageManager.exists(raceAtt).getOrNull())
        }
    }

    // -------------------------------------------------------------------------
    // 3. Cancellation & Recovery
    // -------------------------------------------------------------------------

    @Test
    fun testCancellation_postCommitCancellationNeverDeletesCommittedBlobAndFailClosedJournalAbortsOrphanGc() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "Cancel Safety", "p-1")

        // Post-commit cancellation simulation: commit succeeds, then CancellationException fires before return
        val postCommitCancelDao = object : DraftAttachmentDao by db.draftAttachmentDao() {
            override suspend fun insertAndAttachDraftReturningOrderAtomically(
                attachment: AttachmentEntity,
                conversationId: String,
                now: Long
            ): Int? {
                val order = db.draftAttachmentDao().insertAndAttachDraftReturningOrderAtomically(
                    attachment,
                    conversationId,
                    now
                )
                assertNotNull(order)
                throw CancellationException("Simulated post-commit cancellation")
            }
        }
        val cancelRepo = AttachmentRepository(
            attachmentDao = db.attachmentDao(),
            draftAttachmentDao = postCommitCancelDao,
            storageManager = storageManager,
            contentAccess = contentAccess,
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.get() }
        )

        var caughtCancel = false
        try {
            cancelRepo.importDraftAttachment(
                conversationId = conv.id,
                inputStream = ByteArrayInputStream(samplePngBytes),
                request = AttachmentImportRequest("committed.png", "image/png")
            )
        } catch (_: CancellationException) {
            caughtCancel = true
        }
        assertTrue(caughtCancel)

        // Because the Room metadata row WAS committed, its physical blob MUST STILL EXIST!
        val committedDrafts = attachmentRepository.getDraftAttachments(conv.id)
        assertEquals(1, committedDrafts.size)
        val committedId = committedDrafts.first().metadata.attachmentId
        assertEquals(
            "Post-commit cancellation must NEVER delete a committed attachment's physical blob",
            true,
            storageManager.exists(committedId).getOrNull()
        )
        assertArrayEquals(samplePngBytes, attachmentRepository.readImageBytes(committedId))

        // Fail-closed migration journal read: when protectedAttachmentIdsProvider throws,
        // orphan GC MUST abort and preserve orphan blobs instead of defaulting to emptySet()!
        val orphanStored = storageManager.importFromStream(
            ByteArrayInputStream("protected-if-journal-fails".toByteArray()),
            AttachmentImportRequest("orphan.bin", "application/octet-stream")
        ).getOrNull()!!
        val failingJournalRepo = AttachmentRepository(
            attachmentDao = db.attachmentDao(),
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = storageManager,
            contentAccess = contentAccess,
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.get() + 999_999_999L },
            protectedAttachmentIdsProvider = { throw IOException("Simulated journal read I/O failure") }
        )
        val failClosedReport = failingJournalRepo.runGarbageCollection(
            cleanupStaging = false,
            unreferencedSweepGracePeriodMs = null,
            reconcileOrphanBlobs = true,
            orphanBlobMinAgeMs = 0L
        )
        assertEquals(0, failClosedReport.orphanBlobsDeleted)
        assertTrue(failClosedReport.failures.any { it.contains("protected IDs read failed") })
        assertEquals(
            "Orphan blob must be preserved when journal protection read fails",
            true,
            storageManager.exists(orphanStored.attachmentId).getOrNull()
        )
    }

    @Test
    fun testRecovery_interruptedGeneratingMessageAndEmptyCompletionHandledCleanly() = runBlocking {
        val profile = EndpointProfile(
            id = "prof-rec-1",
            name = "Recovery Model",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:8080/v1",
            selectedModel = "test-model"
        )
        endpointRepository.saveProfile(profile)
        val conv = conversationRepository.createConversation("ws-1", "Recovery Conv", profile.id)

        // Persist a user message stuck in GENERATING (simulating process death mid-stream)
        val stuckUser = conversationRepository.createUserMessageWithAttachments(
            conversationId = conv.id,
            content = "Interrupted question",
            generationStatus = MessageGenerationStatus.GENERATING
        )

        // Adapter that emits an empty finished chunk on first call, then a valid answer on retry
        var callCount = 0
        val adapter = object : ModelAdapter {
            override val id = "rec-adapter"
            override val endpointProfile = profile
            override suspend fun listModels() = Result.success(emptyList<ModelInfo>())
            override suspend fun testConnection() = Result.success(ConnectionStatus(true, 5, "OK"))
            override suspend fun sendMessage(request: UnifiedChatRequest) =
                Result.failure<UnifiedChatResponse>(UnsupportedOperationException())
            override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> = flow {
                callCount++
                if (callCount == 1) {
                    emit(StreamChunk(text = "", isFinished = true))
                } else {
                    emit(StreamChunk(text = "Recovered answer", isFinished = true))
                }
            }
            override fun supportsVision() = true
            override fun supportsTools() = false
            override fun supportsThinking() = true
            override fun supportsStreaming() = true
            override fun cancel() {}
        }

        // Opening ChatViewModel must automatically recover GENERATING -> FAILED and enable retry
        val vm = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = conversationRepository,
            endpointRepository = endpointRepository,
            adapterFactory = { adapter },
            attachmentRepository = attachmentRepository
        )
        var tries = 0
        while ((vm.uiState.value.currentProfile == null || !vm.uiState.value.canRetryLastMessage) && tries < 100) {
            pumpMainLooper()
            tries++
        }
        assertEquals(MessageGenerationStatus.FAILED, conversationRepository.getMessageById(stuckUser.id)!!.generationStatus)
        assertTrue(vm.uiState.value.canRetryLastMessage)

        // First retry returns empty finished stream -> must NOT create blank COMPLETED assistant message!
        vm.retryLastMessage()
        tries = 0
        while ((vm.uiState.value.isGenerating || callCount < 1) && tries < 100) {
            pumpMainLooper()
            tries++
        }
        pumpMainLooper()
        val afterEmpty = conversationRepository.getMessagesList(conv.id)
        assertEquals("Empty completion must not save an empty assistant message", 1, afterEmpty.size)
        assertEquals(MessageGenerationStatus.FAILED, afterEmpty[0].generationStatus)
        assertTrue(vm.uiState.value.canRetryLastMessage)

        // Second retry succeeds -> creates exactly 1 assistant message, no duplicate user message!
        vm.retryLastMessage()
        tries = 0
        while ((vm.uiState.value.isGenerating || conversationRepository.getMessagesList(conv.id).size < 2) && tries < 100) {
            pumpMainLooper()
            tries++
        }
        val afterSuccess = conversationRepository.getMessagesList(conv.id)
        assertEquals(2, afterSuccess.size)
        assertEquals(stuckUser.id, afterSuccess[0].id)
        assertEquals(MessageGenerationStatus.COMPLETED, afterSuccess[0].generationStatus)
        assertEquals("Recovered answer", afterSuccess[1].content)
    }

    // -------------------------------------------------------------------------
    // 4. Image Persistence Continuity & Production Wiring End-to-End
    // -------------------------------------------------------------------------

    @Test
    fun testImagePersistenceContinuity_survivesReloadForViewerAndSendWithoutBase64InRoom() = runBlocking {
        val profile = EndpointProfile(
            id = "prof-img-1",
            name = "Vision Model",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://localhost:8080/v1",
            selectedModel = "vision-model"
        )
        endpointRepository.saveProfile(profile)
        val conv = conversationRepository.createConversation("ws-1", "Image Continuity", profile.id)

        val capturedRequests = CopyOnWriteArrayList<UnifiedChatRequest>()
        val visionAdapter = object : ModelAdapter {
            override val id = "vision-adapter"
            override val endpointProfile = profile
            override suspend fun listModels() = Result.success(emptyList<ModelInfo>())
            override suspend fun testConnection() = Result.success(ConnectionStatus(true, 5, "OK"))
            override suspend fun sendMessage(request: UnifiedChatRequest) =
                Result.failure<UnifiedChatResponse>(UnsupportedOperationException())
            override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> = flow {
                capturedRequests.add(request)
                emit(StreamChunk(text = "I see the PNG image.", isFinished = true))
            }
            override fun supportsVision() = true
            override fun supportsTools() = false
            override fun supportsThinking() = true
            override fun supportsStreaming() = true
            override fun cancel() {}
        }

        // Write a temporary image file to serve via content/file URI simulation, or add via attachment
        val vm1 = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = conversationRepository,
            endpointRepository = endpointRepository,
            adapterFactory = { visionAdapter },
            attachmentRepository = attachmentRepository
        )
        var tries = 0
        while (vm1.uiState.value.currentProfile == null && tries < 100) {
            pumpMainLooper()
            tries++
        }

        // Persist image via draft attachment import (same path used by handleImagesPicked)
        val expectedBase64 = Base64.encodeToString(samplePngBytes, Base64.NO_WRAP)
        vm1.addAttachment(
            Attachment(
                name = "diagram.png",
                mimeType = "image/png",
                sizeBytes = samplePngBytes.size.toLong(),
                base64Data = expectedBase64,
                isImage = true
            )
        )
        // Also attach an ordinary non-image document -> MUST NOT be copied into blobs/
        vm1.addAttachment(
            Attachment(
                name = "notes.txt",
                mimeType = "text/plain",
                sizeBytes = 12L,
                extractedText = "hello world!",
                lineCount = 1,
                isImage = false
            )
        )
        vm1.updateInputText("Analyze this diagram")
        vm1.sendMessage()

        tries = 0
        while ((vm1.uiState.value.isGenerating || conversationRepository.getMessagesList(conv.id).size < 2) && tries < 100) {
            pumpMainLooper()
            tries++
        }

        // 1. Verify Room metadata contains ZERO Base64/binary payloads and ONLY the image has a physical blob
        val allEntities = db.attachmentDao().getAllAttachments()
        assertEquals(2, allEntities.size)
        val imageEntity = allEntities.first { it.attachmentType == AttachmentMediaCategory.IMAGE }
        val docEntity = allEntities.first { it.attachmentType == AttachmentMediaCategory.TEXT }

        assertNotNull("Image must have physical storageRef in blobs/", imageEntity.storageRef)
        assertNotNull("Image must have SHA-256", imageEntity.sha256)
        assertEquals(AttachmentLifecycleState.COMMITTED, imageEntity.lifecycleState)
        assertNull("Ordinary non-image document MUST NOT be copied into permanent blob storage", docEntity.storageRef)
        assertEquals(1, storageManager.listManagedBlobs().getOrNull()!!.size)

        // 2. Verify initial send request delivered the hydrated image Base64 to the provider adapter
        assertEquals(1, capturedRequests.size)
        val firstReqImages = capturedRequests[0].attachments.filter { it.isImage }
        assertEquals(1, firstReqImages.size)
        assertEquals(expectedBase64, firstReqImages[0].base64Data)

        // 3. Simulate full screen/process reload by constructing a brand-new ChatViewModel (empty RAM state!)
        val vmReloaded = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = conversationRepository,
            endpointRepository = endpointRepository,
            adapterFactory = { visionAdapter },
            attachmentRepository = attachmentRepository
        )
        tries = 0
        while ((vmReloaded.uiState.value.currentProfile == null || vmReloaded.uiState.value.messages.size < 2) && tries < 100) {
            pumpMainLooper()
            tries++
        }

        val reloadedUserMsg = vmReloaded.uiState.value.messages.first { it.role == "user" }
        val reloadedImageAtt = reloadedUserMsg.attachments.first { it.isImage }
        assertNull("Reloaded domain attachment must NOT carry Room-stored Base64", reloadedImageAtt.base64Data)
        assertNull("Reloaded domain attachment must NOT expose raw filesystem path", reloadedImageAtt.uriString)

        // 4. Verify Image Viewer continuity after reload
        val viewerBytes = vmReloaded.loadImageAttachmentBytes(reloadedImageAtt.id)
        assertNotNull("Persisted image bytes must load on-demand after reload", viewerBytes)
        assertArrayEquals(samplePngBytes, viewerBytes)
        val viewerState = resolveImageAttachmentContentFromBytes(viewerBytes, reloadedImageAtt.mimeType)
        assertTrue("Image viewer must resolve persisted bytes as Loaded", viewerState is ImageViewerContentState.Loaded)

        // 5. Verify send pipeline continuity AFTER reload (regenerate answer -> must re-hydrate image from physical storage!)
        val assistantMsgId = vmReloaded.uiState.value.messages.first { it.role == "assistant" }.id
        vmReloaded.regenerateAnswer(assistantMsgId)
        tries = 0
        while ((vmReloaded.uiState.value.isGenerating || capturedRequests.size < 2) && tries < 100) {
            pumpMainLooper()
            tries++
        }

        assertEquals(2, capturedRequests.size)
        val regeneratedImages = capturedRequests[1].attachments.filter { it.isImage }
        assertEquals(1, regeneratedImages.size)
        assertEquals(
            "Regenerated send after reload MUST hydrate persisted image Base64 for provider adapter",
            expectedBase64,
            regeneratedImages[0].base64Data
        )
        val historyUserMsgInReq = capturedRequests[1].messages.first { it.role == "user" }
        assertEquals(
            "Conversation context history after reload MUST also hydrate persisted image Base64",
            expectedBase64,
            historyUserMsgInReq.attachments.first { it.isImage }.base64Data
        )

        // 6. Verify deleting the conversation cleans up the persisted image blob safely
        conversationRepository.deleteConversation(conv.id)
        assertNull(db.attachmentDao().getAttachmentById(imageEntity.attachmentId))
        assertEquals(false, storageManager.exists(imageEntity.attachmentId).getOrNull())
    }

    @Test
    fun testConcurrency_concurrentSameConversationWritesAndDraftPromotionRemainConsistent() = runBlocking {
        val conv = conversationRepository.createConversation("ws-1", "Parallel Messages", "p-1")
        val draftImg = attachmentRepository.importDraftAttachment(
            conversationId = conv.id,
            inputStream = ByteArrayInputStream(samplePngBytes),
            request = AttachmentImportRequest("draft_race.png", "image/png")
        ).getOrNull()!!.metadata.attachmentId

        // Launch 6 concurrent user message creations on the same conversation, all requesting draft promotion
        val createdMessages = (1..6).map { i ->
            async(Dispatchers.IO) {
                conversationRepository.createUserMessageWithAttachments(
                    conversationId = conv.id,
                    content = "Concurrent message $i",
                    promoteDraftAttachments = true
                )
            }
        }.awaitAll()

        assertEquals(6, createdMessages.size)
        val persisted = conversationRepository.getMessagesList(conv.id)
        assertEquals(6, persisted.size)

        // Draft table must be cleanly cleared, and the draft image must be COMMITTED & attached to exactly one winner
        assertTrue(attachmentRepository.getDraftAttachments(conv.id).isEmpty())
        val meta = attachmentRepository.getAttachmentMetadata(draftImg)!!
        assertEquals(AttachmentLifecycleState.COMMITTED, meta.lifecycleState)
        assertEquals(1, db.questionVersionDao().countReferencesToAttachment(draftImg))

        // Deterministic ordering verified across repeated reads
        val secondRead = conversationRepository.getMessagesList(conv.id)
        assertEquals(persisted.map { it.id }, secondRead.map { it.id })
    }

    @Test
    fun testHistoricalRoomV7Compatibility_existingConversationsVersionsAndLegacyBlobsRemainIntact() = runBlocking {
        // Seed pre-existing Room v7 records directly via DAOs (simulating existing user data before Stage 1)
        val conv = conversationRepository.createConversation("ws-legacy", "Existing v7 Chat", "p-legacy")
        val legacyStored = storageManager.importFromStream(
            ByteArrayInputStream(samplePngBytes),
            AttachmentImportRequest("legacy_photo.png", "image/png")
        ).getOrNull()!!

        db.attachmentDao().upsertAttachment(
            AttachmentEntity(
                attachmentId = legacyStored.attachmentId,
                originalFileName = "legacy_photo.png",
                mimeType = "image/png",
                fileSizeBytes = legacyStored.sizeBytes,
                sha256 = legacyStored.sha256,
                storageRef = legacyStored.storageRef,
                attachmentType = AttachmentMediaCategory.IMAGE,
                availabilityStatus = com.example.data.local.AttachmentAvailabilityStatus.AVAILABLE,
                lifecycleState = AttachmentLifecycleState.COMMITTED,
                createdAt = 1_750_000_000_000L
            )
        )
        val uId = "legacy-user-1"
        val qvId = "legacy-qv-0"
        val aId = "legacy-asst-1"
        val avId = "legacy-av-0"

        db.messageDao().insertMessage(
            MessageEntity(
                id = uId,
                conversationId = conv.id,
                role = "user",
                content = "Legacy question",
                createdAt = 1_750_000_000_001L,
                activeQuestionVersionId = qvId,
                generationStatus = MessageGenerationStatus.COMPLETED
            )
        )
        db.questionVersionDao().upsertQuestionVersion(
            QuestionVersionEntity(
                versionId = qvId,
                messageId = uId,
                versionIndex = 0,
                content = "Legacy question",
                createdAt = 1_750_000_000_001L
            )
        )
        db.questionVersionDao().upsertQuestionVersionAttachment(
            com.example.data.local.QuestionVersionAttachmentEntity(
                questionVersionId = qvId,
                attachmentId = legacyStored.attachmentId,
                displayOrder = 0,
                attachedAt = 1_750_000_000_001L
            )
        )
        db.messageDao().insertMessage(
            MessageEntity(
                id = aId,
                conversationId = conv.id,
                role = "assistant",
                content = "Legacy answer",
                createdAt = 1_750_000_000_002L,
                activeAnswerId = avId,
                activeAnswerIndex = 0,
                parentUserMessageId = uId,
                generationStatus = MessageGenerationStatus.COMPLETED
            )
        )
        db.answerVersionDao().upsertAnswerVersion(
            com.example.data.local.AnswerVersionEntity(
                answerId = avId,
                assistantMessageId = aId,
                questionVersionId = qvId,
                answerIndex = 0,
                questionContentSnapshot = "Legacy question",
                content = "Legacy answer",
                generationStatus = MessageGenerationStatus.COMPLETED,
                createdAt = 1_750_000_000_002L
            )
        )

        // Verify hardened repository reads, edits, navigates, and loads legacy image cleanly
        val messages = conversationRepository.getMessagesList(conv.id)
        assertEquals(2, messages.size)
        assertEquals("Legacy question", messages[0].content)
        assertEquals(1, messages[0].attachments.size)
        assertTrue(messages[0].attachments[0].isImage)
        assertArrayEquals(samplePngBytes, attachmentRepository.readImageBytes(legacyStored.attachmentId))

        // Append new edit retaining legacy image without duplicating physical blob
        val editedQv = conversationRepository.editQuestionCreateVersion(
            conversationId = conv.id,
            messageId = uId,
            newContent = "Edited legacy question",
            retainedAttachmentIds = listOf(legacyStored.attachmentId)
        )
        assertNotNull(editedQv)
        assertEquals(1, storageManager.listManagedBlobs().getOrNull()!!.size)
        assertEquals(2, db.questionVersionDao().countReferencesToAttachment(legacyStored.attachmentId))
    }
}
