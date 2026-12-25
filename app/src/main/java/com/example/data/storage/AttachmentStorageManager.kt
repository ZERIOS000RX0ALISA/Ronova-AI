package com.example.data.storage

import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Manages physical attachment files inside app-private storage (`filesDir/attachments/`).
 *
 * Directory structure:
 * - `filesDir/attachments/blobs/`   : finalized immutable payloads and metadata descriptors
 * - `filesDir/attachments/staging/` : temporary files during streaming import
 * - `filesDir/attachments/thumbs/`  : reserved for generated attachment thumbnails
 */
interface AttachmentStorageManager {
    /**
     * Ensures the managed attachment storage directory structure exists and is writable.
     * Safe to invoke repeatedly, including on every application cold start.
     */
    suspend fun initialize(): AttachmentStorageResult<AttachmentStorageInfo>

    /**
     * Streams [inputStream] into a staging file using a bounded buffer, calculates actual byte
     * size and SHA-256 on the fly, enforces maximum attachment size, and atomically finalizes
     * the attachment into `blobs/`.
     *
     * Consumes and reliably closes [inputStream]. Never loads the entire payload into memory
     * and never uses Base64 as the physical storage format.
     */
    suspend fun importFromStream(
        inputStream: InputStream,
        request: AttachmentImportRequest
    ): AttachmentStorageResult<StoredAttachment>

    /**
     * Checks whether a finalized attachment exists for [attachmentId].
     */
    suspend fun exists(attachmentId: String): AttachmentStorageResult<Boolean>

    /**
     * Retrieves the stored metadata descriptor for [attachmentId].
     */
    suspend fun getMetadata(attachmentId: String): AttachmentStorageResult<StoredAttachment>

    /**
     * Safely deletes the finalized attachment payload, metadata descriptor, and any
     * associated thumbnail for [attachmentId].
     */
    suspend fun deleteAttachment(attachmentId: String): AttachmentStorageResult<Boolean>

    /**
     * Returns current storage counts and byte usage across `blobs/`, `staging/`, and `thumbs/`.
     */
    suspend fun getStorageInfo(): AttachmentStorageResult<AttachmentStorageInfo>

    /**
     * Sweeps incomplete temporary artifacts in `staging/` without touching finalized blobs
     * or any in-flight imports currently executing on this manager instance.
     *
     * @param minAgeMs Optional minimum file age in milliseconds before a staging file is eligible
     *                 for cleanup. Pass `0L` during startup recovery to clean all abandoned files.
     */
    suspend fun cleanupAbandonedStagingFiles(
        minAgeMs: Long = 0L
    ): AttachmentStorageResult<StagingCleanupReport>

    /**
     * Lists managed attachment entries currently present in `blobs/` using only validated
     * UUID attachment IDs, byte sizes, and last-modified timestamps (never exposing paths).
     * Foreign or non-conforming files in `blobs/` are ignored conservatively.
     */
    suspend fun listManagedBlobs(): AttachmentStorageResult<List<ManagedBlobEntry>> =
        AttachmentStorageResult.Success(emptyList())
}

/**
 * Internal strategy for finalizing staged files into `blobs/`.
 * Abstracted so atomic-move fallback behavior can be deterministically verified in tests.
 */
internal interface StagingFileFinalizer {
    fun moveStagingToFinal(
        stagingFile: File,
        finalFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        bufferSizeBytes: Int
    )
}

internal object DefaultStagingFileFinalizer : StagingFileFinalizer {
    override fun moveStagingToFinal(
        stagingFile: File,
        finalFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        bufferSizeBytes: Int
    ) {
        if (finalFile.exists()) {
            throw IOException("Refusing to overwrite existing finalized file")
        }

        // 1. Prefer NIO ATOMIC_MOVE on Android API 26+ (or standard JVM where SDK_INT == 0)
        val canUseNioAtomicMove = try {
            Build.VERSION.SDK_INT == 0 || Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
        } catch (_: Throwable) {
            true
        }

        if (canUseNioAtomicMove) {
            try {
                Files.move(
                    stagingFile.toPath(),
                    finalFile.toPath(),
                    StandardCopyOption.ATOMIC_MOVE
                )
                verifyFinalizedFile(finalFile, expectedSizeBytes, expectedSha256, bufferSizeBytes)
                return
            } catch (_: AtomicMoveNotSupportedException) {
                // Fall through explicitly to controlled rename / verified copy fallback
            } catch (_: UnsupportedOperationException) {
                // Fall through explicitly to controlled rename / verified copy fallback
            }
        }

        // 2. Fallback: POSIX renameTo within the same filesystem mount
        if (!finalFile.exists() && stagingFile.renameTo(finalFile)) {
            verifyFinalizedFile(finalFile, expectedSizeBytes, expectedSha256, bufferSizeBytes)
            return
        }

        // 3. Explicit cross-mount / non-atomic fallback: stream copy + fsync + full verification
        copyAndVerifyFallback(stagingFile, finalFile, expectedSizeBytes, expectedSha256, bufferSizeBytes)
    }

