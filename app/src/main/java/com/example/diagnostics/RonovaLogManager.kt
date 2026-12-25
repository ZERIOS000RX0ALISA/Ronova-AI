package com.example.diagnostics

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Centralized thread-safe diagnostic logging service for Ronova AI.
 * Handles continuous incremental file writing, memory-bounded queuing,
 * automatic size-based log rotation to Download/Ronova Log/, crash logging,
 * and deterministic local anomaly analysis.
 */
class RonovaLogManager private constructor(private val appContext: Context?) {

    companion object {
        const val DEFAULT_ROTATION_THRESHOLD_BYTES = 2 * 1024 * 1024L // 2 MiB
        const val MAX_MEMORY_EVENTS = 150
        const val QUEUE_CAPACITY = 500

        @Volatile
        private var instance: RonovaLogManager? = null

        fun init(context: Context): RonovaLogManager {
            val existing = instance
            if (existing != null) return existing
            return synchronized(this) {
                instance ?: try {
                    RonovaLogManager(context.applicationContext).also {
                        instance = it
                        it.initialize()
                    }
                } catch (t: Throwable) {
                    val fallback = RonovaLogManager(context.applicationContext)
                    instance = fallback
                    fallback
                }
            }
        }

        fun getInstance(): RonovaLogManager {
            val inst = instance
            if (inst != null) return inst
            return synchronized(this) {
                instance ?: RonovaLogManager(null).also { instance = it }
            }
        }

        fun isInitialized(): Boolean = instance != null
    }

    private val logScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val logChannel = Channel<String>(capacity = QUEUE_CAPACITY)
    private val memoryEvents = ConcurrentLinkedDeque<LogEvent>()
    private val analyzer = RonovaDiagnosticAnalyzer()
    private val exporter = RonovaLogExporter(appContext)

    private val isLoggingInternal = ThreadLocal<Boolean>()
    private val isRotating = AtomicBoolean(false)

    var rotationThresholdBytes: Long = DEFAULT_ROTATION_THRESHOLD_BYTES

    private val logDir = (if (appContext != null) File(appContext.filesDir, "ronova_logs") else File(System.getProperty("java.io.tmpdir") ?: ".", "ronova_logs")).apply {
        try {
            if (!exists()) mkdirs()
        } catch (_: Throwable) {}
    }
    val activeLogFile = File(logDir, "active_log.txt")

    private val _status = MutableStateFlow(LogSystemStatus(rotationThresholdBytes = rotationThresholdBytes))
    val status: StateFlow<LogSystemStatus> = _status.asStateFlow()

    private var watchdog: RonovaAnrWatchdog? = null

    private fun initialize() {
        try {
            // 1. Start background disk drain worker
            startDiskDrainWorker()

            // 2. Install crash handler
            RonovaCrashHandler.install()

            // 3. Start ANR watchdog safely
            startWatchdog()

            // 4. Asynchronously handle log recovery/rotation & status off main thread
            logScope.launch {
                try {
                    recoverOrResumeActiveLog()
                    updateStatus()
                } catch (_: Throwable) {}
            }

            // 5. Record app start event
            log(
                level = LogLevel.INFO,
                category = LogCategory.APP_LIFECYCLE,
                eventName = "APP_STARTED",
                message = "Ronova AI initialized diagnostic subsystem (threshold: ${rotationThresholdBytes / 1024}KB)",
                component = "App"
            )
        } catch (_: Throwable) {
            // Diagnostic initialization must never crash the application
        }
    }

    private fun startWatchdog() {
        try {
            watchdog = RonovaAnrWatchdog().apply { start() }
        } catch (_: Throwable) {
            // Safe fallback if watchdog thread cannot start
        }
    }

    /**
     * Checks if a previous active log exists.
     * If it already exceeds the threshold, rotates it immediately so earlier evidence is safely preserved.
     * If not empty, appends a session resume marker so process restarts never overwrite prior logs.
     */
    private fun recoverOrResumeActiveLog() {
        try {
            if (activeLogFile.exists() && activeLogFile.length() > 0L) {
                if (activeLogFile.length() >= rotationThresholdBytes) {
                    performRotationSync()
                } else {
                    val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
                    FileWriter(activeLogFile, true).use { writer ->
                        writer.write("\n=== Session Resumed at $dateStr (Previous process ended) ===\n")
                    }
                }
            } else {
                startNewActiveLogFile()
            }
        } catch (e: Exception) {
            // Never fail initialization
        }
    }

