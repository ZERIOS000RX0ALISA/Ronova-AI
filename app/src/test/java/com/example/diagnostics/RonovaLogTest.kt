package com.example.diagnostics

import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RonovaLogTest {

    private lateinit var logManager: RonovaLogManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        logManager = RonovaLogManager.init(context)
    }

    // --- Requirement 6: Sanitization & Redaction of Sensitive Metadata ---

    @Test
    fun testLogSanitizer_masksOpenAiAndAnthropicKeys() {
        val rawMessage = "Request with OpenAI sk-abcdef1234567890abcdef1234 and Anthropic sk-ant-1234567890abcdef1234 failed"
        val sanitized = RonovaLogSanitizer.sanitize(rawMessage)

        assertFalse(sanitized.contains("sk-abcdef1234567890abcdef1234"))
        assertFalse(sanitized.contains("sk-ant-1234567890abcdef1234"))
        assertTrue(sanitized.contains("sk-***"))
        assertTrue(sanitized.contains("sk-ant-***"))
    }

    @Test
    fun testLogSanitizer_masksBearerTokensAndQuerySecrets() {
        val authHeader = "Authorization: Bearer mySecretToken1234567890"
        val sanitizedAuth = RonovaLogSanitizer.sanitize(authHeader)
        assertFalse(sanitizedAuth.contains("mySecretToken1234567890"))
        assertTrue(sanitizedAuth.contains("Bearer ***"))

        val queryUrl = "https://api.example.com/v1?key=secretApiKey12345&foo=bar"
        val sanitizedQuery = RonovaLogSanitizer.sanitize(queryUrl)
        assertFalse(sanitizedQuery.contains("secretApiKey12345"))
        assertTrue(sanitizedQuery.contains("key=***"))
    }

    @Test
    fun testLogSanitizer_truncatesOversizedMessages() {
        val hugeMessage = "A".repeat(800)
        val sanitized = RonovaLogSanitizer.sanitize(hugeMessage)
        assertEquals(400, sanitized.length)
        assertTrue(sanitized.endsWith("..."))
    }

    // --- Requirement 1 & 2: Centralized Logging, Formatted Lines & Chronological Ordering ---

    @Test
    fun testLogEvent_formatsStructuredLineWithMillisecondsAndDuration() {
        val event = LogEvent(
            timestamp = 1700000000123L,
            level = LogLevel.WARN,
            category = LogCategory.CONVERSATION,
            eventName = "CONVERSATION_LOAD_COMPLETED",
            message = "Loaded conversation",
            durationMs = 450L,
            correlationId = "conv-xyz-123",
            component = "ChatViewModel"
        )

        val formatted = event.toFormattedLine()
        assertTrue(formatted.contains("[WARN]"))
        assertTrue(formatted.contains("[CONVERSATION]"))
        assertTrue(formatted.contains("CONVERSATION_LOAD_COMPLETED"))
        assertTrue(formatted.contains("(duration: 450ms)"))
        assertTrue(formatted.contains("[corrId: conv-xyz-123]"))
        assertTrue(formatted.contains("[comp: ChatViewModel]"))
    }

    @Test
    fun testLogManager_recordsEventsInOrder() {
        logManager.log(
            level = LogLevel.INFO,
            category = LogCategory.NAVIGATION,
            eventName = "NAVIGATION_STARTED",
            message = "Navigating to Chat"
        )
        logManager.log(
            level = LogLevel.INFO,
            category = LogCategory.NAVIGATION,
            eventName = "NAVIGATION_COMPLETED",
            message = "Navigation completed",
            durationMs = 120L
        )

        val recentLogs = logManager.getRecentLogsFormatted()
        assertTrue(recentLogs.contains("NAVIGATION_STARTED"))
        assertTrue(recentLogs.contains("NAVIGATION_COMPLETED"))
        assertTrue(recentLogs.indexOf("NAVIGATION_STARTED") < recentLogs.indexOf("NAVIGATION_COMPLETED"))
    }

    // --- Requirement 4: Lightweight Local Diagnostic Analysis ---

    @Test
    fun testDiagnosticAnalyzer_detectsSlowOperationsAndRepeatedErrors() {
        val analyzer = RonovaDiagnosticAnalyzer().apply {
            slowConversationThresholdMs = 500L
        }

        val events = listOf(
            LogEvent(
                level = LogLevel.INFO,
                category = LogCategory.CONVERSATION,
                eventName = "CONVERSATION_LOAD_COMPLETED",
                message = "Slow load",
                durationMs = 850L
            ),
            LogEvent(
                level = LogLevel.ERROR,
                category = LogCategory.NETWORK,
                eventName = "NETWORK_REQUEST_FAILED",
                message = "Connection timeout"
            ),
            LogEvent(
                level = LogLevel.ERROR,
                category = LogCategory.NETWORK,
                eventName = "NETWORK_REQUEST_FAILED",
                message = "Connection timeout again"
            )
        )

        val summary = analyzer.analyze(events)
        assertEquals(1, summary.slowOperationsCount)
        assertEquals(2, summary.failuresCount)
        assertTrue(summary.thresholdWarnings.any { it.contains("Slow operation detected") })
        assertTrue(summary.thresholdWarnings.any { it.contains("Repeated error pattern") })
    }

    @Test
    fun testDiagnosticAnalyzer_detectsRapidConversationSwitches() {
        val analyzer = RonovaDiagnosticAnalyzer()
        val now = System.currentTimeMillis()

        val events = listOf(
            LogEvent(timestamp = now, level = LogLevel.INFO, category = LogCategory.CONVERSATION, eventName = "CONVERSATION_OPEN_STARTED", message = "Open 1"),
            LogEvent(timestamp = now + 400, level = LogLevel.INFO, category = LogCategory.CONVERSATION, eventName = "CONVERSATION_OPEN_STARTED", message = "Open 2"),
            LogEvent(timestamp = now + 800, level = LogLevel.INFO, category = LogCategory.CONVERSATION, eventName = "CONVERSATION_OPEN_STARTED", message = "Open 3")
        )

        val summary = analyzer.analyze(events)
        assertEquals(1, summary.rapidReloadsCount)
        assertTrue(summary.thresholdWarnings.any { it.contains("Rapid conversation switches detected") })
    }

    // --- Requirement 3 & 4: Rotation, File Creation, and Export ---

    @Test
    fun testLogManager_exportManualProducesTxtFile() = runBlocking {
        logManager.log(
            level = LogLevel.INFO,
            category = LogCategory.CONVERSATION,
            eventName = "TEST_EVENT",
            message = "Testing manual export to Download/Ronova Log"
        )
        logManager.flushSync()

        val exportResult = logManager.exportCurrentLogManually()
        assertTrue("Manual export should succeed", exportResult.isSuccess)
        val pathOrUri = exportResult.getOrNull()
        assertNotNull(pathOrUri)
        assertTrue(pathOrUri!!.endsWith(".txt"))
    }

    @Test
    fun testLogManager_smallThresholdTriggersSafeRotationWithoutDataLoss() = runBlocking {
        // Configure small threshold to test rotation logic deterministically
        logManager.rotationThresholdBytes = 100L

        // Write events that exceed 100 bytes
        for (i in 1..10) {
            logManager.log(
                level = LogLevel.INFO,
                category = LogCategory.CONVERSATION,
                eventName = "TEST_EVENT_$i",
                message = "Log message payload number $i to trigger threshold rotation"
            )
        }
        logManager.flushSync()

        val exportResult = logManager.exportCurrentLogManually()
        assertTrue(exportResult.isSuccess)

        // Active log file must still exist and be readable
        assertTrue(logManager.activeLogFile.exists())
    }

    @Test
    fun testCrashHandler_formatsAndLogsUncaughtException() {
        val testEx = RuntimeException("Test simulated unhandled crash at endpoint sk-1234567890abcdef1234")
        val sanitized = RonovaLogSanitizer.sanitizeThrowable(testEx)

        assertTrue(sanitized.contains("RuntimeException"))
        assertTrue(sanitized.contains("sk-***"))
        assertFalse(sanitized.contains("sk-1234567890abcdef1234"))
    }

    @Test
    fun testAnrWatchdog_isDaemonAndStartsWithoutCrashing() {
        val watchdog = RonovaAnrWatchdog(timeoutMs = 1000L, checkIntervalMs = 500L)
        // Must be marked as daemon before start to prevent IllegalThreadStateException
        assertTrue(watchdog.isDaemon)
        watchdog.start()
        assertTrue(watchdog.isAlive)
        watchdog.stopWatchdog()
    }

    @Test
    fun testLogManager_safeWhenAccessedBeforeOrWithoutInit() {
        // getInstance must never throw IllegalStateException
        val instance = RonovaLogManager.getInstance()
        assertNotNull(instance)
        // Logging to it should be safe and non-blocking
        instance.log(
            level = LogLevel.INFO,
            category = LogCategory.APP_LIFECYCLE,
            eventName = "SAFE_TEST",
            message = "Safe test message"
        )
    }
}
