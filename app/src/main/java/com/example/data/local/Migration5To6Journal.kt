package com.example.data.local

import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Durable on-disk journal recording finalized physical blobs created during an in-progress
 * Room v5 -> v6 migration prior to SQLite transaction commit.
 *
 * Crash/process-death recovery semantics:
 * - Each entry is appended and `fd.sync()`ed immediately after Phase 1 blob finalization and
 *   integrity verification.
 * - If Android terminates the process (e.g. SIGKILL / LMK) before SQLite commits v6, SQLite
 *   rolls back to v5 while the finalized blob(s) and this journal remain on disk.
 * - On the next launch, [Migration5To6] reads this journal while the DB is still at v5, verifies
 *   each journaled blob via Phase 1 `AttachmentContentAccess`, and deterministically reuses valid
 *   blobs without creating duplicates or touching any non-journaled blobs.
 * - The journal file is deleted ONLY AFTER SQLite commits v6 (in `RoomDatabase.Callback.onOpen`
 *   when `db.version >= 6`), never before commit.
 */
internal data class MigrationJournalEntry(
    val attachmentId: String,
    val legacyKeyFingerprint: String,
    val sha256: String,
    val originalFileName: String,
    val mimeType: String,
    val fileSizeBytes: Long
)

internal class Migration5To6Journal(
    private val journalFile: File
) {
    fun readEntries(): List<MigrationJournalEntry> {
        if (!journalFile.exists() || !journalFile.isFile) return emptyList()
        val entries = mutableListOf<MigrationJournalEntry>()
        val lines = try {
            journalFile.readLines(Charsets.UTF_8)
        } catch (_: IOException) {
            return emptyList()
        }
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            try {
                val obj = JSONObject(trimmed)
                val attachmentId = obj.optString("attachmentId", "")
                val legacyKey = obj.optString("legacyKey", "")
                val sha256 = obj.optString("sha256", "")
                val originalFileName = obj.optString("originalFileName", "")
                val mimeType = obj.optString("mimeType", "")
                val fileSizeBytes = obj.optLong("fileSizeBytes", -1L)
                if (attachmentId.isNotBlank() && sha256.isNotBlank() && fileSizeBytes >= 0L) {
                    entries.add(
                        MigrationJournalEntry(
                            attachmentId = attachmentId,
                            legacyKeyFingerprint = legacyKey,
                            sha256 = sha256,
                            originalFileName = originalFileName,
                            mimeType = mimeType,
                            fileSizeBytes = fileSizeBytes
                        )
                    )
                }
            } catch (_: Exception) {
                // Ignore a truncated trailing line caused by mid-write process termination
            }
        }
        return entries
    }

    fun appendAndSync(entry: MigrationJournalEntry) {
        journalFile.parentFile?.mkdirs()
        val line = encodeEntry(entry) + "\n"
        FileOutputStream(journalFile, true).use { fos ->
            fos.write(line.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
    }

    fun rewriteAndSync(entries: List<MigrationJournalEntry>) {
        if (entries.isEmpty()) {
            deleteJournalFileOnly()
            return
        }
        journalFile.parentFile?.mkdirs()
        val tmpFile = File(journalFile.parentFile, "${journalFile.name}.tmp")
        val content = buildString {
            for (entry in entries) {
                append(encodeEntry(entry))
                append('\n')
            }
        }
        FileOutputStream(tmpFile, false).use { fos ->
            fos.write(content.toByteArray(Charsets.UTF_8))
            fos.flush()
            fos.fd.sync()
        }
        if (!tmpFile.renameTo(journalFile)) {
            FileOutputStream(journalFile, false).use { fos ->
                fos.write(content.toByteArray(Charsets.UTF_8))
                fos.flush()
                fos.fd.sync()
            }
            tmpFile.delete()
        }
    }

    fun deleteJournalFileOnly() {
        if (journalFile.exists()) {
            journalFile.delete()
        }
        val tmpFile = File(journalFile.parentFile, "${journalFile.name}.tmp")
        if (tmpFile.exists()) {
            tmpFile.delete()
        }
    }

    fun exists(): Boolean = journalFile.exists()

    private fun encodeEntry(entry: MigrationJournalEntry): String {
        return JSONObject().apply {
            put("attachmentId", entry.attachmentId)
            put("legacyKey", entry.legacyKeyFingerprint)
            put("sha256", entry.sha256)
            put("originalFileName", entry.originalFileName)
            put("mimeType", entry.mimeType)
            put("fileSizeBytes", entry.fileSizeBytes)
        }.toString()
    }

    companion object {
        const val JOURNAL_FILE_NAME = "migration_v5_v6.journal"

        fun defaultFile(rootFilesDir: File): File {
            return File(File(rootFilesDir, "attachments"), JOURNAL_FILE_NAME)
        }
    }
}