    private fun startNewActiveLogFile() {
        try {
            val dateStr = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            FileWriter(activeLogFile, false).use { writer ->
                writer.write("=== Ronova Diagnostic Log Started at $dateStr ===\n")
            }
        } catch (_: Exception) {}
    }

    /**
     * Background worker that continuously reads from the bounded log channel
     * and appends formatted lines to the active log file on Dispatchers.IO.
     */
    private fun startDiskDrainWorker() {
        logScope.launch {
            for (line in logChannel) {
                writeLineToActiveFile(line)
            }
        }
    }

    private fun writeLineToActiveFile(line: String) {
        try {
            FileWriter(activeLogFile, true).use { writer ->
                writer.write(line)
                writer.write("\n")
            }

            // Check if rotation threshold reached
            if (activeLogFile.length() >= rotationThresholdBytes && !isRotating.get()) {
                triggerRotationAsync()
            }
        } catch (_: Exception) {
            // Prevent failure loops
        }
    }

    /**
     * Logs a structured event asynchronously. Non-blocking for callers.
     */
    fun log(
        level: LogLevel,
        category: LogCategory,
        eventName: String,
        message: String,
        durationMs: Long? = null,
        correlationId: String? = null,
        component: String? = null
    ) {
        if (isLoggingInternal.get() == true) return

        try {
            isLoggingInternal.set(true)
            val sanitizedMsg = RonovaLogSanitizer.sanitize(message)
            val event = LogEvent(
                timestamp = System.currentTimeMillis(),
                level = level,
                category = category,
                eventName = eventName,
                message = sanitizedMsg,
                durationMs = durationMs,
                correlationId = correlationId,
                component = component
            )

            // Update in-memory ring buffer
            memoryEvents.addLast(event)
            while (memoryEvents.size > MAX_MEMORY_EVENTS) {
                memoryEvents.pollFirst()
            }

            // Send to background file writing queue
            val formattedLine = event.toFormattedLine()
            logChannel.trySend(formattedLine)

            // Update summary status for UI if warning or error
            if (level == LogLevel.WARN || level == LogLevel.ERROR) {
                updateStatus()
            }
        } catch (_: Exception) {
            // Safe logging guard
        } finally {
            isLoggingInternal.set(false)
        }
    }

    /**
     * Synchronous logging reserved for fatal exceptions where the process is about to terminate.
     */
    @Synchronized
    fun logSync(
        level: LogLevel,
        category: LogCategory,
        eventName: String,
        message: String,
        durationMs: Long? = null,
        correlationId: String? = null,
        component: String? = null
    ) {
        try {
            val sanitizedMsg = RonovaLogSanitizer.sanitize(message)
            val event = LogEvent(
                timestamp = System.currentTimeMillis(),
                level = level,
                category = category,
                eventName = eventName,
                message = sanitizedMsg,
                durationMs = durationMs,
                correlationId = correlationId,
                component = component
            )
            memoryEvents.addLast(event)
            val formattedLine = event.toFormattedLine()
            FileWriter(activeLogFile, true).use { writer ->
                writer.write(formattedLine)
                writer.write("\n")
                writer.flush()
            }
        } catch (_: Exception) {}
    }

    /**
     * Synchronous flush of active file.
     */
    @Synchronized
    fun flushSync() {
        try {
            // Drain remaining elements in channel to disk
            var remaining = logChannel.tryReceive().getOrNull()
            if (remaining != null) {
                FileWriter(activeLogFile, true).use { writer ->
                    while (remaining != null) {
                        writer.write(remaining)
                        writer.write("\n")
                        remaining = logChannel.tryReceive().getOrNull()
                    }
                    writer.flush()
                }
            }
        } catch (_: Exception) {}
    }

    /**
     * Triggers asynchronous rotation when file threshold is reached.
     */
    private fun triggerRotationAsync() {
        if (!isRotating.compareAndSet(false, true)) return
        logScope.launch {
            try {
                performRotationSync()
            } finally {
                isRotating.set(false)
                updateStatus()
            }
        }
    }

