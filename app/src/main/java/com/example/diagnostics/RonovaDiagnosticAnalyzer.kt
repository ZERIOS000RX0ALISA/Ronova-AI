package com.example.diagnostics

/**
 * Lightweight deterministic local analyzer for diagnostic events.
 * Identifies patterns such as slow operations, repeated failures, rapid navigation reloads,
 * and main thread stalls without external network calls or heavy processing.
 */
class RonovaDiagnosticAnalyzer {

    // Thresholds in milliseconds
    var slowConversationThresholdMs: Long = 1500L
    var slowNetworkThresholdMs: Long = 8000L
    var slowNavigationThresholdMs: Long = 1000L

    /**
     * Analyzes a list of recent events and produces a structured DiagnosticSummary.
     */
    fun analyze(events: List<LogEvent>): DiagnosticSummary {
        val observedFacts = mutableListOf<String>()
        val thresholdWarnings = mutableListOf<String>()
        val possibleExplanations = mutableListOf<String>()

        var slowOps = 0
        var failures = 0
        var rapidReloads = 0
        var anrWarnings = 0

        // 1. Slow operation detection
        events.forEach { ev ->
            val duration = ev.durationMs
            if (duration != null) {
                val isSlow = when (ev.category) {
                    LogCategory.CONVERSATION -> duration >= slowConversationThresholdMs
                    LogCategory.NETWORK -> duration >= slowNetworkThresholdMs
                    LogCategory.NAVIGATION -> duration >= slowNavigationThresholdMs
                    else -> duration >= 3000L
                }
                if (isSlow) {
                    slowOps++
                    thresholdWarnings.add(
                        "Slow operation detected in [${ev.category}]: ${ev.eventName} took ${duration}ms (target < ${getThresholdForCategory(ev.category)}ms)"
                    )
                }
            }

            if (ev.level == LogLevel.ERROR) {
                failures++
            }

            if (ev.eventName == "ANR_WARNING") {
                anrWarnings++
            }
        }

        // 2. Repeated failure detection
        val errorGroups = events.filter { it.level == LogLevel.ERROR }
            .groupBy { "${it.category}:${it.eventName}" }

        errorGroups.forEach { (key, list) ->
            if (list.size >= 2) {
                thresholdWarnings.add("Repeated error pattern: $key failed ${list.size} times in recent session")
                possibleExplanations.add("Verify network connectivity or model endpoint configuration for $key")
            }
        }

        // 3. Rapid conversation reload detection (switching conversations rapidly or feedback loops)
        val convOpens = events.filter { it.eventName == "CONVERSATION_OPEN_STARTED" }
            .sortedBy { it.timestamp }

        if (convOpens.size >= 3) {
            for (i in 0 until convOpens.size - 2) {
                val timeDiff = convOpens[i + 2].timestamp - convOpens[i].timestamp
                if (timeDiff <= 2500L) {
                    rapidReloads++
                    thresholdWarnings.add("Rapid conversation switches detected (3 opens within ${timeDiff}ms)")
                    possibleExplanations.add("Rapid switching between conversations or rapid Settings navigation may cause transient UI churn")
                    break
                }
            }
        }

        // 4. Unfinished navigation detection
        val navStarts = events.filter { it.eventName == "NAVIGATION_STARTED" }.sortedBy { it.timestamp }
        val navEnds = events.filter { it.eventName == "NAVIGATION_COMPLETED" }.sortedBy { it.timestamp }
        if (navStarts.size > navEnds.size) {
            val lastStart = navStarts.lastOrNull()
            if (lastStart != null && (System.currentTimeMillis() - lastStart.timestamp) > 4000L) {
                thresholdWarnings.add("Navigation started to ${lastStart.message} without recorded completion event")
                possibleExplanations.add("Destination screen may have experienced layout delay or unhandled exception during composition")
            }
        }

        // 5. ANR stall detection
        if (anrWarnings > 0) {
            thresholdWarnings.add("Main thread stall watchdog triggered $anrWarnings time(s)")
            possibleExplanations.add("Heavy I/O, database transactions, or large collection processing occurred on the main thread")
        }

        // 6. Observed facts summary
        observedFacts.add("Session contains ${events.size} recorded event(s) across ${events.map { it.category }.distinct().size} categories")
        if (failures == 0 && slowOps == 0 && anrWarnings == 0) {
            observedFacts.add("No critical errors, main-thread stalls, or performance threshold violations detected")
        } else {
            observedFacts.add("Recorded $failures failure(s), $slowOps slow operation(s), and $anrWarnings main-thread stall warning(s)")
        }

        return DiagnosticSummary(
            observedFacts = observedFacts,
            thresholdWarnings = thresholdWarnings.distinct(),
            possibleExplanations = possibleExplanations.distinct(),
            slowOperationsCount = slowOps,
            failuresCount = failures,
            rapidReloadsCount = rapidReloads,
            anrWarningsCount = anrWarnings
        )
    }

    private fun getThresholdForCategory(category: LogCategory): Long = when (category) {
        LogCategory.CONVERSATION -> slowConversationThresholdMs
        LogCategory.NETWORK -> slowNetworkThresholdMs
        LogCategory.NAVIGATION -> slowNavigationThresholdMs
        else -> 3000L
    }
}