    internal fun copyAndVerifyFallback(
        stagingFile: File,
        finalFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        bufferSizeBytes: Int
    ) {
        if (finalFile.exists()) {
            throw IOException("Refusing to overwrite existing finalized file during fallback")
        }
        val buffer = ByteArray(bufferSizeBytes)
        val digest = if (expectedSha256 != null) MessageDigest.getInstance("SHA-256") else null
        var copied = 0L
        try {
            FileInputStream(stagingFile).use { input ->
                FileOutputStream(finalFile).use { output ->
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                        digest?.update(buffer, 0, read)
                        copied += read
                    }
                    output.flush()
                    output.fd.sync()
                }
            }
            if (copied != expectedSizeBytes || finalFile.length() != expectedSizeBytes) {
                finalFile.delete()
                throw IOException("Fallback finalization size mismatch: expected=$expectedSizeBytes actual=$copied")
            }
            if (expectedSha256 != null && digest != null) {
                val actualHash = digest.digest().toLowerHexString()
                if (!actualHash.equals(expectedSha256, ignoreCase = true)) {
                    finalFile.delete()
                    throw IOException("Fallback finalization checksum mismatch")
                }
            }
            stagingFile.delete()
        } catch (t: Throwable) {
            finalFile.delete()
            throw t
        }
    }

    private fun verifyFinalizedFile(
        finalFile: File,
        expectedSizeBytes: Long,
        expectedSha256: String?,
        bufferSizeBytes: Int
    ) {
        if (!finalFile.exists() || finalFile.length() != expectedSizeBytes) {
            finalFile.delete()
            throw IOException("Finalized file verification failed (size mismatch)")
        }
        // Only recompute hash here when needed; atomic same-inode rename preserves bytes.
        // Kept minimal so large-file finalization remains O(1).
        if (expectedSha256 != null && !finalFile.canRead()) {
            finalFile.delete()
            throw IOException("Finalized file is not readable after move")
        }
    }
}

/**
 * Concrete implementation of [AttachmentStorageManager] backed by `filesDir/attachments/`.
 *
 * Encapsulates all filesystem path handling, canonical containment checks, staging isolation,
 * bounded-buffer streaming, and SHA-256 integrity computation.
 */
