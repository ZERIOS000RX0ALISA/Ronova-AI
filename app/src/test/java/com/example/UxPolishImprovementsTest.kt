package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.os.Vibrator
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AppSettings
import com.example.domain.notifications.CompletionAlertOutcome
import com.example.domain.notifications.CompletionTaskKind
import com.example.domain.notifications.GenerationCompletionNotifier
import com.example.domain.ronova.RonovaServerState
import com.example.ui.components.CollapsibleErrorCard
import com.example.ui.components.ErrorSummaryParser
import com.example.ui.components.LiveElapsedTimerText
import com.example.ui.components.formatElapsedDuration
import com.example.ui.screens.chat.AssistantStreamingBubble
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class UxPolishImprovementsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        GenerationCompletionNotifier.setCompletionAlertsEnabled(context, true)
        GenerationCompletionNotifier.setForegroundOverrideForTesting(null)
    }

    @After
    fun tearDown() {
        GenerationCompletionNotifier.setForegroundOverrideForTesting(null)
        GenerationCompletionNotifier.setCompletionAlertsEnabled(context, true)
    }

    @Test
    fun errorSummaryParser_condensesHttpAndStackTraceNoise() {
        val raw = """
            HTTP 400 Bad Request: {"error":{"message":"Vision analysis failed"}}
            Command: /usr/local/bin/ronova-vision --input /tmp/img.png
            Traceback (most recent call last):
              File "vision.py", line 42, in run
                raise RuntimeError("bad frame")
        """.trimIndent()

        val summary = ErrorSummaryParser.extractConciseSummary(raw)

        assertEquals("Invalid Request (400): Vision analysis failed", summary)
        assertFalse(summary.contains("Traceback"))
        assertFalse(summary.contains("Command:"))
    }

    @Test
    fun collapsibleErrorCard_hidesRawDetailsByDefault_expandsAndCopiesAndRetainsActions() {
        val raw = """
            HTTP 500 Internal Server Error: Model worker crashed
            Command: llama-server --port 1234
            at com.example.worker.Runner.exec(Runner.kt:88)
        """.trimIndent()
        var retried = false
        var dismissed = false

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                CollapsibleErrorCard(
                    rawError = raw,
                    onRetry = { retried = true },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("error_summary_text").assertIsDisplayed()
        composeTestRule.onNodeWithText("Server Error (500): Model worker crashed").assertIsDisplayed()
        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("error_details_raw_text").fetchSemanticsNodes().size
        )

        // Expand details
        composeTestRule.onNodeWithTag("error_details_toggle").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("error_details_raw_text").assertIsDisplayed()

        // Copy raw error to clipboard
        composeTestRule.onNodeWithTag("error_copy_button").performClick()
        composeTestRule.waitForIdle()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copied = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals(raw, copied)

        // Retry & Dismiss callbacks intact
        composeTestRule.onNodeWithTag("error_retry_button").performClick()
        composeTestRule.onNodeWithTag("error_dismiss_button").performClick()
        assertTrue(retried)
        assertTrue(dismissed)
    }

    @Test
    fun liveElapsedTimer_formatsAndStopsCleanlyWhenNotRunning() {
        assertEquals("0:00", formatElapsedDuration(0L))
        assertEquals("0:14", formatElapsedDuration(14_200L))
        assertEquals("1:05", formatElapsedDuration(65_000L))
        assertEquals("1:01:01", formatElapsedDuration(3_661_000L))

        var running by mutableStateOf(true)
        val startedAtMs = System.currentTimeMillis() - 14_500L

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                AssistantStreamingBubble(
                    isWaitingForFirstToken = running,
                    isReasoningActive = false,
                    streamingReasoningContent = "",
                    streamingAnswerContent = "",
                    thoughtDurationSeconds = null,
                    streamingStartedAtMs = if (running) startedAtMs else null
                )
            }
        }

        composeTestRule.onNodeWithTag("streaming_waiting_timer").assertIsDisplayed()

        composeTestRule.runOnUiThread { running = false }
        composeTestRule.waitForIdle()

        assertEquals(
            0,
            composeTestRule.onAllNodesWithTag("streaming_waiting_timer").fetchSemanticsNodes().size
        )
    }

    @Test
    fun liveElapsedTimerText_rendersWhenRunningAndHidesWhenStopped() {
        var isRunning by mutableStateOf(true)
        val startedAt = System.currentTimeMillis() - 5_000L

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                LiveElapsedTimerText(
                    startedAtMs = startedAt,
                    isRunning = isRunning
                )
            }
        }

        composeTestRule.onNodeWithText("0:05", substring = true).assertIsDisplayed()

        composeTestRule.runOnUiThread { isRunning = false }
        composeTestRule.waitForIdle()

        assertEquals(
            0,
            composeTestRule.onAllNodesWithTextSafe("0:05")
        )
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextSafe(text: String): Int {
        return onAllNodesWithTag("nonexistent").fetchSemanticsNodes().size + runCatching {
            onNodeWithText(text, substring = true).assertExists()
            1
        }.getOrDefault(0)
    }

    @Test
    fun completionNotifier_skipsUnder8Seconds_andRespectsToggle() {
        GenerationCompletionNotifier.setForegroundOverrideForTesting(true)
        val shortOutcome = GenerationCompletionNotifier.notifyIfEligible(
            context = context,
            taskKind = CompletionTaskKind.CHAT_REPLY,
            elapsedMs = 8_000L
        )
        assertEquals(CompletionAlertOutcome.SKIPPED_UNDER_THRESHOLD, shortOutcome)

        GenerationCompletionNotifier.setCompletionAlertsEnabled(context, false)
        val disabledOutcome = GenerationCompletionNotifier.notifyIfEligible(
            context = context,
            taskKind = CompletionTaskKind.CHAT_REPLY,
            elapsedMs = 15_000L
        )
        assertEquals(CompletionAlertOutcome.SKIPPED_DISABLED, disabledOutcome)
    }

    @Test
    fun completionNotifier_foregroundTriggersHaptic_andBackgroundSendsNotificationWhenPermitted() {
        val shadowApp = Shadows.shadowOf(context as Application)
        shadowApp.grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Foreground path -> gentle haptic pulse
        GenerationCompletionNotifier.setForegroundOverrideForTesting(true)
        val fgOutcome = GenerationCompletionNotifier.notifyIfEligible(
            context = context,
            taskKind = CompletionTaskKind.CHAT_REPLY,
            elapsedMs = 9_500L
        )
        assertEquals(CompletionAlertOutcome.FOREGROUND_HAPTIC, fgOutcome)

        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        val shadowVibrator = Shadows.shadowOf(vibrator)
        assertTrue(shadowVibrator.isVibrating)
        assertEquals(25L, shadowVibrator.milliseconds)

        // Background path with permission -> posts Android notification
        GenerationCompletionNotifier.setForegroundOverrideForTesting(false)
        val bgOutcome = GenerationCompletionNotifier.notifyIfEligible(
            context = context,
            taskKind = CompletionTaskKind.MUSIC_GENERATION,
            elapsedMs = 12_000L
        )
        assertEquals(CompletionAlertOutcome.BACKGROUND_NOTIFICATION, bgOutcome)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)
        assertEquals(1, shadowNm.size())
        val posted = shadowNm.allNotifications.first()
        val title = posted.extras.getString(android.app.Notification.EXTRA_TITLE)
        assertEquals("Ronova AI — Music generation ready", title)
    }

    @Test
    fun completionNotifier_backgroundDeniedPermission_handlesGracefullyWithoutCrash() {
        val shadowApp = Shadows.shadowOf(context as Application)
        shadowApp.denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        GenerationCompletionNotifier.setForegroundOverrideForTesting(false)

        val outcome = GenerationCompletionNotifier.notifyIfEligible(
            context = context,
            taskKind = CompletionTaskKind.IMAGE_GENERATION,
            elapsedMs = 11_000L
        )
        assertEquals(CompletionAlertOutcome.SKIPPED_MISSING_PERMISSION, outcome)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertEquals(0, Shadows.shadowOf(nm).size())
    }

    @Test
    fun settingsScreen_rendersAndTogglesCompletionAlerts() {
        var enabled by mutableStateOf(true)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    completionAlertsEnabled = enabled,
                    onToggleCompletionAlerts = { enabled = it },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_completion_alerts_row")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Completion Alerts").assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_completion_alerts_switch").performClick()
        composeTestRule.waitForIdle()
        assertFalse(enabled)
    }
}
