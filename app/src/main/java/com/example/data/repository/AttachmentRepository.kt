package com.example.data.repository

import android.content.Context
import android.util.Base64
import com.example.data.local.AppDatabase
import com.example.data.local.AttachmentAvailabilityStatus
import com.example.data.local.AttachmentDao
import com.example.data.local.AttachmentEntity
import com.example.data.local.AttachmentLifecycleState
import com.example.data.local.AttachmentMediaCategory
import com.example.data.local.DraftAttachmentDao
import com.example.data.local.Migration5To6Journal
import com.example.data.local.StorageMigrationIssueDao
import com.example.data.storage.AttachmentContentAccess
import com.example.data.storage.AttachmentImportRequest
import com.example.data.storage.AttachmentIntegrityReport
import com.example.data.storage.AttachmentStorageError
import com.example.data.storage.AttachmentStorageManager
import com.example.data.storage.AttachmentStorageResult
import com.example.data.storage.DefaultAttachmentContentAccess
import com.example.data.storage.LocalAttachmentStorageManager
import com.example.data.storage.StoredAttachment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Coordinates the full attachment lifecycle, draft attachment management, content access, and
 * recoverable garbage collection between Room v7 metadata tables and Phase 1 physical storage.
 *
 * Strict architectural invariants:
 * - Physical storage I/O NEVER executes inside a Room `@Transaction` and ALWAYS runs on [ioDispatcher].
 * - Room metadata rows are committed ONLY AFTER physical storage finalization succeeds.
 * - If Room metadata persistence fails or is cancelled BEFORE commit, the newly created physical
 *   blob is immediately cleaned up under [NonCancellable]; if metadata already committed, the
 *   physical blob is NEVER deleted.
 * - Raw filesystem paths and internal `storageRef` filenames are never exposed through public APIs.
 * - Garbage collection uses a multi-step, crash-recoverable protocol (`PENDING_DELETE` -> atomic
 *   `DELETING` claim -> off-transaction physical delete -> transactional metadata finalization)
 *   and treats unknown/foreign files conservatively (never deleted).
 */
