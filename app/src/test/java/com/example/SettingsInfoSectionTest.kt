package com.example

import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.net.Uri
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.screens.settings.SettingsInfoSection
import com.example.ui.screens.settings.resolveAppVersionName
import com.example.ui.theme.RonovaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsInfoSectionTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setInfoContent() {
        composeRule.setContent {
            RonovaTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SettingsInfoSection()
                }
            }
        }
    }

    @Test
    fun infoSection_displaysAllRequiredMetadataAndDynamicVersion() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val expectedVersion = resolveAppVersionName(context)

        setInfoContent()

        composeRule.onNodeWithText("INFO").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ronova RCTSGASC9.9.0.1 RS3.5 BLACKHOLE MOBILE")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("settings_info_version_badge")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("v$expectedVersion").assertIsDisplayed()
        composeRule.onNodeWithText(expectedVersion).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Android Mobile Client (Local-First AI)")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("Alexander").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("ZERIOS000RX0ALISA").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("https://github.com/ZERIOS000RX0ALISA/Ronova-AI")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithText("losfiralex4@gmail.com").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("PolyForm Noncommercial 1.0.0")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun infoSection_tappingRepoLaunchesBrowserActionView() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        setInfoContent()

        composeRule.onNodeWithTag("settings_info_repo_row")
            .performScrollTo()
            .performClick()

        val startedIntent = shadowOf(context).nextStartedActivity
        assertNotNull(startedIntent)
        assertEquals(Intent.ACTION_VIEW, startedIntent.action)
        assertEquals(
            Uri.parse("https://github.com/ZERIOS000RX0ALISA/Ronova-AI"),
            startedIntent.data
        )
    }

    @Test
    fun infoSection_tappingEmailLaunchesSendToMailto() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        setInfoContent()

        composeRule.onNodeWithTag("settings_info_email_row")
            .performScrollTo()
            .performClick()

        val startedIntent = shadowOf(context).nextStartedActivity
        assertNotNull(startedIntent)
        assertEquals(Intent.ACTION_SENDTO, startedIntent.action)
        assertEquals(Uri.parse("mailto:losfiralex4@gmail.com"), startedIntent.data)
    }

    @Test
    fun infoSection_copyEmailButtonCopiesAddressAndShowsToast() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        setInfoContent()

        composeRule.onNodeWithTag("settings_info_copy_email_button")
            .performScrollTo()
            .performClick()

        val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("losfiralex4@gmail.com", clipText)
        assertEquals("Email copied to clipboard", ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun infoSection_longPressRepoCopiesUrlAndShowsToast() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        setInfoContent()

        composeRule.onNodeWithTag("settings_info_repo_row")
            .performScrollTo()
            .performTouchInput { longClick() }

        val clipText = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        assertEquals("https://github.com/ZERIOS000RX0ALISA/Ronova-AI", clipText)
        assertEquals("Repository URL copied to clipboard", ShadowToast.getTextOfLatestToast())
    }
}
