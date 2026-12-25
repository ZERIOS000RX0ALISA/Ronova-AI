package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.AppDatabase
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.ui.screens.addmodel.AddModelScreen
import com.example.ui.screens.addmodel.AddModelViewModel
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.theme.RonovaTheme

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.data.repository.SettingsRepository
import com.example.ui.components.SettingsDialog
import kotlinx.coroutines.launch

import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import androidx.compose.runtime.LaunchedEffect

sealed class Screen {
    data object Home : Screen()
    data class AddModel(val returnToConversationId: String? = null) : Screen()
    data class Chat(val conversationId: String) : Screen()
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Initialize Ronova Log diagnostic subsystem early in application lifecycle
        try {
            RonovaLogManager.init(applicationContext)
        } catch (_: Throwable) {
            // Diagnostics must never prevent application startup
        }

        val database = AppDatabase.getInstance(applicationContext)
        val endpointRepository = EndpointRepository(database.endpointProfileDao())
        val workspaceRepository = WorkspaceRepository(database.workspaceDao())
        val attachmentRepository = AttachmentRepository.forApp(applicationContext, database)
        val conversationRepository = ConversationRepository.create(
            database = database,
            attachmentRepository = attachmentRepository
        )
        val settingsRepository = SettingsRepository(database.settingsDao())

        setContent {
            val settings by settingsRepository.settings.collectAsState(initial = AppSettings())
            val configuration = LocalConfiguration.current
            val appLanguage = AppLanguage.fromCode(settings.language)
            val layoutDirection = when (appLanguage) {
                AppLanguage.ARABIC -> LayoutDirection.Rtl
                AppLanguage.ENGLISH -> LayoutDirection.Ltr
                AppLanguage.SYSTEM -> {
                    val sysLocale = configuration.locales.get(0) ?: java.util.Locale.getDefault()
                    if (androidx.core.text.TextUtilsCompat.getLayoutDirectionFromLocale(sysLocale) == androidx.core.view.ViewCompat.LAYOUT_DIRECTION_RTL) {
                        LayoutDirection.Rtl
                    } else {
                        LayoutDirection.Ltr
                    }
                }
            }

            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                RonovaTheme(darkTheme = true) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        RonovaAppNavigation(
                            endpointRepository = endpointRepository,
                            workspaceRepository = workspaceRepository,
                            conversationRepository = conversationRepository,
                            attachmentRepository = attachmentRepository,
                            settingsRepository = settingsRepository
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun RonovaAppNavigation(
    endpointRepository: EndpointRepository,
    workspaceRepository: WorkspaceRepository,
    conversationRepository: ConversationRepository,
    attachmentRepository: AttachmentRepository,
    settingsRepository: SettingsRepository
) {
    var currentScreen by remember { mutableStateOf<Screen>(Screen.Home) }
    var isSettingsOpen by remember { mutableStateOf(false) }
    val currentSettings by settingsRepository.settings.collectAsState(initial = AppSettings())
    val coroutineScope = rememberCoroutineScope()
    var navigationStartTime by remember { mutableStateOf(System.currentTimeMillis()) }

    fun navigateTo(target: Screen) {
        val targetName = when (target) {
            is Screen.Home -> "Home"
            is Screen.AddModel -> "AddModel"
            is Screen.Chat -> "Chat(${target.conversationId})"
        }
        if (target is Screen.Chat) {
            RonovaLogManager.getInstance().log(
                level = LogLevel.INFO,
                category = LogCategory.CONVERSATION,
                eventName = "CHAT_NAVIGATION_REQUESTED",
                message = "Navigating to chat ${target.conversationId}",
                correlationId = target.conversationId,
                component = "MainActivity"
            )
        }
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.NAVIGATION,
            eventName = "NAVIGATION_STARTED",
            message = "Navigating to $targetName",
            component = "Navigation"
        )
        navigationStartTime = System.currentTimeMillis()
        currentScreen = target
    }

    LaunchedEffect(currentScreen) {
        val duration = System.currentTimeMillis() - navigationStartTime
        val screenName = when (currentScreen) {
            is Screen.Home -> "Home"
            is Screen.AddModel -> "AddModel"
            is Screen.Chat -> "Chat(${(currentScreen as Screen.Chat).conversationId})"
        }
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.NAVIGATION,
            eventName = "NAVIGATION_COMPLETED",
            message = "Navigation to $screenName completed",
            durationMs = duration,
            component = "Navigation"
        )
    }

    if (isSettingsOpen) {
        SettingsDialog(
            currentSettings = currentSettings,
            onSaveSettings = { updated ->
                coroutineScope.launch {
                    settingsRepository.saveSettings(updated)
                }
            },
            onDismiss = {
                RonovaLogManager.getInstance().log(
                    level = LogLevel.INFO,
                    category = LogCategory.NAVIGATION,
                    eventName = "SETTINGS_RETURNED",
                    message = "Returned from Preferences dialog",
                    component = "Settings"
                )
                isSettingsOpen = false
            }
        )
    }

    fun openSettings() {
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.NAVIGATION,
            eventName = "SETTINGS_OPENED",
            message = "Opened Preferences dialog",
            component = "Settings"
        )
        isSettingsOpen = true
    }

    AnimatedContent(
        targetState = currentScreen,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "screen_navigation"
    ) { screen ->
        when (screen) {
            is Screen.Home -> {
                val homeViewModel = remember {
                    HomeViewModel(
                        workspaceRepository = workspaceRepository,
                        conversationRepository = conversationRepository,
                        endpointRepository = endpointRepository
                    )
                }
                HomeScreen(
                    viewModel = homeViewModel,
                    onNavigateToAddModel = { navigateTo(Screen.AddModel()) },
                    onOpenConversation = { convId -> navigateTo(Screen.Chat(convId)) },
                    onOpenSettings = { openSettings() }
                )
            }

            is Screen.AddModel -> {
                val addModelViewModel = remember {
                    AddModelViewModel(endpointRepository = endpointRepository)
                }
                AddModelScreen(
                    viewModel = addModelViewModel,
                    onBack = {
                        val returnConvId = screen.returnToConversationId
                        navigateTo(if (returnConvId != null) Screen.Chat(returnConvId) else Screen.Home)
                    },
                    onProfileSaved = { _ ->
                        val returnConvId = screen.returnToConversationId
                        navigateTo(if (returnConvId != null) Screen.Chat(returnConvId) else Screen.Home)
                    }
                )
            }

            is Screen.Chat -> {
                val chatViewModel = remember(screen.conversationId) {
                    ChatViewModel(
                        conversationId = screen.conversationId,
                        conversationRepository = conversationRepository,
                        endpointRepository = endpointRepository,
                        attachmentRepository = attachmentRepository
                    )
                }
                ChatScreen(
                    viewModel = chatViewModel,
                    onBack = { navigateTo(Screen.Home) },
                    onNavigateToAddModel = {
                        navigateTo(Screen.AddModel(returnToConversationId = screen.conversationId))
                    },
                    onOpenSettings = { openSettings() }
                )
            }
        }
    }
}
