package com.example.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.AttachmentAvailabilityStatus
import com.example.data.local.AttachmentDao
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentLifecycleState
import com.example.data.local.Migration5To6Journal
import com.example.data.local.MigrationJournalEntry
import com.example.data.local.StorageMigrationIssueEntity
import com.example.data.storage.AttachmentImportRequest
import com.example.data.storage.AttachmentStorageManager
import com.example.data.storage.AttachmentStorageResult
import com.example.data.storage.DefaultAttachmentContentAccess
import com.example.data.storage.LocalAttachmentStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * End-to-end Phase 3 verification suite exercising real file-backed Room v7 persistence,
 * real Phase 1 physical attachment storage, question/answer versioning, draft promotion,
 * attachment reuse, and recoverable off-transaction garbage collection.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase3RepositoryAndVersioningTest {

    private lateinit var context: Context
    private lateinit var tempFilesDir: File
    private lateinit var dbName: String
    private lateinit var db: AppDatabase
    private lateinit var storageManager: LocalAttachmentStorageManager
    private lateinit var contentAccess: DefaultAttachmentContentAccess
    private lateinit var attachmentRepository: AttachmentRepository
    private lateinit var conversationRepository: ConversationRepository
    private val clockNow = AtomicLong(1_700_000_000_000L)

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        tempFilesDir = File(context.cacheDir, "phase3_test_${UUID.randomUUID()}").apply { mkdirs() }
        dbName = "phase3_ronova_${UUID.randomUUID()}.db"
        storageManager = LocalAttachmentStorageManager(
            rootFilesDir = tempFilesDir,
            ioDispatcher = Dispatchers.IO,
            maxFileSizeBytes = 1024L * 1024L // 1 MiB for fast boundary tests
        )
        contentAccess = DefaultAttachmentContentAccess(storageManager)
        openDatabaseAndRepositories()
    }

    @After
    fun tearDown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        context.deleteDatabase(dbName)
        tempFilesDir.deleteRecursively()
    }

    private fun openDatabaseAndRepositories(
        protectedIdsProvider: () -> Set<String> = { emptySet() }
    ) {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
        db = AppDatabase.buildDatabase(
            context = context,
            dbName = dbName,
            migration5To6 = AppDatabase.createMigration5To6(storageManager, contentAccess, context),
            allowMainThreadQueries = false
        )
        attachmentRepository = AttachmentRepository(
            attachmentDao = db.attachmentDao(),
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = storageManager,
            contentAccess = contentAccess,
            migrationIssueDao = db.migrationIssueDao(),
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.get() },
            protectedAttachmentIdsProvider = protectedIdsProvider
        )
        conversationRepository = ConversationRepository.create(
            database = db,
            attachmentRepository = attachmentRepository,
            clock = { clockNow.get() }
        )
    }

    private suspend fun createSampleConversation(title: String = "Test Chat"): String {
        val conv = conversationRepository.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = title,
            profileId = "profile-1"
        )
        return conv.id
    }

    // -------------------------------------------------------------------------
    // 1. Repository & Versioning Persistence across DB close/reopen
    // -------------------------------------------------------------------------

    @Test
    fun testCreateAndReopenConversation_persistsNormalizedRecordsWithoutPathsOrBase64() = runBlocking {
        val convId = createSampleConversation("Architecture Review")
        val payload = "Hello Ronova binary-safe content \u0000\u0001\u0002!".toByteArray(Charsets.UTF_8)

        val draftRes = attachmentRepository.importDraftAttachment(
            conversationId = convId,
            inputStream = ByteArrayInputStream(payload),
            request = AttachmentImportRequest("spec.txt", "text/plain"),
            lineCount = 1
        )
        assertTrue(draftRes.isSuccess)
        val draftItem = draftRes.getOrNull()!!
        val attId = draftItem.metadata.attachmentId

        val userMsg = conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Summarize spec.txt",
            promoteDraftAttachments = true
        )
        val assistantMsg = conversationRepository.createAssistantMessage(
            conversationId = convId,
            parentUserMessageId = userMsg.id,
            content = "Here is the summary.",
            questionVersionId = userMsg.activeQuestionVersionId,
            providerType = "openai-compatible",
            modelName = "gpt-test"
        )!!

        // Close and reopen real Room database from disk to verify true durability
        openDatabaseAndRepositories()

        val reopenedConv = conversationRepository.getConversation(convId)
        assertNotNull(reopenedConv)
        val messages = conversationRepository.getMessagesList(convId)
        assertEquals(2, messages.size)

        val reloadedUser = messages[0]
        assertEquals(userMsg.id, reloadedUser.id)
        assertEquals("Summarize spec.txt", reloadedUser.content)
        assertEquals(1, reloadedUser.questionVersions.size)
        assertEquals(1, reloadedUser.attachments.size)
        val domainAtt = reloadedUser.attachments[0]
        assertEquals(attId, domainAtt.id)
        assertEquals("spec.txt", domainAtt.name)
        assertEquals(payload.size.toLong(), domainAtt.sizeBytes)
        // Strict boundary: NO filesystem path, NO storageRef, NO Base64, NO extracted text leaked!
        assertNull(domainAtt.uriString)
        assertNull(domainAtt.base64Data)
        assertNull(domainAtt.extractedText)

        // Drafts cleared atomically on promotion and lifecycle transitioned to COMMITTED
        assertTrue(attachmentRepository.getDraftAttachments(convId).isEmpty())
        val persistedMeta = attachmentRepository.getAttachmentMetadata(attId)!!
        assertEquals(AttachmentLifecycleState.COMMITTED, persistedMeta.lifecycleState)
        assertEquals(AttachmentAvailabilityStatus.AVAILABLE, persistedMeta.availabilityStatus)
        assertEquals(1, attachmentRepository.getAttachmentReferenceCount(attId))

        // Assistant message persisted with authoritative activeAnswerId
        val reloadedAssistant = messages[1]
        assertEquals(assistantMsg.id, reloadedAssistant.id)
        assertEquals(1, reloadedAssistant.answerHistory.size)
        assertEquals(userMsg.activeQuestionVersionId, reloadedAssistant.answerHistory[0].questionVersionId)
        assertEquals(
            reloadedAssistant.answerHistory[0].answerId,
            conversationRepository.getActiveAnswerId(assistantMsg.id)
        )

        // Payload still streams cleanly with SHA-256 verification
        val streamRes = attachmentRepository.openAttachmentStream(attId, verifyIntegrityBeforeOpen = true)
        assertTrue(streamRes.isSuccess)
        val actualBytes = streamRes.getOrNull()!!.use { it.readBytes() }
        assertArrayEquals(payload, actualBytes)
    }

    @Test
    fun testQuestionVersioning_editPreservesHistoryAndSelectRestoresWithoutDestroyingOtherVersions() = runBlocking {
        val convId = createSampleConversation("Versioning Chat")

        val attA = attachmentRepository.importAttachment(
            ByteArrayInputStream("Payload A".toByteArray()),
            AttachmentImportRequest("a.txt", "text/plain")
        ).getOrNull()!!
        val attB = attachmentRepository.importDraftAttachment(
            convId,
            ByteArrayInputStream("Payload B".toByteArray()),
            AttachmentImportRequest("b.png", "image/png")
        ).getOrNull()!!.metadata

        // Initial version v0 with A (do not promote B yet)
        val userMsg = conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Question v0",
            explicitAttachmentIds = listOf(attA.attachmentId),
            promoteDraftAttachments = false
        )
        val v0Id = userMsg.activeQuestionVersionId!!

        // Edit #1 -> v1 retains A and promotes draft B (zero blob duplication!)
        clockNow.addAndGet(1000L)
        val v1 = conversationRepository.editQuestionCreateVersion(
            conversationId = convId,
            messageId = userMsg.id,
            newContent = "Question v1",
            retainedAttachmentIds = listOf(attA.attachmentId),
            promoteDraftAttachments = true
        )!!

        // Edit #2 -> v2 retains only B
        clockNow.addAndGet(1000L)
        val v2 = conversationRepository.editQuestionCreateVersion(
            conversationId = convId,
            messageId = userMsg.id,
            newContent = "Question v2",
            retainedAttachmentIds = listOf(attB.attachmentId),
            promoteDraftAttachments = false
        )!!

        // Reopen DB from disk
        openDatabaseAndRepositories()

        val allVersions = conversationRepository.getQuestionVersions(userMsg.id)
        assertEquals(3, allVersions.size)
        assertEquals(listOf(v0Id, v1.versionId, v2.versionId), allVersions.map { it.versionId })
        assertEquals(listOf("Question v0", "Question v1", "Question v2"), allVersions.map { it.content })
        assertEquals(listOf(attA.attachmentId), allVersions[0].attachments.map { it.id })
        assertEquals(listOf(attA.attachmentId, attB.attachmentId), allVersions[1].attachments.map { it.id })
        assertEquals(listOf(attB.attachmentId), allVersions[2].attachments.map { it.id })

        // Only 2 physical blobs exist despite 4 join-table links across 3 versions
        val managedBlobs = storageManager.listManagedBlobs().getOrNull()!!
        assertEquals(2, managedBlobs.size)
        assertEquals(2, attachmentRepository.getAttachmentReferenceCount(attA.attachmentId))
        assertEquals(2, attachmentRepository.getAttachmentReferenceCount(attB.attachmentId))

        // Select older version v0 -> restores v0 without destroying v1 or v2
        assertTrue(conversationRepository.selectQuestionVersion(convId, userMsg.id, v0Id))
        val afterRestoreV0 = conversationRepository.getMessageById(userMsg.id)!!
        assertEquals(v0Id, afterRestoreV0.activeQuestionVersionId)
        assertEquals("Question v0", afterRestoreV0.content)
        assertEquals(listOf(attA.attachmentId), afterRestoreV0.attachments.map { it.id })
        assertEquals(3, afterRestoreV0.questionVersions.size)

        // Select v2 again -> restores v2 cleanly
        assertTrue(conversationRepository.selectQuestionVersion(convId, userMsg.id, v2.versionId))
        val afterRestoreV2 = conversationRepository.getMessageById(userMsg.id)!!
        assertEquals(v2.versionId, afterRestoreV2.activeQuestionVersionId)
        assertEquals("Question v2", afterRestoreV2.content)
        assertEquals(listOf(attB.attachmentId), afterRestoreV2.attachments.map { it.id })
    }

    @Test
    fun testAnswerVersioning_authoritativeActiveAnswerIdNavigationAndDeleteCompaction() = runBlocking {
        val convId = createSampleConversation("Answers Chat")
        val userMsg = conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Prompt v0",
            promoteDraftAttachments = false
        )
        val qv0 = userMsg.activeQuestionVersionId!!
        val qv1 = conversationRepository.editQuestionCreateVersion(
            conversationId = convId,
            messageId = userMsg.id,
            newContent = "Prompt v1"
        )!!.versionId

        val assistantMsg = conversationRepository.createAssistantMessage(
            conversationId = convId,
            parentUserMessageId = userMsg.id,
            content = "Answer 0 for v0",
            questionVersionId = qv0,
            initialAnswerId = "ans_0"
        )!!
        val av1 = conversationRepository.addAnswerVersion(
            conversationId = convId,
            assistantMessageId = assistantMsg.id,
            content = "Answer 1 retry for v0",
            questionVersionId = qv0,
            answerId = "ans_1"
        )!!
        val av2 = conversationRepository.addAnswerVersion(
            conversationId = convId,
            assistantMessageId = assistantMsg.id,
            content = "Answer 2 for v1",
            questionVersionId = qv1,
            answerId = "ans_2"
        )!!

        assertEquals("ans_2", conversationRepository.getActiveAnswerId(assistantMsg.id))
        assertEquals(2, conversationRepository.getMessageById(assistantMsg.id)!!.activeAnswerIndex)

        // Navigate to older answer ans_0 by ID -> syncs paired user message to qv0
        assertTrue(conversationRepository.selectAnswerVersionById(convId, assistantMsg.id, "ans_0"))
        assertEquals("ans_0", conversationRepository.getActiveAnswerId(assistantMsg.id))
        assertEquals(0, conversationRepository.getMessageById(assistantMsg.id)!!.activeAnswerIndex)
        assertEquals("Answer 0 for v0", conversationRepository.getMessageById(assistantMsg.id)!!.content)
        assertEquals(qv0, conversationRepository.getMessageById(userMsg.id)!!.activeQuestionVersionId)
        assertEquals("Prompt v0", conversationRepository.getMessageById(userMsg.id)!!.content)

        // Navigate back to ans_2 via index convenience API -> syncs paired user message to qv1
        assertTrue(conversationRepository.selectAnswerVersion(convId, assistantMsg.id, 2))
        assertEquals(av2.answerId, conversationRepository.getActiveAnswerId(assistantMsg.id))
        assertEquals(qv1, conversationRepository.getMessageById(userMsg.id)!!.activeQuestionVersionId)

        // Delete middle answer ans_1 -> compacts indices 0..1 while preserving activeAnswerId = ans_2
        assertTrue(conversationRepository.deleteAnswerVersion(av1.answerId))
        openDatabaseAndRepositories()

        val reloadedAssistant = conversationRepository.getMessageById(assistantMsg.id)!!
        assertEquals(listOf("ans_0", "ans_2"), reloadedAssistant.answerHistory.map { it.answerId })
        assertEquals("ans_2", conversationRepository.getActiveAnswerId(assistantMsg.id))
        assertEquals(1, reloadedAssistant.activeAnswerIndex)
        assertEquals("Answer 2 for v1", reloadedAssistant.content)
    }

    @Test
    fun testRejectInvalidCrossMessageAndCrossConversationAssociations() = runBlocking {
        val convA = createSampleConversation("Conv A")
        val convB = createSampleConversation("Conv B")

        val u1 = conversationRepository.createUserMessageWithAttachments(convA, "User 1", promoteDraftAttachments = false)
        val u2 = conversationRepository.createUserMessageWithAttachments(convA, "User 2", promoteDraftAttachments = false)
        val uB = conversationRepository.createUserMessageWithAttachments(convB, "User B", promoteDraftAttachments = false)

        val a1 = conversationRepository.createAssistantMessage(
            conversationId = convA,
            parentUserMessageId = u1.id,
            content = "A1 valid",
            questionVersionId = u1.activeQuestionVersionId,
            initialAnswerId = "a1_ans_0"
        )!!
        val a2 = conversationRepository.createAssistantMessage(
            conversationId = convA,
            parentUserMessageId = u2.id,
            content = "A2 valid",
            questionVersionId = u2.activeQuestionVersionId,
            initialAnswerId = "a2_ans_0"
        )!!

        // Cross-message & cross-conversation question version selection rejected
        assertFalse(conversationRepository.selectQuestionVersion(convA, u1.id, u2.activeQuestionVersionId!!))
        assertFalse(conversationRepository.selectQuestionVersion(convB, u1.id, u1.activeQuestionVersionId!!))
        assertFalse(conversationRepository.selectQuestionVersion(convA, u1.id, "non-existent-qv"))
        assertEquals(u1.activeQuestionVersionId, conversationRepository.getMessageById(u1.id)!!.activeQuestionVersionId)

        // Cross-message, cross-conversation, and nonexistent questionVersionId on answer creation rejected
        assertNull(
            conversationRepository.addAnswerVersion(
                conversationId = convA,
                assistantMessageId = a1.id,
                content = "Cross-message bad",
                questionVersionId = u2.activeQuestionVersionId
            )
        )
        assertNull(
            conversationRepository.addAnswerVersion(
                conversationId = convA,
                assistantMessageId = a1.id,
                content = "Cross-conv bad",
                questionVersionId = uB.activeQuestionVersionId
            )
        )
        assertNull(
            conversationRepository.addAnswerVersion(
                conversationId = convA,
                assistantMessageId = a1.id,
                content = "Missing qv bad",
                questionVersionId = "missing-qv-id"
            )
        )
        // Cross-message answer selection rejected
        assertFalse(conversationRepository.selectAnswerVersionById(convA, a1.id, "a2_ans_0"))
        assertFalse(conversationRepository.selectAnswerVersionById(convB, a1.id, "a1_ans_0"))

        // a1 remained completely clean with only its single valid answer
        assertEquals(1, conversationRepository.getAnswerVersions(a1.id).size)
        assertEquals("a1_ans_0", conversationRepository.getActiveAnswerId(a1.id))
        assertEquals("a2_ans_0", conversationRepository.getActiveAnswerId(a2.id))
    }

    @Test
    fun testAnswerVersion_preservesQuestionContentSnapshotWhenQuestionVersionUnavailable() = runBlocking {
        val convId = createSampleConversation("Snapshot Chat")
        val userMsg = conversationRepository.createUserMessageWithAttachments(convId, "Current Q", promoteDraftAttachments = false)
        val qv1 = conversationRepository.editQuestionCreateVersion(convId, userMsg.id, "Edited Q")!!.versionId
        val assistantMsg = conversationRepository.createAssistantMessage(
            conversationId = convId,
            parentUserMessageId = userMsg.id,
            content = "Answer with linked qv",
            questionVersionId = qv1,
            initialAnswerId = "linked_ans"
        )!!

        // Append snapshot-only answer whose original question version is unavailable (null)
        val unlinked = conversationRepository.addAnswerVersion(
            conversationId = convId,
            assistantMessageId = assistantMsg.id,
            content = "Legacy snapshot answer",
            questionVersionId = null,
            questionContentSnapshot = "Historical question text preserved",
            answerId = "snapshot_ans"
        )!!
        assertEquals("", unlinked.questionVersionId)
        assertEquals("Historical question text preserved", unlinked.questionContent)

        // Selecting the snapshot-only answer must NOT silently guess or switch user message to an unrelated version
        assertTrue(conversationRepository.selectAnswerVersionById(convId, assistantMsg.id, "snapshot_ans"))
        assertEquals(qv1, conversationRepository.getMessageById(userMsg.id)!!.activeQuestionVersionId)

        openDatabaseAndRepositories()
        val reloadedAnswers = conversationRepository.getAnswerVersions(assistantMsg.id)
        val reloadedSnapshot = reloadedAnswers.first { it.answerId == "snapshot_ans" }
        assertEquals("", reloadedSnapshot.questionVersionId)
        assertEquals("Historical question text preserved", reloadedSnapshot.questionContent)
        assertNull(db.answerVersionDao().getAnswerVersionById("snapshot_ans")!!.questionVersionId)
    }

    // -------------------------------------------------------------------------
    // 2. Attachment Lifecycle, Failures & Draft Lifecycle
    // -------------------------------------------------------------------------

    @Test
    fun testImportFailureAndDbPersistenceFailure_cleanUpPhysicalFiles() = runBlocking {
        // Part A: Failing input stream leaves zero DB rows, zero blobs, zero staging files
        val failingStream = object : InputStream() {
            var calls = 0
            override fun read(): Int {
                calls++
                if (calls > 10) throw IOException("Simulated mid-stream read error")
                return 0x41
            }
        }
        val streamFail = attachmentRepository.importAttachment(
            inputStream = failingStream,
            request = AttachmentImportRequest("broken.bin", "application/octet-stream")
        )
        assertTrue(streamFail.isFailure)
        assertTrue(db.attachmentDao().getAllAttachments().isEmpty())
        assertTrue(storageManager.listManagedBlobs().getOrNull()!!.isEmpty())
        assertEquals(0, storageManager.getStorageInfo().getOrNull()!!.stagingArtifactCount)

        // Part B: Physical import succeeds, but Room upsert throws -> physical blob MUST be rolled back!
        val realDao = db.attachmentDao()
        val failingAttachmentDao = object : AttachmentDao by realDao {
            override suspend fun upsertAttachment(attachment: AttachmentEntity) {
                throw IllegalStateException("Simulated SQLite disk full")
            }
        }
        val failingRepo = AttachmentRepository(
            attachmentDao = failingAttachmentDao,
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = storageManager,
            contentAccess = contentAccess,
            ioDispatcher = Dispatchers.IO
        )
        val dbFail = failingRepo.importAttachment(
            inputStream = ByteArrayInputStream("Valid bytes that must be cleaned".toByteArray()),
            request = AttachmentImportRequest("rollback.txt", "text/plain")
        )
        assertTrue(dbFail.isFailure)
        assertTrue(dbFail.errorOrNull() is AttachmentRepositoryError.DatabasePersistenceFailed)
        assertTrue(realDao.getAllAttachments().isEmpty())
        assertTrue(
            "Physical blob must be deleted when Room metadata persistence fails",
            storageManager.listManagedBlobs().getOrNull()!!.isEmpty()
        )
    }

    @Test
    fun testDraftLifecycle_attachDetachMultiReferenceProtectionAndAbandonedCleanup() = runBlocking {
        val conv1 = createSampleConversation("Conv 1")
        val conv2 = createSampleConversation("Conv 2")
        val payload = "Shared draft content".toByteArray()

        val draft1 = attachmentRepository.importDraftAttachment(
            conversationId = conv1,
            inputStream = ByteArrayInputStream(payload),
            request = AttachmentImportRequest("shared.txt", "text/plain")
        ).getOrNull()!!
        val sharedId = draft1.metadata.attachmentId

        // Observe Flow for conv1
        assertEquals(listOf(sharedId), attachmentRepository.observeDraftAttachments(conv1).first().map { it.metadata.attachmentId })

        // Attach same attachment to conv2 draft (and call twice to prove idempotency!)
        assertTrue(attachmentRepository.attachExistingToDraft(conv2, sharedId))
        assertTrue(attachmentRepository.attachExistingToDraft(conv2, sharedId))
        assertEquals(1, attachmentRepository.getDraftAttachments(conv2).size)
        assertEquals(2, attachmentRepository.getAttachmentReferenceCount(sharedId))
        assertEquals(1, storageManager.listManagedBlobs().getOrNull()!!.size)

        // Detach from conv1 -> still referenced by conv2, so physical blob & metadata MUST survive!
        val markedOnFirstDetach = attachmentRepository.detachFromDraft(conv1, sharedId, runImmediateCleanup = true)
        assertFalse(markedOnFirstDetach)
        assertTrue(storageManager.exists(sharedId).getOrNull() == true)
        assertNotNull(attachmentRepository.getAttachmentMetadata(sharedId))

        // Detach final reference from conv2 -> marked PENDING_DELETE and safely deleted off-transaction!
        val markedOnFinalDetach = attachmentRepository.detachFromDraft(conv2, sharedId, runImmediateCleanup = true)
        assertTrue(markedOnFinalDetach)
        assertFalse(storageManager.exists(sharedId).getOrNull() == true)
        assertNull(attachmentRepository.getAttachmentMetadata(sharedId))

        // Abandoned draft cleanup: old draft cleaned up, recent draft preserved
        clockNow.set(1_700_000_000_000L)
        val oldDraft = attachmentRepository.importDraftAttachment(
            conv1,
            ByteArrayInputStream("Old abandoned".toByteArray()),
            AttachmentImportRequest("old.txt", "text/plain")
        ).getOrNull()!!.metadata.attachmentId

        clockNow.set(1_700_000_100_000L)
        val recentDraft = attachmentRepository.importDraftAttachment(
            conv1,
            ByteArrayInputStream("Recent active".toByteArray()),
            AttachmentImportRequest("recent.txt", "text/plain")
        ).getOrNull()!!.metadata.attachmentId

        val cleanupReport = attachmentRepository.cleanupAbandonedDrafts(olderThanEpochMs = 1_700_000_050_000L)
        assertEquals(1, cleanupReport.physicalFilesDeleted)
        assertEquals(1, cleanupReport.metadataRowsDeleted)
        assertNull(attachmentRepository.getAttachmentMetadata(oldDraft))
        assertFalse(storageManager.exists(oldDraft).getOrNull() == true)
        assertNotNull(attachmentRepository.getAttachmentMetadata(recentDraft))
        assertTrue(storageManager.exists(recentDraft).getOrNull() == true)
    }

    @Test
    fun testDraftPromotion_interruptedPromotionRollsBackCleanlyAndRetryIsIdempotent() = runBlocking {
        val convId = createSampleConversation("Promotion Recovery")
        val d1 = attachmentRepository.importDraftAttachment(
            convId, ByteArrayInputStream("Draft 1".toByteArray()), AttachmentImportRequest("d1.txt", "text/plain")
        ).getOrNull()!!.metadata.attachmentId
        val d2 = attachmentRepository.importDraftAttachment(
            convId, ByteArrayInputStream("Draft 2".toByteArray()), AttachmentImportRequest("d2.txt", "text/plain")
        ).getOrNull()!!.metadata.attachmentId

        // Simulate interrupted/failed promotion transaction (missing explicit attachment causes rollback)
        var failed = false
        try {
            conversationRepository.createUserMessageWithAttachments(
                conversationId = convId,
                content = "Will roll back",
                explicitAttachmentIds = listOf("non-existent-attachment-id"),
                promoteDraftAttachments = true,
                messageId = "msg-atomic-1"
            )
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
        // Atomic rollback preserved drafts and created no message
        assertNull(conversationRepository.getMessageById("msg-atomic-1"))
        assertEquals(listOf(d1, d2), attachmentRepository.getDraftAttachments(convId).map { it.metadata.attachmentId })
        assertEquals(AttachmentLifecycleState.DRAFT, attachmentRepository.getAttachmentMetadata(d1)!!.lifecycleState)

        // Retry cleanly with deterministic messageId -> succeeds atomically
        val created = conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Promoted cleanly",
            promoteDraftAttachments = true,
            messageId = "msg-atomic-1",
            initialVersionId = "msg-atomic-1_qv_0"
        )
        assertEquals(listOf(d1, d2), created.attachments.map { it.id })
        assertTrue(attachmentRepository.getDraftAttachments(convId).isEmpty())
        assertEquals(AttachmentLifecycleState.COMMITTED, attachmentRepository.getAttachmentMetadata(d1)!!.lifecycleState)

        // Idempotent retry with same messageId/initialVersionId does not duplicate versions, links, or blobs
        val repeated = conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Promoted cleanly",
            promoteDraftAttachments = true,
            messageId = "msg-atomic-1",
            initialVersionId = "msg-atomic-1_qv_0"
        )
        assertEquals(created.id, repeated.id)
        assertEquals(1, conversationRepository.getQuestionVersions("msg-atomic-1").size)
        assertEquals(2, storageManager.listManagedBlobs().getOrNull()!!.size)
    }

    @Test
    fun testSharedAttachmentDeletion_preservesUntilFinalReferenceRemovedAndRespectsAnswerFk() = runBlocking {
        val convId = createSampleConversation("Shared Cleanup")
        val shared = attachmentRepository.importAttachment(
            ByteArrayInputStream("Shared".toByteArray()), AttachmentImportRequest("shared.pdf", "application/pdf")
        ).getOrNull()!!.attachmentId
        val onlyV0 = attachmentRepository.importAttachment(
            ByteArrayInputStream("Only V0".toByteArray()), AttachmentImportRequest("v0.txt", "text/plain")
        ).getOrNull()!!.attachmentId
        val onlyV1 = attachmentRepository.importAttachment(
            ByteArrayInputStream("Only V1".toByteArray()), AttachmentImportRequest("v1.txt", "text/plain")
        ).getOrNull()!!.attachmentId

        val userMsg = conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Q v0",
            explicitAttachmentIds = listOf(shared, onlyV0),
            promoteDraftAttachments = false
        )
        val v0Id = userMsg.activeQuestionVersionId!!
        val v1Id = conversationRepository.editQuestionCreateVersion(
            conversationId = convId,
            messageId = userMsg.id,
            newContent = "Q v1",
            retainedAttachmentIds = listOf(shared, onlyV1)
        )!!.versionId

        // Link an assistant answer to v0 -> FK ON DELETE NO ACTION must block deleting v0!
        val assistantMsg = conversationRepository.createAssistantMessage(
            conversationId = convId,
            parentUserMessageId = userMsg.id,
            content = "Answer referencing v0",
            questionVersionId = v0Id,
            initialAnswerId = "ans_v0"
        )!!
        assertFalse(conversationRepository.deleteQuestionVersion(v0Id))
        assertTrue(storageManager.exists(onlyV0).getOrNull() == true)
        assertTrue(storageManager.exists(shared).getOrNull() == true)

        // Delete the referencing answer first -> now v0 can be deleted cleanly
        assertTrue(conversationRepository.deleteAnswerVersion("ans_v0"))
        assertTrue(conversationRepository.deleteQuestionVersion(v0Id))

        // onlyV0 had zero remaining references -> cleaned up both physically and in Room!
        assertNull(attachmentRepository.getAttachmentMetadata(onlyV0))
        assertFalse(storageManager.exists(onlyV0).getOrNull() == true)

        // shared is STILL referenced by v1 -> MUST remain intact on disk and in Room!
        assertNotNull(attachmentRepository.getAttachmentMetadata(shared))
        assertEquals(AttachmentLifecycleState.COMMITTED, attachmentRepository.getAttachmentMetadata(shared)!!.lifecycleState)
        assertTrue(storageManager.exists(shared).getOrNull() == true)
        assertEquals(1, attachmentRepository.getAttachmentReferenceCount(shared))

        // Now add an answer referencing v1 and delete the entire conversation ->
        // deleteConversation deletes answer_versions first cleanly, cascades v1, and cleans up shared + onlyV1!
        assertNotNull(
            conversationRepository.addAnswerVersion(
                conversationId = convId,
                assistantMessageId = assistantMsg.id,
                content = "Answer referencing v1",
                questionVersionId = v1Id,
                answerId = "ans_v1"
            )
        )
        conversationRepository.deleteConversation(convId)

        assertNull(conversationRepository.getConversation(convId))
        assertNull(attachmentRepository.getAttachmentMetadata(shared))
        assertNull(attachmentRepository.getAttachmentMetadata(onlyV1))
        assertTrue(storageManager.listManagedBlobs().getOrNull()!!.isEmpty())
    }

    // -------------------------------------------------------------------------
    // 3. Garbage Collection & Crash Recovery
    // -------------------------------------------------------------------------

    @Test
    fun testGc_recoversInterruptedPendingDeleteAndMissingPhysicalFileAndStagingFiles() = runBlocking {
        val attA = attachmentRepository.importAttachment(
            ByteArrayInputStream("Interrupted before physical delete".toByteArray()),
            AttachmentImportRequest("a.txt", "text/plain")
        ).getOrNull()!!.attachmentId
        val attB = attachmentRepository.importAttachment(
            ByteArrayInputStream("Interrupted after physical delete".toByteArray()),
            AttachmentImportRequest("b.txt", "text/plain")
        ).getOrNull()!!.attachmentId

        // Crash state 1: attA marked PENDING_DELETE, physical blob still present
        assertTrue(db.attachmentDao().markPendingDeleteIfUnreferenced(attA))
        // Crash state 2: attB marked PENDING_DELETE, physical blob already deleted before crash
        assertTrue(db.attachmentDao().markPendingDeleteIfUnreferenced(attB))
        assertTrue(storageManager.deleteAttachment(attB).isSuccess)

        // Leftover staging temp file from interrupted import
        val stagingFile = File(tempFilesDir, "attachments/staging/crash_leftover.tmp")
        stagingFile.parentFile?.mkdirs()
        stagingFile.writeText("partial bytes")

        // Reopen DB (cold restart) and run startup recovery
        openDatabaseAndRepositories()
        val report = attachmentRepository.recoverPendingOperations(
            stagingMinAgeMs = 0L,
            reconcileOrphanBlobs = false
        )

        assertFalse(report.hasFailures)
        assertEquals(1, report.stagingCleanup?.deletedCount)
        assertEquals(2, report.pendingCandidatesExamined)
        assertEquals(1, report.physicalFilesDeleted) // attA deleted physically; attB was already gone
        assertEquals(2, report.metadataRowsDeleted)  // both attA and attB metadata finalized cleanly
        assertNull(attachmentRepository.getAttachmentMetadata(attA))
        assertNull(attachmentRepository.getAttachmentMetadata(attB))
        assertFalse(storageManager.exists(attA).getOrNull() == true)
        assertFalse(stagingFile.exists())
    }

    @Test
    fun testGc_preventsDeletionWhenLiveReferenceExistsAndRechecksBeforePhysicalAndMetadataDelete() = runBlocking {
        val convId = createSampleConversation("GC Reference Recheck")
        val attLive = attachmentRepository.importAttachment(
            ByteArrayInputStream("Live referenced payload".toByteArray()),
            AttachmentImportRequest("live.txt", "text/plain")
        ).getOrNull()!!.attachmentId
        val attRevived = attachmentRepository.importAttachment(
            ByteArrayInputStream("Revived before physical delete".toByteArray()),
            AttachmentImportRequest("revived.txt", "text/plain")
        ).getOrNull()!!.attachmentId

        // Link attLive to a committed question version, then artificially corrupt its state to PENDING_DELETE
        conversationRepository.createUserMessageWithAttachments(
            conversationId = convId,
            content = "Uses attLive",
            explicitAttachmentIds = listOf(attLive),
            promoteDraftAttachments = false
        )
        db.attachmentDao().updateLifecycleState(attLive, AttachmentLifecycleState.PENDING_DELETE)

        // Mark attRevived as PENDING_DELETE (0 refs), then revive it by attaching to draft BEFORE GC runs
        assertTrue(db.attachmentDao().markPendingDeleteIfUnreferenced(attRevived))
        assertTrue(attachmentRepository.attachExistingToDraft(convId, attRevived))

        val deleteCalls = AtomicInteger(0)
        val spyStorage = object : AttachmentStorageManager by storageManager {
            override suspend fun deleteAttachment(attachmentId: String): AttachmentStorageResult<Boolean> {
                deleteCalls.incrementAndGet()
                return storageManager.deleteAttachment(attachmentId)
            }
        }
        val spyRepo = AttachmentRepository(
            attachmentDao = db.attachmentDao(),
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = spyStorage,
            contentAccess = contentAccess,
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.get() }
        )

        // Attempt direct candidate cleanup AND full GC -> neither attLive nor attRevived may be deleted!
        val candidateReport = spyRepo.deleteCandidateAttachmentsSafely(listOf(attLive, attRevived))
        assertEquals(0, deleteCalls.get())
        assertEquals(0, candidateReport.physicalFilesDeleted)
        assertEquals(0, candidateReport.metadataRowsDeleted)
        assertEquals(AttachmentLifecycleState.COMMITTED, attachmentRepository.getAttachmentMetadata(attLive)!!.lifecycleState)
        assertEquals(AttachmentLifecycleState.DRAFT, attachmentRepository.getAttachmentMetadata(attRevived)!!.lifecycleState)
        assertTrue(storageManager.exists(attLive).getOrNull() == true)
        assertTrue(storageManager.exists(attRevived).getOrNull() == true)

        // Now test race during physical delete window: once GC claims DELETING before physical
        // deletion, concurrent re-attachment MUST be rejected (returning false) so no live
        // reference can ever point to a physically deleted blob!
        val attRace = attachmentRepository.importAttachment(
            ByteArrayInputStream("Race test".toByteArray()),
            AttachmentImportRequest("race.txt", "text/plain")
        ).getOrNull()!!.attachmentId
        assertTrue(db.attachmentDao().markPendingDeleteIfUnreferenced(attRace))

        var concurrentAttachSucceeded: Boolean? = null
        val raceStorage = object : AttachmentStorageManager by storageManager {
            override suspend fun deleteAttachment(attachmentId: String): AttachmentStorageResult<Boolean> {
                if (attachmentId == attRace) {
                    // Attempt concurrent re-reference during the physical delete window
                    concurrentAttachSucceeded = db.draftAttachmentDao()
                        .attachExistingToDraftAtomically(convId, attRace, clockNow.get())
                }
                return storageManager.deleteAttachment(attachmentId)
            }
        }
        val raceRepo = AttachmentRepository(
            attachmentDao = db.attachmentDao(),
            draftAttachmentDao = db.draftAttachmentDao(),
            storageManager = raceStorage,
            contentAccess = contentAccess,
            ioDispatcher = Dispatchers.IO,
            clock = { clockNow.get() }
        )
        val raceReport = raceRepo.deleteCandidateAttachmentsSafely(listOf(attRace))
        assertEquals(false, concurrentAttachSucceeded)
        assertEquals(1, raceReport.physicalFilesDeleted)
        assertEquals(1, raceReport.metadataRowsDeleted)
        assertEquals(0, raceReport.restoredBecauseReferenced)
        assertNull(attachmentRepository.getAttachmentMetadata(attRace))
        assertFalse(db.draftAttachmentDao().isAttachedToDraft(convId, attRace))
        assertEquals(false, storageManager.exists(attRace).getOrNull())
    }

    @Test
    fun testGc_preservesUnknownForeignFilesAndReconcilesOrphanBlobsConservatively() = runBlocking {
        // Initialize storage dirs
        assertTrue(storageManager.initialize().isSuccess)
        val blobsDir = File(tempFilesDir, "attachments/blobs")
        val rootAttachmentsDir = File(tempFilesDir, "attachments")

        // Plant unknown / foreign files that GC MUST NEVER touch
        val foreignTxt = File(blobsDir, "foreign_notes.txt").apply { writeText("do not delete") }
        val foreignPdf = File(blobsDir, "custom_report.pdf").apply { writeText("keep me") }
        val nonUuidBlob = File(blobsDir, "not-a-uuid.blob").apply { writeText("keep me too") }
        val siblingFile = File(rootAttachmentsDir, "user_marker.txt").apply { writeText("keep sibling") }

        // Create 3 physical orphan blobs (no matching Room rows!)
        val recentOrphan = storageManager.importFromStream(
            ByteArrayInputStream("recent orphan".toByteArray()),
            AttachmentImportRequest("recent.bin", "application/octet-stream")
        ).getOrNull()!!.attachmentId

        val journalProtectedOrphan = storageManager.importFromStream(
            ByteArrayInputStream("journal protected orphan".toByteArray()),
            AttachmentImportRequest("journaled.bin", "application/octet-stream")
        ).getOrNull()!!

        val agedUnjournaledOrphan = storageManager.importFromStream(
            ByteArrayInputStream("aged unjournaled orphan".toByteArray()),
            AttachmentImportRequest("aged.bin", "application/octet-stream")
        ).getOrNull()!!.attachmentId

        // Backdate timestamps on journalProtectedOrphan and agedUnjournaledOrphan so they exceed grace period,
        // while keeping recentOrphan fresh inside the grace period
        val now = System.currentTimeMillis()
        val oldTimestamp = now - 30L * 60L * 1000L // 30 minutes ago
        File(blobsDir, "${journalProtectedOrphan.attachmentId}.blob").setLastModified(oldTimestamp)
        File(blobsDir, "${journalProtectedOrphan.attachmentId}.meta.json").setLastModified(oldTimestamp)
        File(blobsDir, "$agedUnjournaledOrphan.blob").setLastModified(oldTimestamp)
        File(blobsDir, "$agedUnjournaledOrphan.meta.json").setLastModified(oldTimestamp)
        File(blobsDir, "$recentOrphan.blob").setLastModified(now)
        File(blobsDir, "$recentOrphan.meta.json").setLastModified(now)

        // Write an actual Migration5To6Journal containing ONLY journalProtectedOrphan
        val journalFile = Migration5To6Journal.defaultFile(tempFilesDir)
        Migration5To6Journal(journalFile).appendAndSync(
            MigrationJournalEntry(
                attachmentId = journalProtectedOrphan.attachmentId,
                legacyKeyFingerprint = "legacy-key-1",
                sha256 = journalProtectedOrphan.sha256,
                originalFileName = journalProtectedOrphan.originalFileName,
                mimeType = journalProtectedOrphan.mimeType,
                fileSizeBytes = journalProtectedOrphan.sizeBytes
            )
        )

        clockNow.set(now)
        openDatabaseAndRepositories(
            protectedIdsProvider = {
                Migration5To6Journal(journalFile).readEntries().map { it.attachmentId }.toSet()
            }
        )

        val gcReport = attachmentRepository.runGarbageCollection(
            cleanupStaging = true,
            stagingMinAgeMs = 0L,
            unreferencedSweepGracePeriodMs = 10L * 60L * 1000L,
            reconcileOrphanBlobs = true,
            orphanBlobMinAgeMs = 10L * 60L * 1000L
        )

        assertFalse(gcReport.hasFailures)
        // Foreign / unknown files untouched!
        assertTrue(foreignTxt.exists())
        assertTrue(foreignPdf.exists())
        assertTrue(nonUuidBlob.exists())
        assertTrue(siblingFile.exists())
        // Recent orphan preserved by grace period!
        assertEquals(1, gcReport.orphanBlobsSkippedGracePeriod)
        assertTrue(storageManager.exists(recentOrphan).getOrNull() == true)
        // Journal-protected orphan preserved!
        assertEquals(1, gcReport.orphanBlobsSkippedProtected)
        assertTrue(storageManager.exists(journalProtectedOrphan.attachmentId).getOrNull() == true)
        // Aged unjournaled orphan safely cleaned up (proving GC does NOT treat journal as complete inventory)!
        assertEquals(1, gcReport.orphanBlobsDeleted)
        assertFalse(storageManager.exists(agedUnjournaledOrphan).getOrNull() == true)
    }

    @Test
    fun testStorageMigrationIssues_queriedThroughRepositories() = runBlocking {
        val conv1 = createSampleConversation("Migrated Conv 1")
        val conv2 = createSampleConversation("Migrated Conv 2")

        db.migrationIssueDao().insertIssue(
            StorageMigrationIssueEntity(
                migrationVersion = 6,
                conversationId = conv1,
                messageId = "m1",
                attachmentId = "att1",
                originalFileName = "broken.pdf",
                issueCode = "MISSING_SOURCE_FILE",
                detail = "Legacy file no longer existed during v5->v6 migration"
            )
        )
        db.migrationIssueDao().insertIssue(
            StorageMigrationIssueEntity(
                migrationVersion = 6,
                conversationId = conv2,
                messageId = "m2",
                attachmentId = "att2",
                originalFileName = "corrupt.png",
                issueCode = "INVALID_BASE64",
                detail = "Legacy Base64 string was truncated"
            )
        )

        assertEquals(2, conversationRepository.getStorageMigrationIssues().size)
        val conv1Issues = attachmentRepository.getStorageMigrationIssues(conv1)
        assertEquals(1, conv1Issues.size)
        assertEquals("MISSING_SOURCE_FILE", conv1Issues[0].issueCode)
        assertEquals("broken.pdf", conv1Issues[0].originalFileName)
    }
}
