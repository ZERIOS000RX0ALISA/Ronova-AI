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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.CollamImageHelper
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.mozart.AndroidMozartAudioController
import com.example.domain.mozart.MozartAudioController
import com.example.domain.mozart.MozartClient
import com.example.domain.mozart.MozartExecutionManager
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.ui.dialog.LocalProfileDialog
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.screens.addmodel.AddModelScreen
import com.example.ui.screens.addmodel.AddModelViewModel
import com.example.ui.screens.addmodel.ConnectionType
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.UsageAndContextScreen
import com.example.ui.studio.StudioScreen
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaTheme
import com.example.ui.theme.SmokedCrimsonSlate
import android.widget.Toast
import com.example.domain.collam.StudioImageCategory
import com.example.ui.workspaces.WorkspaceDetailScreen
import com.example.ui.workspaces.WorkspaceEditorDialog
import com.example.ui.workspaces.WorkspacesScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

const val ROUTE_ONBOARDING = "onboarding"
const val ROUTE_CHAT = "chat"

sealed class Screen {
    data object Onboarding : Screen()
    data class AddModel(
        val returnToConversationId: String,
        val initialConnectionType: ConnectionType? = null,
        val returnToSettings: Boolean = false
    ) : Screen()
    data class Chat(val conversationId: String) : Screen()
    data class Settings(val returnToConversationId: String) : Screen()
    data class UsageAndContext(val returnToConversationId: String) : Screen()
    data class Studio(
        val returnToConversationId: String,
        val isLibraryMode: Boolean = false
    ) : Screen()
    data class Workspaces(val returnToConversationId: String) : Screen()
    data class WorkspaceDetail(
        val workspaceId: String,
        val returnToConversationId: String
    ) : Screen()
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
        val generationManager = RonovaGenerationManager.getInstance(applicationContext)
        val collamExecutionManager = CollamExecutionManager.getInstance(applicationContext)
        val collamImageLoader = CollamImageHelper.createAuthenticatedImageLoader(
            context = applicationContext,
            serverStore = ronovaServerStore
        )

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
                            ronovaServerStore = ronovaServerStore,
                            generationManager = generationManager,
                            collamExecutionManager = collamExecutionManager,
                            collamImageLoader = collamImageLoader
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
    ronovaServerStore: RonovaServerStore,
    generationManager: RonovaGenerationManager,
    collamExecutionManager: CollamExecutionManager? = null,
    collamImageLoader: coil.ImageLoader? = null,
    mozartExecutionManager: MozartExecutionManager? = null,
    mozartAudioController: MozartAudioController? = null
) {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val resolvedCollamManager = remember(collamExecutionManager) {
        collamExecutionManager ?: CollamExecutionManager.getInstance(appContext)
    }
    val resolvedCollamImageLoader = remember(collamImageLoader, ronovaServerStore) {
        collamImageLoader ?: CollamImageHelper.createAuthenticatedImageLoader(appContext, ronovaServerStore)
    }
    val mozartClient = remember { MozartClient() }
    val resolvedMozartManager = remember(mozartExecutionManager, mozartClient) {
        mozartExecutionManager ?: MozartExecutionManager(mozartClient = mozartClient)
    }
    val ownedMozartAudioController = remember(mozartAudioController, appContext) {
        if (mozartAudioController == null) AndroidMozartAudioController(appContext) else null
    }
    val resolvedMozartAudioController = mozartAudioController ?: ownedMozartAudioController!!
    val homeViewModel = remember {
        HomeViewModel(
            workspaceRepository = workspaceRepository,
            conversationRepository = conversationRepository,
            endpointRepository = endpointRepository,
            ronovaServerStore = ronovaServerStore
        )
    }
    val homeState by homeViewModel.uiState.collectAsState()

    val startDestination = remember {
        if (ronovaServerStore.isOnboarded) ROUTE_CHAT else ROUTE_ONBOARDING
    }
    var savedActiveChatId by rememberSaveable { mutableStateOf<String?>(null) }
    var currentScreen by remember {
        mutableStateOf<Screen?>(
            when {
                startDestination == ROUTE_ONBOARDING -> Screen.Onboarding
                !savedActiveChatId.isNullOrBlank() -> Screen.Chat(savedActiveChatId!!)
                else -> null
            }
        )
    }
    var preparedStarterConversationId by remember { mutableStateOf<String?>(savedActiveChatId) }
    var isLocalProfileOpen by remember { mutableStateOf(false) }
    val currentSettings by settingsRepository.settings.collectAsState(initial = AppSettings())
    val ronovaServerState by ronovaServerStore.state.collectAsState()
    val generationState by generationManager.state.collectAsState()
    val ronovaServerClient = remember { RonovaServerClient() }
    val workspaceApiClient = remember { WorkspaceApiClient() }
    val coroutineScope = rememberCoroutineScope()
    var navigationStartTime by remember { mutableStateOf(System.currentTimeMillis()) }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, resolvedMozartManager, ownedMozartAudioController, ronovaServerStore) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                resolvedMozartManager.reattachActiveJobsIfNeeded(ronovaServerStore)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ownedMozartAudioController?.release()
        }
    }

    LaunchedEffect(ronovaServerState.isConnected, ronovaServerState.serverBaseUrl) {
        if (ronovaServerState.isConnected && ronovaServerState.serverBaseUrl.isNotBlank()) {
            ronovaServerClient.fetchSafetyStatus(
                baseUrl = ronovaServerState.serverBaseUrl,
                username = ronovaServerState.username,
                pin = ronovaServerState.pin
            ).onSuccess { safetyStatus ->
                ronovaServerStore.saveSafetyStatus(safetyStatus)
            }
            resolvedMozartManager.refreshEngineStatus(ronovaServerStore)
        }
    }

    fun navigateTo(target: Screen) {
        val targetName = when (target) {
            is Screen.Onboarding -> "Onboarding"
            is Screen.AddModel -> "AddModel"
            is Screen.Chat -> "Chat(${target.conversationId})"
            is Screen.Settings -> "Settings"
            is Screen.UsageAndContext -> "UsageAndContext"
            is Screen.Studio -> if (target.isLibraryMode) "Library" else "Studio"
            is Screen.Workspaces -> "Workspaces"
            is Screen.WorkspaceDetail -> "WorkspaceDetail(${target.workspaceId})"
        }
        if (target is Screen.Chat) {
            savedActiveChatId = target.conversationId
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

    suspend fun resolveStarterConversationId(): String {
        val activeGen = generationManager.state.value
        if (activeGen.isGenerating && !activeGen.activeConversationId.isNullOrBlank()) {
            return activeGen.activeConversationId
        }
        val defaultWs = workspaceRepository.ensureDefaultWorkspace()
        val profiles = endpointRepository.allProfiles.first()
        val activeMap = endpointRepository.activeCategoryProfiles.first()
        val defaultProfile = profiles.firstOrNull { it.id == activeMap[ProfileCategory.ASTRA] }
            ?: profiles.firstOrNull { it.id == activeMap[ProfileCategory.FLASH] }
            ?: profiles.firstOrNull()
        val starter = conversationRepository.getOrCreateEmptyConversation(
            workspaceId = defaultWs.id,
            profileId = defaultProfile?.id ?: "",
            title = "New Chat"
        )
        return starter.id
    }

    // Resolve starter chat and boot directly into an empty Chat welcome screen on cold start
    LaunchedEffect(Unit) {
        val existingChatId = savedActiveChatId
        if (!existingChatId.isNullOrBlank()) {
            preparedStarterConversationId = existingChatId
            if (startDestination == ROUTE_CHAT && currentScreen == null) {
                currentScreen = Screen.Chat(existingChatId)
            }
            return@LaunchedEffect
        }
        val starterId = resolveStarterConversationId()
        preparedStarterConversationId = starterId
        if (startDestination == ROUTE_CHAT && currentScreen == null) {
            savedActiveChatId = starterId
            currentScreen = Screen.Chat(starterId)
        }
    }

    LaunchedEffect(currentScreen) {
        val active = currentScreen ?: return@LaunchedEffect
        val duration = System.currentTimeMillis() - navigationStartTime
        val screenName = when (active) {
            is Screen.Onboarding -> "Onboarding"
            is Screen.AddModel -> "AddModel"
            is Screen.Chat -> "Chat(${active.conversationId})"
            is Screen.Settings -> "Settings"
            is Screen.UsageAndContext -> "UsageAndContext"
            is Screen.Studio -> if (active.isLibraryMode) "Library" else "Studio"
            is Screen.Workspaces -> "Workspaces"
            is Screen.WorkspaceDetail -> "WorkspaceDetail(${active.workspaceId})"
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

    if (isLocalProfileOpen) {
        LocalProfileDialog(
            serverState = ronovaServerState,
            onSaveProfile = { username, pin, age, email, avatarIndex, personaTraits ->
                ronovaServerStore.saveUserProfile(
                    username = username,
                    pin = pin,
                    age = age,
                    email = email,
                    avatarIndex = avatarIndex,
                    personaTraits = personaTraits
                )
            },
            onDismiss = { isLocalProfileOpen = false }
        )
    }

    // Workspace creation / editing dialog
    if (homeState.isCreateWorkspaceDialogOpen) {
        WorkspaceEditorDialog(
            isEditing = homeState.editingWorkspaceTarget != null,
            name = homeState.newWorkspaceName,
            iconKey = homeState.newWorkspaceIcon,
            colorKey = homeState.newWorkspaceColor,
            systemPrompt = homeState.newWorkspaceSystemPrompt,
            onNameChange = { homeViewModel.updateNewWorkspaceName(it) },
            onIconSelected = { homeViewModel.updateNewWorkspaceIcon(it) },
            onColorSelected = { homeViewModel.updateNewWorkspaceColor(it) },
            onSystemPromptChange = { homeViewModel.updateNewWorkspaceSystemPrompt(it) },
            onSave = { homeViewModel.createWorkspace() },
            onDismiss = { homeViewModel.openCreateWorkspaceDialog(false) }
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

    fun openSettings(returnToConversationId: String) {
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.NAVIGATION,
            eventName = "SETTINGS_OPENED",
            message = "Opened Settings hub",
            component = "Settings"
        )
        navigateTo(Screen.Settings(returnToConversationId = returnToConversationId))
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
            is Screen.Onboarding -> {
                OnboardingScreen(
                    initialUsername = ronovaServerState.username,
                    initialPin = ronovaServerState.pin,
                    initialAge = ronovaServerState.age,
                    initialEmail = ronovaServerState.email,
                    initialAvatarIndex = ronovaServerState.avatarIndex,
                    initialPersonaTraits = ronovaServerState.personaTraits,
                    onCompleteOnboarding = { username, pin, age, email, avatarIndex, personaTraits ->
                        ronovaServerStore.completeOnboarding(
                            username = username,
                            pin = pin,
                            age = age,
                            email = email,
                            avatarIndex = avatarIndex,
                            personaTraits = personaTraits
                        )
                        coroutineScope.launch {
                            val targetConversationId = preparedStarterConversationId
                                ?: resolveStarterConversationId()
                            navigateTo(Screen.Chat(targetConversationId))
                        }
                    }
                )
            }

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
                        if (screen.returnToSettings) {
                            navigateTo(Screen.Settings(screen.returnToConversationId))
                        } else {
                            navigateTo(Screen.Chat(screen.returnToConversationId))
                        }
                    },
                    onProfileSaved = { savedProfile ->
                        coroutineScope.launch {
                            conversationRepository.updateProfile(
                                screen.returnToConversationId,
                                savedProfile.id
                            )
                        }
                        if (screen.returnToSettings) {
                            navigateTo(Screen.Settings(screen.returnToConversationId))
                        } else {
                            navigateTo(Screen.Chat(screen.returnToConversationId))
                        }
                    }
                )
            }

            is Screen.Settings -> {
                SettingsScreen(
                    currentSettings = currentSettings,
                    serverState = ronovaServerState,
                    onOpenLocalProfile = { isLocalProfileOpen = true },
                    onOpenUsageAndContext = {
                        navigateTo(Screen.UsageAndContext(returnToConversationId = screen.returnToConversationId))
                    },
                    onOpenRonovaServer = {
                        navigateTo(
                            Screen.AddModel(
                                returnToConversationId = screen.returnToConversationId,
                                initialConnectionType = ConnectionType.LOCAL_CLOUD,
                                returnToSettings = true
                            )
                        )
                    },
                    onSavePersonaTraits = { traits ->
                        ronovaServerStore.savePersonaTraits(traits)
                    },
                    onSaveGenerationPreferences = { temp, autoTier ->
                        ronovaServerStore.saveGenerationPreferences(temp, autoTier)
                    },
                    onSaveGenerationReasoningPreferences = { temp, defaultMode ->
                        ronovaServerStore.saveGenerationPreferences(
                            temperature = temp,
                            autoTierReasoningDefaults = defaultMode == com.example.data.model.ReasoningMode.AUTO,
                            defaultReasoningMode = defaultMode
                        )
                    },
                    onSaveContextWindowTurns = { turns ->
                        ronovaServerStore.saveContextWindowTurns(turns)
                    },
                    onToggleMiyoEnabled = { enabled ->
                        ronovaServerStore.setMiyoEnabled(enabled)
                    },
                    onSaveAppSettings = { updated ->
                        coroutineScope.launch {
                            settingsRepository.saveSettings(updated)
                        }
                    },
                    onSyncSafetyStatus = {
                        val server = ronovaServerStore.state.value
                        if (server.isConnected && server.serverBaseUrl.isNotBlank()) {
                            coroutineScope.launch {
                                ronovaServerClient.fetchSafetyStatus(
                                    baseUrl = server.serverBaseUrl,
                                    username = server.username,
                                    pin = server.pin
                                ).onSuccess { safetyStatus ->
                                    ronovaServerStore.saveSafetyStatus(safetyStatus)
                                }
                            }
                        }
                    },
                    onChangeSafetyMode = { targetMode, safetyPin ->
                        val server = ronovaServerStore.state.value
                        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
                            Result.failure(IllegalStateException("Ronova Server is not connected."))
                        } else {
                            ronovaServerClient.setSafetyMode(
                                baseUrl = server.serverBaseUrl,
                                mode = targetMode,
                                safetyPin = safetyPin,
                                username = server.username,
                                pin = server.pin
                            ).map { status ->
                                ronovaServerStore.saveSafetyStatus(status)
                            }
                        }
                    },
                    onSetSafetyPin = { newPin, currentPin ->
                        val server = ronovaServerStore.state.value
                        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
                            Result.failure(IllegalStateException("Ronova Server is not connected."))
                        } else {
                            ronovaServerClient.setSafetyPin(
                                baseUrl = server.serverBaseUrl,
                                safetyPin = newPin,
                                currentSafetyPin = currentPin,
                                username = server.username,
                                pin = server.pin
                            ).map { status ->
                                ronovaServerStore.saveSafetyStatus(status)
                            }
                        }
                    },
                    onSyncIndexingStatus = {
                        val server = ronovaServerStore.state.value
                        if (server.isConnected && server.serverBaseUrl.isNotBlank()) {
                            coroutineScope.launch {
                                workspaceApiClient.fetchSilverPlaceStatus(
                                    baseUrl = server.serverBaseUrl,
                                    username = server.username,
                                    pin = server.pin
                                ).onSuccess { status ->
                                    ronovaServerStore.saveIndexingStatus(status)
                                }
                            }
                        }
                    },
                    onTriggerGlobalIndexing = {
                        val server = ronovaServerStore.state.value
                        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
                            Result.failure(IllegalStateException("Ronova Server is not connected."))
                        } else {
                            workspaceApiClient.triggerSilverPlace(
                                baseUrl = server.serverBaseUrl,
                                workspaceId = null,
                                username = server.username,
                                pin = server.pin
                            ).map { statusOpt ->
                                statusOpt?.let { ronovaServerStore.saveIndexingStatus(it) }
                                Unit
                            }
                        }
                    },
                    onUpdateIndexingConfig = { engineId, activeModel, paths ->
                        val server = ronovaServerStore.state.value
                        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
                            Result.failure(IllegalStateException("Ronova Server is not connected."))
                        } else {
                            workspaceApiClient.updateSilverPlaceConfig(
                                baseUrl = server.serverBaseUrl,
                                engineId = engineId,
                                activeModel = activeModel,
                                paths = paths,
                                username = server.username,
                                pin = server.pin
                            ).map { statusOpt ->
                                if (statusOpt != null) {
                                    ronovaServerStore.saveIndexingStatus(statusOpt)
                                } else {
                                    workspaceApiClient.fetchSilverPlaceStatus(
                                        baseUrl = server.serverBaseUrl,
                                        username = server.username,
                                        pin = server.pin
                                    ).onSuccess { refreshed ->
                                        ronovaServerStore.saveIndexingStatus(refreshed)
                                    }
                                }
                                Unit
                            }
                        }
                    },
                    onSyncMozartStatus = {
                        resolvedMozartManager.refreshEngineStatus(ronovaServerStore)
                    },
                    onBack = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    }
                )
            }

            is Screen.UsageAndContext -> {
                UsageAndContextScreen(
                    telemetry = ronovaServerState.usageTelemetry,
                    catalogContextSize = ronovaServerState.catalog?.contextSize,
                    serverState = ronovaServerState,
                    activeModelName = generationState.activeModelName ?: ronovaServerState.lastActiveModelName,
                    onResetUsage = { ronovaServerStore.resetSessionUsage() },
                    onResetModelUsage = { model -> ronovaServerStore.resetSessionUsage(model) },
                    onBack = {
                        navigateTo(Screen.Settings(screen.returnToConversationId))
                    }
                )
            }

            is Screen.Studio -> {
                StudioScreen(
                    ronovaServerStore = ronovaServerStore,
                    collamExecutionManager = resolvedCollamManager,
                    imageLoader = resolvedCollamImageLoader,
                    returnToConversationId = screen.returnToConversationId,
                    titleOverride = if (screen.isLibraryMode) "Library" else "Studio",
                    initialCategory = StudioImageCategory.ALL,
                    mozartExecutionManager = resolvedMozartManager,
                    mozartAudioController = resolvedMozartAudioController,
                    mozartClient = mozartClient,
                    onEditQueuedForChat = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    },
                    onBack = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    }
                )
            }

            is Screen.Workspaces -> {
                LaunchedEffect(Unit) {
                    homeViewModel.syncWorkspacesFromServer()
                }
                WorkspacesScreen(
                    workspaces = homeState.workspaces,
                    currentWorkspaceId = homeState.currentWorkspace?.id,
                    workspaceMetadataById = homeState.workspaceMetadataById,
                    onBack = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    },
                    onOpenCreateWorkspace = {
                        homeViewModel.openCreateWorkspaceDialog(true)
                    },
                    onSelectWorkspaceDetail = { ws ->
                        homeViewModel.selectWorkspace(ws)
                        homeViewModel.observeDetailWorkspace(ws.id)
                        navigateTo(
                            Screen.WorkspaceDetail(
                                workspaceId = ws.id,
                                returnToConversationId = screen.returnToConversationId
                            )
                        )
                    },
                    onEditWorkspace = { ws ->
                        homeViewModel.openEditWorkspaceDialog(ws)
                    },
                    onDeleteWorkspace = { ws ->
                        homeViewModel.deleteWorkspace(ws)
                    }
                )
            }

            is Screen.WorkspaceDetail -> {
                val targetWorkspace = homeState.workspaces.firstOrNull { it.id == screen.workspaceId }
                    ?: homeState.currentWorkspace
                if (targetWorkspace == null) {
                    LaunchedEffect(screen.workspaceId) {
                        navigateTo(Screen.Workspaces(screen.returnToConversationId))
                    }
                } else {
                    LaunchedEffect(targetWorkspace.id) {
                        homeViewModel.observeDetailWorkspace(targetWorkspace.id)
                    }
                    WorkspaceDetailScreen(
                        workspace = targetWorkspace,
                        metadata = homeState.workspaceMetadataById[targetWorkspace.id],
                        conversations = homeState.detailWorkspaceConversations,
                        conversationPreviews = homeState.conversationPreviews,
                        pinnedConversationIds = ronovaServerState.pinnedConversationIds,
                        sources = homeState.workspaceSourcesById[targetWorkspace.id].orEmpty(),
                        mapEntries = homeState.workspaceMapsById[targetWorkspace.id].orEmpty(),
                        isUploadingSource = homeState.isUploadingSource,
                        isIndexingSources = targetWorkspace.id in homeState.indexingWorkspaceIds,
                        indexingStatusMessage = homeState.indexingStatusMessage,
                        errorMessage = homeState.workspaceErrorMessage,
                        onBack = {
                            navigateTo(Screen.Workspaces(screen.returnToConversationId))
                        },
                        onSelectConversation = { conv ->
                            homeViewModel.selectWorkspace(targetWorkspace)
                            navigateTo(Screen.Chat(conv.id))
                        },
                        onNewChatInWorkspace = {
                            homeViewModel.createNewChatInWorkspace(targetWorkspace.id) { newConv ->
                                navigateTo(Screen.Chat(newConv.id))
                            }
                        },
                        onTogglePinConversation = { convId ->
                            ronovaServerStore.togglePinConversation(convId)
                        },
                        onRenameConversation = { conv ->
                            homeViewModel.openRenameConversationDialog(conv)
                        },
                        onDeleteConversation = { conv ->
                            homeViewModel.deleteConversation(conv.id)
                        },
                        onSaveSystemPrompt = { prompt ->
                            homeViewModel.updateWorkspaceSystemPrompt(targetWorkspace.id, prompt)
                        },
                        onToggleStrictIsolation = { enabled ->
                            homeViewModel.updateWorkspaceStrictIsolation(targetWorkspace.id, enabled)
                        },
                        onEditWorkspace = {
                            homeViewModel.openEditWorkspaceDialog(targetWorkspace)
                        },
                        onDeleteWorkspace = {
                            homeViewModel.deleteWorkspace(targetWorkspace) {
                                navigateTo(Screen.Workspaces(screen.returnToConversationId))
                            }
                        },
                        onUploadSource = { filename, mimeType, bytes ->
                            homeViewModel.uploadWorkspaceSource(
                                localWorkspaceId = targetWorkspace.id,
                                filename = filename,
                                mimeType = mimeType,
                                bytes = bytes
                            )
                        },
                        onDeleteSource = { sourceId ->
                            homeViewModel.deleteWorkspaceSource(targetWorkspace.id, sourceId)
                        },
                        onTriggerIndexing = {
                            Toast.makeText(appContext, "Starting indexing...", Toast.LENGTH_SHORT).show()
                            homeViewModel.triggerWorkspaceIndexing(targetWorkspace.id)
                        },
                        onClearIndexingStatus = {
                            homeViewModel.clearIndexingStatusMessage()
                        },
                        onClearError = {
                            homeViewModel.clearWorkspaceError()
                        },
                        onMicClick = {
                            Toast.makeText(appContext, "Voice input coming soon", Toast.LENGTH_SHORT).show()
                        },
                        onVoiceClick = {
                            Toast.makeText(appContext, "Live Voice coming soon", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }

            is Screen.Chat -> {
                val chatViewModel = remember(screen.conversationId) {
                    ChatViewModel(
                        conversationId = screen.conversationId,
                        conversationRepository = conversationRepository,
                        endpointRepository = endpointRepository,
                        attachmentRepository = attachmentRepository,
                        ronovaServerStore = ronovaServerStore,
                        generationManager = generationManager,
                        workspaceRepository = workspaceRepository,
                        collamExecutionManager = resolvedCollamManager,
                        mozartClient = mozartClient,
                        mozartExecutionManager = resolvedMozartManager,
                        mozartAudioController = resolvedMozartAudioController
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
                    onOpenLocalProfile = { isLocalProfileOpen = true },
                    onOpenSettings = { openSettings(screen.conversationId) },
                    onOpenStudio = {
                        navigateTo(Screen.Studio(returnToConversationId = screen.conversationId, isLibraryMode = false))
                    },
                    onOpenWorkspaces = {
                        navigateTo(Screen.Workspaces(returnToConversationId = screen.conversationId))
                    },
                    onOpenLibrary = {
                        navigateTo(Screen.Studio(returnToConversationId = screen.conversationId, isLibraryMode = true))
                    },
                    collamExecutionManager = resolvedCollamManager,
                    collamImageLoader = resolvedCollamImageLoader,
                    workspaces = homeState.workspaces,
                    currentWorkspace = homeState.currentWorkspace,
                    conversations = homeState.conversations,
                    pinnedConversationIds = ronovaServerState.pinnedConversationIds,
                    onTogglePinConversation = { convId ->
                        ronovaServerStore.togglePinConversation(convId)
                    },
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
                        if (wasCurrent && fallback == null) {
                            homeViewModel.deleteConversation(conv.id) {
                                homeViewModel.createNewChat { newConv ->
                                    navigateTo(Screen.Chat(newConv.id))
                                }
                            }
                        } else {
                            homeViewModel.deleteConversation(conv.id)
                            if (wasCurrent && fallback != null) {
                                navigateTo(Screen.Chat(fallback.id))
                            }
                        }
                    }
                )
            }
        }
    }
}
