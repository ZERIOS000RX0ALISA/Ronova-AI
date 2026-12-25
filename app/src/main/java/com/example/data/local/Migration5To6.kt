package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.data.storage.AttachmentContentAccess
import com.example.data.storage.AttachmentImportRequest
import com.example.data.storage.AttachmentStorageError
import com.example.data.storage.AttachmentStorageManager
import com.example.data.storage.AttachmentStorageResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.util.UUID

/**
 * Thrown when a filesystem or storage-layer failure occurs during v5 -> v6 migration,
 * signalling that the database transaction must roll back rather than reporting success.
 */
class MigrationStorageException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/**
 * Test-only marker exception simulating immediate process termination (e.g., SIGKILL / LMK)
 * where in-process `catch` rollback does NOT run, while SQLite rolls back the uncommitted
 * transaction on reopen and finalized physical blobs + journal entries remain on disk.
 */
internal class SimulatedProcessDeathException(
    message: String = "Simulated process termination before SQLite commit"
) : RuntimeException(message)

/**
 * Summary of a completed Room v5 -> v6 migration run.
 */
data class Migration5To6Summary(
    val messagesMigrated: Int,
    val questionVersionsCreated: Int,
    val answerVersionsCreated: Int,
    val attachmentsConverted: Int,
    val attachmentsDeduplicated: Int,
    val attachmentsReusedFromJournal: Int = 0,
    val unrecoverableAttachmentsPreserved: Int,
    val issuesRecorded: Int,
    val maxMaterializedJsonStringChars: Int = 0
)

/**
 * Controlled, data-preserving migration from Room v5 to metadata-only normalized Room v6.
 *
 * Guarantees:
 * - Preserves `endpoint_profiles`, `category_active_profiles`, `workspaces`, `app_settings`,
 *   and `conversations` without destructive deletion.
 * - Reads legacy JSON columns incrementally with CursorWindow-safe chunked SQLite reads.
 * - Streams recoverable legacy attachment payloads into Phase 1 [AttachmentStorageManager]
 *   and verifies integrity via [AttachmentContentAccess] before recording metadata.
 * - Persists a durable `fsync`ed migration journal (`migration_v5_v6.journal`) immediately after
 *   each physical blob finalization so that if Android kills the process before SQLite commits,
 *   the retry verifies and deterministically reuses already-finalized blobs without creating
 *   duplicates or touching any non-journaled blobs.
 * - Deduplicates repeated attachment copies across `attachmentsJson` and `questionVersionsJson`
 *   into a single physical blob + single `attachments` row referenced via `question_version_attachments`.
 * - Preserves unrecoverable/corrupt legacy attachments as metadata + diagnostic records in
 *   `storage_migration_issues` without fabricating content or silently dropping them.
 * - Rolls back all uncommitted newly-created physical blobs on caught in-process exceptions
 *   and rethrows so SQLite rolls back the transaction cleanly, leaving the v5 DB intact for retry.
 */
