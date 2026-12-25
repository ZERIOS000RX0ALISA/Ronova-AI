package com.example.data.storage

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentStoragePhase1Test {

    private lateinit var tempFilesDir: File
    private lateinit var storageManager: LocalAttachmentStorageManager
    private lateinit var contentAccess: AttachmentContentAccess

    @Before
    fun setUp() {
        tempFilesDir = Files.createTempDirectory("ronova_phase1_storage_test_").toFile()
        storageManager = LocalAttachmentStorageManager(
            rootFilesDir = tempFilesDir,
            ioDispatcher = Dispatchers.IO
        )
        contentAccess = DefaultAttachmentContentAccess(storageManager)
    }

    @After
    fun tearDown() {
        tempFilesDir.deleteRecursively()
    }

    // 1. Saving a small text attachment
    @Test
    fun saveSmallTextAttachment_storesRawBytesWithMetadataAndIndependentStorageName() = runBlocking {
        val text = "Hello Ronova AI!\nمرحبا بالعالم — line 2\nLine 3 with \"quotes\" and \\backslash\\"
        val expectedBytes = text.toByteArray(Charsets.UTF_8)

        val result = storageManager.importFromStream(
            inputStream = ByteArrayInputStream(expectedBytes),
            request = AttachmentImportRequest(
                originalFileName = "notes_مرحبا.txt",
                mimeType = "text/plain",
                declaredSizeBytes = 999999L // Deliberately wrong declared size — must NOT be trusted
            )
        )

        assertTrue("Expected success but got $result", result is AttachmentStorageResult.Success)
        val stored = (result as AttachmentStorageResult.Success).value

        assertEquals("notes_مرحبا.txt", stored.originalFileName)
        assertEquals("text/plain", stored.mimeType)
        assertEquals(expectedBytes.size.toLong(), stored.sizeBytes)
        assertNotEquals(999999L, stored.sizeBytes)
        assertEquals(sha256Hex(expectedBytes), stored.sha256)
        assertTrue(stored.createdAtEpochMs > 0L)
        // Physical filename must never use user-provided filename
        assertFalse(stored.storageRef.contains("notes"))
        assertEquals("${stored.attachmentId}.blob", stored.storageRef)

        val physicalBlob = File(tempFilesDir, "attachments/blobs/${stored.storageRef}")
        assertTrue(physicalBlob.exists())
        // Stored raw bytes (not Base64)
        assertArrayEquals(expectedBytes, physicalBlob.readBytes())
        assertEquals(0, File(tempFilesDir, "attachments/staging").listFiles().orEmpty().size)
    }

    // 2. Saving a binary attachment
    @Test
    fun saveBinaryAttachment_preservesAllByteValuesExactly() = runBlocking {
        val binaryPayload = ByteArray(4096) { i -> (i % 256).toByte() }
        // Prefix with PDF magic header
        "%PDF-1.7\n".toByteArray(Charsets.US_ASCII).copyInto(binaryPayload, 0)

        val importResult = storageManager.importFromStream(
            inputStream = ByteArrayInputStream(binaryPayload),
            request = AttachmentImportRequest(
                originalFileName = "specification.pdf",
                mimeType = "application/pdf"
            )
        )

        assertTrue(importResult is AttachmentStorageResult.Success)
        val stored = (importResult as AttachmentStorageResult.Success).value
        assertEquals(binaryPayload.size.toLong(), stored.sizeBytes)
        assertEquals("application/pdf", stored.mimeType)

        val readBytes = readAllViaContentAccess(stored.attachmentId)
        assertArrayEquals(binaryPayload, readBytes)
    }

    // 3. Saving an image attachment
    @Test
    fun saveImageAttachment_storesRawImageBytesAndRetrievesAccurately() = runBlocking {
        // Minimal valid 1x1 PNG binary payload
        val pngBytes = byteArrayOf(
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

        val result = storageManager.importFromStream(
            inputStream = ByteArrayInputStream(pngBytes),
            request = AttachmentImportRequest(
                originalFileName = "diagram.png",
                mimeType = "IMAGE/PNG"
            )
        )

        assertTrue(result is AttachmentStorageResult.Success)
        val stored = (result as AttachmentStorageResult.Success).value
        assertEquals("image/png", stored.mimeType)
        assertEquals(pngBytes.size.toLong(), stored.sizeBytes)

        val loaded = readAllViaContentAccess(stored.attachmentId)
        assertArrayEquals(pngBytes, loaded)
    }

    // 4. Reading back stored content and verifying byte-for-byte equality
    @Test
    fun readBackStoredContent_matchesByteForByteAndSupportsZeroByteFiles() = runBlocking {
        // Non-empty multi-chunk payload (~110 KB)
        val payload = ByteArray(110_000) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
        val stored = (storageManager.importFromStream(
            ByteArrayInputStream(payload),
            AttachmentImportRequest("dataset.bin", "application/octet-stream")
        ) as AttachmentStorageResult.Success).value

        val actual = readAllViaContentAccess(stored.attachmentId)
        assertArrayEquals(payload, actual)

        // Also verify 0-byte empty file is handled cleanly
        val emptyStored = (storageManager.importFromStream(
            ByteArrayInputStream(ByteArray(0)),
            AttachmentImportRequest("empty.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        assertEquals(0L, emptyStored.sizeBytes)
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            emptyStored.sha256
        )
        assertArrayEquals(ByteArray(0), readAllViaContentAccess(emptyStored.attachmentId))
    }

    // 5. Saving and retrieving a large attachment without whole-file buffering
    @Test
    fun largeAttachment_streamsWithBoundedBufferAndVerifiesByteForByteWithoutFullAllocation() = runBlocking {
        val totalSizeBytes = 15L * 1024L * 1024L // 15 MiB (> 11 MB large TXT target)
        val syntheticSource = SyntheticDeterministicInputStream(totalSizeBytes)

        val importResult = storageManager.importFromStream(
            inputStream = syntheticSource,
            request = AttachmentImportRequest(
                originalFileName = "large_log_15mb.txt",
                mimeType = "text/plain",
                expectedSizeBytes = totalSizeBytes
            )
        )

        assertTrue("Expected large import to succeed: $importResult", importResult is AttachmentStorageResult.Success)
        val stored = (importResult as AttachmentStorageResult.Success).value

        assertEquals(totalSizeBytes, stored.sizeBytes)
        assertTrue("Input stream must be closed after import", syntheticSource.closed.get())
        // Prove bounded streaming: every read() call requested <= 32 KiB (nowhere near 15 MiB)
        assertTrue(
            "Expected bounded buffer <= 32768 bytes, got ${syntheticSource.maxReadChunkRequested.get()}",
            syntheticSource.maxReadChunkRequested.get() in 1..LocalAttachmentStorageManager.DEFAULT_BUFFER_SIZE_BYTES
        )
        assertTrue(
            "Expected many incremental reads for 15 MiB stream",
            syntheticSource.readCallCount.get() >= 400
        )

        // Independently verify SHA-256 matches the streaming reference digest
        assertEquals(syntheticSource.computedSha256(), stored.sha256)

        // Stream back the 15 MiB file in bounded 32 KiB chunks and verify every single byte
        val openResult = contentAccess.openContentStream(stored.attachmentId)
        assertTrue(openResult is AttachmentStorageResult.Success)
        val verifier = SyntheticDeterministicInputStream(totalSizeBytes)
        val readBuf = ByteArray(32 * 1024)
        val expectedBuf = ByteArray(32 * 1024)
        var verifiedBytes = 0L

        (openResult as AttachmentStorageResult.Success).value.use { storedStream ->
            while (true) {
                val n = storedStream.read(readBuf)
                if (n == -1) break
                var filled = 0
                while (filled < n) {
                    val e = verifier.read(expectedBuf, filled, n - filled)
                    assertTrue("Unexpected EOF in reference stream", e > 0)
                    filled += e
                }
                for (i in 0 until n) {
                    if (readBuf[i] != expectedBuf[i]) {
                        throw AssertionError("Byte mismatch at offset ${verifiedBytes + i}")
                    }
                }
                verifiedBytes += n
            }
        }
        assertEquals(totalSizeBytes, verifiedBytes)

        val integrity = (contentAccess.verifyIntegrity(stored.attachmentId) as AttachmentStorageResult.Success).value
        assertTrue(integrity.isValid)
        assertEquals(totalSizeBytes, integrity.actualSizeBytes)
    }

    // 6. Correct SHA-256 calculation
    @Test
    fun sha256Calculation_matchesStandardNistTestVector() = runBlocking {
        // Known NIST SHA-256 vector for ASCII "abc"
        val input = "abc".toByteArray(Charsets.US_ASCII)
        val expectedNistSha256 = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

        val stored = (storageManager.importFromStream(
            ByteArrayInputStream(input),
            AttachmentImportRequest("vector.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        assertEquals(expectedNistSha256, stored.sha256)

        val verifyResult = contentAccess.verifyIntegrity(stored.attachmentId)
        assertTrue(verifyResult is AttachmentStorageResult.Success)
        val report = (verifyResult as AttachmentStorageResult.Success).value
        assertTrue(report.isValid)
        assertEquals(expectedNistSha256, report.actualSha256)
    }

    // 7. Unique IDs for attachments with identical filenames
    @Test
    fun identicalFilenames_generateUniqueAttachmentIdsWithoutOverwriting() = runBlocking {
        val bytesA = "Version A content".toByteArray()
        val bytesB = "Version B completely different content".toByteArray()

        val first = (storageManager.importFromStream(
            ByteArrayInputStream(bytesA),
            AttachmentImportRequest("report.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        val second = (storageManager.importFromStream(
            ByteArrayInputStream(bytesB),
            AttachmentImportRequest("report.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        assertNotEquals(first.attachmentId, second.attachmentId)
        assertNotEquals(first.storageRef, second.storageRef)
        assertArrayEquals(bytesA, readAllViaContentAccess(first.attachmentId))
        assertArrayEquals(bytesB, readAllViaContentAccess(second.attachmentId))

        val info = (storageManager.getStorageInfo() as AttachmentStorageResult.Success).value
        assertEquals(2, info.finalizedCount)
        assertEquals((bytesA.size + bytesB.size).toLong(), info.finalizedTotalBytes)
    }

    // 8. Correct behavior when maximum file size is exceeded (including default 50 MB limit)
    @Test
    fun maxFileSizeLimit_allowsExactLimitAndRejectsOverLimitWithStagingCleanup() = runBlocking {
        assertEquals(50L * 1024L * 1024L, LocalAttachmentStorageManager.DEFAULT_MAX_FILE_SIZE_BYTES)

        // Small custom limit for exact-boundary test
        val smallLimitManager = LocalAttachmentStorageManager(
            rootFilesDir = tempFilesDir,
            ioDispatcher = Dispatchers.IO,
            maxFileSizeBytes = 100 * 1024L // 100 KiB
        )

        // Exact boundary succeeds
        val exactOk = smallLimitManager.importFromStream(
            SyntheticDeterministicInputStream(100 * 1024L),
            AttachmentImportRequest("exact.bin", "application/octet-stream")
        )
        assertTrue("Exact boundary should succeed", exactOk is AttachmentStorageResult.Success)

        // Exceeding by 1 byte on a 200 MiB stream must fail early without reading whole stream
        val hugeStream = SyntheticDeterministicInputStream(200L * 1024L * 1024L)
        val overResult = smallLimitManager.importFromStream(
            hugeStream,
            AttachmentImportRequest("too_big.bin", "application/octet-stream")
        )
        assertTrue("Expected Failure(FileTooLarge)", overResult is AttachmentStorageResult.Failure)
        val error = (overResult as AttachmentStorageResult.Failure).error
        assertTrue(error is AttachmentStorageError.FileTooLarge)
        assertTrue("Stream must be closed on rejection", hugeStream.closed.get())
        assertTrue(
            "Should abort right after exceeding limit, not consume 200 MiB (read=${hugeStream.totalBytesEmitted.get()})",
            hugeStream.totalBytesEmitted.get() <= 200 * 1024L
        )
        assertEquals(0, File(tempFilesDir, "attachments/staging").listFiles().orEmpty().size)

        // Verify real default 50 MB + 1 byte rejection using zero-allocation synthetic stream
        val over50MbStream = SyntheticDeterministicInputStream(
            LocalAttachmentStorageManager.DEFAULT_MAX_FILE_SIZE_BYTES + 1L
        )
        val defaultOverResult = storageManager.importFromStream(
            over50MbStream,
            AttachmentImportRequest("over_50mb.bin", "application/octet-stream")
        )
        assertTrue(defaultOverResult is AttachmentStorageResult.Failure)
        assertTrue((defaultOverResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.FileTooLarge)
        assertTrue(over50MbStream.closed.get())
        assertEquals(0, File(tempFilesDir, "attachments/staging").listFiles().orEmpty().size)
    }

    // 9. Interrupted import and staging cleanup
    @Test
    fun interruptedImport_cleansStagingAndNeverExposesPartialBlob() = runBlocking {
        // 9a. Mid-stream IOException
        val failingStream = FailingInputStream(bytesBeforeFailure = 80_000)
        val ioFailResult = storageManager.importFromStream(
            inputStream = failingStream,
            request = AttachmentImportRequest("broken_transfer.bin", "application/octet-stream")
        )

        assertTrue(ioFailResult is AttachmentStorageResult.Failure)
        assertTrue((ioFailResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.IoError)
        assertTrue("Input stream must be closed after IOException", failingStream.closed.get())
        assertEquals(0, File(tempFilesDir, "attachments/staging").listFiles().orEmpty().size)
        assertEquals(0, File(tempFilesDir, "attachments/blobs").listFiles().orEmpty().size)

        // 9b. Truncated stream when expectedSizeBytes is set
        val truncatedResult = storageManager.importFromStream(
            inputStream = ByteArrayInputStream("short".toByteArray()),
            request = AttachmentImportRequest(
                originalFileName = "truncated.txt",
                mimeType = "text/plain",
                expectedSizeBytes = 1024L
            )
        )
        assertTrue(truncatedResult is AttachmentStorageResult.Failure)
        assertTrue((truncatedResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.IncompleteWrite)
        assertEquals(0, File(tempFilesDir, "attachments/staging").listFiles().orEmpty().size)
        assertEquals(0, File(tempFilesDir, "attachments/blobs").listFiles().orEmpty().size)

        // 9c. Coroutine cancellation mid-import
        val slowStream = SlowCancellableInputStream(totalBytes = 10 * 1024 * 1024L)
        val job = launch(Dispatchers.IO) {
            storageManager.importFromStream(
                inputStream = slowStream,
                request = AttachmentImportRequest("cancelled.bin", "application/octet-stream")
            )
        }
        while (slowStream.bytesEmitted.get() < 64 * 1024L) {
            delay(5)
        }
        job.cancelAndJoin()
        assertTrue("Stream must be closed on cancellation", slowStream.closed.get())
        assertEquals(0, File(tempFilesDir, "attachments/staging").listFiles().orEmpty().size)
        assertEquals(0, File(tempFilesDir, "attachments/blobs").listFiles().orEmpty().size)

        // 9d. Abandoned staging files swept without touching finalized blobs
        val valid = (storageManager.importFromStream(
            ByteArrayInputStream("keep me".toByteArray()),
            AttachmentImportRequest("keep.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        val stagingDir = File(tempFilesDir, "attachments/staging")
        val abandoned1 = File(stagingDir, "${UUID.randomUUID()}.deadbeef.blob.tmp").apply { writeBytes(ByteArray(1234)) }
        val abandoned2 = File(stagingDir, "${UUID.randomUUID()}.deadbeef.meta.tmp").apply { writeBytes(ByteArray(200)) }
        assertTrue(abandoned1.exists() && abandoned2.exists())

        val cleanup = (storageManager.cleanupAbandonedStagingFiles(minAgeMs = 0L) as AttachmentStorageResult.Success).value
        assertEquals(2, cleanup.scannedCount)
        assertEquals(2, cleanup.deletedCount)
        assertEquals(1434L, cleanup.reclaimedBytes)
        assertEquals(0, cleanup.failedDeleteCount)
        assertFalse(abandoned1.exists())
        assertFalse(abandoned2.exists())
        // Finalized blob untouched
        assertEquals(true, (contentAccess.exists(valid.attachmentId) as AttachmentStorageResult.Success).value)
    }

    // 10. Missing attachment retrieval
    @Test
    fun missingAttachment_reportsExplicitNotFoundErrors() = runBlocking {
        storageManager.initialize()
        val missingId = UUID.randomUUID().toString()

        assertEquals(false, (contentAccess.exists(missingId) as AttachmentStorageResult.Success).value)

        val metaResult = contentAccess.getMetadata(missingId)
        assertTrue(metaResult is AttachmentStorageResult.Failure)
        assertTrue((metaResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.NotFound)

        val streamResult = contentAccess.openContentStream(missingId)
        assertTrue(streamResult is AttachmentStorageResult.Failure)
        assertTrue((streamResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.NotFound)

        val verifyResult = contentAccess.verifyIntegrity(missingId)
        assertTrue(verifyResult is AttachmentStorageResult.Failure)
        assertTrue((verifyResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.NotFound)

        val deleteResult = contentAccess.deleteAttachment(missingId)
        assertTrue(deleteResult is AttachmentStorageResult.Failure)
        assertTrue((deleteResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.NotFound)

        // Also test case where physical blob was deleted externally while metadata still exists
        val stored = (storageManager.importFromStream(
            ByteArrayInputStream("vanish".toByteArray()),
            AttachmentImportRequest("vanish.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value
        File(tempFilesDir, "attachments/blobs/${stored.storageRef}").delete()

        assertEquals(false, (contentAccess.exists(stored.attachmentId) as AttachmentStorageResult.Success).value)
        val openMissingBlob = contentAccess.openContentStream(stored.attachmentId)
        assertTrue(openMissingBlob is AttachmentStorageResult.Failure)
        assertTrue((openMissingBlob as AttachmentStorageResult.Failure).error is AttachmentStorageError.NotFound)
    }

    // 11. Corrupted attachment integrity detection
    @Test
    fun corruptedAttachment_detectedBySha256SizeAndMetadataValidation() = runBlocking {
        // 11a. Same-length single-bit flip corruption
        val original = "Integrity check payload for Ronova AI".toByteArray(Charsets.UTF_8)
        val stored1 = (storageManager.importFromStream(
            ByteArrayInputStream(original),
            AttachmentImportRequest("doc1.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        val blob1 = File(tempFilesDir, "attachments/blobs/${stored1.storageRef}")
        val mutated = blob1.readBytes().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        blob1.writeBytes(mutated)

        val verifyReport = (contentAccess.verifyIntegrity(stored1.attachmentId) as AttachmentStorageResult.Success).value
        assertFalse("Bit-flip corruption must fail integrity check", verifyReport.isValid)
        assertEquals(stored1.sha256, verifyReport.expectedSha256)
        assertNotEquals(stored1.sha256, verifyReport.actualSha256)
        assertNotNull(verifyReport.failureReason)

        val openVerified = contentAccess.openContentStream(stored1.attachmentId, verifyIntegrityBeforeOpen = true)
        assertTrue(openVerified is AttachmentStorageResult.Failure)
        assertTrue((openVerified as AttachmentStorageResult.Failure).error is AttachmentStorageError.Corrupted)

        // 11b. Truncated payload detected immediately on openContentStream()
        val stored2 = (storageManager.importFromStream(
            ByteArrayInputStream("0123456789ABCDEF".toByteArray()),
            AttachmentImportRequest("doc2.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value
        val blob2 = File(tempFilesDir, "attachments/blobs/${stored2.storageRef}")
        blob2.writeBytes("0123".toByteArray())

        val openTruncated = contentAccess.openContentStream(stored2.attachmentId)
        assertTrue(openTruncated is AttachmentStorageResult.Failure)
        assertTrue((openTruncated as AttachmentStorageResult.Failure).error is AttachmentStorageError.Corrupted)

        // 11c. Corrupted metadata JSON detected
        val stored3 = (storageManager.importFromStream(
            ByteArrayInputStream("healthy".toByteArray()),
            AttachmentImportRequest("doc3.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value
        File(tempFilesDir, "attachments/blobs/${stored3.attachmentId}.meta.json").writeText("{corrupt_json")

        val corruptMetaResult = contentAccess.getMetadata(stored3.attachmentId)
        assertTrue(corruptMetaResult is AttachmentStorageResult.Failure)
        assertTrue((corruptMetaResult as AttachmentStorageResult.Failure).error is AttachmentStorageError.Corrupted)
    }

    // 12. Safe deletion
    @Test
    fun safeDeletion_removesBlobMetaAndThumbnailWithoutTouchingSiblingsOrExternalFiles() = runBlocking {
        val unrelatedLogFile = File(tempFilesDir, "ronova_logs/active_log.txt").apply {
            parentFile?.mkdirs()
            writeText("Do not delete diagnostic logs")
        }

        val target = (storageManager.importFromStream(
            ByteArrayInputStream("delete me".toByteArray()),
            AttachmentImportRequest("delete.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value
        val survivor = (storageManager.importFromStream(
            ByteArrayInputStream("keep me".toByteArray()),
            AttachmentImportRequest("keep.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        // Place a simulated thumbnail in thumbs/ for target
        val targetThumb = File(tempFilesDir, "attachments/thumbs/${target.attachmentId}.jpg").apply {
            writeBytes(byteArrayOf(1, 2, 3, 4))
        }

        val deleteResult = contentAccess.deleteAttachment(target.attachmentId)
        assertTrue(deleteResult is AttachmentStorageResult.Success)
        assertEquals(true, (deleteResult as AttachmentStorageResult.Success).value)

        // Target files removed
        assertFalse(File(tempFilesDir, "attachments/blobs/${target.storageRef}").exists())
        assertFalse(File(tempFilesDir, "attachments/blobs/${target.attachmentId}.meta.json").exists())
        assertFalse(targetThumb.exists())
        assertEquals(false, (contentAccess.exists(target.attachmentId) as AttachmentStorageResult.Success).value)

        // Sibling attachment and unrelated files completely untouched
        assertEquals(true, (contentAccess.exists(survivor.attachmentId) as AttachmentStorageResult.Success).value)
        assertArrayEquals("keep me".toByteArray(), readAllViaContentAccess(survivor.attachmentId))
        assertTrue(unrelatedLogFile.exists())
        assertEquals("Do not delete diagnostic logs", unrelatedLogFile.readText())
    }

    // 13. Invalid ID and path traversal rejection
    @Test
    fun invalidIdAndPathTraversal_rejectedAcrossAllOperations() = runBlocking {
        storageManager.initialize()
        val sensitiveOutsideFile = File(tempFilesDir, "secret.txt").apply { writeText("sensitive") }

        val invalidIds = listOf(
            "",
            "   ",
            "../secret",
            "../../etc/passwd",
            "../attachments/blobs/foo",
            "foo/bar",
            "foo\\bar",
            "not-a-valid-uuid",
            "${UUID.randomUUID()}\u0000.txt",
            " ${UUID.randomUUID()} ",
            "${UUID.randomUUID()}/../escape",
            ".."
        )

        for (badId in invalidIds) {
            assertTrue("exists should reject '$badId'", contentAccess.exists(badId).errorOrNull() is AttachmentStorageError.InvalidAttachmentId)
            assertTrue("getMetadata should reject '$badId'", contentAccess.getMetadata(badId).errorOrNull() is AttachmentStorageError.InvalidAttachmentId)
            assertTrue("openContentStream should reject '$badId'", contentAccess.openContentStream(badId).errorOrNull() is AttachmentStorageError.InvalidAttachmentId)
            assertTrue("verifyIntegrity should reject '$badId'", contentAccess.verifyIntegrity(badId).errorOrNull() is AttachmentStorageError.InvalidAttachmentId)
            assertTrue("deleteAttachment should reject '$badId'", contentAccess.deleteAttachment(badId).errorOrNull() is AttachmentStorageError.InvalidAttachmentId)
        }

        // External file must remain completely untouched
        assertTrue(sensitiveOutsideFile.exists())
        assertEquals("sensitive", sensitiveOutsideFile.readText())

        // Invalid import metadata rejected cleanly
        val blankName = storageManager.importFromStream(
            ByteArrayInputStream("abc".toByteArray()),
            AttachmentImportRequest("   ", "text/plain")
        )
        assertTrue(blankName.errorOrNull() is AttachmentStorageError.InvalidMetadata)

        val badMime = storageManager.importFromStream(
            ByteArrayInputStream("abc".toByteArray()),
            AttachmentImportRequest("file.txt", "not_a_mime_type")
        )
        assertTrue(badMime.errorOrNull() is AttachmentStorageError.InvalidMetadata)

        val controlCharName = storageManager.importFromStream(
            ByteArrayInputStream("abc".toByteArray()),
            AttachmentImportRequest("bad\u0000name.txt", "text/plain")
        )
        assertTrue(controlCharName.errorOrNull() is AttachmentStorageError.InvalidMetadata)
    }

    // 14. Repeated reads of the same attachment
    @Test
    fun repeatedAndConcurrentReads_returnIdenticalContent() = runBlocking {
        val payload = ByteArray(128 * 1024) { i -> ((i * 13 + 7) and 0xFF).toByte() }
        val stored = (storageManager.importFromStream(
            ByteArrayInputStream(payload),
            AttachmentImportRequest("shared.bin", "application/octet-stream")
        ) as AttachmentStorageResult.Success).value

        // 3 sequential reads
        repeat(3) {
            assertArrayEquals(payload, readAllViaContentAccess(stored.attachmentId))
        }

        // 2 concurrent overlapping reads
        val read1 = async(Dispatchers.IO) { readAllViaContentAccess(stored.attachmentId) }
        val read2 = async(Dispatchers.IO) { readAllViaContentAccess(stored.attachmentId) }
        assertArrayEquals(payload, read1.await())
        assertArrayEquals(payload, read2.await())
    }

    // 15. Storage directory initialization after application restart + atomic fallback
    @Test
    fun storageReinitializationAfterRestart_preservesFinalizedAttachmentsAndSupportsContextAndFallback() = runBlocking {
        val originalBytes = "Persisted across restart".toByteArray(Charsets.UTF_8)
        val stored = (storageManager.importFromStream(
            ByteArrayInputStream(originalBytes),
            AttachmentImportRequest("persisted.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value

        // Simulate abandoned staging artifact left before restart + unrelated log directory
        val stagingDir = File(tempFilesDir, "attachments/staging")
        val orphanTmp = File(stagingDir, "${UUID.randomUUID()}.12345678.blob.tmp").apply { writeBytes(ByteArray(512)) }
        val logFile = File(tempFilesDir, "ronova_logs/active_log.txt").apply {
            parentFile?.mkdirs()
            writeText("diagnostic log entry")
        }

        // Simulate cold restart: brand-new manager and content access pointing at same filesDir
        val restartedManager = LocalAttachmentStorageManager(
            rootFilesDir = tempFilesDir,
            ioDispatcher = Dispatchers.IO
        )
        val restartedAccess = DefaultAttachmentContentAccess(restartedManager)

        val initInfo = (restartedManager.initialize() as AttachmentStorageResult.Success).value
        assertTrue(initInfo.initialized)
        assertEquals(1, initInfo.finalizedCount)
        assertEquals(originalBytes.size.toLong(), initInfo.finalizedTotalBytes)
        assertEquals(1, initInfo.stagingArtifactCount)

        // Verify all 3 required directories exist
        assertTrue(File(tempFilesDir, "attachments/blobs").isDirectory)
        assertTrue(File(tempFilesDir, "attachments/staging").isDirectory)
        assertTrue(File(tempFilesDir, "attachments/thumbs").isDirectory)

        // Clean abandoned staging after restart
        val cleanup = (restartedManager.cleanupAbandonedStagingFiles(0L) as AttachmentStorageResult.Success).value
        assertEquals(1, cleanup.deletedCount)
        assertFalse(orphanTmp.exists())

        // Finalized attachment metadata, integrity, and bytes are intact after restart
        val loadedMeta = (restartedAccess.getMetadata(stored.attachmentId) as AttachmentStorageResult.Success).value
        assertEquals(stored, loadedMeta)
        val integrity = (restartedAccess.verifyIntegrity(stored.attachmentId) as AttachmentStorageResult.Success).value
        assertTrue(integrity.isValid)
        val streamBytes = (restartedAccess.openContentStream(stored.attachmentId) as AttachmentStorageResult.Success).value.use {
            it.readBytes()
        }
        assertArrayEquals(originalBytes, streamBytes)

        // Unrelated log file untouched
        assertTrue(logFile.exists())
        assertEquals("diagnostic log entry", logFile.readText())

        // Verify explicit non-atomic copy+verify fallback path preserves data integrity
        val fallbackFinalizer = object : StagingFileFinalizer {
            var invoked = false
            override fun moveStagingToFinal(
                stagingFile: File,
                finalFile: File,
                expectedSizeBytes: Long,
                expectedSha256: String?,
                bufferSizeBytes: Int
            ) {
                invoked = true
                // Simulate AtomicMoveNotSupportedException path via verified copy fallback
                DefaultStagingFileFinalizer.copyAndVerifyFallback(
                    stagingFile = stagingFile,
                    finalFile = finalFile,
                    expectedSizeBytes = expectedSizeBytes,
                    expectedSha256 = expectedSha256,
                    bufferSizeBytes = bufferSizeBytes
                )
            }
        }
        val fallbackManager = LocalAttachmentStorageManager(
            rootFilesDir = tempFilesDir,
            ioDispatcher = Dispatchers.IO,
            finalizer = fallbackFinalizer
        )
        val fallbackData = "Verified copy fallback bytes".toByteArray()
        val fallbackStored = (fallbackManager.importFromStream(
            ByteArrayInputStream(fallbackData),
            AttachmentImportRequest("fallback.txt", "text/plain")
        ) as AttachmentStorageResult.Success).value
        assertTrue(fallbackFinalizer.invoked)
        assertEquals(sha256Hex(fallbackData), fallbackStored.sha256)
        assertArrayEquals(fallbackData, readAllViaContentAccess(fallbackStored.attachmentId))

        // Verify Android Context factory uses context.filesDir/attachments/{blobs,staging,thumbs}
        val appContext = ApplicationProvider.getApplicationContext<Context>()
        val contextManager = LocalAttachmentStorageManager.forApp(appContext)
        val ctxInit = contextManager.initialize()
        assertTrue(ctxInit is AttachmentStorageResult.Success)
        assertTrue(File(appContext.filesDir, "attachments/blobs").isDirectory)
        assertTrue(File(appContext.filesDir, "attachments/staging").isDirectory)
        assertTrue(File(appContext.filesDir, "attachments/thumbs").isDirectory)
    }

    private suspend fun readAllViaContentAccess(attachmentId: String): ByteArray {
        val openResult = contentAccess.openContentStream(attachmentId)
        assertTrue("Expected openContentStream success for $attachmentId, got $openResult", openResult is AttachmentStorageResult.Success)
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        (openResult as AttachmentStorageResult.Success).value.use { stream ->
            while (true) {
                val n = stream.read(buf)
                if (n == -1) break
                out.write(buf, 0, n)
            }
        }
        return out.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String {
        return MessageDigest.getInstance("SHA-256").digest(bytes).toLowerHexString()
    }

    /**
     * Zero-RAM synthetic stream that generates deterministic bytes on the fly and records
     * the largest single buffer slice ever requested by the consumer, proving bounded streaming.
     */
    private class SyntheticDeterministicInputStream(
        private val totalBytes: Long
    ) : InputStream() {
        private var emitted: Long = 0L
        private val digest = MessageDigest.getInstance("SHA-256")
        val maxReadChunkRequested = AtomicInteger(0)
        val readCallCount = AtomicInteger(0)
        val totalBytesEmitted = AtomicLong(0L)
        val closed = AtomicBoolean(false)

        override fun read(): Int {
            if (emitted >= totalBytes) return -1
            val b = byteAt(emitted++)
            digest.update(b)
            totalBytesEmitted.incrementAndGet()
            readCallCount.incrementAndGet()
            maxReadChunkRequested.accumulateAndGet(1, ::maxOf)
            return b.toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (emitted >= totalBytes) return -1
            readCallCount.incrementAndGet()
            maxReadChunkRequested.accumulateAndGet(len, ::maxOf)
            val toEmit = minOf(len.toLong(), totalBytes - emitted).toInt()
            for (i in 0 until toEmit) {
                b[off + i] = byteAt(emitted + i)
            }
            digest.update(b, off, toEmit)
            emitted += toEmit
            totalBytesEmitted.addAndGet(toEmit.toLong())
            return toEmit
        }

        override fun close() {
            closed.set(true)
            super.close()
        }

        fun computedSha256(): String = digest.digest().toLowerHexString()

        private fun byteAt(index: Long): Byte {
            return (((index * 131L) + (index ushr 8) + 29L) and 0xFFL).toByte()
        }
    }

    private class FailingInputStream(
        private val bytesBeforeFailure: Int
    ) : InputStream() {
        private var emitted = 0
        val closed = AtomicBoolean(false)

        override fun read(): Int {
            if (emitted >= bytesBeforeFailure) throw IOException("Simulated mid-stream read failure")
            emitted++
            return 0x42
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (emitted >= bytesBeforeFailure) throw IOException("Simulated mid-stream read failure")
            val chunk = minOf(len, bytesBeforeFailure - emitted)
            b.fill(0x42, off, off + chunk)
            emitted += chunk
            return chunk
        }

        override fun close() {
            closed.set(true)
            super.close()
        }
    }

    private class SlowCancellableInputStream(
        private val totalBytes: Long
    ) : InputStream() {
        val bytesEmitted = AtomicLong(0L)
        val closed = AtomicBoolean(false)

        override fun read(): Int {
            val pos = bytesEmitted.getAndIncrement()
            if (pos >= totalBytes) return -1
            return 0x5A
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val current = bytesEmitted.get()
            if (current >= totalBytes) return -1
            Thread.sleep(2)
            val chunk = minOf(len.toLong(), 8192L, totalBytes - current).toInt()
            b.fill(0x5A, off, off + chunk)
            bytesEmitted.addAndGet(chunk.toLong())
            return chunk
        }

        override fun close() {
            closed.set(true)
            super.close()
        }
    }
}
