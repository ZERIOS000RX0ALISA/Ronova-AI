package com.example.data.storage

import java.io.InputStream

/**
 * Provider- and UI-agnostic abstraction for reading, inspecting, verifying,
 * and deleting finalized attachments without exposing raw filesystem paths.
 *
 * All implementations perform disk I/O off the Android main thread and return
 * streaming [InputStream] handles rather than loading full files into memory.
 */
interface AttachmentContentAccess {
    /**
     * Opens a fresh streaming [InputStream] positioned at byte 0 for [attachmentId].
     *
     * Supports repeated and sequential reads. Callers are responsible for closing
     * the returned stream (e.g., via `use { ... }`).
     *
     * When [verifyIntegrityBeforeOpen] is `true`, performs a streaming SHA-256 verification
     * before returning the stream and fails with [AttachmentStorageError.Corrupted] on mismatch.
     */
    suspend fun openContentStream(
        attachmentId: String,
        verifyIntegrityBeforeOpen: Boolean = false
    ): AttachmentStorageResult<InputStream>

    /**
     * Checks whether a finalized attachment exists for [attachmentId].
     * Returns [AttachmentStorageError.InvalidAttachmentId] if [attachmentId] fails validation.
     */
    suspend fun exists(attachmentId: String): AttachmentStorageResult<Boolean>

    /**
     * Retrieves the stored metadata descriptor for [attachmentId].
     */
    suspend fun getMetadata(attachmentId: String): AttachmentStorageResult<StoredAttachment>

    /**
     * Verifies the physical attachment's byte length and SHA-256 checksum against
     * its stored metadata descriptor using bounded streaming reads.
     */
    suspend fun verifyIntegrity(attachmentId: String): AttachmentStorageResult<AttachmentIntegrityReport>

    /**
     * Verifies the physical attachment against caller-supplied expected SHA-256 digest
     * and optional expected byte count using bounded streaming reads.
     */
    suspend fun verifyIntegrity(
        attachmentId: String,
        expectedSha256: String,
        expectedSizeBytes: Long? = null
    ): AttachmentStorageResult<AttachmentIntegrityReport>

    /**
     * Safely deletes the finalized attachment (payload, metadata descriptor, and any
     * associated thumbnail) for [attachmentId]. Returns `true` if deleted, or
     * [AttachmentStorageError.NotFound] if no attachment with that ID exists.
     */
    suspend fun deleteAttachment(attachmentId: String): AttachmentStorageResult<Boolean>
}
