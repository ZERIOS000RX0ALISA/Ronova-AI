package com.example.data.repository

import com.example.data.local.AttachmentEntity
import com.example.data.local.DraftAttachmentWithMetadata
import com.example.data.local.StorageMigrationIssueEntity
import com.example.data.storage.AttachmentStorageError
import com.example.data.storage.StagingCleanupReport

/**
 * Domain-facing, metadata-only representation of a persisted attachment.
 *
 * Intentionally excludes raw filesystem paths, internal storage references, Base64 payloads,
 * and binary bytes. Callers access payload content exclusively through [AttachmentRepository]
 * using [attachmentId].
 */
data class AttachmentMetadata(
    val attachmentId: String,
    val originalFileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val sha256: String?,
    val attachmentType: String,
    val lineCount: Int?,
    val availabilityStatus: String,
    val lifecycleState: String,
    val migrationNotes: String?,
    val createdAt: Long
)

/**
 * Domain-facing representation of an attachment currently staged in a conversation's draft composer.
 */
data class DraftAttachmentItem(
    val conversationId: String,
    val displayOrder: Int,
    val attachedAt: Long,
    val metadata: AttachmentMetadata
)

/**
 * Domain-facing representation of a recorded migration diagnostic issue.
 */
data class StorageMigrationIssue(
    val id: Long,
    val migrationVersion: Int,
    val conversationId: String?,
    val messageId: String?,
    val questionVersionId: String?,
    val attachmentId: String?,
    val originalFileName: String?,
    val issueCode: String,
    val detail: String,
    val recordedAt: Long
)

/**
 * Summary returned by safe garbage-collection and crash-recovery operations.
 */
data class AttachmentGarbageCollectionReport(
    val stagingCleanup: StagingCleanupReport? = null,
    val pendingCandidatesExamined: Int = 0,
    val physicalFilesDeleted: Int = 0,
    val metadataRowsDeleted: Int = 0,
    val restoredBecauseReferenced: Int = 0,
    val orphanBlobsDeleted: Int = 0,
    val orphanBlobsSkippedGracePeriod: Int = 0,
    val orphanBlobsSkippedProtected: Int = 0,
    val failures: List<String> = emptyList()
) {
    val hasFailures: Boolean get() = failures.isNotEmpty()
}

/**
 * Typed failure hierarchy for [AttachmentRepository] operations.
 */
sealed class AttachmentRepositoryError {
    abstract val message: String

    data class StorageFailure(val storageError: AttachmentStorageError) : AttachmentRepositoryError() {
        override val message: String = storageError.message
    }

    data class ConversationNotFound(val conversationId: String) : AttachmentRepositoryError() {
        override val message: String = "Conversation not found: $conversationId"
    }

    data class AttachmentNotFound(val attachmentId: String) : AttachmentRepositoryError() {
        override val message: String = "Attachment not found: $attachmentId"
    }

    data class DatabasePersistenceFailed(
        val reason: String,
        val cause: Throwable? = null
    ) : AttachmentRepositoryError() {
        override val message: String = "Failed to persist attachment metadata: $reason"
    }
}

/**
 * Discriminated result type for [AttachmentRepository] operations.
 */
sealed class AttachmentRepositoryResult<out T> {
    data class Success<T>(val value: T) : AttachmentRepositoryResult<T>()
    data class Failure(val error: AttachmentRepositoryError) : AttachmentRepositoryResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): AttachmentRepositoryError? = (this as? Failure)?.error
}

internal fun AttachmentEntity.toMetadata(): AttachmentMetadata = AttachmentMetadata(
    attachmentId = attachmentId,
    originalFileName = originalFileName,
    mimeType = mimeType,
    fileSizeBytes = fileSizeBytes,
    sha256 = sha256,
    attachmentType = attachmentType,
    lineCount = lineCount,
    availabilityStatus = availabilityStatus,
    lifecycleState = lifecycleState,
    migrationNotes = migrationNotes,
    createdAt = createdAt
)

internal fun DraftAttachmentWithMetadata.toDomain(): DraftAttachmentItem = DraftAttachmentItem(
    conversationId = link.conversationId,
    displayOrder = link.displayOrder,
    attachedAt = link.createdAt,
    metadata = attachment.toMetadata()
)

internal fun StorageMigrationIssueEntity.toDomain(): StorageMigrationIssue = StorageMigrationIssue(
    id = id,
    migrationVersion = migrationVersion,
    conversationId = conversationId,
    messageId = messageId,
    questionVersionId = questionVersionId,
    attachmentId = attachmentId,
    originalFileName = originalFileName,
    issueCode = issueCode,
    detail = detail,
    recordedAt = recordedAt
)
