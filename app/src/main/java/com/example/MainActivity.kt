package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.text.TextUtilsCompat
import androidx.core.view.ViewCompat
import com.example.data.local.AppDatabase
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.data.model.ProfileCategory
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WorkspaceRepository
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.components.SettingsDialog
import com.example.ui.screens.addmodel.AddModelScreen
import com.example.ui.screens.addmodel.AddModelViewModel
import com.example.ui.screens.addmodel.ConnectionType
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaTheme
import com.example.ui.theme.SmokedCrimsonSlate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed class Screen {
    data class AddModel(
        val returnToConversationId: String,
        val initialConnectionType: ConnectionType? = null
    ) : Screen()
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
        val ronovaServerStore = RonovaServerStore.getInstance(applicationContext)

        setContent {
            val settings by settingsRepository.settings.collectAsState(initial = AppSettings())
            val configuration = LocalConfiguration.current
            val appLanguage = AppLanguage.fromCode(settings.language)
            val layoutDirection = when (appLanguage) {
                AppLanguage.ARABIC -> LayoutDirection.Rtl
                AppLanguage.ENGLISH -> LayoutDirection.Ltr
                AppLanguage.SYSTEM -> {
                    val sysLocale = configuration.locales.get(0) ?: java.util.Locale.getDefault()
                    if (TextUtilsCompat.getLayoutDirectionFromLocale(sysLocale) == ViewCompat.LAYOUT_DIRECTION_RTL) {
                        LayoutDirection.Rtl
                    } else {
                        LayoutDirection.Ltr
                    }
                }
            }

            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                RonovaTheme(darkTheme = true) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = AbyssObsidian
                    ) {
                        RonovaAppNavigation(
                            endpointRepository = endpointRepository,
                            workspaceRepository = workspaceRepository,
                            conversationRepository = conversationRepository,
                            attachmentRepository = attachmentRepository,
                            settingsRepository = settingsRepository,
                            ronovaServerStore = ronovaServerStore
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
    settingsRepository: SettingsRepository,
    ronovaServerStore: RonovaServerStore
) {
    val homeViewModel = remember {
        HomeViewModel(
            workspaceRepository = workspaceRepository,
            conversationRepository = conversationRepository,
            endpointRepository = endpointRepository
        )
    }
    val homeState by homeViewModel.uiState.collectAsState()

    var currentScreen by remember { mutableStateOf<Screen?>(null) }
    var isSettingsOpen by remember { mutableStateOf(false) }
    val currentSettings by settingsRepository.settings.collectAsState(initial = AppSettings())
    val coroutineScope = rememberCoroutineScope()
    var navigationStartTime by remember { mutableStateOf(System.currentTimeMillis()) }

    fun navigateTo(target: Screen) {
        val targetName = when (target) {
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

    // Boot directly into Chat (load latest conversation or create a clean starter chat)
    LaunchedEffect(Unit) {
        val defaultWs = workspaceRepository.ensureDefaultWorkspace()
        val latest = conversationRepository.getLatestConversation()
        if (latest != null) {
            currentScreen = Screen.Chat(latest.id)
        } else {
            val profiles = endpointRepository.allProfiles.first()
            val activeMap = endpointRepository.activeCategoryProfiles.first()
            val defaultProfile = profiles.firstOrNull { it.id == activeMap[ProfileCategory.ASTRA] }
                ?: profiles.firstOrNull { it.id == activeMap[ProfileCategory.FLASH] }
                ?: profiles.firstOrNull()
            val created = conversationRepository.createConversation(
                workspaceId = defaultWs.id,
                title = "New Chat",
                profileId = defaultProfile?.id ?: ""
            )
            currentScreen = Screen.Chat(created.id)
        }
    }

    LaunchedEffect(currentScreen) {
        val active = currentScreen ?: return@LaunchedEffect
        val duration = System.currentTimeMillis() - navigationStartTime
        val screenName = when (active) {
            is Screen.AddModel -> "AddModel"
            is Screen.Chat -> "Chat(${active.conversationId})"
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

    // Workspace creation dialog (accessible from Drawer)
    if (homeState.isCreateWorkspaceDialogOpen) {
        AlertDialog(
            onDismissRequest = { homeViewModel.openCreateWorkspaceDialog(false) },
            containerColor = SmokedCrimsonSlate,
            titleContentColor = PaleSilverIvory,
            textContentColor = PaleSilverIvory,
            title = { Text("New Workspace") },
            text = {
                OutlinedTextField(
                    value = homeState.newWorkspaceName,
                    onValueChange = { homeViewModel.updateNewWorkspaceName(it) },
                    label = { Text("Workspace Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedLabelColor = RonovaCrimson,
                        unfocusedLabelColor = MutedAsh,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = { homeViewModel.createWorkspace() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RonovaCrimson,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { homeViewModel.openCreateWorkspaceDialog(false) },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = MutedAsh)
                }
            }
        )
    }

    // Conversation rename dialog (accessible from Drawer)
    homeState.renameConversationDialogTarget?.let {
        AlertDialog(
            onDismissRequest = { homeViewModel.openRenameConversationDialog(null) },
            containerColor = SmokedCrimsonSlate,
            titleContentColor = PaleSilverIvory,
            textContentColor = PaleSilverIvory,
            title = { Text("Rename Conversation") },
            text = {
                OutlinedTextField(
                    value = homeState.newConversationTitle,
                    onValueChange = { homeViewModel.updateNewConversationTitle(it) },
                    label = { Text("Title") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = RonovaCrimson,
                        unfocusedBorderColor = CrimsonBorderSubtle,
                        focusedLabelColor = RonovaCrimson,
                        unfocusedLabelColor = MutedAsh,
                        focusedTextColor = PaleSilverIvory,
                        unfocusedTextColor = PaleSilverIvory
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = { homeViewModel.saveRenamedConversation() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RonovaCrimson,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { homeViewModel.openRenameConversationDialog(null) },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = MutedAsh)
                }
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

    val activeScreen = currentScreen
    if (activeScreen == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AbyssObsidian)
        )
        return
    }

    AnimatedContent(
        targetState = activeScreen,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        label = "screen_navigation"
    ) { screen ->
        when (screen) {
            is Screen.AddModel -> {
                val addModelViewModel = remember(screen.initialConnectionType) {
                    AddModelViewModel(
                        endpointRepository = endpointRepository,
                        ronovaServerStore = ronovaServerStore,
                        initialConnectionType = screen.initialConnectionType
                    )
                }
                AddModelScreen(
                    viewModel = addModelViewModel,
                    onBack = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    },
                    onProfileSaved = { savedProfile ->
                        coroutineScope.launch {
                            conversationRepository.updateProfile(
                                screen.returnToConversationId,
                                savedProfile.id
                            )
                        }
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    }
                )
            }

            is Screen.Chat -> {
                val chatViewModel = remember(screen.conversationId) {
                    ChatViewModel(
                        conversationId = screen.conversationId,
                        conversationRepository = conversationRepository,
                        endpointRepository = endpointRepository,
                        attachmentRepository = attachmentRepository,
                        ronovaServerStore = ronovaServerStore
                    )
                }
                ChatScreen(
                    viewModel = chatViewModel,
                    onBack = {},
                    onNavigateToAddModel = {
                        navigateTo(Screen.AddModel(returnToConversationId = screen.conversationId))
                    },
                    onNavigateToRonovaServer = {
                        navigateTo(
                            Screen.AddModel(
                                returnToConversationId = screen.conversationId,
                                initialConnectionType = ConnectionType.LOCAL_CLOUD
                            )
                        )
                    },
                    onOpenSettings = { openSettings() },
                    workspaces = homeState.workspaces,
                    currentWorkspace = homeState.currentWorkspace,
                    conversations = homeState.conversations,
                    onSelectWorkspace = { ws -> homeViewModel.selectWorkspace(ws) },
                    onOpenCreateWorkspace = { homeViewModel.openCreateWorkspaceDialog(true) },
                    onSelectConversation = { convId ->
                        if (convId != screen.conversationId) {
                            navigateTo(Screen.Chat(convId))
                        }
                    },
                    onNewChat = {
                        homeViewModel.createNewChat { newConv ->
                            navigateTo(Screen.Chat(newConv.id))
                        }
                    },
                    onRenameConversation = { conv ->
                        homeViewModel.openRenameConversationDialog(conv)
                    },
                    onDeleteConversation = { conv ->
                        val wasCurrent = conv.id == screen.conversationId
                        val fallback = homeState.conversations.firstOrNull { it.id != conv.id }
                        homeViewModel.deleteConversation(conv.id)
                        if (wasCurrent) {
                            if (fallback != null) {
                                navigateTo(Screen.Chat(fallback.id))
                            } else {
                                homeViewModel.createNewChat { newConv ->
                                    navigateTo(Screen.Chat(newConv.id))
                                }
                            }
                        }
                    }
                )
            }
        }
    }
}
