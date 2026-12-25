package com.example.diagnostics

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles rotating and exporting active log files into the public Download/Ronova Log/ directory.
 * Adheres to Scoped Storage (MediaStore) on modern Android while providing robust fallbacks.
 */
class RonovaLogExporter(private val context: Context?) {

    companion object {
        const val EXPORT_SUBDIRECTORY = "Download/Ronova Log"
        const val MAX_EXPORTED_FILES_RETENTION = 10
        const val MAX_RETENTION_TOTAL_BYTES = 20 * 1024 * 1024L // 20 MiB
    }

    @Volatile
    private var cachedExportedCount = 0

    @Volatile
    private var lastCountCheckTimestamp = 0L

    /**
     * Exports the given source file to Download/Ronova Log/ with a timestamp-based filename.
     * Returns the destination path or description on success.
     */
    fun exportLogFile(sourceFile: File, isRotation: Boolean = true): Result<String> {
        if (!sourceFile.exists() || sourceFile.length() == 0L) {
            return Result.failure(IllegalStateException("Source log file is missing or empty (${sourceFile.path})"))
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val fileName = "ronova_log_$timestamp.txt"

        return try {
            val destinationInfo: String
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                destinationInfo = exportViaMediaStore(sourceFile, fileName)
            } else {
                destinationInfo = exportViaLegacyFileSystem(sourceFile, fileName)
            }

            // Enforce conservative retention policy on previously exported files
            applyRetentionPolicy()

            Result.success(destinationInfo)
        } catch (e: Exception) {
            // Attempt fallback to app-external directory if primary MediaStore/Downloads failed
            try {
                val fallbackInfo = exportToAppExternalFallback(sourceFile, fileName)
                applyRetentionPolicy()
                Result.success(fallbackInfo)
            } catch (fallbackEx: Exception) {
                Result.failure(e)
            }
        }
    }

    /**
     * Modern Android (API 29+) MediaStore export to Download/Ronova Log/
     */
    private fun exportViaMediaStore(sourceFile: File, fileName: String): String {
        val ctx = context ?: throw IllegalStateException("Context unavailable for MediaStore export")
        val resolver = ctx.contentResolver
        val contentValues = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, "$EXPORT_SUBDIRECTORY/")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        }

        val uri: Uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
            ?: throw IllegalStateException("Failed to create MediaStore entry for $fileName")

        try {
            resolver.openOutputStream(uri)?.use { outStream ->
                FileInputStream(sourceFile).use { inStream ->
                    inStream.copyTo(outStream)
                    outStream.flush()
                }
            } ?: throw IllegalStateException("Cannot open output stream to MediaStore URI: $uri")

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                contentValues.clear()
                contentValues.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
            }

            // Verify content length through file descriptor/stream
            val assetFileDescriptor = resolver.openAssetFileDescriptor(uri, "r")
            val length = assetFileDescriptor?.length ?: -1L
            assetFileDescriptor?.close()

            if (length == 0L) {
                resolver.delete(uri, null, null)
                throw IllegalStateException("Export verification failed: written file has 0 bytes")
            }

            return "$EXPORT_SUBDIRECTORY/$fileName"
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    /**
     * Legacy Android (API < 29) export via public Downloads directory
     */
    private fun exportViaLegacyFileSystem(sourceFile: File, fileName: String): String {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val exportDir = File(publicDownloads, "Ronova Log")
        if (!exportDir.exists()) {
            exportDir.mkdirs()
        }

        val targetFile = File(exportDir, fileName)
        FileInputStream(sourceFile).use { inStream ->
            FileOutputStream(targetFile).use { outStream ->
                inStream.copyTo(outStream)
                outStream.flush()
            }
        }

        if (!targetFile.exists() || targetFile.length() == 0L) {
            throw IllegalStateException("Export verification failed: target file is missing or empty")
        }

        return targetFile.absolutePath
    }

    /**
     * Safe fallback using app-specific external files directory
     */
    private fun exportToAppExternalFallback(sourceFile: File, fileName: String): String {
        val fallbackDir = context?.getExternalFilesDir("Download/Ronova Log")
            ?: if (context != null) File(context.filesDir, "exported_logs") else File(System.getProperty("java.io.tmpdir") ?: ".", "exported_logs")

        if (!fallbackDir.exists()) {
            fallbackDir.mkdirs()
        }

        val targetFile = File(fallbackDir, fileName)
        FileInputStream(sourceFile).use { inStream ->
            FileOutputStream(targetFile).use { outStream ->
                inStream.copyTo(outStream)
                outStream.flush()
            }
        }

        if (!targetFile.exists() || targetFile.length() == 0L) {
            throw IllegalStateException("Fallback export verification failed")
        }

        return targetFile.absolutePath
    }

    /**
     * Retains at most MAX_EXPORTED_FILES_RETENTION files and respects MAX_RETENTION_TOTAL_BYTES.
     * Prunes oldest exported files first. Never touches the active unexported log!
     */
    private fun applyRetentionPolicy() {
        val fallbackDir = context?.getExternalFilesDir("Download/Ronova Log") ?: return
        if (!fallbackDir.exists()) return

        val files = fallbackDir.listFiles { file -> file.isFile && file.name.endsWith(".txt") }
            ?.sortedByDescending { it.lastModified() } ?: return

        var totalSize = 0L
        for ((index, file) in files.withIndex()) {
            totalSize += file.length()
            if (index >= MAX_EXPORTED_FILES_RETENTION || totalSize > MAX_RETENTION_TOTAL_BYTES) {
                file.delete()
            }
        }
    }

    /**
     * Counts the number of exported log files currently available in accessible storage.
     * Caches results briefly to avoid unnecessary main-thread storage queries.
     */
    fun getExportedLogsCount(forceRefresh: Boolean = false): Int {
        val ctx = context ?: return 0
        val now = System.currentTimeMillis()
        if (!forceRefresh && now - lastCountCheckTimestamp < 5000L) {
            return cachedExportedCount
        }
        var count = 0
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val projection = arrayOf(MediaStore.Downloads._ID)
                val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ?"
                val selectionArgs = arrayOf("%Download/Ronova Log%")
                ctx.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    selectionArgs,
                    null
                )?.use { cursor ->
                    count += cursor.count
                }
            }

            val fallbackDir = ctx.getExternalFilesDir("Download/Ronova Log")
            if (fallbackDir?.exists() == true) {
                count += fallbackDir.listFiles { file -> file.isFile && file.name.endsWith(".txt") }?.size ?: 0
            }
        } catch (_: Throwable) {
            // Safe fallback
        }
        cachedExportedCount = count
        lastCountCheckTimestamp = now
        return count
    }
}
