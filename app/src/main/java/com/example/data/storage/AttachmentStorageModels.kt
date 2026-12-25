package com.example.data.storage

/**
 * Lightweight, storage-layer metadata describing a finalized physical attachment.
 *
 * Intentionally decoupled from Room entities and raw filesystem paths: callers
 * interact strictly through [attachmentId] and opaque [storageRef] identifiers.
 */
data class StoredAttachment(
    val attachmentId: String,
    val originalFileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val storageRef: String,
    val sha256: String,
    val createdAtEpochMs: Long
)

/**
 * Input parameters supplied when importing an attachment stream into physical storage.
 *
 * [declaredSizeBytes] is informational only and is NEVER trusted over the actual byte count
 * measured while copying the stream. If [expectedSizeBytes] is provided, finalization fails
 * when the actual copied byte count does not match (guarding against silent truncation).
 */
data class AttachmentImportRequest(
    val originalFileName: String,
    val mimeType: String,
    val declaredSizeBytes: Long? = null,
    val expectedSizeBytes: Long? = null
)

/**
 * Diagnostic summary of the physical attachment storage directories.
 * Exposes counts and byte totals without leaking raw filesystem paths.
 */
data class AttachmentStorageInfo(
    val initialized: Boolean,
    val finalizedCount: Int,
    val finalizedTotalBytes: Long,
    val stagingArtifactCount: Int,
    val stagingTotalBytes: Long,
    val thumbnailCount: Int,
    val thumbnailTotalBytes: Long,
    val maxAttachmentSizeBytes: Long
)

/**
 * Outcome of sweeping abandoned temporary files in the `staging/` directory.
 */
data class StagingCleanupReport(
    val scannedCount: Int,
    val deletedCount: Int,
    val reclaimedBytes: Long,
    val failedDeleteCount: Int
)

/**
 * Path-opaque descriptor of a managed physical attachment entry found in `blobs/`.
 * Only entries matching Ronova's strict UUID naming convention are ever surfaced;
 * foreign or unknown files are ignored and raw filesystem paths are never exposed.
 */
data class ManagedBlobEntry(
    val attachmentId: String,
    val sizeBytes: Long,
    val lastModifiedEpochMs: Long
)

/**
 * Detailed outcome of a SHA-256 and size integrity verification against a stored attachment.
 */
data class AttachmentIntegrityReport(
    val attachmentId: String,
    val isValid: Boolean,
    val expectedSha256: String,
    val actualSha256: String?,
    val expectedSizeBytes: Long?,
    val actualSizeBytes: Long?,
    val failureReason: String? = null
)

/**
 * Typed error hierarchy for all physical attachment storage and content-access operations.
 */
sealed class AttachmentStorageError {
    abstract val message: String

    data class InvalidAttachmentId(
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Invalid attachment ID: $reason"
    }

    data class InvalidMetadata(
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Invalid attachment metadata: $reason"
    }

    data class FileTooLarge(
        val maxAllowedBytes: Long,
        val bytesRead: Long
    ) : AttachmentStorageError() {
        override val message: String =
            "Attachment exceeds maximum allowed size of $maxAllowedBytes bytes (read $bytesRead bytes)."
    }

    data class NotFound(
        val attachmentId: String
    ) : AttachmentStorageError() {
        override val message: String = "Attachment not found: $attachmentId"
    }

    data class Corrupted(
        val attachmentId: String,
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Attachment $attachmentId is corrupted: $reason"
    }

    data class Unreadable(
        val attachmentId: String,
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Attachment $attachmentId is unreadable: $reason"
    }

    data class IncompleteWrite(
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Attachment import was incomplete: $reason"
    }

    data class StorageInitializationFailed(
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Attachment storage initialization failed: $reason"
    }

    data class FinalizationFailed(
        val reason: String
    ) : AttachmentStorageError() {
        override val message: String = "Attachment finalization failed: $reason"
    }

    data class IoError(
        val reason: String,
        val cause: Throwable? = null
    ) : AttachmentStorageError() {
        override val message: String = "Attachment storage I/O error: $reason"
    }
}

/**
 * Discriminated result wrapper for storage and content-access operations.
 */
sealed class AttachmentStorageResult<out T> {
    data class Success<T>(val value: T) : AttachmentStorageResult<T>()
    data class Failure(val error: AttachmentStorageError) : AttachmentStorageResult<Nothing>()

    val isSuccess: Boolean get() = this is Success
    val isFailure: Boolean get() = this is Failure

    fun getOrNull(): T? = (this as? Success)?.value
    fun errorOrNull(): AttachmentStorageError? = (this as? Failure)?.error
}
