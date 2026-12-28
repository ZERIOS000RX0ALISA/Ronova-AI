package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import com.example.data.model.Conversation
import com.example.data.model.Workspace
import com.example.domain.ronova.RonovaServerState
import com.example.ui.dialog.LocalProfileDialog
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.screens.chat.RonovaNavigationDrawerSheet
import com.example.ui.theme.RonovaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaOnboardingProfileTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun onboardingScreen_validatesInputAddsCustomTraitAndCompletesRegistration() {
        var submittedUsername: String? = null
        var submittedPin: String? = null
        var submittedAge: String? = null
        var submittedEmail: String? = null
        var submittedAvatarIndex: Int? = null
        var submittedTraits: Set<String>? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                OnboardingScreen(
                    onCompleteOnboarding = { user, pin, age, email, avatarIdx, traits ->
                        submittedUsername = user
                        submittedPin = pin
                        submittedAge = age
                        submittedEmail = email
                        submittedAvatarIndex = avatarIdx
                        submittedTraits = traits
                    }
                )
            }
        }

        // Select avatar while top section is in viewport, then fill username + mismatched PINs
        composeTestRule.onNodeWithTag("onboarding_avatar_2").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("onboarding_username_input").performScrollTo().performTextInput("Sovereign_01")
        composeTestRule.onNodeWithTag("onboarding_pin_input").performScrollTo().performTextInput("4242")
        composeTestRule.onNodeWithTag("onboarding_confirm_pin_input").performScrollTo().performTextInput("9999")

        // Mismatched PIN submit shows validation error
        composeTestRule.onNodeWithTag("onboarding_confirm_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("onboarding_validation_error").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("PINs do not match").performScrollTo().assertIsDisplayed()

        // Fix Confirm PIN
        composeTestRule.onNodeWithTag("onboarding_confirm_pin_input").performScrollTo().performTextReplacement("4242")

        // Expand Optional Details and fill Age & Email
        composeTestRule.onNodeWithTag("onboarding_optional_toggle").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("onboarding_age_input").performScrollTo().performTextInput("29")
        composeTestRule.onNodeWithTag("onboarding_email_input").performScrollTo().performTextInput("sov@ronova.ai")

        // Add custom AI Persona trait
        composeTestRule.onNodeWithTag("onboarding_add_trait_button").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("add_trait_dialog_input").performTextInput("Socratic")
        composeTestRule.onNodeWithTag("add_trait_dialog_confirm").performClick()

        // Confirm & Get Started
        composeTestRule.onNodeWithTag("onboarding_confirm_button").performScrollTo().performClick()

        assertEquals("Sovereign_01", submittedUsername)
        assertEquals("4242", submittedPin)
        assertEquals("29", submittedAge)
        assertEquals("sov@ronova.ai", submittedEmail)
        assertEquals(2, submittedAvatarIndex)
        assertTrue(submittedTraits?.containsAll(setOf("Technical", "Concise", "Socratic")) == true)
    }

    @Test
    fun localProfileDialog_displaysMemoryNoteValidatesPinAndSavesEdits() {
        var savedUser: String? = null
        var savedPin: String? = null
        var savedAvatar: Int? = null
        var savedTraits: Set<String>? = null
        var dismissed = false

        val initial = RonovaServerState(
            isOnboarded = true,
            username = "Alexander",
            pin = "1234",
            age = "25",
            email = "alex@local",
            avatarIndex = 1,
            personaTraits = setOf("Technical", "Concise")
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                LocalProfileDialog(
                    serverState = initial,
                    onSaveProfile = { user, pin, _, _, avatarIdx, traits ->
                        savedUser = user
                        savedPin = pin
                        savedAvatar = avatarIdx
                        savedTraits = traits
                    },
                    onDismiss = { dismissed = true }
                )
            }
        }

        composeTestRule.onNodeWithText("memory/Alexander/", substring = true).assertIsDisplayed()

        // Select new avatar and update username
        composeTestRule.onNodeWithTag("local_profile_avatar_4").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("local_profile_username_input").performScrollTo().performTextReplacement("Alex_Prime")

        // Mismatch PIN blocks save and shows pinned validation error
        composeTestRule.onNodeWithTag("local_profile_pin_input").performScrollTo().performTextReplacement("5678")
        composeTestRule.onNodeWithTag("local_profile_save_button").performClick()
        composeTestRule.onNodeWithTag("local_profile_validation_error").assertIsDisplayed()

        // Matching Confirm PIN saves cleanly
        composeTestRule.onNodeWithTag("local_profile_confirm_pin_input").performScrollTo().performTextReplacement("5678")
        composeTestRule.onNodeWithTag("local_profile_trait_Analytical").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("local_profile_save_button").performClick()

        assertEquals("Alex_Prime", savedUser)
        assertEquals("5678", savedPin)
        assertEquals(4, savedAvatar)
        assertTrue(savedTraits?.contains("Analytical") == true)
        assertTrue(dismissed)
    }

    @Test
    fun navigationDrawer_rendersRedesignedFooterAndTriggersLocalProfileAndSettings() {
        var profileOpened = false
        var settingsOpened = false
        var serverPanelOpened = false

        val ws = Workspace(id = "ws-1", name = "Default")
        val conv1 = Conversation(id = "c-1", workspaceId = "ws-1", title = "Architecture Audit", endpointProfileId = "p-1")
        val conv2 = Conversation(id = "c-2", workspaceId = "ws-1", title = "Shader Notes", endpointProfileId = "p-1")

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaNavigationDrawerSheet(
                    currentConversationId = "c-1",
                    currentProfile = null,
                    totalEndpointsCount = 1,
                    workspaces = listOf(ws),
                    currentWorkspace = ws,
                    conversations = listOf(conv1, conv2),
                    ronovaServerState = RonovaServerState(
                        serverBaseUrl = "http://192.168.1.20:1234",
                        isConnected = true,
                        isOnboarded = true,
                        username = "Alexander",
                        avatarIndex = 2
                    ),
                    onCloseDrawer = {},
                    onNewChat = {},
                    onSelectConversation = {},
                    onRenameConversation = {},
                    onDeleteConversation = {},
                    onSelectWorkspace = {},
                    onOpenCreateWorkspace = {},
                    onNavigateToAddModel = {},
                    onOpenRonovaServerPanel = { serverPanelOpened = true },
                    onOpenLocalProfile = { profileOpened = true },
                    onOpenSettings = { settingsOpened = true }
                )
            }
        }

        // Clean top nav rows + chat items + pinned bottom footer
        composeTestRule.onNodeWithTag("drawer_studio_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_workspaces_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_library_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_lazy_list").performScrollToKey("c-1")
        composeTestRule.onNodeWithText("Architecture Audit").assertIsDisplayed()

        composeTestRule.onNodeWithText("Ronova Server • :1234").assertIsDisplayed()
        composeTestRule.onNodeWithText("Alexander").assertIsDisplayed()

        composeTestRule.onNodeWithTag("drawer_local_profile_button").performClick()
        assertTrue(profileOpened)

        composeTestRule.onNodeWithTag("drawer_settings_button").performClick()
        assertTrue(settingsOpened)

        composeTestRule.onNodeWithTag("drawer_ronova_server_card").performClick()
        assertTrue(serverPanelOpened)
    }
}