    /**
     * Performs rotation:
     * 1. Closes & copies active log.
     * 2. Exports to Download/Ronova Log/.
     * 3. Verifies non-zero content.
     * 4. Starts new active log.
     * 5. Retains active log locally if export fails.
     */
    @Synchronized
    private fun performRotationSync(): Result<String> {
        if (!activeLogFile.exists() || activeLogFile.length() == 0L) {
            return Result.failure(IllegalStateException("No active log content to rotate"))
        }

        // Create staging snapshot of active file
        val stagingFile = File(logDir, "staging_rotate_${System.currentTimeMillis()}.txt")
        try {
            activeLogFile.copyTo(stagingFile, overwrite = true)
        } catch (e: Exception) {
            return Result.failure(e)
        }

        val exportResult = exporter.exportLogFile(stagingFile, isRotation = true)

        if (exportResult.isSuccess) {
            stagingFile.delete()
            startNewActiveLogFile()
            _status.update {
                it.copy(
                    lastExportTime = System.currentTimeMillis(),
                    lastExportPath = exportResult.getOrNull(),
                    lastExportError = null
                )
            }
            log(
                level = LogLevel.INFO,
                category = LogCategory.STORAGE,
                eventName = "LOG_ROTATION_COMPLETED",
                message = "Rotated active log to ${exportResult.getOrNull()}",
                component = "LogManager"
            )
        } else {
            // Export failed: keep active log intact and save staging copy for retry
            val errorMsg = exportResult.exceptionOrNull()?.message ?: "Unknown export failure"
            _status.update {
                it.copy(lastExportError = errorMsg)
            }
            log(
                level = LogLevel.WARN,
                category = LogCategory.STORAGE,
                eventName = "LOG_EXPORT_FAILED",
                message = "Failed to export rotated log: $errorMsg. Local copy retained for retry.",
                component = "LogManager"
            )
        }

        return exportResult
    }

    /**
     * Manually exports the current active log to Download/Ronova Log/.
     */
    suspend fun exportCurrentLogManually(): Result<String> = withContext(Dispatchers.IO) {
        flushSync()
        performRotationSync()
    }

    /**
     * Retries exporting any pending staging files or active log.
     */
    suspend fun retryFailedExport(): Result<String> = withContext(Dispatchers.IO) {
        val stagingFiles = logDir.listFiles { file -> file.name.startsWith("staging_rotate_") }
        if (!stagingFiles.isNullOrEmpty()) {
            val fileToExport = stagingFiles.first()
            val result = exporter.exportLogFile(fileToExport, isRotation = true)
            if (result.isSuccess) {
                fileToExport.delete()
                updateStatus()
            }
            result
        } else {
            exportCurrentLogManually()
        }
    }

    /**
     * Clears local active and staging logs with explicit confirmation.
     */
    suspend fun clearLogs(deleteExportedAlso: Boolean = false): Unit = withContext(Dispatchers.IO) {
        try {
            memoryEvents.clear()
            startNewActiveLogFile()
            logDir.listFiles { file -> file.name.startsWith("staging_rotate_") }?.forEach { it.delete() }
            if (deleteExportedAlso) {
                appContext?.getExternalFilesDir("Download/Ronova Log")?.listFiles()?.forEach { it.delete() }
            }
            updateStatus()
            log(
                level = LogLevel.INFO,
                category = LogCategory.STORAGE,
                eventName = "LOGS_CLEARED",
                message = "Diagnostic logs cleared by user request",
                component = "LogManager"
            )
        } catch (_: Exception) {}
    }

    /**
     * Returns formatted recent logs (tail of the log) for UI inspection.
     */
    fun getRecentLogsFormatted(limit: Int = 100): String {
        return memoryEvents.toList().takeLast(limit).joinToString("\n") { it.toFormattedLine() }
    }

    /**
     * Updates the diagnostic system status and analyzes recent events.
     */
    fun updateStatus() {
        try {
            val eventsSnapshot = memoryEvents.toList()
            val summary = analyzer.analyze(eventsSnapshot)
            val recentIssues = eventsSnapshot.filter { it.level == LogLevel.WARN || it.level == LogLevel.ERROR }
                .takeLast(15)

            val exportedCount = exporter.getExportedLogsCount()

            _status.update {
                it.copy(
                    activeLogSizeBytes = if (activeLogFile.exists()) activeLogFile.length() else 0L,
                    exportedFilesCount = exportedCount,
                    latestSummary = summary,
                    recentIssues = recentIssues
                )
            }
        } catch (_: Throwable) {
            // Status update must never throw
        }
    }
}
