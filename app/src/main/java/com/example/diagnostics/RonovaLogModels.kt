package com.example.diagnostics

/**
 * Diagnostic log levels.
 */
enum class LogLevel {
    DEBUG,
    INFO,
    WARN,
    ERROR
}

/**
 * High-level categories for diagnostic classification.
 */
enum class LogCategory {
    APP_LIFECYCLE,
    NAVIGATION,
    CONVERSATION,
    STREAMING,
    NETWORK,
    DIAGNOSTIC,
    STORAGE,
    CRASH_ANR
}

/**
 * Structured diagnostic event representation.
 */
data class LogEvent(
    val timestamp: Long = System.currentTimeMillis(),
    val level: LogLevel,
    val category: LogCategory,
    val eventName: String,
    val message: String,
    val durationMs: Long? = null,
    val correlationId: String? = null,
    val component: String? = null
) {
    /**
     * Formats this event as a structured, human-readable log line.
     */
    fun toFormattedLine(): String {
        val dateStr = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.US).format(java.util.Date(timestamp))
        val builder = java.lang.StringBuilder()
        builder.append("[$dateStr] [${level.name}] [${category.name}] $eventName - $message")
        if (durationMs != null) {
            builder.append(" (duration: ${durationMs}ms)")
        }
        if (!correlationId.isNullOrBlank()) {
            builder.append(" [corrId: $correlationId]")
        }
        if (!component.isNullOrBlank()) {
            builder.append(" [comp: $component]")
        }
        return builder.toString()
    }
}

/**
 * Local deterministic diagnostic summary analyzing recent behavior patterns.
 */
data class DiagnosticSummary(
    val timestamp: Long = System.currentTimeMillis(),
    val observedFacts: List<String> = emptyList(),
    val thresholdWarnings: List<String> = emptyList(),
    val possibleExplanations: List<String> = emptyList(),
    val slowOperationsCount: Int = 0,
    val failuresCount: Int = 0,
    val rapidReloadsCount: Int = 0,
    val anrWarningsCount: Int = 0
)

/**
 * Overall status of the Ronova Log subsystem.
 */
data class LogSystemStatus(
    val isActive: Boolean = true,
    val activeLogSizeBytes: Long = 0L,
    val rotationThresholdBytes: Long = 2 * 1024 * 1024L, // Default 2 MiB
    val exportedFilesCount: Int = 0,
    val lastExportTime: Long? = null,
    val lastExportPath: String? = null,
    val lastExportError: String? = null,
    val latestSummary: DiagnosticSummary? = null,
    val recentIssues: List<LogEvent> = emptyList()
)