class LocalAttachmentStorageManager internal constructor(
    rootFilesDir: File,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    val maxFileSizeBytes: Long = DEFAULT_MAX_FILE_SIZE_BYTES,
    private val bufferSizeBytes: Int = DEFAULT_BUFFER_SIZE_BYTES,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() },
    private val finalizer: StagingFileFinalizer = DefaultStagingFileFinalizer
) : AttachmentStorageManager {

    /**
     * Public constructor for production DI and test harnesses using isolated directories.
     */
    constructor(
        rootFilesDir: File,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        maxFileSizeBytes: Long = DEFAULT_MAX_FILE_SIZE_BYTES,
        bufferSizeBytes: Int = DEFAULT_BUFFER_SIZE_BYTES
    ) : this(
        rootFilesDir = rootFilesDir,
        ioDispatcher = ioDispatcher,
        maxFileSizeBytes = maxFileSizeBytes,
        bufferSizeBytes = bufferSizeBytes,
        clock = { System.currentTimeMillis() },
        idGenerator = { UUID.randomUUID().toString() },
        finalizer = DefaultStagingFileFinalizer
    )

    companion object {
        const val ROOT_DIR_NAME = "attachments"
        const val BLOBS_DIR_NAME = "blobs"
        const val STAGING_DIR_NAME = "staging"
        const val THUMBS_DIR_NAME = "thumbs"

        const val DEFAULT_MAX_FILE_SIZE_BYTES: Long = 50L * 1024L * 1024L // 50 MB (52,428,800 bytes)
        const val DEFAULT_BUFFER_SIZE_BYTES: Int = 32 * 1024 // 32 KiB bounded stream buffer
        private const val MIN_BUFFER_SIZE_BYTES: Int = 4 * 1024
        private const val MAX_BUFFER_SIZE_BYTES: Int = 128 * 1024

        private const val BLOB_SUFFIX = ".blob"
        private const val META_SUFFIX = ".meta.json"
        private const val MAX_FILENAME_LENGTH = 255
        private const val MAX_MIME_LENGTH = 128

        private val UUID_REGEX = Regex(
            "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"
        )
        private val MIME_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9!#\$&^_.+-]*/[a-zA-Z0-9][a-zA-Z0-9!#\$&^_.+-]*$")

        /**
         * Creates a storage manager rooted at the application's private `filesDir`.
         */
        fun forApp(
            context: Context,
            ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
            maxFileSizeBytes: Long = DEFAULT_MAX_FILE_SIZE_BYTES
        ): LocalAttachmentStorageManager {
            return LocalAttachmentStorageManager(
                rootFilesDir = context.applicationContext.filesDir,
                ioDispatcher = ioDispatcher,
                maxFileSizeBytes = maxFileSizeBytes
            )
        }
    }

    init {
        require(maxFileSizeBytes > 0L) { "maxFileSizeBytes must be positive" }
        require(bufferSizeBytes in MIN_BUFFER_SIZE_BYTES..MAX_BUFFER_SIZE_BYTES) {
            "bufferSizeBytes must be between $MIN_BUFFER_SIZE_BYTES and $MAX_BUFFER_SIZE_BYTES"
        }
    }

    private val attachmentsRootDir: File = File(rootFilesDir, ROOT_DIR_NAME)
    private val blobsDir: File = File(attachmentsRootDir, BLOBS_DIR_NAME)
    private val stagingDir: File = File(attachmentsRootDir, STAGING_DIR_NAME)
    private val thumbsDir: File = File(attachmentsRootDir, THUMBS_DIR_NAME)

    // Tracks active in-flight staging filenames so cleanup never removes a live import
    private val activeStagingFiles = ConcurrentHashMap.newKeySet<String>()

    override suspend fun initialize(): AttachmentStorageResult<AttachmentStorageInfo> =
        withContext(ioDispatcher) {
            ensureDirectoriesReady()?.let { error ->
                return@withContext AttachmentStorageResult.Failure(error)
            }
            buildStorageInfo()
        }

    override suspend fun importFromStream(
        inputStream: InputStream,
        request: AttachmentImportRequest
    ): AttachmentStorageResult<StoredAttachment> = withContext(ioDispatcher) {
        try {
            inputStream.use { stream ->
                validateImportRequest(request)?.let { metadataError ->
                    return@withContext AttachmentStorageResult.Failure(metadataError)
                }

                ensureDirectoriesReady()?.let { initError ->
                    return@withContext AttachmentStorageResult.Failure(initError)
                }

                val attachmentId = allocateUniqueAttachmentId()
                    ?: return@withContext AttachmentStorageResult.Failure(
                        AttachmentStorageError.FinalizationFailed("Unable to allocate unique attachment ID")
                    )

                val nonce = UUID.randomUUID().toString().substring(0, 8)
                val stagingBlobName = "$attachmentId.$nonce.blob.tmp"
                val stagingMetaName = "$attachmentId.$nonce.meta.tmp"

                val stagingBlobFile = resolveContainedFile(stagingDir, stagingBlobName)
                val stagingMetaFile = resolveContainedFile(stagingDir, stagingMetaName)
                val finalBlobFile = resolveContainedFile(blobsDir, "$attachmentId$BLOB_SUFFIX")
                val finalMetaFile = resolveContainedFile(blobsDir, "$attachmentId$META_SUFFIX")

                activeStagingFiles.add(stagingBlobName)
                activeStagingFiles.add(stagingMetaName)

                var finalBlobMoved = false
                try {
                    val copyOutcome = copyStreamToStaging(
                        inputStream = stream,
                        stagingBlobFile = stagingBlobFile
                    )

                    if (copyOutcome is AttachmentStorageResult.Failure) {
                        safeDeleteFile(stagingBlobFile, stagingDir)
                        return@withContext copyOutcome
                    }

                    val (actualBytes, sha256Hex) = (copyOutcome as AttachmentStorageResult.Success).value

                    // Guard against silent disk write truncation
                    if (!stagingBlobFile.exists() || stagingBlobFile.length() != actualBytes) {
                        safeDeleteFile(stagingBlobFile, stagingDir)
                        return@withContext AttachmentStorageResult.Failure(
                            AttachmentStorageError.IncompleteWrite(
                                "Staged file length (${stagingBlobFile.length()}) did not match stream byte count ($actualBytes)."
                            )
                        )
                    }

                    // Guard against caller-declared expected completeness mismatch when explicitly requested
                    val expectedSize = request.expectedSizeBytes
                    if (expectedSize != null && actualBytes != expectedSize) {
                        safeDeleteFile(stagingBlobFile, stagingDir)
                        return@withContext AttachmentStorageResult.Failure(
                            AttachmentStorageError.IncompleteWrite(
                                "Expected $expectedSize bytes but stream ended at $actualBytes bytes."
                            )
                        )
                    }

                    val metadata = StoredAttachment(
                        attachmentId = attachmentId,
                        originalFileName = request.originalFileName.trim(),
                        mimeType = request.mimeType.trim().lowercase(Locale.ROOT),
                        sizeBytes = actualBytes,
                        storageRef = "$attachmentId$BLOB_SUFFIX",
                        sha256 = sha256Hex,
                        createdAtEpochMs = clock()
                    )

                    val encodedMetaBytes = AttachmentMetadataCodec.encode(metadata).toByteArray(Charsets.UTF_8)
                    writeFileAndSync(stagingMetaFile, encodedMetaBytes)

                    if (!stagingMetaFile.exists() || stagingMetaFile.length() != encodedMetaBytes.size.toLong()) {
                        safeDeleteFile(stagingBlobFile, stagingDir)
                        safeDeleteFile(stagingMetaFile, stagingDir)
                        return@withContext AttachmentStorageResult.Failure(
                            AttachmentStorageError.IncompleteWrite("Metadata staging file was truncated.")
                        )
                    }

                    // Finalize blob first, then metadata; roll back blob if metadata move fails
                    finalizer.moveStagingToFinal(
                        stagingFile = stagingBlobFile,
                        finalFile = finalBlobFile,
                        expectedSizeBytes = actualBytes,
                        expectedSha256 = sha256Hex,
                        bufferSizeBytes = bufferSizeBytes
                    )
                    finalBlobMoved = true

                    finalizer.moveStagingToFinal(
                        stagingFile = stagingMetaFile,
                        finalFile = finalMetaFile,
                        expectedSizeBytes = encodedMetaBytes.size.toLong(),
                        expectedSha256 = null,
                        bufferSizeBytes = bufferSizeBytes
                    )

                    AttachmentStorageResult.Success(metadata)
                } catch (ce: CancellationException) {
                    safeDeleteFile(stagingBlobFile, stagingDir)
                    safeDeleteFile(stagingMetaFile, stagingDir)
                    if (finalBlobMoved && !finalMetaFile.exists()) {
                        safeDeleteFile(finalBlobFile, blobsDir)
                    }
                    throw ce
                } catch (ioe: IOException) {
                    safeDeleteFile(stagingBlobFile, stagingDir)
                    safeDeleteFile(stagingMetaFile, stagingDir)
                    if (finalBlobMoved && !finalMetaFile.exists()) {
                        safeDeleteFile(finalBlobFile, blobsDir)
                    }
                    AttachmentStorageResult.Failure(
                        AttachmentStorageError.IoError(
                            reason = ioe.message ?: "Failed while writing or finalizing attachment",
                            cause = ioe
                        )
                    )
                } catch (se: SecurityException) {
                    safeDeleteFile(stagingBlobFile, stagingDir)
                    safeDeleteFile(stagingMetaFile, stagingDir)
                    if (finalBlobMoved && !finalMetaFile.exists()) {
                        safeDeleteFile(finalBlobFile, blobsDir)
                    }
                    AttachmentStorageResult.Failure(
                        AttachmentStorageError.FinalizationFailed(se.message ?: "Security validation failed")
                    )
                } finally {
                    activeStagingFiles.remove(stagingBlobName)
                    activeStagingFiles.remove(stagingMetaName)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            AttachmentStorageResult.Failure(
                AttachmentStorageError.IoError(
                    reason = t.message ?: "Unexpected failure during attachment import",
                    cause = t
                )
            )
        }
    }

    override suspend fun exists(attachmentId: String): AttachmentStorageResult<Boolean> =
        withContext(ioDispatcher) {
            val normalizedId = validateAttachmentId(attachmentId)
                ?: return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId("Attachment ID must be a valid UUID")
                )

            val blobFile = try {
                resolveContainedFile(blobsDir, "$normalizedId$BLOB_SUFFIX")
            } catch (se: SecurityException) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId(se.message ?: "Path containment violation")
                )
            }
            val metaFile = try {
                resolveContainedFile(blobsDir, "$normalizedId$META_SUFFIX")
            } catch (se: SecurityException) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId(se.message ?: "Path containment violation")
                )
            }

            AttachmentStorageResult.Success(
                blobFile.exists() && blobFile.isFile && metaFile.exists() && metaFile.isFile
            )
        }

    override suspend fun getMetadata(attachmentId: String): AttachmentStorageResult<StoredAttachment> =
        withContext(ioDispatcher) {
            val normalizedId = validateAttachmentId(attachmentId)
                ?: return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId("Attachment ID must be a valid UUID")
                )

            val metaFile = try {
                resolveContainedFile(blobsDir, "$normalizedId$META_SUFFIX")
            } catch (se: SecurityException) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId(se.message ?: "Path containment violation")
                )
            }

            if (!metaFile.exists() || !metaFile.isFile) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.NotFound(normalizedId)
                )
            }
            if (!metaFile.canRead()) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.Unreadable(normalizedId, "Metadata descriptor is not readable")
                )
            }

            try {
                val raw = metaFile.readText(Charsets.UTF_8)
                val decoded = AttachmentMetadataCodec.decode(raw)
                    ?: return@withContext AttachmentStorageResult.Failure(
                        AttachmentStorageError.Corrupted(normalizedId, "Metadata descriptor is malformed")
                    )

                if (!decoded.attachmentId.equals(normalizedId, ignoreCase = true) ||
                    decoded.storageRef != "$normalizedId$BLOB_SUFFIX"
                ) {
                    return@withContext AttachmentStorageResult.Failure(
                        AttachmentStorageError.Corrupted(normalizedId, "Metadata identity mismatch")
                    )
                }

                AttachmentStorageResult.Success(decoded)
            } catch (ioe: IOException) {
                AttachmentStorageResult.Failure(
                    AttachmentStorageError.IoError("Failed to read attachment metadata", ioe)
                )
            }
        }

    override suspend fun deleteAttachment(attachmentId: String): AttachmentStorageResult<Boolean> =
        withContext(ioDispatcher) {
            val normalizedId = validateAttachmentId(attachmentId)
                ?: return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId("Attachment ID must be a valid UUID")
                )

            val blobFile = try {
                resolveContainedFile(blobsDir, "$normalizedId$BLOB_SUFFIX")
            } catch (se: SecurityException) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId(se.message ?: "Path containment violation")
                )
            }
            val metaFile = try {
                resolveContainedFile(blobsDir, "$normalizedId$META_SUFFIX")
            } catch (se: SecurityException) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId(se.message ?: "Path containment violation")
                )
            }

            val blobExisted = blobFile.exists()
            val metaExisted = metaFile.exists()
            val matchingThumbs = if (thumbsDir.exists() && thumbsDir.isDirectory) {
                thumbsDir.listFiles { file ->
                    file.isFile && (file.name == normalizedId || file.name.startsWith("$normalizedId."))
                }.orEmpty()
            } else {
                emptyArray()
            }

            if (!blobExisted && !metaExisted && matchingThumbs.isEmpty()) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.NotFound(normalizedId)
                )
            }

            var deleteFailed = false
            // Delete metadata first so concurrent readers immediately see NotFound instead of a broken blob
            if (metaExisted && !safeDeleteFile(metaFile, blobsDir)) {
                deleteFailed = true
            }
            if (blobExisted && !safeDeleteFile(blobFile, blobsDir)) {
                deleteFailed = true
            }
            for (thumb in matchingThumbs) {
                if (!safeDeleteFile(thumb, thumbsDir)) {
                    deleteFailed = true
                }
            }

            if (deleteFailed) {
                AttachmentStorageResult.Failure(
                    AttachmentStorageError.IoError("Failed to completely delete attachment files for $normalizedId")
                )
            } else {
                AttachmentStorageResult.Success(true)
            }
        }

    override suspend fun getStorageInfo(): AttachmentStorageResult<AttachmentStorageInfo> =
        withContext(ioDispatcher) {
            buildStorageInfo()
        }

    override suspend fun cleanupAbandonedStagingFiles(
        minAgeMs: Long
    ): AttachmentStorageResult<StagingCleanupReport> = withContext(ioDispatcher) {
        if (minAgeMs < 0L) {
            return@withContext AttachmentStorageResult.Failure(
                AttachmentStorageError.InvalidMetadata("minAgeMs must be non-negative")
            )
        }
        if (!stagingDir.exists() || !stagingDir.isDirectory) {
            return@withContext AttachmentStorageResult.Success(
                StagingCleanupReport(
                    scannedCount = 0,
                    deletedCount = 0,
                    reclaimedBytes = 0L,
                    failedDeleteCount = 0
                )
            )
        }

        val now = clock()
        var scanned = 0
        var deleted = 0
        var reclaimed = 0L
        var failed = 0

        val children = stagingDir.listFiles().orEmpty()
        for (child in children) {
            if (!child.isFile) continue
            scanned++
            if (activeStagingFiles.contains(child.name)) continue
            val ageMs = (now - child.lastModified()).coerceAtLeast(0L)
            if (minAgeMs > 0L && ageMs < minAgeMs) continue

            val size = child.length().coerceAtLeast(0L)
            if (safeDeleteFile(child, stagingDir)) {
                deleted++
                reclaimed += size
            } else {
                failed++
            }
        }

        AttachmentStorageResult.Success(
            StagingCleanupReport(
                scannedCount = scanned,
                deletedCount = deleted,
                reclaimedBytes = reclaimed,
                failedDeleteCount = failed
            )
        )
    }

    override suspend fun listManagedBlobs(): AttachmentStorageResult<List<ManagedBlobEntry>> =
        withContext(ioDispatcher) {
            if (!blobsDir.exists() || !blobsDir.isDirectory) {
                return@withContext AttachmentStorageResult.Success(emptyList())
            }
            val entriesById = LinkedHashMap<String, ManagedBlobEntry>()
            val children = blobsDir.listFiles().orEmpty()
            for (child in children) {
                if (!child.isFile) continue
                val name = child.name
                val rawStem = when {
                    name.endsWith(BLOB_SUFFIX) -> name.removeSuffix(BLOB_SUFFIX)
                    name.endsWith(META_SUFFIX) -> name.removeSuffix(META_SUFFIX)
                    else -> continue
                }
                val normalizedId = validateAttachmentId(rawStem) ?: continue
                val isBlobFile = name.endsWith(BLOB_SUFFIX)
                val size = child.length().coerceAtLeast(0L)
                val modified = child.lastModified().coerceAtLeast(0L)
                val existing = entriesById[normalizedId]
                if (existing == null) {
                    entriesById[normalizedId] = ManagedBlobEntry(
                        attachmentId = normalizedId,
                        sizeBytes = size,
                        lastModifiedEpochMs = modified
                    )
                } else {
                    entriesById[normalizedId] = ManagedBlobEntry(
                        attachmentId = normalizedId,
                        sizeBytes = if (isBlobFile) size else existing.sizeBytes,
                        lastModifiedEpochMs = maxOf(existing.lastModifiedEpochMs, modified)
                    )
                }
            }
            AttachmentStorageResult.Success(entriesById.values.toList())
        }

    /**
     * Package/module-internal resolution of a validated attachment ID to its finalized blob file.
     * Callers outside `com.example.data.storage` must use [AttachmentContentAccess] instead.
     */
    internal suspend fun resolveFinalizedBlobFile(attachmentId: String): AttachmentStorageResult<File> =
        withContext(ioDispatcher) {
            val normalizedId = validateAttachmentId(attachmentId)
                ?: return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId("Attachment ID must be a valid UUID")
                )

            val blobFile = try {
                resolveContainedFile(blobsDir, "$normalizedId$BLOB_SUFFIX")
            } catch (se: SecurityException) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.InvalidAttachmentId(se.message ?: "Path containment violation")
                )
            }

            if (!blobFile.exists() || !blobFile.isFile) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.NotFound(normalizedId)
                )
            }
            if (!blobFile.canRead()) {
                return@withContext AttachmentStorageResult.Failure(
                    AttachmentStorageError.Unreadable(normalizedId, "Finalized payload file cannot be read")
                )
            }

            AttachmentStorageResult.Success(blobFile)
        }

    internal suspend fun computeStreamingSha256(file: File): Pair<Long, String> =
        withContext(ioDispatcher) {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(bufferSizeBytes)
            var totalBytes = 0L
            FileInputStream(file).use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                    totalBytes += read
                }
            }
            totalBytes to digest.digest().toLowerHexString()
        }

    internal fun ioDispatcher(): CoroutineDispatcher = ioDispatcher
    internal fun streamBufferSizeBytes(): Int = bufferSizeBytes

    private suspend fun copyStreamToStaging(
        inputStream: InputStream,
        stagingBlobFile: File
    ): AttachmentStorageResult<Pair<Long, String>> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(bufferSizeBytes)
        var totalBytes = 0L

        FileOutputStream(stagingBlobFile).use { output ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = inputStream.read(buffer)
                if (read == -1) break
                if (read == 0) continue

                totalBytes += read
                if (totalBytes > maxFileSizeBytes) {
                    return AttachmentStorageResult.Failure(
                        AttachmentStorageError.FileTooLarge(
                            maxAllowedBytes = maxFileSizeBytes,
                            bytesRead = totalBytes
                        )
                    )
                }

                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
            output.flush()
            output.fd.sync()
        }

        return AttachmentStorageResult.Success(totalBytes to digest.digest().toLowerHexString())
    }

    private fun writeFileAndSync(targetFile: File, bytes: ByteArray) {
        FileOutputStream(targetFile).use { output ->
            output.write(bytes)
            output.flush()
            output.fd.sync()
        }
    }

    private fun ensureDirectoriesReady(): AttachmentStorageError? {
        val dirs = listOf(attachmentsRootDir, blobsDir, stagingDir, thumbsDir)
        for (dir in dirs) {
            if (dir.exists()) {
                if (!dir.isDirectory) {
                    return AttachmentStorageError.StorageInitializationFailed(
                        "Expected directory at ${dir.name} but found a non-directory entry"
                    )
                }
            } else {
                if (!dir.mkdirs() && !dir.isDirectory) {
                    return AttachmentStorageError.StorageInitializationFailed(
                        "Failed to create storage directory ${dir.name}"
                    )
                }
            }
            if (!dir.canRead() || !dir.canWrite()) {
                return AttachmentStorageError.StorageInitializationFailed(
                    "Storage directory ${dir.name} is not readable/writable"
                )
            }
        }
        return null
    }

    private fun buildStorageInfo(): AttachmentStorageResult<AttachmentStorageInfo> {
        val initialized = attachmentsRootDir.isDirectory &&
            blobsDir.isDirectory &&
            stagingDir.isDirectory &&
            thumbsDir.isDirectory

        var finalizedCount = 0
        var finalizedBytes = 0L
        if (blobsDir.isDirectory) {
            blobsDir.listFiles().orEmpty().forEach { file ->
                if (file.isFile && file.name.endsWith(BLOB_SUFFIX)) {
                    finalizedCount++
                    finalizedBytes += file.length().coerceAtLeast(0L)
                }
            }
        }

        var stagingCount = 0
        var stagingBytes = 0L
        if (stagingDir.isDirectory) {
            stagingDir.listFiles().orEmpty().forEach { file ->
                if (file.isFile) {
                    stagingCount++
                    stagingBytes += file.length().coerceAtLeast(0L)
                }
            }
        }

        var thumbCount = 0
        var thumbBytes = 0L
        if (thumbsDir.isDirectory) {
            thumbsDir.listFiles().orEmpty().forEach { file ->
                if (file.isFile) {
                    thumbCount++
                    thumbBytes += file.length().coerceAtLeast(0L)
                }
            }
        }

        return AttachmentStorageResult.Success(
            AttachmentStorageInfo(
                initialized = initialized,
                finalizedCount = finalizedCount,
                finalizedTotalBytes = finalizedBytes,
                stagingArtifactCount = stagingCount,
                stagingTotalBytes = stagingBytes,
                thumbnailCount = thumbCount,
                thumbnailTotalBytes = thumbBytes,
                maxAttachmentSizeBytes = maxFileSizeBytes
            )
        )
    }

    private fun allocateUniqueAttachmentId(): String? {
        repeat(8) {
            val candidate = idGenerator().trim().lowercase(Locale.ROOT)
            if (UUID_REGEX.matches(candidate)) {
                val blobCandidate = File(blobsDir, "$candidate$BLOB_SUFFIX")
                val metaCandidate = File(blobsDir, "$candidate$META_SUFFIX")
                if (!blobCandidate.exists() && !metaCandidate.exists()) {
                    return candidate
                }
            }
        }
        return null
    }

    private fun validateImportRequest(request: AttachmentImportRequest): AttachmentStorageError? {
        val trimmedName = request.originalFileName.trim()
        if (trimmedName.isEmpty()) {
            return AttachmentStorageError.InvalidMetadata("originalFileName must not be blank")
        }
        if (trimmedName.length > MAX_FILENAME_LENGTH) {
            return AttachmentStorageError.InvalidMetadata("originalFileName exceeds $MAX_FILENAME_LENGTH characters")
        }
        if (trimmedName.any { it.code < 0x20 || it == '\u007F' }) {
            return AttachmentStorageError.InvalidMetadata("originalFileName contains control characters")
        }

        val trimmedMime = request.mimeType.trim()
        if (trimmedMime.isEmpty() || trimmedMime.length > MAX_MIME_LENGTH || !MIME_REGEX.matches(trimmedMime)) {
            return AttachmentStorageError.InvalidMetadata("mimeType must be a valid 'type/subtype' string")
        }

        val declared = request.declaredSizeBytes
        if (declared != null && declared < 0L) {
            return AttachmentStorageError.InvalidMetadata("declaredSizeBytes cannot be negative")
        }

        val expected = request.expectedSizeBytes
        if (expected != null && expected < 0L) {
            return AttachmentStorageError.InvalidMetadata("expectedSizeBytes cannot be negative")
        }
        if (expected != null && expected > maxFileSizeBytes) {
            return AttachmentStorageResult.Failure(
                AttachmentStorageError.FileTooLarge(maxFileSizeBytes, expected)
            ).error
        }

        return null
    }

    internal fun validateAttachmentId(rawId: String): String? {
        if (rawId.isEmpty() || rawId != rawId.trim()) return null
        if (rawId.contains('/') || rawId.contains('\\') || rawId.contains("..") || rawId.contains('\u0000')) {
            return null
        }
        return if (UUID_REGEX.matches(rawId)) rawId.lowercase(Locale.ROOT) else null
    }

    private fun resolveContainedFile(parentDir: File, fileName: String): File {
        if (fileName.contains('/') || fileName.contains('\\') || fileName.contains("..") || fileName.contains('\u0000')) {
            throw SecurityException("Illegal filename component rejected")
        }
        val parentCanonical = parentDir.canonicalFile
        val candidateCanonical = File(parentCanonical, fileName).canonicalFile
        val expectedPrefix = parentCanonical.path.let { path ->
            if (path.endsWith(File.separator)) path else path + File.separator
        }
        if (!candidateCanonical.path.startsWith(expectedPrefix) || candidateCanonical.parentFile != parentCanonical) {
            throw SecurityException("Path escape attempt rejected")
        }
        return candidateCanonical
    }

    private fun safeDeleteFile(file: File, expectedParentDir: File): Boolean {
        return try {
            val parentCanonical = expectedParentDir.canonicalFile
            val targetCanonical = file.canonicalFile
            val expectedPrefix = parentCanonical.path.let { path ->
                if (path.endsWith(File.separator)) path else path + File.separator
            }
            if (!targetCanonical.path.startsWith(expectedPrefix) || targetCanonical.parentFile != parentCanonical) {
                return false
            }
            if (!targetCanonical.exists()) true else targetCanonical.delete()
        } catch (_: Throwable) {
            false
        }
    }
}