class Migration5To6 internal constructor(
    private val storageManager: AttachmentStorageManager,
    private val contentAccess: AttachmentContentAccess,
    private val context: Context? = null,
    private val tempScratchDir: File? = null,
    internal val journalFile: File? = context?.applicationContext?.filesDir?.let { Migration5To6Journal.defaultFile(it) },
    private val onAfterBlobFinalizedHook: ((attachmentId: String) -> Unit)? = null,
    private val onBeforeCommitHook: (() -> Unit)? = null,
    private val onMigrationComplete: ((Migration5To6Summary) -> Unit)? = null
) : Migration(5, 6) {

    constructor(
        storageManager: AttachmentStorageManager,
        contentAccess: AttachmentContentAccess,
        context: Context? = null
    ) : this(
        storageManager = storageManager,
        contentAccess = contentAccess,
        context = context,
        tempScratchDir = context?.applicationContext?.cacheDir,
        journalFile = context?.applicationContext?.filesDir?.let { Migration5To6Journal.defaultFile(it) },
        onAfterBlobFinalizedHook = null,
        onBeforeCommitHook = null,
        onMigrationComplete = null
    )

    private data class LegacyMessageScalar(
        val id: String,
        val conversationId: String,
        val role: String,
        val content: String,
        val reasoningContent: String?,
        val thoughtDurationSeconds: Int?,
        val createdAt: Long,
        val activeQuestionVersionId: String?,
        val activeAnswerIndex: Int,
        val parentUserMessageId: String?,
        val generationStatus: String
    )

    private data class ContentDedupKey(
        val sha256: String,
        val originalFileName: String,
        val mimeType: String
    )

    private data class LegacyDedupKey(
        val legacyId: String,
        val name: String,
        val mimeType: String,
        val declaredSizeBytes: Long
    )

    private data class MigratedQvSummary(
        val originalLegacyVersionId: String,
        val persistedVersionId: String,
        val content: String
    )

    private class MigrationContext(
        val journal: Migration5To6Journal?
    ) {
        val newlyCreatedPhysicalBlobIds = mutableListOf<String>()
        val priorJournalEntries = mutableListOf<MigrationJournalEntry>()
        val reusableJournalByLegacyKey = mutableMapOf<String, MigrationJournalEntry>()
        val reusedJournalBlobIds = mutableSetOf<String>()
        val dedupByLegacyKey = mutableMapOf<LegacyDedupKey, String>()
        val dedupByContentKey = mutableMapOf<ContentDedupKey, String>()
        val insertedAttachmentIds = mutableSetOf<String>()
        val insertedMessageIds = mutableSetOf<String>()
        val insertedQuestionVersionIds = mutableSetOf<String>()
        val insertedAnswerIds = mutableSetOf<String>()
        val userVersionsByMessageId = mutableMapOf<String, List<MigratedQvSummary>>()
        val lastUserMessageByConversation = mutableMapOf<String, String>()
        val pendingParentUpdates = mutableListOf<Pair<String, String>>()

        var messagesMigrated = 0
        var questionVersionsCreated = 0
        var answerVersionsCreated = 0
        var attachmentsConverted = 0
        var attachmentsDeduplicated = 0
        var attachmentsReusedFromJournal = 0
        var unrecoverableAttachmentsPreserved = 0
        var issuesRecorded = 0
        var maxMaterializedJsonStringChars = 0

        fun recordMaxMaterializedChars(chars: Int) {
            if (chars > maxMaterializedJsonStringChars) {
                maxMaterializedJsonStringChars = chars
            }
        }
    }

    override fun migrate(db: SupportSQLiteDatabase) {
        val journal = journalFile?.let { Migration5To6Journal(it) }
        val state = MigrationContext(journal)
        try {
            // 1. Ensure Phase 1 physical storage is initialized before altering any DB table
            val initResult = runBlocking(Dispatchers.IO) { storageManager.initialize() }
            if (initResult is AttachmentStorageResult.Failure) {
                throw MigrationStorageException(
                    "Attachment storage initialization failed prior to Room v6 migration: ${initResult.error.message}"
                )
            }
            // Sweep any abandoned staging artifacts left by prior interrupted runs (never touches blobs/)
            runBlocking(Dispatchers.IO) { storageManager.cleanupAbandonedStagingFiles(0L) }

            // 1b. Recover any durable journal entries left by a prior process-killed v5 -> v6 attempt.
            //     Because Room only invokes Migration(5, 6) when SQLite is still at v5, any blob
            //     recorded in this journal was created by an uncommitted attempt and can be verified
            //     and reused safely without creating duplicates or touching non-journaled blobs.
            loadAndVerifyPriorJournalEntries(state)

            // 2. Preserve conversations, workspaces, endpoint_profiles, category_active_profiles, app_settings.
            //    Add the new composite index on conversations.
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversations_workspaceId` ON `conversations` (`workspaceId`)")
            db.execSQL("CREATE INDEX IF NOT EXISTS `index_conversations_workspaceId_updatedAt` ON `conversations` (`workspaceId`, `updatedAt`)")

            // 3. Rename legacy v5 messages table and drop old index name before creating normalized v6 tables
            db.execSQL("ALTER TABLE `messages` RENAME TO `messages_legacy_v5`")
            db.execSQL("DROP INDEX IF EXISTS `index_messages_conversationId`")

            // 4. Create all Room v6 normalized tables and indexes (exact Room schema match)
            createV6Schema(db)

            // 5. Load valid conversation IDs to guard against orphan legacy message rows
            val validConversationIds = loadValidConversationIds(db)

            // 6. Stream/process legacy message rows using lightweight scalar query (NEVER SELECT JSON blobs here)
            val legacyMessages = loadLegacyMessageScalars(db)
            for (msg in legacyMessages) {
                migrateMessageRow(db, msg, validConversationIds, state)
            }

            // 7. Resolve any deferred parentUserMessageId links (e.g., out-of-order timestamps)
            for ((assistantId, parentUserId) in state.pendingParentUpdates) {
                if (parentUserId in state.insertedMessageIds) {
                    val values = ContentValues().apply {
                        put("parentUserMessageId", parentUserId)
                    }
                    db.update("messages", SQLiteDatabase.CONFLICT_ABORT, values, "id = ?", arrayOf(assistantId))
                }
            }

            // 8. Drop legacy v5 messages table only after all rows are converted
            db.execSQL("DROP TABLE `messages_legacy_v5`")

            // 9. Enforce foreign-key consistency verification before commit
            verifyForeignKeyIntegrity(db)

            // 10. Optional test hook to simulate pre-commit failure / interruption
            onBeforeCommitHook?.invoke()

            // 11. Remove ONLY unreused journaled blobs left by a prior killed attempt (never non-journaled blobs).
            //     Note: The journal file itself is deleted AFTER SQLite commits (in AppDatabase Callback.onOpen).
            cleanupUnreusedPriorJournalBlobs(state)

            onMigrationComplete?.invoke(
                Migration5To6Summary(
                    messagesMigrated = state.messagesMigrated,
                    questionVersionsCreated = state.questionVersionsCreated,
                    answerVersionsCreated = state.answerVersionsCreated,
                    attachmentsConverted = state.attachmentsConverted,
                    attachmentsDeduplicated = state.attachmentsDeduplicated,
                    attachmentsReusedFromJournal = state.attachmentsReusedFromJournal,
                    unrecoverableAttachmentsPreserved = state.unrecoverableAttachmentsPreserved,
                    issuesRecorded = state.issuesRecorded,
                    maxMaterializedJsonStringChars = state.maxMaterializedJsonStringChars
                )
            )
        } catch (t: Throwable) {
            if (t !is SimulatedProcessDeathException) {
                rollbackUncommittedBlobs(state)
            }
            throw t
        }
    }

    private fun createV6Schema(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `messages` (
                `id` TEXT NOT NULL,
                `conversationId` TEXT NOT NULL,
                `role` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `reasoningContent` TEXT,
                `thoughtDurationSeconds` INTEGER,
                `createdAt` INTEGER NOT NULL,
                `activeQuestionVersionId` TEXT,
                `activeAnswerId` TEXT,
                `activeAnswerIndex` INTEGER NOT NULL,
                `parentUserMessageId` TEXT,
                `generationStatus` TEXT NOT NULL,
                PRIMARY KEY(`id`),
                FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`parentUserMessageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_conversationId` ON `messages` (`conversationId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_conversationId_createdAt` ON `messages` (`conversationId`, `createdAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_parentUserMessageId` ON `messages` (`parentUserMessageId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_activeQuestionVersionId` ON `messages` (`activeQuestionVersionId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_activeAnswerId` ON `messages` (`activeAnswerId`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `attachments` (
                `attachmentId` TEXT NOT NULL,
                `originalFileName` TEXT NOT NULL,
                `mimeType` TEXT NOT NULL,
                `fileSizeBytes` INTEGER NOT NULL,
                `sha256` TEXT,
                `storageRef` TEXT,
                `attachmentType` TEXT NOT NULL,
                `lineCount` INTEGER,
                `availabilityStatus` TEXT NOT NULL,
                `lifecycleState` TEXT NOT NULL,
                `migrationNotes` TEXT,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`attachmentId`)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_sha256` ON `attachments` (`sha256`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_availabilityStatus` ON `attachments` (`availabilityStatus`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_lifecycleState` ON `attachments` (`lifecycleState`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_attachments_createdAt` ON `attachments` (`createdAt`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `question_versions` (
                `versionId` TEXT NOT NULL,
                `messageId` TEXT NOT NULL,
                `versionIndex` INTEGER NOT NULL,
                `content` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`versionId`),
                FOREIGN KEY(`messageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_question_versions_messageId_versionIndex` ON `question_versions` (`messageId`, `versionIndex`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_versions_messageId_createdAt` ON `question_versions` (`messageId`, `createdAt`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `question_version_attachments` (
                `questionVersionId` TEXT NOT NULL,
                `attachmentId` TEXT NOT NULL,
                `displayOrder` INTEGER NOT NULL,
                `attachedAt` INTEGER NOT NULL,
                PRIMARY KEY(`questionVersionId`, `attachmentId`),
                FOREIGN KEY(`questionVersionId`) REFERENCES `question_versions`(`versionId`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`attachmentId`) REFERENCES `attachments`(`attachmentId`) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_version_attachments_attachmentId` ON `question_version_attachments` (`attachmentId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_question_version_attachments_questionVersionId_displayOrder` ON `question_version_attachments` (`questionVersionId`, `displayOrder`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `draft_attachments` (
                `conversationId` TEXT NOT NULL,
                `attachmentId` TEXT NOT NULL,
                `displayOrder` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`conversationId`, `attachmentId`),
                FOREIGN KEY(`conversationId`) REFERENCES `conversations`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`attachmentId`) REFERENCES `attachments`(`attachmentId`) ON UPDATE NO ACTION ON DELETE RESTRICT
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_draft_attachments_attachmentId` ON `draft_attachments` (`attachmentId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_draft_attachments_conversationId_displayOrder` ON `draft_attachments` (`conversationId`, `displayOrder`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `answer_versions` (
                `answerId` TEXT NOT NULL,
                `assistantMessageId` TEXT NOT NULL,
                `questionVersionId` TEXT,
                `answerIndex` INTEGER NOT NULL,
                `questionContentSnapshot` TEXT NOT NULL,
                `content` TEXT NOT NULL,
                `reasoningContent` TEXT,
                `thoughtDurationSeconds` INTEGER,
                `providerType` TEXT,
                `modelName` TEXT,
                `generationStatus` TEXT NOT NULL,
                `createdAt` INTEGER NOT NULL,
                PRIMARY KEY(`answerId`),
                FOREIGN KEY(`assistantMessageId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE,
                FOREIGN KEY(`questionVersionId`) REFERENCES `question_versions`(`versionId`) ON UPDATE NO ACTION ON DELETE NO ACTION
            )
            """.trimIndent()
        )
        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_answer_versions_assistantMessageId_answerIndex` ON `answer_versions` (`assistantMessageId`, `answerIndex`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_versions_assistantMessageId_createdAt` ON `answer_versions` (`assistantMessageId`, `createdAt`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_answer_versions_questionVersionId` ON `answer_versions` (`questionVersionId`)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS `storage_migration_issues` (
                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                `migrationVersion` INTEGER NOT NULL,
                `conversationId` TEXT,
                `messageId` TEXT,
                `questionVersionId` TEXT,
                `attachmentId` TEXT,
                `originalFileName` TEXT,
                `issueCode` TEXT NOT NULL,
                `detail` TEXT NOT NULL,
                `recordedAt` INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_storage_migration_issues_conversationId` ON `storage_migration_issues` (`conversationId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_storage_migration_issues_messageId` ON `storage_migration_issues` (`messageId`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_storage_migration_issues_attachmentId` ON `storage_migration_issues` (`attachmentId`)")
    }

    private fun loadValidConversationIds(db: SupportSQLiteDatabase): Set<String> {
        val ids = mutableSetOf<String>()
        db.query("SELECT id FROM conversations").use { cursor ->
            while (cursor.moveToNext()) {
                ids.add(cursor.getString(0))
            }
        }
        return ids
    }

    private fun loadLegacyMessageScalars(db: SupportSQLiteDatabase): List<LegacyMessageScalar> {
        val rows = mutableListOf<LegacyMessageScalar>()
        db.query(
            """
            SELECT id, conversationId, role, content, reasoningContent, thoughtDurationSeconds,
                   createdAt, activeQuestionVersionId, activeAnswerIndex, parentUserMessageId, generationStatus
            FROM messages_legacy_v5
            ORDER BY createdAt ASC, rowid ASC
            """.trimIndent()
        ).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    LegacyMessageScalar(
                        id = c.getString(0),
                        conversationId = c.getString(1),
                        role = c.getString(2),
                        content = c.getString(3) ?: "",
                        reasoningContent = if (c.isNull(4)) null else c.getString(4),
                        thoughtDurationSeconds = if (c.isNull(5)) null else c.getInt(5),
                        createdAt = c.getLong(6),
                        activeQuestionVersionId = if (c.isNull(7)) null else c.getString(7),
                        activeAnswerIndex = if (c.isNull(8)) 0 else c.getInt(8),
                        parentUserMessageId = if (c.isNull(9)) null else c.getString(9),
                        generationStatus = if (c.isNull(10)) "COMPLETED" else c.getString(10)
                    )
                )
            }
        }
        return rows
    }

    private fun migrateMessageRow(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        validConversationIds: Set<String>,
        state: MigrationContext
    ) {
        if (msg.conversationId !in validConversationIds) {
            recordIssue(
                db = db,
                state = state,
                conversationId = msg.conversationId,
                messageId = msg.id,
                issueCode = ISSUE_ORPHAN_MESSAGE,
                detail = "Legacy message referenced missing conversationId '${msg.conversationId}' and could not be linked under FK enforcement."
            )
            return
        }

        // Resolve parentUserMessageId safely for FK constraint
        val resolvedParentId = if (msg.role == "assistant") {
            msg.parentUserMessageId ?: state.lastUserMessageByConversation[msg.conversationId]
        } else {
            msg.parentUserMessageId
        }
        val immediateParentId = if (resolvedParentId != null && resolvedParentId in state.insertedMessageIds) {
            resolvedParentId
        } else {
            if (resolvedParentId != null && resolvedParentId != msg.id) {
                state.pendingParentUpdates.add(msg.id to resolvedParentId)
            }
            null
        }

        val messageValues = ContentValues().apply {
            put("id", msg.id)
            put("conversationId", msg.conversationId)
            put("role", msg.role)
            put("content", msg.content)
            if (msg.reasoningContent != null) put("reasoningContent", msg.reasoningContent) else putNull("reasoningContent")
            if (msg.thoughtDurationSeconds != null) put("thoughtDurationSeconds", msg.thoughtDurationSeconds) else putNull("thoughtDurationSeconds")
            put("createdAt", msg.createdAt)
            putNull("activeQuestionVersionId")
            putNull("activeAnswerId")
            put("activeAnswerIndex", msg.activeAnswerIndex.coerceAtLeast(0))
            if (immediateParentId != null) put("parentUserMessageId", immediateParentId) else putNull("parentUserMessageId")
            put("generationStatus", msg.generationStatus.ifBlank { "COMPLETED" })
        }
        db.insert("messages", SQLiteDatabase.CONFLICT_ABORT, messageValues)
        state.insertedMessageIds.add(msg.id)
        state.messagesMigrated++

        when (msg.role) {
            "user" -> {
                state.lastUserMessageByConversation[msg.conversationId] = msg.id
                migrateUserMessageVersionsAndAttachments(db, msg, state)
            }
            "assistant" -> {
                migrateAssistantAnswerHistory(db, msg, resolvedParentId, state)
                migrateUnexpectedNonUserAttachments(db, msg, state)
            }
            else -> {
                migrateUnexpectedNonUserAttachments(db, msg, state)
            }
        }
    }

    private fun migrateUserMessageVersionsAndAttachments(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        state: MigrationContext
    ) {
        val topLevelResult = readLegacyAttachmentsSafely(db, msg, state)
        val qvResult = readLegacyQuestionVersionsSafely(db, msg, state)
        try {
            val topLevelAttachments = topLevelResult.attachments
            val parsedQuestionVersions = qvResult.versions

            val effectiveVersions: List<LegacyQuestionVersionRecord> = if (parsedQuestionVersions.isNotEmpty()) {
                // If outer questionVersionsJson was partially corrupted and the active version recorded on the
                // scalar message row wasn't among the recovered entries, preserve the real active row as well
                // (never fabricating missing historical versions).
                val activeId = msg.activeQuestionVersionId?.takeIf { it.isNotBlank() }
                val activeMissingAfterOuterError = qvResult.outerError != null &&
                    activeId != null &&
                    parsedQuestionVersions.none { it.versionId == activeId } &&
                    (msg.content.isNotEmpty() || topLevelAttachments.isNotEmpty())
                if (activeMissingAfterOuterError) {
                    parsedQuestionVersions + LegacyQuestionVersionRecord(
                        versionId = activeId,
                        content = msg.content,
                        createdAt = msg.createdAt,
                        attachments = topLevelAttachments
                    )
                } else {
                    parsedQuestionVersions
                }
            } else {
                listOf(
                    LegacyQuestionVersionRecord(
                        versionId = msg.activeQuestionVersionId?.takeIf { it.isNotBlank() } ?: "${msg.id}_qv_0",
                        content = msg.content,
                        createdAt = msg.createdAt,
                        attachments = topLevelAttachments
                    )
                )
            }

            val migratedSummaries = mutableListOf<MigratedQvSummary>()
            var resolvedActiveQvId: String? = null

            for ((versionIdx, legacyQv) in effectiveVersions.withIndex()) {
                val persistedVersionId = allocateUniqueId(legacyQv.versionId, "${msg.id}_qv_$versionIdx", state.insertedQuestionVersionIds)
                val qvCreatedAt = if (legacyQv.createdAt > 0L) legacyQv.createdAt else msg.createdAt

                val qvValues = ContentValues().apply {
                    put("versionId", persistedVersionId)
                    put("messageId", msg.id)
                    put("versionIndex", versionIdx)
                    put("content", legacyQv.content)
                    put("createdAt", qvCreatedAt)
                }
                db.insert("question_versions", SQLiteDatabase.CONFLICT_ABORT, qvValues)
                state.insertedQuestionVersionIds.add(persistedVersionId)
                state.questionVersionsCreated++

                // Record isolated per-version nested attachment JSON issues without invalidating this version
                legacyQv.nestedAttachmentsError?.let { nestedErr ->
                    recordIssue(
                        db = db,
                        state = state,
                        conversationId = msg.conversationId,
                        messageId = msg.id,
                        questionVersionId = persistedVersionId,
                        issueCode = ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON,
                        detail = "Nested attachmentsJson for questionVersionId='$persistedVersionId' was malformed (recovered ${legacyQv.attachments.size} attachment record(s)): $nestedErr"
                    )
                }
                for (elemErr in legacyQv.nestedAttachmentElementErrors) {
                    recordIssue(
                        db = db,
                        state = state,
                        conversationId = msg.conversationId,
                        messageId = msg.id,
                        questionVersionId = persistedVersionId,
                        issueCode = ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON,
                        detail = "Nested attachmentsJson for questionVersionId='$persistedVersionId' contained an invalid entry: $elemErr"
                    )
                }

                val isMatchingActive = msg.activeQuestionVersionId != null && legacyQv.versionId == msg.activeQuestionVersionId
                if (isMatchingActive) {
                    resolvedActiveQvId = persistedVersionId
                }

                // Combine version attachments with top-level attachments ONLY for the active/only version
                // (never copy active message attachments onto an unaffected or corrupt non-active historical version)
                val versionAttachments = if (legacyQv.attachments.isNotEmpty()) {
                    legacyQv.attachments
                } else if ((isMatchingActive || effectiveVersions.size == 1) && topLevelAttachments.isNotEmpty()) {
                    topLevelAttachments
                } else {
                    emptyList()
                }

                val linkedAttachmentIdsInVersion = mutableSetOf<String>()
                var displayOrder = 0
                for (legacyAtt in versionAttachments) {
                    val migratedAttachmentId = migrateLegacyAttachment(
                        db = db,
                        conversationId = msg.conversationId,
                        messageId = msg.id,
                        questionVersionId = persistedVersionId,
                        fallbackCreatedAt = qvCreatedAt,
                        legacyAtt = legacyAtt,
                        state = state
                    )
                    if (linkedAttachmentIdsInVersion.add(migratedAttachmentId)) {
                        val joinValues = ContentValues().apply {
                            put("questionVersionId", persistedVersionId)
                            put("attachmentId", migratedAttachmentId)
                            put("displayOrder", displayOrder++)
                            put("attachedAt", qvCreatedAt)
                        }
                        db.insert("question_version_attachments", SQLiteDatabase.CONFLICT_IGNORE, joinValues)
                    }
                }

                migratedSummaries.add(
                    MigratedQvSummary(
                        originalLegacyVersionId = legacyQv.versionId,
                        persistedVersionId = persistedVersionId,
                        content = legacyQv.content
                    )
                )
            }

            // If top-level attachments had any entries not yet referenced by the active/last version,
            // attach them to the active/last version so zero attachments are lost.
            if (topLevelAttachments.isNotEmpty() && parsedQuestionVersions.isNotEmpty()) {
                val targetQvId = resolvedActiveQvId ?: migratedSummaries.last().persistedVersionId
                val existingLinks = queryExistingAttachmentIdsForVersion(db, targetQvId).toMutableSet()
                var nextOrder = existingLinks.size
                for (legacyAtt in topLevelAttachments) {
                    val migratedAttachmentId = migrateLegacyAttachment(
                        db = db,
                        conversationId = msg.conversationId,
                        messageId = msg.id,
                        questionVersionId = targetQvId,
                        fallbackCreatedAt = msg.createdAt,
                        legacyAtt = legacyAtt,
                        state = state
                    )
                    if (existingLinks.add(migratedAttachmentId)) {
                        val joinValues = ContentValues().apply {
                            put("questionVersionId", targetQvId)
                            put("attachmentId", migratedAttachmentId)
                            put("displayOrder", nextOrder++)
                            put("attachedAt", msg.createdAt)
                        }
                        db.insert("question_version_attachments", SQLiteDatabase.CONFLICT_IGNORE, joinValues)
                    }
                }
            }

            val finalActiveQvId = resolvedActiveQvId ?: migratedSummaries.lastOrNull()?.persistedVersionId
            state.userVersionsByMessageId[msg.id] = migratedSummaries

            if (finalActiveQvId != null) {
                val updateValues = ContentValues().apply {
                    put("activeQuestionVersionId", finalActiveQvId)
                }
                db.update("messages", SQLiteDatabase.CONFLICT_ABORT, updateValues, "id = ?", arrayOf(msg.id))
            }
        } finally {
            topLevelResult.close()
            qvResult.close()
        }
    }

    private fun migrateAssistantAnswerHistory(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        parentUserMessageId: String?,
        state: MigrationContext
    ) {
        val parsedAnswers = readLegacyAnswerHistorySafely(db, msg, state)
        val parentVersions = parentUserMessageId?.let { state.userVersionsByMessageId[it] }.orEmpty()

        val effectiveAnswers: List<LegacyAnswerVersionRecord> = if (parsedAnswers.isNotEmpty()) {
            parsedAnswers
        } else if (msg.content.isNotEmpty() || !msg.reasoningContent.isNullOrEmpty()) {
            listOf(
                LegacyAnswerVersionRecord(
                    answerId = "${msg.id}_av_0",
                    questionVersionId = parentVersions.lastOrNull()?.persistedVersionId ?: "",
                    questionContent = parentVersions.lastOrNull()?.content ?: "",
                    content = msg.content,
                    reasoningContent = msg.reasoningContent,
                    thoughtDurationSeconds = msg.thoughtDurationSeconds,
                    createdAt = msg.createdAt
                )
            )
        } else {
            emptyList()
        }

        val persistedAnswerIds = mutableListOf<String>()
        for ((ansIdx, legacyAns) in effectiveAnswers.withIndex()) {
            val persistedAnswerId = allocateUniqueId(legacyAns.answerId, "${msg.id}_av_$ansIdx", state.insertedAnswerIds)
            val resolvedQvId = resolveAnswerQuestionVersionId(
                legacyQvId = legacyAns.questionVersionId,
                questionContent = legacyAns.questionContent,
                answerIndex = ansIdx,
                parentVersions = parentVersions,
                validQvIds = state.insertedQuestionVersionIds
            )

            val ansValues = ContentValues().apply {
                put("answerId", persistedAnswerId)
                put("assistantMessageId", msg.id)
                if (resolvedQvId != null) put("questionVersionId", resolvedQvId) else putNull("questionVersionId")
                put("answerIndex", ansIdx)
                put("questionContentSnapshot", legacyAns.questionContent)
                put("content", legacyAns.content)
                if (legacyAns.reasoningContent != null) put("reasoningContent", legacyAns.reasoningContent) else putNull("reasoningContent")
                if (legacyAns.thoughtDurationSeconds != null) put("thoughtDurationSeconds", legacyAns.thoughtDurationSeconds) else putNull("thoughtDurationSeconds")
                putNull("providerType")
                putNull("modelName")
                put("generationStatus", msg.generationStatus.ifBlank { "COMPLETED" })
                put("createdAt", if (legacyAns.createdAt > 0L) legacyAns.createdAt else msg.createdAt)
            }
            db.insert("answer_versions", SQLiteDatabase.CONFLICT_ABORT, ansValues)
            state.insertedAnswerIds.add(persistedAnswerId)
            persistedAnswerIds.add(persistedAnswerId)
            state.answerVersionsCreated++
        }

        val clampedIndex = if (persistedAnswerIds.isEmpty()) {
            0
        } else {
            msg.activeAnswerIndex.coerceIn(0, persistedAnswerIds.lastIndex)
        }
        val activeAnswerId = persistedAnswerIds.getOrNull(clampedIndex)

        val updateValues = ContentValues().apply {
            if (activeAnswerId != null) put("activeAnswerId", activeAnswerId) else putNull("activeAnswerId")
            put("activeAnswerIndex", clampedIndex)
        }
        db.update("messages", SQLiteDatabase.CONFLICT_ABORT, updateValues, "id = ?", arrayOf(msg.id))
    }

    private fun migrateUnexpectedNonUserAttachments(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        state: MigrationContext
    ) {
        val result = readLegacyAttachmentsSafely(db, msg, state)
        try {
            val attachments = result.attachments
            if (attachments.isEmpty()) return
            for (att in attachments) {
                val migratedId = migrateLegacyAttachment(
                    db = db,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    questionVersionId = null,
                    fallbackCreatedAt = msg.createdAt,
                    legacyAtt = att,
                    state = state
                )
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    attachmentId = migratedId,
                    originalFileName = att.name,
                    issueCode = ISSUE_NON_USER_ATTACHMENT,
                    detail = "Legacy non-user message (role='${msg.role}') contained an attachment; physical metadata preserved in attachments table."
                )
            }
        } finally {
            result.close()
        }
    }

    private fun migrateLegacyAttachment(
        db: SupportSQLiteDatabase,
        conversationId: String,
        messageId: String,
        questionVersionId: String?,
        fallbackCreatedAt: Long,
        legacyAtt: LegacyAttachmentRecord,
        state: MigrationContext
    ): String {
        val normalizedName = sanitizeFileName(legacyAtt.name)
        val normalizedMime = sanitizeMimeType(legacyAtt.mimeType, normalizedName)

        // 0. If this specific attachment object had malformed JSON fields or truncated payload,
        //    preserve its genuine parsed metadata as CORRUPTED without invalidating sibling attachments.
        if (legacyAtt.parseError != null) {
            return insertUnrecoverableAttachment(
                db = db,
                conversationId = conversationId,
                messageId = messageId,
                questionVersionId = questionVersionId,
                legacyAtt = legacyAtt,
                normalizedName = normalizedName,
                normalizedMime = normalizedMime,
                availabilityStatus = AttachmentAvailabilityStatus.CORRUPTED,
                issueCode = if (questionVersionId != null) ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON else ISSUE_MALFORMED_ATTACHMENTS_JSON,
                reason = legacyAtt.parseError,
                createdAt = fallbackCreatedAt,
                state = state
            )
        }

        val legacyKey = LegacyDedupKey(
            legacyId = legacyAtt.legacyId,
            name = normalizedName,
            mimeType = normalizedMime,
            declaredSizeBytes = legacyAtt.declaredSizeBytes
        )

        val legacyKeyString = "${legacyKey.legacyId}|${legacyKey.name}|${legacyKey.mimeType}|${legacyKey.declaredSizeBytes}"

        // 1. Reuse already-migrated attachment for duplicate legacy references (e.g., across questionVersions & attachmentsJson)
        state.dedupByLegacyKey[legacyKey]?.let { existingId ->
            state.attachmentsDeduplicated++
            return existingId
        }

        // 1b. Reuse a verified physical blob already finalized by a prior process-killed migration attempt
        state.reusableJournalByLegacyKey[legacyKeyString]?.let { journalEntry ->
            val reusedId = tryReuseVerifiedJournalBlob(
                db = db,
                journalEntry = journalEntry,
                legacyAtt = legacyAtt,
                legacyKey = legacyKey,
                normalizedName = normalizedName,
                normalizedMime = normalizedMime,
                fallbackCreatedAt = fallbackCreatedAt,
                state = state
            )
            if (reusedId != null) {
                return reusedId
            }
        }

        // 2. Open streaming payload source in priority order: base64Payload -> extractedTextPayload -> readable URI
        val openOutcome = openLegacyPayloadStream(legacyAtt)
        if (openOutcome is PayloadSourceOutcome.Unrecoverable) {
            val preservedId = insertUnrecoverableAttachment(
                db = db,
                conversationId = conversationId,
                messageId = messageId,
                questionVersionId = questionVersionId,
                legacyAtt = legacyAtt,
                normalizedName = normalizedName,
                normalizedMime = normalizedMime,
                availabilityStatus = openOutcome.availabilityStatus,
                issueCode = openOutcome.issueCode,
                reason = openOutcome.reason,
                createdAt = fallbackCreatedAt,
                state = state
            )
            state.dedupByLegacyKey[legacyKey] = preservedId
            return preservedId
        }

        val payloadStream = (openOutcome as PayloadSourceOutcome.StreamReady).stream
        val importRequest = AttachmentImportRequest(
            originalFileName = normalizedName,
            mimeType = normalizedMime,
            declaredSizeBytes = legacyAtt.declaredSizeBytes
        )

        val importResult = runBlocking(Dispatchers.IO) {
            storageManager.importFromStream(payloadStream, importRequest)
        }

        when (importResult) {
            is AttachmentStorageResult.Success -> {
                val stored = importResult.value
                state.newlyCreatedPhysicalBlobIds.add(stored.attachmentId)

                // Verify integrity via Phase 1 AttachmentContentAccess before recording Room metadata
                val integrityResult = runBlocking(Dispatchers.IO) {
                    contentAccess.verifyIntegrity(stored.attachmentId, stored.sha256, stored.sizeBytes)
                }
                val report = integrityResult.getOrNull()
                if (integrityResult is AttachmentStorageResult.Failure || report == null || !report.isValid) {
                    val reason = integrityResult.errorOrNull()?.message ?: report?.failureReason ?: "Integrity verification failed"
                    throw MigrationStorageException("Post-import integrity verification failed for '${normalizedName}': $reason")
                }

                // Deduplicate identical content across messages/versions into one physical blob + one metadata row
                val contentKey = ContentDedupKey(stored.sha256, normalizedName, normalizedMime)
                val existingByContent = state.dedupByContentKey[contentKey]
                if (existingByContent != null) {
                    // Remove redundant newly created duplicate blob immediately
                    runBlocking(Dispatchers.IO) { storageManager.deleteAttachment(stored.attachmentId) }
                    state.newlyCreatedPhysicalBlobIds.remove(stored.attachmentId)
                    state.dedupByLegacyKey[legacyKey] = existingByContent
                    state.attachmentsDeduplicated++
                    return existingByContent
                }

                // Durably record finalized blob in migration journal BEFORE inserting DB row / proceeding,
                // so a subsequent process kill before SQLite commit can deterministically identify & reuse it.
                state.journal?.appendAndSync(
                    MigrationJournalEntry(
                        attachmentId = stored.attachmentId,
                        legacyKeyFingerprint = legacyKeyString,
                        sha256 = stored.sha256,
                        originalFileName = stored.originalFileName,
                        mimeType = stored.mimeType,
                        fileSizeBytes = stored.sizeBytes
                    )
                )

                // Optional test hook fired immediately after physical blob finalization & journal sync,
                // before SQLite commit (used to test process-death recovery state).
                onAfterBlobFinalizedHook?.invoke(stored.attachmentId)

                val attValues = ContentValues().apply {
                    put("attachmentId", stored.attachmentId)
                    put("originalFileName", stored.originalFileName)
                    put("mimeType", stored.mimeType)
                    put("fileSizeBytes", stored.sizeBytes)
                    put("sha256", stored.sha256)
                    put("storageRef", stored.storageRef)
                    put("attachmentType", AttachmentMediaCategory.fromMimeAndName(stored.mimeType, stored.originalFileName))
                    if (legacyAtt.lineCount != null) put("lineCount", legacyAtt.lineCount) else putNull("lineCount")
                    put("availabilityStatus", AttachmentAvailabilityStatus.AVAILABLE)
                    put("lifecycleState", AttachmentLifecycleState.COMMITTED)
                    putNull("migrationNotes")
                    put("createdAt", fallbackCreatedAt)
                }
                db.insert("attachments", SQLiteDatabase.CONFLICT_ABORT, attValues)
                state.insertedAttachmentIds.add(stored.attachmentId)
                state.dedupByLegacyKey[legacyKey] = stored.attachmentId
                state.dedupByContentKey[contentKey] = stored.attachmentId
                state.attachmentsConverted++
                return stored.attachmentId
            }

            is AttachmentStorageResult.Failure -> {
                val err = importResult.error
                // Distinguish corrupt/oversized legacy payload from storage/filesystem write failures
                if (err is AttachmentStorageError.IoError && err.cause is InvalidBase64PayloadException) {
                    val preservedId = insertUnrecoverableAttachment(
                        db = db,
                        conversationId = conversationId,
                        messageId = messageId,
                        questionVersionId = questionVersionId,
                        legacyAtt = legacyAtt,
                        normalizedName = normalizedName,
                        normalizedMime = normalizedMime,
                        availabilityStatus = AttachmentAvailabilityStatus.CORRUPTED,
                        issueCode = ISSUE_CORRUPT_BASE64,
                        reason = "Legacy Base64 payload was malformed: ${err.cause.message}",
                        createdAt = fallbackCreatedAt,
                        state = state
                    )
                    state.dedupByLegacyKey[legacyKey] = preservedId
                    return preservedId
                }
                if (err is AttachmentStorageError.FileTooLarge) {
                    val preservedId = insertUnrecoverableAttachment(
                        db = db,
                        conversationId = conversationId,
                        messageId = messageId,
                        questionVersionId = questionVersionId,
                        legacyAtt = legacyAtt,
                        normalizedName = normalizedName,
                        normalizedMime = normalizedMime,
                        availabilityStatus = AttachmentAvailabilityStatus.UNRECOVERABLE,
                        issueCode = ISSUE_ATTACHMENT_TOO_LARGE,
                        reason = err.message,
                        createdAt = fallbackCreatedAt,
                        state = state
                    )
                    state.dedupByLegacyKey[legacyKey] = preservedId
                    return preservedId
                }

                // All other storage errors (IoError, FinalizationFailed, IncompleteWrite, StorageInitializationFailed)
                // indicate infrastructure failure -> MUST fail migration and roll back cleanly!
                throw MigrationStorageException(
                    "Failed to store legacy attachment '$normalizedName' in Phase 1 storage: ${err.message}",
                    (err as? AttachmentStorageError.IoError)?.cause
                )
            }
        }
    }

    private sealed class PayloadSourceOutcome {
        data class StreamReady(val stream: InputStream) : PayloadSourceOutcome()
        data class Unrecoverable(
            val availabilityStatus: String,
            val issueCode: String,
            val reason: String
        ) : PayloadSourceOutcome()
    }

    private fun openLegacyPayloadStream(legacyAtt: LegacyAttachmentRecord): PayloadSourceOutcome {
        // Priority 1: file-backed base64Payload (streamed in bounded 16 KiB chunks, zero full-string allocation)
        val base64Spooled = legacyAtt.base64Payload
        if (base64Spooled != null && base64Spooled.hasNonWhitespace && base64Spooled.file.exists()) {
            val fileReader = BufferedReader(
                InputStreamReader(FileInputStream(base64Spooled.file), Charsets.UTF_8),
                BoundedJsonScanner.DEFAULT_BUFFER_SIZE
            )
            return PayloadSourceOutcome.StreamReady(StrictBase64InputStream(fileReader))
        }

        // Priority 2: file-backed extractedTextPayload (pasted TXT/code attachments, including valid 0-byte empty text)
        val extractedSpooled = legacyAtt.extractedTextPayload
        if (extractedSpooled != null && extractedSpooled.file.exists()) {
            return PayloadSourceOutcome.StreamReady(FileInputStream(extractedSpooled.file))
        }

        // Priority 3: readable file:// or content:// URI
        if (!legacyAtt.uriString.isNullOrBlank()) {
            val uriStr = legacyAtt.uriString.trim()
            try {
                if (uriStr.startsWith("file://")) {
                    val path = Uri.parse(uriStr).path
                    val file = path?.let { File(it) }
                    if (file != null && file.exists() && file.isFile && file.canRead()) {
                        return PayloadSourceOutcome.StreamReady(FileInputStream(file))
                    }
                    return PayloadSourceOutcome.Unrecoverable(
                        availabilityStatus = AttachmentAvailabilityStatus.MISSING,
                        issueCode = ISSUE_MISSING_FILE_URI,
                        reason = "Legacy file URI target does not exist or is unreadable: $uriStr"
                    )
                }
                if (context != null) {
                    val opened = context.contentResolver?.openInputStream(Uri.parse(uriStr))
                    if (opened != null) {
                        return PayloadSourceOutcome.StreamReady(opened)
                    }
                }
                return PayloadSourceOutcome.Unrecoverable(
                    availabilityStatus = AttachmentAvailabilityStatus.MISSING,
                    issueCode = ISSUE_UNREADABLE_CONTENT_URI,
                    reason = "Legacy content URI could not be opened during migration: $uriStr"
                )
            } catch (e: SecurityException) {
                return PayloadSourceOutcome.Unrecoverable(
                    availabilityStatus = AttachmentAvailabilityStatus.MISSING,
                    issueCode = ISSUE_UNREADABLE_CONTENT_URI,
                    reason = "Permission denied reading legacy URI '$uriStr': ${e.message}"
                )
            } catch (e: IOException) {
                return PayloadSourceOutcome.Unrecoverable(
                    availabilityStatus = AttachmentAvailabilityStatus.MISSING,
                    issueCode = ISSUE_UNREADABLE_CONTENT_URI,
                    reason = "I/O error opening legacy URI '$uriStr': ${e.message}"
                )
            }
        }

        return PayloadSourceOutcome.Unrecoverable(
            availabilityStatus = AttachmentAvailabilityStatus.UNRECOVERABLE,
            issueCode = ISSUE_MISSING_CONTENT,
            reason = "Legacy attachment had no base64Data, no extractedText, and no readable URI."
        )
    }

    private fun insertUnrecoverableAttachment(
        db: SupportSQLiteDatabase,
        conversationId: String,
        messageId: String,
        questionVersionId: String?,
        legacyAtt: LegacyAttachmentRecord,
        normalizedName: String,
        normalizedMime: String,
        availabilityStatus: String,
        issueCode: String,
        reason: String,
        createdAt: Long,
        state: MigrationContext
    ): String {
        val attachmentId = allocateUniqueId(legacyAtt.legacyId, UUID.randomUUID().toString(), state.insertedAttachmentIds)
        val attValues = ContentValues().apply {
            put("attachmentId", attachmentId)
            put("originalFileName", normalizedName)
            put("mimeType", normalizedMime)
            put("fileSizeBytes", legacyAtt.declaredSizeBytes)
            putNull("sha256")
            putNull("storageRef")
            put("attachmentType", AttachmentMediaCategory.fromMimeAndName(normalizedMime, normalizedName))
            if (legacyAtt.lineCount != null) put("lineCount", legacyAtt.lineCount) else putNull("lineCount")
            put("availabilityStatus", availabilityStatus)
            put("lifecycleState", AttachmentLifecycleState.COMMITTED)
            put("migrationNotes", reason)
            put("createdAt", createdAt)
        }
        db.insert("attachments", SQLiteDatabase.CONFLICT_ABORT, attValues)
        state.insertedAttachmentIds.add(attachmentId)
        state.unrecoverableAttachmentsPreserved++

        recordIssue(
            db = db,
            state = state,
            conversationId = conversationId,
            messageId = messageId,
            questionVersionId = questionVersionId,
            attachmentId = attachmentId,
            originalFileName = normalizedName,
            issueCode = issueCode,
            detail = reason
        )
        return attachmentId
    }

    private fun readLegacyAttachmentsSafely(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        state: MigrationContext
    ): LegacyAttachmentsParseResult {
        return try {
            val result = LegacyColumnStreamReader.readJsonColumn(
                db = db,
                tableName = "messages_legacy_v5",
                columnName = "attachmentsJson",
                rowId = msg.id,
                tempDir = tempScratchDir
            ) { reader ->
                LegacyJsonParsers.parseAttachmentsWithRecovery(reader, tempScratchDir)
            } ?: LegacyAttachmentsParseResult(emptyList())

            state.recordMaxMaterializedChars(result.maxMaterializedStringChars)
            result.malformedError?.let { err ->
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    issueCode = ISSUE_MALFORMED_ATTACHMENTS_JSON,
                    detail = "Legacy attachmentsJson was partially or fully malformed: $err"
                )
            }
            for (elemErr in result.elementErrors) {
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    issueCode = ISSUE_MALFORMED_ATTACHMENTS_JSON,
                    detail = elemErr
                )
            }
            result
        } catch (e: Exception) {
            recordIssue(
                db = db,
                state = state,
                conversationId = msg.conversationId,
                messageId = msg.id,
                issueCode = ISSUE_MALFORMED_ATTACHMENTS_JSON,
                detail = "Legacy attachmentsJson could not be parsed: ${e.message}"
            )
            LegacyAttachmentsParseResult(emptyList(), malformedError = e.message)
        }
    }

    private fun readLegacyQuestionVersionsSafely(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        state: MigrationContext
    ): LegacyQuestionVersionsParseResult {
        return try {
            val result = LegacyColumnStreamReader.readJsonColumn(
                db = db,
                tableName = "messages_legacy_v5",
                columnName = "questionVersionsJson",
                rowId = msg.id,
                tempDir = tempScratchDir
            ) { reader ->
                LegacyJsonParsers.parseQuestionVersionsWithRecovery(reader, tempScratchDir)
            } ?: LegacyQuestionVersionsParseResult(emptyList())

            state.recordMaxMaterializedChars(result.maxMaterializedStringChars)
            result.outerError?.let { err ->
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    issueCode = ISSUE_MALFORMED_QUESTION_VERSIONS_JSON,
                    detail = "Legacy questionVersionsJson outer structure was malformed (recovered ${result.versions.size} version(s)): $err"
                )
            }
            for (elemErr in result.elementErrors) {
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    issueCode = ISSUE_MALFORMED_QUESTION_VERSIONS_JSON,
                    detail = elemErr
                )
            }
            result
        } catch (e: Exception) {
            recordIssue(
                db = db,
                state = state,
                conversationId = msg.conversationId,
                messageId = msg.id,
                issueCode = ISSUE_MALFORMED_QUESTION_VERSIONS_JSON,
                detail = "Legacy questionVersionsJson could not be parsed; preserved active message content: ${e.message}"
            )
            LegacyQuestionVersionsParseResult(emptyList(), outerError = e.message)
        }
    }

    private fun readLegacyAnswerHistorySafely(
        db: SupportSQLiteDatabase,
        msg: LegacyMessageScalar,
        state: MigrationContext
    ): List<LegacyAnswerVersionRecord> {
        return try {
            val result = LegacyColumnStreamReader.readJsonColumn(
                db = db,
                tableName = "messages_legacy_v5",
                columnName = "answerHistoryJson",
                rowId = msg.id,
                tempDir = tempScratchDir,
                parser = LegacyJsonParsers::parseAnswerHistoryWithRecovery
            ) ?: LegacyAnswerHistoryParseResult(emptyList())

            result.outerError?.let { err ->
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    issueCode = ISSUE_MALFORMED_ANSWER_HISTORY_JSON,
                    detail = "Legacy answerHistoryJson was partially or fully malformed (recovered ${result.answers.size} answer(s)): $err"
                )
            }
            for (elemErr in result.elementErrors) {
                recordIssue(
                    db = db,
                    state = state,
                    conversationId = msg.conversationId,
                    messageId = msg.id,
                    issueCode = ISSUE_MALFORMED_ANSWER_HISTORY_JSON,
                    detail = elemErr
                )
            }
            result.answers
        } catch (e: Exception) {
            recordIssue(
                db = db,
                state = state,
                conversationId = msg.conversationId,
                messageId = msg.id,
                issueCode = ISSUE_MALFORMED_ANSWER_HISTORY_JSON,
                detail = "Legacy answerHistoryJson could not be parsed; preserved active assistant message content: ${e.message}"
            )
            emptyList()
        }
    }

    private fun resolveAnswerQuestionVersionId(
        legacyQvId: String,
        questionContent: String,
        answerIndex: Int,
        parentVersions: List<MigratedQvSummary>,
        validQvIds: Set<String>
    ): String? {
        if (legacyQvId.isNotBlank()) {
            parentVersions.firstOrNull { it.originalLegacyVersionId == legacyQvId }?.let { return it.persistedVersionId }
            if (legacyQvId in validQvIds) return legacyQvId
            if (questionContent.isNotEmpty()) {
                parentVersions.firstOrNull { it.content == questionContent }?.let { return it.persistedVersionId }
            }
            // Do not falsely link an explicitly-versioned answer to an unrelated question version
            // if its referenced version was unrecoverably lost in corrupt outer JSON.
            return null
        }
        if (questionContent.isNotEmpty()) {
            parentVersions.firstOrNull { it.content == questionContent }?.let { return it.persistedVersionId }
        }
        if (parentVersions.isNotEmpty()) {
            return parentVersions[answerIndex.coerceIn(0, parentVersions.lastIndex)].persistedVersionId
        }
        return null
    }

    private fun queryExistingAttachmentIdsForVersion(db: SupportSQLiteDatabase, questionVersionId: String): List<String> {
        val ids = mutableListOf<String>()
        db.query(
            "SELECT attachmentId FROM question_version_attachments WHERE questionVersionId = ?",
            arrayOf(questionVersionId)
        ).use { c ->
            while (c.moveToNext()) {
                ids.add(c.getString(0))
            }
        }
        return ids
    }

    private fun recordIssue(
        db: SupportSQLiteDatabase,
        state: MigrationContext,
        conversationId: String? = null,
        messageId: String? = null,
        questionVersionId: String? = null,
        attachmentId: String? = null,
        originalFileName: String? = null,
        issueCode: String,
        detail: String
    ) {
        val values = ContentValues().apply {
            put("migrationVersion", 6)
            if (conversationId != null) put("conversationId", conversationId) else putNull("conversationId")
            if (messageId != null) put("messageId", messageId) else putNull("messageId")
            if (questionVersionId != null) put("questionVersionId", questionVersionId) else putNull("questionVersionId")
            if (attachmentId != null) put("attachmentId", attachmentId) else putNull("attachmentId")
            if (originalFileName != null) put("originalFileName", originalFileName) else putNull("originalFileName")
            put("issueCode", issueCode)
            put("detail", detail)
            put("recordedAt", System.currentTimeMillis())
        }
        db.insert("storage_migration_issues", SQLiteDatabase.CONFLICT_ABORT, values)
        state.issuesRecorded++
    }

    private fun verifyForeignKeyIntegrity(db: SupportSQLiteDatabase) {
        db.query("PRAGMA foreign_key_check").use { cursor ->
            if (cursor.moveToFirst()) {
                val table = cursor.getString(0)
                val rowId = cursor.getLong(1)
                val parent = cursor.getString(2)
                throw IllegalStateException(
                    "Room v6 migration failed PRAGMA foreign_key_check: table=$table rowid=$rowId parent=$parent"
                )
            }
        }
    }

    private fun loadAndVerifyPriorJournalEntries(state: MigrationContext) {
        val journal = state.journal ?: return
        val entries = journal.readEntries()
        if (entries.isEmpty()) return

        val validEntries = mutableListOf<MigrationJournalEntry>()
        for (entry in entries) {
            val integrity = runBlocking(Dispatchers.IO) {
                contentAccess.verifyIntegrity(entry.attachmentId, entry.sha256, entry.fileSizeBytes)
            }
            if (integrity.isSuccess && integrity.getOrNull()?.isValid == true) {
                validEntries.add(entry)
                if (entry.legacyKeyFingerprint.isNotBlank() &&
                    !state.reusableJournalByLegacyKey.containsKey(entry.legacyKeyFingerprint)
                ) {
                    state.reusableJournalByLegacyKey[entry.legacyKeyFingerprint] = entry
                }
            } else {
                // Corrupt or incomplete blob explicitly recorded in the uncommitted migration journal
                runBlocking(Dispatchers.IO) {
                    try {
                        storageManager.deleteAttachment(entry.attachmentId)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        state.priorJournalEntries.addAll(validEntries)
        // Persist cleaned valid journal subset so corrupt entries aren't re-evaluated
        try {
            journal.rewriteAndSync(validEntries)
        } catch (_: Throwable) {
        }
    }

    private fun tryReuseVerifiedJournalBlob(
        db: SupportSQLiteDatabase,
        journalEntry: MigrationJournalEntry,
        legacyAtt: LegacyAttachmentRecord,
        legacyKey: LegacyDedupKey,
        normalizedName: String,
        normalizedMime: String,
        fallbackCreatedAt: Long,
        state: MigrationContext
    ): String? {
        val storedMeta = runBlocking(Dispatchers.IO) {
            storageManager.getMetadata(journalEntry.attachmentId)
        }.getOrNull() ?: return null

        val integrity = runBlocking(Dispatchers.IO) {
            contentAccess.verifyIntegrity(storedMeta.attachmentId, journalEntry.sha256, journalEntry.fileSizeBytes)
        }
        if (integrity.isFailure || integrity.getOrNull()?.isValid != true) {
            return null
        }

        val contentKey = ContentDedupKey(storedMeta.sha256, normalizedName, normalizedMime)
        val existingByContent = state.dedupByContentKey[contentKey]
        if (existingByContent != null) {
            state.dedupByLegacyKey[legacyKey] = existingByContent
            state.attachmentsDeduplicated++
            return existingByContent
        }

        val attValues = ContentValues().apply {
            put("attachmentId", storedMeta.attachmentId)
            put("originalFileName", storedMeta.originalFileName)
            put("mimeType", storedMeta.mimeType)
            put("fileSizeBytes", storedMeta.sizeBytes)
            put("sha256", storedMeta.sha256)
            put("storageRef", storedMeta.storageRef)
            put("attachmentType", AttachmentMediaCategory.fromMimeAndName(storedMeta.mimeType, storedMeta.originalFileName))
            if (legacyAtt.lineCount != null) put("lineCount", legacyAtt.lineCount) else putNull("lineCount")
            put("availabilityStatus", AttachmentAvailabilityStatus.AVAILABLE)
            put("lifecycleState", AttachmentLifecycleState.COMMITTED)
            putNull("migrationNotes")
            put("createdAt", fallbackCreatedAt)
        }
        db.insert("attachments", SQLiteDatabase.CONFLICT_ABORT, attValues)
        state.insertedAttachmentIds.add(storedMeta.attachmentId)
        state.reusedJournalBlobIds.add(storedMeta.attachmentId)
        state.dedupByLegacyKey[legacyKey] = storedMeta.attachmentId
        state.dedupByContentKey[contentKey] = storedMeta.attachmentId
        state.attachmentsReusedFromJournal++
        return storedMeta.attachmentId
    }

    private fun cleanupUnreusedPriorJournalBlobs(state: MigrationContext) {
        if (state.priorJournalEntries.isEmpty()) return
        runBlocking(Dispatchers.IO) {
            for (entry in state.priorJournalEntries) {
                if (entry.attachmentId !in state.reusedJournalBlobIds &&
                    entry.attachmentId !in state.insertedAttachmentIds
                ) {
                    try {
                        storageManager.deleteAttachment(entry.attachmentId)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
    }

    private fun rollbackUncommittedBlobs(state: MigrationContext) {
        val rolledBackIds = state.newlyCreatedPhysicalBlobIds.toSet()
        if (rolledBackIds.isEmpty()) return
        runBlocking(Dispatchers.IO) {
            for (attachmentId in rolledBackIds) {
                try {
                    storageManager.deleteAttachment(attachmentId)
                } catch (_: Throwable) {
                    // Best-effort cleanup of uncommitted blobs; never mask original migration exception
                }
            }
            try {
                storageManager.cleanupAbandonedStagingFiles(0L)
            } catch (_: Throwable) {
            }
        }
        // Remove rolled-back IDs from journal while preserving any prior valid journaled entries
        val journal = state.journal ?: return
        try {
            val remaining = journal.readEntries().filter { it.attachmentId !in rolledBackIds }
            journal.rewriteAndSync(remaining)
        } catch (_: Throwable) {
        }
    }

    private fun allocateUniqueId(preferred: String, fallback: String, usedIds: Set<String>): String {
        val candidate = preferred.takeIf { it.isNotBlank() } ?: fallback
        if (candidate !in usedIds) return candidate
        var suffix = 1
        while ("${candidate}_$suffix" in usedIds) {
            suffix++
        }
        return "${candidate}_$suffix"
    }

    private fun sanitizeFileName(raw: String): String {
        val cleaned = raw
            .replace('/', '_')
            .replace('\\', '_')
            .replace('\u0000', '_')
            .trim()
            .take(255)
        return cleaned.ifBlank { "attachment" }
    }

    private fun sanitizeMimeType(raw: String, fileName: String): String {
        val base = raw.substringBefore(';').trim().lowercase()
        if (MIME_REGEX.matches(base)) return base
        return when (fileName.substringAfterLast('.', "").lowercase()) {
            "png" -> "image/png"
            "jpg", "jpeg" -> "image/jpeg"
            "webp" -> "image/webp"
            "txt", "md", "log", "csv" -> "text/plain"
            "json" -> "application/json"
            "pdf" -> "application/pdf"
            else -> "application/octet-stream"
        }
    }

    companion object {
        private val MIME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9!#\$&^_.+-]*/[a-zA-Z0-9][a-zA-Z0-9!#\$&^_.+-]*$")

        const val ISSUE_ORPHAN_MESSAGE = "ORPHAN_LEGACY_MESSAGE_MISSING_CONVERSATION"
        const val ISSUE_MISSING_CONTENT = "LEGACY_ATTACHMENT_MISSING_CONTENT"
        const val ISSUE_CORRUPT_BASE64 = "LEGACY_ATTACHMENT_CORRUPT_BASE64"
        const val ISSUE_MISSING_FILE_URI = "LEGACY_ATTACHMENT_MISSING_FILE_URI"
        const val ISSUE_UNREADABLE_CONTENT_URI = "LEGACY_ATTACHMENT_UNREADABLE_CONTENT_URI"
        const val ISSUE_ATTACHMENT_TOO_LARGE = "LEGACY_ATTACHMENT_TOO_LARGE"
        const val ISSUE_NON_USER_ATTACHMENT = "LEGACY_NON_USER_MESSAGE_ATTACHMENTS"
        const val ISSUE_MALFORMED_ATTACHMENTS_JSON = "LEGACY_ATTACHMENTS_JSON_MALFORMED"
        const val ISSUE_MALFORMED_NESTED_ATTACHMENTS_JSON = "LEGACY_NESTED_ATTACHMENTS_JSON_MALFORMED"
        const val ISSUE_MALFORMED_QUESTION_VERSIONS_JSON = "LEGACY_QUESTION_VERSIONS_JSON_MALFORMED"
        const val ISSUE_MALFORMED_ANSWER_HISTORY_JSON = "LEGACY_ANSWER_HISTORY_JSON_MALFORMED"
    }
}