class AttachmentRepository(
    private val attachmentDao: AttachmentDao,
    private val draftAttachmentDao: DraftAttachmentDao,
    private val storageManager: AttachmentStorageManager,
    private val contentAccess: AttachmentContentAccess,
    private val migrationIssueDao: StorageMigrationIssueDao? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val protectedAttachmentIdsProvider: () -> Set<String> = { emptySet() }
) {
    private val gcMutex = Mutex()
    private val activeImportCount = AtomicInteger(0)
    private val inFlightImportIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    companion object {
        /**
         * Conservative grace period before an orphan managed blob (present in `blobs/` with no
         * matching Room record) is eligible for orphan cleanup. Guards against in-flight imports
         * and Phase 2's small crash window between blob finalization and journal/DB commit.
         */
        const val DEFAULT_ORPHAN_BLOB_GRACE_PERIOD_MS: Long = 10L * 60L * 1000L // 10 minutes

        /**
         * Minimum age protection applied to managed blobs whenever an import is actively in flight,
         * preventing concurrent orphan scans (even with `orphanBlobMinAgeMs = 0L`) from deleting
         * a blob between staging finalization and Room commit.
         */
        const val CONCURRENT_IMPORT_ORPHAN_PROTECTION_MS: Long = 60L * 1000L // 60 seconds

        /**
         * Conservative grace period before an unreferenced non-`PENDING_DELETE` Room metadata row
         * (e.g., an abandoned standalone import that never became a draft or question attachment)
         * is marked `PENDING_DELETE` during maintenance sweeps.
         */
        const val DEFAULT_UNREFERENCED_SWEEP_GRACE_PERIOD_MS: Long = 10L * 60L * 1000L // 10 minutes

        /**
         * Default age threshold for sweeping abandoned staging files during routine maintenance.
         */
        const val DEFAULT_STAGING_CLEANUP_MIN_AGE_MS: Long = 5L * 60L * 1000L // 5 minutes

        /**
         * Maximum image payload size (bytes) hydrated on-demand for viewing or provider requests.
         */
        const val MAX_ON_DEMAND_IMAGE_READ_BYTES: Long = 50L * 1024L * 1024L

        /**
         * Creates an [AttachmentRepository] wired to the application's private storage and Room DB.
         */
        fun forApp(
            context: Context,
            database: AppDatabase,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO
        ): AttachmentRepository {
            val appContext = context.applicationContext
            val storageManager = LocalAttachmentStorageManager.forApp(appContext, ioDispatcher)
            val contentAccess = DefaultAttachmentContentAccess(storageManager)
            val journalFile = Migration5To6Journal.defaultFile(appContext.filesDir)
            return AttachmentRepository(
                attachmentDao = database.attachmentDao(),
                draftAttachmentDao = database.draftAttachmentDao(),
                storageManager = storageManager,
                contentAccess = contentAccess,
                migrationIssueDao = database.migrationIssueDao(),
                ioDispatcher = ioDispatcher,
                protectedAttachmentIdsProvider = {
                    if (journalFile.exists()) {
                        Migration5To6Journal(journalFile)
                            .readEntries()
                            .map { it.attachmentId }
                            .toSet()
                    } else {
                        emptySet()
                    }
                }
            )
        }
    }

    /**
     * Imports a stream into Phase 1 physical storage first (outside any DB transaction), then
     * persists its metadata record into Room. If Room persistence fails or is cancelled BEFORE
     * commit, the physical blob is immediately removed so no orphan file is left behind.
     */
    suspend fun importAttachment(
        inputStream: InputStream,
        request: AttachmentImportRequest,
        lineCount: Int? = null,
        initialLifecycleState: String = AttachmentLifecycleState.DRAFT
    ): AttachmentRepositoryResult<AttachmentMetadata> {
        activeImportCount.incrementAndGet()
        var storedId: String? = null
        try {
            val stored = when (val importRes = withContext(ioDispatcher) {
                storageManager.importFromStream(inputStream, request)
            }) {
                is AttachmentStorageResult.Failure -> {
                    return AttachmentRepositoryResult.Failure(
                        AttachmentRepositoryError.StorageFailure(importRes.error)
                    )
                }
                is AttachmentStorageResult.Success -> importRes.value
            }

            storedId = stored.attachmentId
            inFlightImportIds.add(stored.attachmentId)

            val entity = stored.toAttachmentEntity(
                lineCount = lineCount,
                lifecycleState = initialLifecycleState
            )

            return try {
                attachmentDao.upsertAttachment(entity)
                AttachmentRepositoryResult.Success(entity.toMetadata())
            } catch (ce: CancellationException) {
                cleanupFailedImportBlobIfNotPersisted(stored.attachmentId)
                throw ce
            } catch (t: Throwable) {
                cleanupFailedImportBlobIfNotPersisted(stored.attachmentId)
                AttachmentRepositoryResult.Failure(
                    AttachmentRepositoryError.DatabasePersistenceFailed(
                        reason = t.message ?: "Unable to persist imported attachment metadata",
                        cause = t
                    )
                )
            }
        } finally {
            storedId?.let { inFlightImportIds.remove(it) }
            activeImportCount.decrementAndGet()
        }
    }

    /**
     * Imports an attachment stream and atomically attaches it to [conversationId]'s draft composer.
     * Physical import occurs outside any DB transaction; if the conversation does not exist or
     * Room finalization fails before commit, the newly created physical blob is removed automatically.
     */
    suspend fun importDraftAttachment(
        conversationId: String,
        inputStream: InputStream,
        request: AttachmentImportRequest,
        lineCount: Int? = null
    ): AttachmentRepositoryResult<DraftAttachmentItem> {
        if (!draftAttachmentDao.conversationExists(conversationId)) {
            withContext(ioDispatcher) {
                runCatching { inputStream.close() }
            }
            return AttachmentRepositoryResult.Failure(
                AttachmentRepositoryError.ConversationNotFound(conversationId)
            )
        }

        activeImportCount.incrementAndGet()
        var storedId: String? = null
        try {
            val stored = when (val importRes = withContext(ioDispatcher) {
                storageManager.importFromStream(inputStream, request)
            }) {
                is AttachmentStorageResult.Failure -> {
                    return AttachmentRepositoryResult.Failure(
                        AttachmentRepositoryError.StorageFailure(importRes.error)
                    )
                }
                is AttachmentStorageResult.Success -> importRes.value
            }

            storedId = stored.attachmentId
            inFlightImportIds.add(stored.attachmentId)

            val now = clock()
            val entity = stored.toAttachmentEntity(
                lineCount = lineCount,
                lifecycleState = AttachmentLifecycleState.DRAFT
            )

            return try {
                val displayOrder = draftAttachmentDao.insertAndAttachDraftReturningOrderAtomically(
                    attachment = entity,
                    conversationId = conversationId,
                    now = now
                )
                if (displayOrder == null) {
                    cleanupFailedImportBlobIfNotPersisted(stored.attachmentId)
                    return AttachmentRepositoryResult.Failure(
                        AttachmentRepositoryError.ConversationNotFound(conversationId)
                    )
                }
                AttachmentRepositoryResult.Success(
                    DraftAttachmentItem(
                        conversationId = conversationId,
                        displayOrder = displayOrder,
                        attachedAt = now,
                        metadata = entity.toMetadata()
                    )
                )
            } catch (ce: CancellationException) {
                cleanupFailedImportBlobIfNotPersisted(stored.attachmentId)
                throw ce
            } catch (t: Throwable) {
                cleanupFailedImportBlobIfNotPersisted(stored.attachmentId)
                AttachmentRepositoryResult.Failure(
                    AttachmentRepositoryError.DatabasePersistenceFailed(
                        reason = t.message ?: "Unable to persist draft attachment",
                        cause = t
                    )
                )
            }
        } finally {
            storedId?.let { inFlightImportIds.remove(it) }
            activeImportCount.decrementAndGet()
        }
    }

    /**
     * Attaches an already-persisted attachment to [conversationId]'s draft composer without
     * duplicating its physical blob. Idempotent if already attached; revives `PENDING_DELETE`
     * safely if the attachment was awaiting GC.
     */
    suspend fun attachExistingToDraft(
        conversationId: String,
        attachmentId: String
    ): Boolean {
        return draftAttachmentDao.attachExistingToDraftAtomically(
            conversationId = conversationId,
            attachmentId = attachmentId,
            now = clock()
        )
    }

    fun observeDraftAttachments(conversationId: String): Flow<List<DraftAttachmentItem>> {
        return draftAttachmentDao.observeDraftAttachments(conversationId).map { list ->
            list.map { it.toDomain() }
        }
    }

    suspend fun getDraftAttachments(conversationId: String): List<DraftAttachmentItem> {
        return draftAttachmentDao.getDraftAttachments(conversationId).map { it.toDomain() }
    }

    /**
     * Detaches [attachmentId] from [conversationId]'s draft composer.
     * If no other draft or question version references it, transitions it to `PENDING_DELETE`
     * inside a DB transaction and optionally runs immediate off-transaction physical cleanup.
     * Never deletes physical blobs still referenced by another draft or committed question version.
     */
    suspend fun detachFromDraft(
        conversationId: String,
        attachmentId: String,
        runImmediateCleanup: Boolean = true
    ): Boolean {
        val markedForGc = draftAttachmentDao.detachFromDraftAndMarkIfUnreferencedAtomically(
            conversationId = conversationId,
            attachmentId = attachmentId
        )
        if (markedForGc && runImmediateCleanup) {
            deleteCandidateAttachmentsSafely(listOf(attachmentId))
        }
        return markedForGc
    }

    /**
     * Clears all draft attachments for [conversationId], marking only newly unreferenced
     * attachments `PENDING_DELETE` and optionally cleaning them up immediately outside the DB
     * transaction. Returns the number of attachments marked for cleanup.
     */
    suspend fun clearDraftAttachments(
        conversationId: String,
        runImmediateCleanup: Boolean = true
    ): Int {
        val markedIds = draftAttachmentDao.clearDraftAndMarkUnreferencedAtomically(conversationId)
        if (markedIds.isNotEmpty() && runImmediateCleanup) {
            deleteCandidateAttachmentsSafely(markedIds)
        }
        return markedIds.size
    }

    /**
     * Cleans up abandoned draft links created strictly before [olderThanEpochMs], marking only
     * newly unreferenced attachments `PENDING_DELETE` and safely removing them off-transaction.
     */
    suspend fun cleanupAbandonedDrafts(
        olderThanEpochMs: Long,
        runImmediateCleanup: Boolean = true
    ): AttachmentGarbageCollectionReport {
        val markedIds = draftAttachmentDao.clearAbandonedDraftsBeforeAtomically(olderThanEpochMs)
        return if (markedIds.isNotEmpty() && runImmediateCleanup) {
            deleteCandidateAttachmentsSafely(markedIds)
        } else {
            AttachmentGarbageCollectionReport(pendingCandidatesExamined = markedIds.size)
        }
    }

    suspend fun getAttachmentMetadata(attachmentId: String): AttachmentMetadata? {
        return attachmentDao.getAttachmentById(attachmentId)?.toMetadata()
    }

    suspend fun getAllAttachments(): List<AttachmentMetadata> {
        return attachmentDao.getAllAttachments().map { it.toMetadata() }
    }

    suspend fun getAttachmentReferenceCount(attachmentId: String): Int {
        return attachmentDao.getTotalReferenceCount(attachmentId)
    }

    /**
     * Opens a streaming [InputStream] for [attachmentId] via Phase 1 [AttachmentContentAccess]
     * on [ioDispatcher], updating Room `availabilityStatus` if missing or corrupted files are
     * discovered. Caller is responsible for closing the returned stream.
     */
    suspend fun openAttachmentStream(
        attachmentId: String,
        verifyIntegrityBeforeOpen: Boolean = false
    ): AttachmentStorageResult<InputStream> {
        val entity = attachmentDao.getAttachmentById(attachmentId)
            ?: return AttachmentStorageResult.Failure(AttachmentStorageError.NotFound(attachmentId))

        if (entity.availabilityStatus == AttachmentAvailabilityStatus.UNRECOVERABLE ||
            entity.storageRef.isNullOrBlank()
        ) {
            return AttachmentStorageResult.Failure(
                AttachmentStorageError.Unreadable(
                    attachmentId = attachmentId,
                    reason = entity.migrationNotes ?: "Attachment payload is unrecoverable"
                )
            )
        }

        val result = withContext(ioDispatcher) {
            contentAccess.openContentStream(attachmentId, verifyIntegrityBeforeOpen)
        }
        when (result) {
            is AttachmentStorageResult.Success -> {
                if (entity.availabilityStatus != AttachmentAvailabilityStatus.AVAILABLE) {
                    attachmentDao.updateAvailabilityIfActive(
                        attachmentId = attachmentId,
                        status = AttachmentAvailabilityStatus.AVAILABLE,
                        notes = null
                    )
                }
            }
            is AttachmentStorageResult.Failure -> {
                when (result.error) {
                    is AttachmentStorageError.NotFound -> {
                        attachmentDao.updateAvailabilityIfActive(
                            attachmentId = attachmentId,
                            status = AttachmentAvailabilityStatus.MISSING,
                            notes = result.error.message
                        )
                    }
                    is AttachmentStorageError.Corrupted -> {
                        attachmentDao.updateAvailabilityIfActive(
                            attachmentId = attachmentId,
                            status = AttachmentAvailabilityStatus.CORRUPTED,
                            notes = result.error.message
                        )
                    }
                    else -> Unit
                }
            }
        }
        return result
    }

    /**
     * Reads raw bytes of a persisted **image** attachment on demand via Phase 1 physical storage
     * on [ioDispatcher] (without ever storing binary or Base64 data in Room).
     *
     * Intentionally restricted to image attachments (`IMAGE` category or `image` MIME types) to
     * preserve Stage 1 persistence continuity for the existing image viewer and send pipeline
     * without introducing permanent document storage.
     */
    suspend fun readImageBytes(attachmentId: String): ByteArray? {
        val entity = attachmentDao.getAttachmentById(attachmentId) ?: return null
        val isImage = entity.attachmentType == AttachmentMediaCategory.IMAGE ||
            entity.mimeType.startsWith("image/", ignoreCase = true)
        if (!isImage || entity.storageRef.isNullOrBlank()) return null

        val streamRes = openAttachmentStream(attachmentId, verifyIntegrityBeforeOpen = false)
        val stream = (streamRes as? AttachmentStorageResult.Success)?.value ?: return null
        return withContext(ioDispatcher) {
            stream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0L
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    total += read
                    if (total > MAX_ON_DEMAND_IMAGE_READ_BYTES) {
                        return@withContext null
                    }
                    out.write(buffer, 0, read)
                }
                out.toByteArray()
            }
        }
    }

    /**
     * Encodes a persisted **image** attachment into in-memory Base64 on demand for the existing
     * provider send pipeline. Never writes Base64 back to Room.
     */
    suspend fun readImageBase64ForSend(attachmentId: String): String? {
        val bytes = readImageBytes(attachmentId) ?: return null
        if (bytes.isEmpty()) return null
        return withContext(ioDispatcher) {
            Base64.encodeToString(bytes, Base64.NO_WRAP)
        }
    }

    /**
     * Verifies physical file existence, size, and SHA-256 against the persisted Room metadata
     * (falling back to Phase 1 sidecar metadata if DB checksum is null) and updates Room's
     * `availabilityStatus` accordingly.
     */
    suspend fun verifyAttachmentIntegrity(
        attachmentId: String
    ): AttachmentStorageResult<AttachmentIntegrityReport> {
        val entity = attachmentDao.getAttachmentById(attachmentId)
            ?: return AttachmentStorageResult.Failure(AttachmentStorageError.NotFound(attachmentId))

        if (entity.storageRef.isNullOrBlank()) {
            return AttachmentStorageResult.Failure(
                AttachmentStorageError.Unreadable(
                    attachmentId = attachmentId,
                    reason = entity.migrationNotes ?: "Attachment has no physical storage reference"
                )
            )
        }

        val verifyResult = withContext(ioDispatcher) {
            val expectedSha = entity.sha256
            if (!expectedSha.isNullOrBlank()) {
                contentAccess.verifyIntegrity(
                    attachmentId = attachmentId,
                    expectedSha256 = expectedSha,
                    expectedSizeBytes = entity.fileSizeBytes
                )
            } else {
                contentAccess.verifyIntegrity(attachmentId)
            }
        }

        when (verifyResult) {
            is AttachmentStorageResult.Success -> {
                val report = verifyResult.value
                val newStatus = if (report.isValid) {
                    AttachmentAvailabilityStatus.AVAILABLE
                } else {
                    AttachmentAvailabilityStatus.CORRUPTED
                }
                attachmentDao.updateAvailabilityIfActive(
                    attachmentId = attachmentId,
                    status = newStatus,
                    notes = if (report.isValid) null else report.failureReason
                )
            }
            is AttachmentStorageResult.Failure -> {
                if (verifyResult.error is AttachmentStorageError.NotFound) {
                    attachmentDao.updateAvailabilityIfActive(
                        attachmentId = attachmentId,
                        status = AttachmentAvailabilityStatus.MISSING,
                        notes = verifyResult.error.message
                    )
                }
            }
        }
        return verifyResult
    }

    /**
     * Returns recorded storage migration diagnostic issues, optionally filtered by [conversationId].
     */
    suspend fun getStorageMigrationIssues(conversationId: String? = null): List<StorageMigrationIssue> {
        val dao = migrationIssueDao ?: return emptyList()
        val entities = if (conversationId == null) {
            dao.getAllIssues()
        } else {
            dao.getIssuesForConversation(conversationId)
        }
        return entities.map { it.toDomain() }
    }

    /**
     * Executes the recoverable physical + metadata deletion protocol for a specific set of
     * candidate [attachmentIds] that have already been marked `PENDING_DELETE` in Room.
     *
     * Protocol per candidate (NEVER holds a Room transaction during filesystem I/O):
     * 1. Transactionally recheck `isEligibleForPhysicalDeletion(id)` (restoring lifecycle state
     *    and aborting if any reference reappeared).
     * 2. Delete physical files on [ioDispatcher] outside any transaction (`NotFound` is treated
     *    as already cleaned so interrupted physical deletions recover cleanly).
     * 3. Transactionally call `finalizeMetadataDeleteIfStillPendingAndUnreferenced(id)` so
     *    metadata is removed ONLY IF still `PENDING_DELETE` and unreferenced.
     */
    suspend fun deleteCandidateAttachmentsSafely(
        attachmentIds: Collection<String>
    ): AttachmentGarbageCollectionReport = gcMutex.withLock {
        val uniqueIds = attachmentIds.distinct()
        var physicalDeleted = 0
        var metadataDeleted = 0
        var restored = 0
        val failures = mutableListOf<String>()

        for (attachmentId in uniqueIds) {
            val outcome = processSinglePendingCandidate(attachmentId)
            physicalDeleted += outcome.physicalDeleted
            metadataDeleted += outcome.metadataDeleted
            restored += outcome.restored
            outcome.failure?.let { failures.add(it) }
        }

        AttachmentGarbageCollectionReport(
            pendingCandidatesExamined = uniqueIds.size,
            physicalFilesDeleted = physicalDeleted,
            metadataRowsDeleted = metadataDeleted,
            restoredBecauseReferenced = restored,
            failures = failures
        )
    }

    /**
     * Startup / initialization recovery entry point:
     * - Sweeps abandoned staging files (`minAgeMs = 0L` safe during startup before imports start).
     * - Recovers all interrupted `PENDING_DELETE` rows (restoring any that regained references,
     *   completing physical + metadata deletion for those still unreferenced).
     * - Conservatively reconciles managed orphan blobs older than [orphanBlobMinAgeMs] without
     *   ever touching unknown/foreign files or blobs protected by an active migration journal.
     */
    suspend fun recoverPendingOperations(
        stagingMinAgeMs: Long = 0L,
        unreferencedSweepGracePeriodMs: Long = DEFAULT_UNREFERENCED_SWEEP_GRACE_PERIOD_MS,
        orphanBlobMinAgeMs: Long = DEFAULT_ORPHAN_BLOB_GRACE_PERIOD_MS,
        reconcileOrphanBlobs: Boolean = true
    ): AttachmentGarbageCollectionReport {
        return runGarbageCollection(
            cleanupStaging = true,
            stagingMinAgeMs = stagingMinAgeMs,
            unreferencedSweepGracePeriodMs = unreferencedSweepGracePeriodMs,
            reconcileOrphanBlobs = reconcileOrphanBlobs,
            orphanBlobMinAgeMs = orphanBlobMinAgeMs
        )
    }

    /**
     * Full recoverable garbage collection and storage reconciliation pass.
     *
     * Guarantees:
     * - No filesystem I/O ever occurs inside a Room `@Transaction`.
     * - Live attachments referenced by any question version or draft are NEVER deleted.
     * - Unknown/foreign files in `blobs/` or adjacent directories are NEVER touched.
     * - Does not rely on the migration journal as a complete blob inventory; uses managed UUID
     *   enumeration + Room metadata diff + conservative age grace period + journal protection.
     */
    suspend fun runGarbageCollection(
        cleanupStaging: Boolean = true,
        stagingMinAgeMs: Long = DEFAULT_STAGING_CLEANUP_MIN_AGE_MS,
        unreferencedSweepGracePeriodMs: Long? = DEFAULT_UNREFERENCED_SWEEP_GRACE_PERIOD_MS,
        reconcileOrphanBlobs: Boolean = true,
        orphanBlobMinAgeMs: Long = DEFAULT_ORPHAN_BLOB_GRACE_PERIOD_MS
    ): AttachmentGarbageCollectionReport = gcMutex.withLock {
        val now = clock()
        val failures = mutableListOf<String>()

        // 1. Staging cleanup (off-transaction, on ioDispatcher)
        val stagingReport = if (cleanupStaging) {
            when (val res = withContext(ioDispatcher) {
                storageManager.cleanupAbandonedStagingFiles(minAgeMs = stagingMinAgeMs)
            }) {
                is AttachmentStorageResult.Success -> res.value
                is AttachmentStorageResult.Failure -> {
                    failures.add("Staging cleanup failed: ${res.error.message}")
                    null
                }
            }
        } else {
            null
        }

        // 2. Transactional reconciliation of PENDING_DELETE & aged unreferenced DB rows (zero file I/O)
        val sweepCutoff = unreferencedSweepGracePeriodMs?.let { (now - it).coerceAtLeast(0L) }
        val candidates = attachmentDao.reconcileAndCollectPendingDeleteCandidates(
            sweepUnreferencedBeforeEpochMs = sweepCutoff
        )

        var physicalDeleted = 0
        var metadataDeleted = 0
        var restored = 0

        // 3. Process each PENDING_DELETE candidate with strict off-transaction physical deletion
        for (candidate in candidates) {
            val outcome = processSinglePendingCandidate(candidate.attachmentId)
            physicalDeleted += outcome.physicalDeleted
            metadataDeleted += outcome.metadataDeleted
            restored += outcome.restored
            outcome.failure?.let { failures.add(it) }
        }

        // 4. Conservative reconciliation of orphan managed blobs (no Room row)
        var orphanDeleted = 0
        var orphanSkippedGrace = 0
        var orphanSkippedProtected = 0

        if (reconcileOrphanBlobs) {
            val protectedIdsResult = withContext(ioDispatcher) {
                runCatching { protectedAttachmentIdsProvider() }
            }
            if (protectedIdsResult.isFailure) {
                // Fail closed: never delete orphan blobs when migration journal protection cannot be read.
                failures.add(
                    "Orphan blob reconciliation aborted: protected IDs read failed: " +
                        (protectedIdsResult.exceptionOrNull()?.message ?: "unknown error")
                )
            } else {
                val protectedIds = protectedIdsResult.getOrThrow()
                val managedBlobsRes = withContext(ioDispatcher) { storageManager.listManagedBlobs() }
                when (managedBlobsRes) {
                    is AttachmentStorageResult.Failure -> {
                        failures.add("Managed blob listing failed: ${managedBlobsRes.error.message}")
                    }
                    is AttachmentStorageResult.Success -> {
                        val knownDbIds = attachmentDao.getAllAttachmentIds().toHashSet()
                        val postCheckNow = clock()

                        for (entry in managedBlobsRes.value) {
                            if (entry.attachmentId in knownDbIds) continue
                            if (entry.attachmentId in protectedIds) {
                                orphanSkippedProtected++
                                continue
                            }
                            if (entry.attachmentId in inFlightImportIds) {
                                orphanSkippedGrace++
                                continue
                            }
                            if (entry.lastModifiedEpochMs <= 0L) {
                                orphanSkippedGrace++
                                continue
                            }
                            val ageMs = (postCheckNow - entry.lastModifiedEpochMs).coerceAtLeast(0L)
                            val effectiveMinAgeMs = if (activeImportCount.get() > 0) {
                                maxOf(orphanBlobMinAgeMs, CONCURRENT_IMPORT_ORPHAN_PROTECTION_MS)
                            } else {
                                orphanBlobMinAgeMs
                            }
                            if (effectiveMinAgeMs > 0L && ageMs < effectiveMinAgeMs) {
                                orphanSkippedGrace++
                                continue
                            }
                            // Final DB + in-flight recheck before touching any orphan blob
                            if (entry.attachmentId in inFlightImportIds ||
                                attachmentDao.getAttachmentById(entry.attachmentId) != null
                            ) {
                                orphanSkippedGrace++
                                continue
                            }
                            when (val delRes = withContext(ioDispatcher) {
                                storageManager.deleteAttachment(entry.attachmentId)
                            }) {
                                is AttachmentStorageResult.Success -> orphanDeleted++
                                is AttachmentStorageResult.Failure -> {
                                    if (delRes.error !is AttachmentStorageError.NotFound) {
                                        failures.add(
                                            "Orphan blob delete failed for ${entry.attachmentId}: ${delRes.error.message}"
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        AttachmentGarbageCollectionReport(
            stagingCleanup = stagingReport,
            pendingCandidatesExamined = candidates.size,
            physicalFilesDeleted = physicalDeleted,
            metadataRowsDeleted = metadataDeleted,
            restoredBecauseReferenced = restored,
            orphanBlobsDeleted = orphanDeleted,
            orphanBlobsSkippedGracePeriod = orphanSkippedGrace,
            orphanBlobsSkippedProtected = orphanSkippedProtected,
            failures = failures
        )
    }

    private data class CandidateOutcome(
        val physicalDeleted: Int = 0,
        val metadataDeleted: Int = 0,
        val restored: Int = 0,
        val failure: String? = null
    )

    private suspend fun processSinglePendingCandidate(attachmentId: String): CandidateOutcome {
        // Step A: Transactionally claim row by transitioning PENDING_DELETE -> DELETING while
        // totalRefs == 0. Because all reference-creating writers reject DELETING rows inside
        // their own Room transactions, no new live reference can be attached after this point.
        val claimed = attachmentDao.claimForPhysicalDeletion(attachmentId)
        if (claimed == null) {
            val stillExists = attachmentDao.getAttachmentById(attachmentId) != null
            return CandidateOutcome(restored = if (stillExists) 1 else 0)
        }

        // Step B: Off-transaction physical deletion on ioDispatcher (only if a physical blob was stored)
        var physicalDeleted = 0
        if (!claimed.storageRef.isNullOrBlank()) {
            when (val delRes = withContext(ioDispatcher) { storageManager.deleteAttachment(attachmentId) }) {
                is AttachmentStorageResult.Success -> {
                    physicalDeleted = 1
                }
                is AttachmentStorageResult.Failure -> {
                    when (delRes.error) {
                        is AttachmentStorageError.NotFound -> {
                            // Physical file already gone (e.g., interrupted prior GC); safe to finalize metadata.
                        }
                        else -> {
                            // Revert DELETING -> PENDING_DELETE for deterministic retry on the next GC cycle.
                            withContext(NonCancellable) {
                                runCatching { attachmentDao.revertDeletingToPendingDelete(attachmentId) }
                            }
                            return CandidateOutcome(
                                failure = "Physical delete failed for $attachmentId: ${delRes.error.message}"
                            )
                        }
                    }
                }
            }
        }

        // Step C: Transactional metadata finalization ONLY if still DELETING/PENDING_DELETE and unreferenced
        val metaDeleted = attachmentDao.finalizeMetadataDeleteIfStillPendingAndUnreferenced(attachmentId)
        return CandidateOutcome(
            physicalDeleted = physicalDeleted,
            metadataDeleted = if (metaDeleted) 1 else 0,
            restored = if (!metaDeleted && attachmentDao.getAttachmentById(attachmentId) != null) 1 else 0
        )
    }

    /**
     * Cleans up a newly imported physical blob ONLY IF its Room metadata row was NOT committed.
     * Prevents post-commit cancellation from ever destroying a committed attachment's physical file.
     */
    private suspend fun cleanupFailedImportBlobIfNotPersisted(attachmentId: String) {
        withContext(NonCancellable + ioDispatcher) {
            val persistedRow = runCatching { attachmentDao.getAttachmentById(attachmentId) }.getOrNull()
            if (persistedRow == null) {
                runCatching { storageManager.deleteAttachment(attachmentId) }
            }
        }
    }

    private fun StoredAttachment.toAttachmentEntity(
        lineCount: Int?,
        lifecycleState: String
    ): AttachmentEntity = AttachmentEntity(
        attachmentId = attachmentId,
        originalFileName = originalFileName,
        mimeType = mimeType,
        fileSizeBytes = sizeBytes,
        sha256 = sha256,
        storageRef = storageRef,
        attachmentType = AttachmentMediaCategory.fromMimeAndName(mimeType, originalFileName),
        lineCount = lineCount,
        availabilityStatus = AttachmentAvailabilityStatus.AVAILABLE,
        lifecycleState = lifecycleState,
        migrationNotes = null,
        createdAt = createdAtEpochMs
    )
}