/**
 * Default [AttachmentContentAccess] backed by [LocalAttachmentStorageManager].
 * Provides safe, streaming, main-thread-free content access and SHA-256 verification.
 */
class DefaultAttachmentContentAccess(
    private val storageManager: LocalAttachmentStorageManager
) : AttachmentContentAccess {

    override suspend fun openContentStream(
        attachmentId: String,
        verifyIntegrityBeforeOpen: Boolean
    ): AttachmentStorageResult<InputStream> = withContext(storageManager.ioDispatcher()) {
        val metaResult = storageManager.getMetadata(attachmentId)
        val metadata = when (metaResult) {
            is AttachmentStorageResult.Failure -> return@withContext metaResult
            is AttachmentStorageResult.Success -> metaResult.value
        }

        val blobResult = storageManager.resolveFinalizedBlobFile(attachmentId)
        val blobFile = when (blobResult) {
            is AttachmentStorageResult.Failure -> return@withContext blobResult
            is AttachmentStorageResult.Success -> blobResult.value
        }

        // Fast structural check: catch truncated or appended payloads immediately
        val actualLength = blobFile.length()
        if (actualLength != metadata.sizeBytes) {
            return@withContext AttachmentStorageResult.Failure(
                AttachmentStorageError.Corrupted(
                    attachmentId = metadata.attachmentId,
                    reason = "File length mismatch (expected ${metadata.sizeBytes} bytes, found $actualLength bytes)"
                )
            )
        }

        if (verifyIntegrityBeforeOpen) {
            val verifyResult = verifyIntegrity(metadata.attachmentId, metadata.sha256, metadata.sizeBytes)
            when (verifyResult) {
                is AttachmentStorageResult.Failure -> return@withContext verifyResult
                is AttachmentStorageResult.Success -> {
                    if (!verifyResult.value.isValid) {
                        return@withContext AttachmentStorageResult.Failure(
                            AttachmentStorageError.Corrupted(
                                attachmentId = metadata.attachmentId,
                                reason = verifyResult.value.failureReason ?: "SHA-256 verification failed"
                            )
                        )
                    }
                }
            }
        }

        try {
            val stream: InputStream = BufferedInputStream(
                FileInputStream(blobFile),
                storageManager.streamBufferSizeBytes()
            )
            AttachmentStorageResult.Success(stream)
        } catch (ioe: IOException) {
            AttachmentStorageResult.Failure(
                AttachmentStorageError.Unreadable(
                    attachmentId = metadata.attachmentId,
                    reason = ioe.message ?: "Unable to open attachment stream"
                )
            )
        }
    }

    override suspend fun exists(attachmentId: String): AttachmentStorageResult<Boolean> {
        return storageManager.exists(attachmentId)
    }

    override suspend fun getMetadata(attachmentId: String): AttachmentStorageResult<StoredAttachment> {
        return storageManager.getMetadata(attachmentId)
    }

    override suspend fun verifyIntegrity(attachmentId: String): AttachmentStorageResult<AttachmentIntegrityReport> =
        withContext(storageManager.ioDispatcher()) {
            val metaResult = storageManager.getMetadata(attachmentId)
            val metadata = when (metaResult) {
                is AttachmentStorageResult.Failure -> return@withContext metaResult
                is AttachmentStorageResult.Success -> metaResult.value
            }
            verifyIntegrity(
                attachmentId = metadata.attachmentId,
                expectedSha256 = metadata.sha256,
                expectedSizeBytes = metadata.sizeBytes
            )
        }

    override suspend fun verifyIntegrity(
        attachmentId: String,
        expectedSha256: String,
        expectedSizeBytes: Long?
    ): AttachmentStorageResult<AttachmentIntegrityReport> = withContext(storageManager.ioDispatcher()) {
        val normalizedId = storageManager.validateAttachmentId(attachmentId)
            ?: return@withContext AttachmentStorageResult.Failure(
                AttachmentStorageError.InvalidAttachmentId("Attachment ID must be a valid UUID")
            )

        val normalizedExpectedSha = expectedSha256.trim().lowercase(Locale.ROOT)
        if (normalizedExpectedSha.length != 64 || !normalizedExpectedSha.all { it in '0'..'9' || it in 'a'..'f' }) {
            return@withContext AttachmentStorageResult.Failure(
                AttachmentStorageError.InvalidMetadata("expectedSha256 must be a 64-character hex string")
            )
        }

        val blobResult = storageManager.resolveFinalizedBlobFile(normalizedId)
        val blobFile = when (blobResult) {
            is AttachmentStorageResult.Failure -> return@withContext blobResult
            is AttachmentStorageResult.Success -> blobResult.value
        }

        try {
            val (actualBytes, actualSha) = storageManager.computeStreamingSha256(blobFile)
            val sizeMismatch = expectedSizeBytes != null && actualBytes != expectedSizeBytes
            val hashMismatch = actualSha != normalizedExpectedSha

            val failureReason = when {
                sizeMismatch && hashMismatch ->
                    "Size mismatch (expected $expectedSizeBytes, actual $actualBytes) and SHA-256 mismatch"
                sizeMismatch ->
                    "Size mismatch (expected $expectedSizeBytes, actual $actualBytes)"
                hashMismatch ->
                    "SHA-256 checksum mismatch"
                else -> null
            }

            AttachmentStorageResult.Success(
                AttachmentIntegrityReport(
                    attachmentId = normalizedId,
                    isValid = !sizeMismatch && !hashMismatch,
                    expectedSha256 = normalizedExpectedSha,
                    actualSha256 = actualSha,
                    expectedSizeBytes = expectedSizeBytes,
                    actualSizeBytes = actualBytes,
                    failureReason = failureReason
                )
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (ioe: IOException) {
            AttachmentStorageResult.Failure(
                AttachmentStorageError.IoError("Failed while computing attachment checksum", ioe)
            )
        }
    }

    override suspend fun deleteAttachment(attachmentId: String): AttachmentStorageResult<Boolean> {
        return storageManager.deleteAttachment(attachmentId)
    }
}

internal fun ByteArray.toLowerHexString(): String {
    val hexChars = "0123456789abcdef"
    val out = CharArray(size * 2)
    for (i in indices) {
        val v = this[i].toInt() and 0xFF
        out[i * 2] = hexChars[v ushr 4]
        out[i * 2 + 1] = hexChars[v and 0x0F]
    }
    return String(out)
}
