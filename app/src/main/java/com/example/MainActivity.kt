package com.example

import android.content.Intent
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
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCapabilities
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.Workspace
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.SettingsRepository
import com.example.data.repository.WorkspaceRepository
import com.example.data.security.PrivateVaultManager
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
import com.example.domain.notifications.GenerationCompletionNotifier
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.ui.components.ServerPasswordDialog
import com.example.ui.dialog.LocalProfileDialog
import com.example.ui.onboarding.OnboardingScreen
import com.example.ui.screens.addmodel.AddModelScreen
import com.example.ui.screens.addmodel.AddModelViewModel
import com.example.ui.screens.addmodel.ConnectionType
import com.example.ui.screens.chat.ChatScreen
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.RonovaSessionModelState
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.screens.settings.UsageAndContextScreen
import com.example.ui.studio.StudioScreen
import com.example.ui.theme.AppearancePreferencesStore
import com.example.ui.theme.RonovaTheme
import com.example.ui.theme.paletteForMode
import com.example.ui.theme.ronovaPalette
import com.example.ui.vault.MoveToWorkspaceDialog
import com.example.ui.vault.PrivateVaultSecurityDialog
import com.example.ui.vault.PrivateVaultSetupDialog
import com.example.ui.vault.PrivateVaultUnlockDialog
import android.app.Activity
import android.widget.Toast
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import com.example.agent.RonovaAgentManager
import com.example.domain.collam.StudioImageCategory
import com.example.domain.audio.AndroidTtsAudioPlaybackController
import com.example.domain.audio.AndroidVoiceRecorderController
import com.example.domain.audio.AudioApiClient
import com.example.domain.roliva.AndroidRoLiVaAudioHardware
import com.example.domain.roliva.AndroidRoLiVaAudioRoutingController
import com.example.domain.roliva.RoLiVaSessionConfig
import com.example.domain.roliva.RoLiVaSessionManager
import com.example.ui.agent.AgentScreen
import com.example.ui.roliva.RoLiVaLiveScreen
import com.example.ui.screens.settings.PermissionsDiagnosticsScreen
import com.example.ui.screens.settings.VoiceAudioSettingsScreen
import com.example.ui.workspaces.WorkspaceDetailScreen
import com.example.ui.workspaces.WorkspaceEditorDialog
import com.example.ui.workspaces.WorkspacesScreen
import com.example.domain.agent.AgentPermissionsHelper
import com.example.domain.overlay.FloatingOverlayPreferencesStore
import com.example.domain.overlay.FloatingScheduledAlarmScheduler
import com.example.domain.rotevia.RoTeViaApiClient
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.ShizukuBridge
import com.example.domain.rotevia.WaitingApprovalPayload
import com.example.domain.uitools.ClientUiToolsPreferencesStore
import com.example.domain.uitools.UiToolComponent
import com.example.localization.LocalAppStrings
import com.example.localization.RonovaLocalization
import com.example.overlay.RonovaFloatingOverlayService
import com.example.rotevia.RoTeViaScheduler
import com.example.ui.rotevia.RoTeViaAuditLogScreen
import com.example.ui.rotevia.RoTeViaWriteApprovalCard
import com.example.ui.rotevia.RonovaSettingsScreen
import com.example.widget.RonovaWidgetContract
import com.example.widget.RonovaWidgetUpdater
import com.example.widget.WidgetLaunchAction
import kotlinx.coroutines.delay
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
    data class Chat(
        val conversationId: String,
        val isStudioScope: Boolean = false
    ) : Screen()
    data class Settings(val returnToConversationId: String) : Screen()
    data class VoiceAudioSettings(val returnToConversationId: String) : Screen()
    data class PermissionsDiagnostics(val returnToConversationId: String) : Screen()
    data class RonovaSettings(val returnToConversationId: String) : Screen()
    data class RoTeViaAuditLog(val returnToConversationId: String) : Screen()
    data class UsageAndContext(val returnToConversationId: String) : Screen()
    data class Studio(
        val returnToConversationId: String,
        val isLibraryMode: Boolean = false
    ) : Screen()
    data class Agent(val returnToConversationId: String) : Screen()
    data class Workspaces(val returnToConversationId: String) : Screen()
    data class WorkspaceDetail(
        val workspaceId: String,
        val returnToConversationId: String
    ) : Screen()
}

class MainActivity : ComponentActivity() {
    private var widgetLaunchActionState by mutableStateOf<WidgetLaunchAction?>(null)
    private var openConversationIdState by mutableStateOf<String?>(null)

    private fun handleIncomingWidgetIntent(incomingIntent: Intent?) {
        val openConvId = RonovaWidgetContract.consumeOpenConversationId(incomingIntent)
        if (!openConvId.isNullOrBlank()) {
            setIntent(incomingIntent)
            openConversationIdState = openConvId
            return
        }
        val action = RonovaWidgetContract.consumeWidgetAction(incomingIntent) ?: return
        setIntent(incomingIntent)
        widgetLaunchActionState = action
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingWidgetIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingWidgetIntent(intent)

        // Initialize Ronova Log diagnostic subsystem early in application lifecycle
        try {
            RonovaLogManager.init(applicationContext)
        } catch (_: Throwable) {
            // Diagnostics must never prevent application startup
        }
        GenerationCompletionNotifier.registerLifecycleObserver(applicationContext)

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
        val appearancePreferencesStore = AppearancePreferencesStore.getInstance(applicationContext)
        val privateVaultManager = PrivateVaultManager.getInstance(applicationContext)

        setContent {
            val settings by settingsRepository.settings.collectAsState(initial = AppSettings())
            val activeThemeMode by appearancePreferencesStore.themeMode.collectAsState()
            val configuration = LocalConfiguration.current
            val appLanguage = AppLanguage.fromCode(settings.language)
            val sysLocale = configuration.locales.get(0) ?: java.util.Locale.getDefault()
            val layoutDirection = RonovaLocalization.resolveLayoutDirection(appLanguage, sysLocale)
            val appStrings = remember(appLanguage, sysLocale) {
                RonovaLocalization.setActiveLanguage(appLanguage)
                RonovaLocalization.stringsFor(appLanguage, sysLocale)
            }

            CompositionLocalProvider(
                LocalLayoutDirection provides layoutDirection,
                LocalAppStrings provides appStrings
            ) {
                RonovaTheme(themeMode = activeThemeMode, darkTheme = true) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = paletteForMode(activeThemeMode).background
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
                            collamImageLoader = collamImageLoader,
                            sessionModelState = RonovaSessionModelState.shared,
                            appearancePreferencesStore = appearancePreferencesStore,
                            privateVaultManager = privateVaultManager,
                            pendingWidgetAction = widgetLaunchActionState,
                            onWidgetActionHandled = { widgetLaunchActionState = null },
                            pendingOpenConversationId = openConversationIdState,
                            onOpenConversationHandled = { openConversationIdState = null }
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
    mozartAudioController: MozartAudioController? = null,
    sessionModelState: RonovaSessionModelState = remember { RonovaSessionModelState() },
    appearancePreferencesStore: AppearancePreferencesStore? = null,
    privateVaultManager: PrivateVaultManager? = null,
    pendingWidgetAction: WidgetLaunchAction? = null,
    onWidgetActionHandled: () -> Unit = {},
    pendingOpenConversationId: String? = null,
    onOpenConversationHandled: () -> Unit = {}
) {
    val context = LocalContext.current
    val hostActivity = context as? Activity
    val appContext = context.applicationContext
    val resolvedCollamManager = remember(collamExecutionManager) {
        collamExecutionManager ?: CollamExecutionManager.getInstance(appContext)
    }
    val resolvedCollamImageLoader = remember(collamImageLoader, ronovaServerStore) {
        collamImageLoader ?: CollamImageHelper.createAuthenticatedImageLoader(appContext, ronovaServerStore)
    }
    val mozartClient = remember { MozartClient() }
    val resolvedMozartManager = remember(mozartExecutionManager, mozartClient, appContext) {
        mozartExecutionManager ?: MozartExecutionManager(
            mozartClient = mozartClient,
            appContext = appContext
        )
    }
    val completionAlertsEnabled by remember(appContext) {
        GenerationCompletionNotifier.alertsEnabledFlow(appContext)
    }.collectAsState()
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
    var focusInputNonce by remember { mutableStateOf(0) }
    var isLocalProfileOpen by remember { mutableStateOf(false) }
    val currentSettings by settingsRepository.settings.collectAsState(initial = AppSettings())
    val ronovaServerState by ronovaServerStore.state.collectAsState()
    val generationState by generationManager.state.collectAsState()
    val ronovaServerClient = remember { RonovaServerClient() }
    val workspaceApiClient = remember { WorkspaceApiClient() }
    val audioApiClient = remember { AudioApiClient() }
    val ttsPlaybackController = remember(appContext) { AndroidTtsAudioPlaybackController(appContext) }
    val sttRecorderController = remember { AndroidVoiceRecorderController() }
    val rolivaSessionManager = remember(appContext) {
        RoLiVaSessionManager(
            hardware = AndroidRoLiVaAudioHardware(appContext),
            routingController = AndroidRoLiVaAudioRoutingController(appContext)
        )
    }
    val rolivaState by rolivaSessionManager.uiState.collectAsState()
    val ronovaAgentManager = remember(appContext, ronovaServerStore) {
        RonovaAgentManager.getInstance(appContext, ronovaServerStore)
    }
    val agentState by ronovaAgentManager.uiState.collectAsState()
    val roteviaStore = remember(appContext) { RoTeViaLocalStore.getInstance(appContext) }
    val roteviaApiClient = remember { RoTeViaApiClient() }
    val shizukuBridge = remember(appContext) { ShizukuBridge.getInstance(appContext) }
    val floatingOverlayStore = remember(appContext) { FloatingOverlayPreferencesStore.getInstance(appContext) }
    val clientUiToolsStore = remember(appContext) { ClientUiToolsPreferencesStore.getInstance(appContext) }
    val roteviaSettings by roteviaStore.settings.collectAsState()
    val roteviaSchedules by roteviaStore.schedules.collectAsState()
    val roteviaLocalAudit by roteviaStore.localAuditLog.collectAsState()
    val shizukuStatus by shizukuBridge.status.collectAsState()
    val floatingOverlaySettings by floatingOverlayStore.settings.collectAsState()
    val clientUiToolsConfig by clientUiToolsStore.config.collectAsState()
    val resolvedAppearanceStore = remember(appearancePreferencesStore, appContext) {
        appearancePreferencesStore ?: AppearancePreferencesStore.getInstance(appContext)
    }
    val resolvedVaultManager = remember(privateVaultManager, appContext) {
        privateVaultManager ?: PrivateVaultManager.getInstance(appContext)
    }
    val activeThemeMode by resolvedAppearanceStore.themeMode.collectAsState()
    val showWelcomeArtwork by resolvedAppearanceStore.showWelcomeArtwork.collectAsState()
    val vaultState by resolvedVaultManager.state.collectAsState()
    val palette = ronovaPalette
    var isVaultSetupDialogOpen by remember { mutableStateOf(false) }
    var isVaultUnlockDialogOpen by remember { mutableStateOf(false) }
    var isVaultSecurityDialogOpen by remember { mutableStateOf(false) }
    var moveConversationTarget by remember { mutableStateOf<Conversation?>(null) }
    var moveTargetWorkspaces by remember { mutableStateOf<List<Workspace>>(emptyList()) }
    var movingToPrivateVault by remember { mutableStateOf(true) }
    var pendingMoveConversationAfterUnlock by remember { mutableStateOf<Conversation?>(null) }
    val pendingScheduleApproval by RoTeViaScheduler.pendingApprovalNote.collectAsState()
    val pendingAuthChallenge by ronovaServerStore.authChallenge.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    var navigationStartTime by remember { mutableStateOf(System.currentTimeMillis()) }

    suspend fun syncRonovaServerAndEndpoint(
        targetUrl: String = ronovaServerStore.state.value.serverBaseUrl
    ): Result<Unit> {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(targetUrl)
        if (normalized.isBlank()) {
            return Result.failure(IllegalArgumentException("Enter a valid Ronova Server URL first."))
        }
        ronovaServerStore.resetAuthChallengeSuppression(normalized)
        ronovaServerStore.switchActiveServerUrl(normalized, markDisconnectedIfChanged = false)

        val existingProfiles = endpointRepository.allProfiles.first()
        val existingRonovaProfile = existingProfiles.firstOrNull {
            it.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
        }
        val openAiBaseUrl = RonovaServerClient.buildOpenAiBaseUrl(normalized)
        val preCatalogModel = existingRonovaProfile?.selectedModel?.takeIf { it.isNotBlank() }
            ?: RonovaServerClient.resolveModelForCategory(
                category = ProfileCategory.ASTRA,
                selection = ronovaServerStore.state.value.selection,
                catalog = ronovaServerStore.state.value.catalog
            )
        endpointRepository.saveProfile(
            existingRonovaProfile?.copy(
                baseUrl = openAiBaseUrl,
                selectedModel = preCatalogModel
            ) ?: EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                category = ProfileCategory.ASTRA,
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = openAiBaseUrl,
                apiKey = null,
                selectedModel = preCatalogModel,
                capabilities = ProfileCapabilities(
                    chat = true,
                    vision = true,
                    tools = true,
                    streaming = true,
                    thinking = true
                )
            )
        )

        val currentCreds = ronovaServerStore.state.value
        val fetchResult = ronovaServerClient.fetchSettingTxt(
            baseUrl = normalized,
            username = currentCreds.username,
            pin = currentCreds.pin
        )
        return fetchResult.fold(
            onSuccess = { catalog ->
                ronovaServerStore.saveConnection(
                    serverBaseUrl = normalized,
                    isConnected = true,
                    catalog = catalog
                )
                ronovaServerClient.fetchSafetyStatus(
                    baseUrl = normalized,
                    username = currentCreds.username,
                    pin = currentCreds.pin
                ).onSuccess { safetyStatus ->
                    ronovaServerStore.saveSafetyStatus(safetyStatus)
                }
                val latestSelection = ronovaServerStore.state.value.selection
                val resolvedModel = RonovaServerClient.resolveModelForCategory(
                    category = ProfileCategory.ASTRA,
                    selection = latestSelection,
                    catalog = catalog
                )
                endpointRepository.saveProfile(
                    EndpointProfile(
                        id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                        name = "Ronova Server",
                        category = ProfileCategory.ASTRA,
                        providerType = ProviderType.OPENAI_COMPATIBLE,
                        baseUrl = openAiBaseUrl,
                        apiKey = null,
                        selectedModel = resolvedModel,
                        capabilities = ProfileCapabilities(
                            chat = true,
                            vision = true,
                            tools = true,
                            streaming = true,
                            thinking = true
                        )
                    )
                )
                Result.success(Unit)
            },
            onFailure = { err ->
                ronovaServerStore.markDisconnected(normalized)
                Result.failure(err)
            }
        )
    }

    LaunchedEffect(appContext) {
        FloatingScheduledAlarmScheduler.rescheduleAllEnabled(appContext)
        if (floatingOverlayStore.settings.value.overlayEnabled &&
            AgentPermissionsHelper.isOverlayPermissionGranted(appContext)
        ) {
            RonovaFloatingOverlayService.start(appContext)
        }
    }

    DisposableEffect(ttsPlaybackController, sttRecorderController, rolivaSessionManager, shizukuBridge) {
        shizukuBridge.startListening()
        onDispose {
            shizukuBridge.stopListening()
            ttsPlaybackController.release()
            sttRecorderController.release()
            rolivaSessionManager.finishExit()
        }
    }

    fun launchRoLiVaSession(chatId: String?, workspaceId: String?) {
        val server = ronovaServerStore.state.value
        val activeVoice = server.resolveActiveVoiceItem()
        val voiceId = activeVoice?.id
            ?: server.activeVoiceId.ifBlank {
                server.selection.tts.takeIf { !it.equals("Auto", ignoreCase = true) }.orEmpty()
            }.ifBlank { "sarzex" }
        val speakerName = activeVoice?.personality ?: voiceId.replaceFirstChar { it.uppercaseChar() }
        val speakerTier = activeVoice?.tier?.badgeLabel ?: "Fast • Live"
        ttsPlaybackController.stop()
        rolivaSessionManager.startSession(
            RoLiVaSessionConfig(
                baseUrl = server.serverBaseUrl,
                voiceId = voiceId,
                speakerDisplayName = speakerName,
                speakerTierLabel = speakerTier,
                chatId = chatId,
                workspaceId = workspaceId,
                username = server.username,
                pin = server.pin
            )
        )
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, resolvedMozartManager, ownedMozartAudioController, ronovaServerStore, resolvedVaultManager) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    resolvedMozartManager.reattachActiveJobsIfNeeded(ronovaServerStore)
                    resolvedVaultManager.refreshAvailability()
                    resolvedVaultManager.checkInactivityTimeout()
                }
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    resolvedVaultManager.onAppBackgrounded()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            ownedMozartAudioController?.release()
        }
    }

    LaunchedEffect(vaultState.isUnlocked) {
        if (vaultState.isUnlocked) {
            while (true) {
                delay(15_000L)
                if (resolvedVaultManager.checkInactivityTimeout()) {
                    break
                }
            }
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
            audioApiClient.fetchCatalog(
                baseUrl = ronovaServerState.serverBaseUrl,
                username = ronovaServerState.username,
                pin = ronovaServerState.pin
            ).onSuccess { catalog ->
                ronovaServerStore.saveAudioCatalog(catalog)
            }
            roteviaApiClient.fetchSettings(
                baseUrl = ronovaServerState.serverBaseUrl,
                username = ronovaServerState.username,
                pin = ronovaServerState.pin,
                fallback = roteviaStore.settings.value
            ).onSuccess { remoteSettings ->
                roteviaStore.updateSettings(remoteSettings)
            }
            RoTeViaScheduler.syncAndPollSchedules(
                context = appContext,
                baseUrl = ronovaServerState.serverBaseUrl,
                username = ronovaServerState.username,
                pin = ronovaServerState.pin,
                apiClient = roteviaApiClient
            )
        }
    }

    fun navigateTo(target: Screen) {
        val targetName = when (target) {
            is Screen.Onboarding -> "Onboarding"
            is Screen.AddModel -> "AddModel"
            is Screen.Chat -> "Chat(${target.conversationId})"
            is Screen.Settings -> "Settings"
            is Screen.VoiceAudioSettings -> "VoiceAudioSettings"
            is Screen.PermissionsDiagnostics -> "PermissionsDiagnostics"
            is Screen.RonovaSettings -> "RonovaSettings"
            is Screen.RoTeViaAuditLog -> "RoTeViaAuditLog"
            is Screen.UsageAndContext -> "UsageAndContext"
            is Screen.Studio -> if (target.isLibraryMode) "Library" else "Studio"
            is Screen.Agent -> "Agent"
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
        val defaultProfile = profiles.firstOrNull { it.id == activeMap[ProfileCategory.FLASH] }
            ?: profiles.firstOrNull { it.category.equals(ProfileCategory.FLASH, ignoreCase = true) }
            ?: profiles.firstOrNull { it.id == activeMap[ProfileCategory.ASTRA] }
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
            val conv = conversationRepository.getConversation(existingChatId)
            val isPrivateSaved = conv?.workspaceId?.let { workspaceRepository.isWorkspacePrivate(it) } == true
            val resolvedId = if (isPrivateSaved && !resolvedVaultManager.state.value.isUnlocked) {
                conversationRepository.getLatestPublicConversation()?.id ?: resolveStarterConversationId()
            } else {
                existingChatId
            }
            preparedStarterConversationId = resolvedId
            savedActiveChatId = resolvedId
            if (startDestination == ROUTE_CHAT && currentScreen == null) {
                currentScreen = Screen.Chat(resolvedId)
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

    LaunchedEffect(ronovaServerState.isConnected) {
        RonovaWidgetUpdater.syncConnectionStatus(appContext, ronovaServerState.isConnected)
    }

    LaunchedEffect(pendingOpenConversationId, ronovaServerState.isOnboarded) {
        val targetConvId = pendingOpenConversationId?.takeIf { it.isNotBlank() } ?: return@LaunchedEffect
        if (!ronovaServerState.isOnboarded) return@LaunchedEffect
        onOpenConversationHandled()
        if (rolivaState.isActive) {
            rolivaSessionManager.finishExit()
        }
        preparedStarterConversationId = targetConvId
        savedActiveChatId = targetConvId
        navigateTo(Screen.Chat(targetConvId))
    }

    LaunchedEffect(pendingWidgetAction, ronovaServerState.isOnboarded) {
        val action = pendingWidgetAction ?: return@LaunchedEffect
        if (!ronovaServerState.isOnboarded) {
            return@LaunchedEffect
        }
        onWidgetActionHandled()
        when (action) {
            WidgetLaunchAction.OPEN_LAST_CHAT -> {
                if (rolivaState.isActive) {
                    rolivaSessionManager.finishExit()
                }
                val activeChatId = (currentScreen as? Screen.Chat)?.conversationId
                if (activeChatId.isNullOrBlank()) {
                    val targetId = savedActiveChatId?.takeIf { it.isNotBlank() }
                        ?: conversationRepository.getLatestPublicConversation()?.id
                        ?: preparedStarterConversationId?.takeIf { it.isNotBlank() }
                        ?: resolveStarterConversationId()
                    navigateTo(Screen.Chat(targetId))
                }
            }
            WidgetLaunchAction.NEW_CHAT_FOCUS -> {
                if (rolivaState.isActive) {
                    rolivaSessionManager.finishExit()
                }
                homeViewModel.createNewChat { newConv ->
                    navigateTo(Screen.Chat(newConv.id))
                    focusInputNonce++
                }
            }
            WidgetLaunchAction.VOICE_INPUT -> {
                val targetId = (currentScreen as? Screen.Chat)?.conversationId
                    ?: savedActiveChatId?.takeIf { it.isNotBlank() }
                    ?: conversationRepository.getLatestPublicConversation()?.id
                    ?: preparedStarterConversationId?.takeIf { it.isNotBlank() }
                    ?: resolveStarterConversationId()
                if (currentScreen !is Screen.Chat || (currentScreen as Screen.Chat).conversationId != targetId) {
                    navigateTo(Screen.Chat(targetId))
                }
                launchRoLiVaSession(
                    chatId = targetId,
                    workspaceId = homeState.currentWorkspace?.id
                )
            }
        }
    }

    var wasVaultUnlocked by remember { mutableStateOf(vaultState.isUnlocked) }
    LaunchedEffect(vaultState.isUnlocked) {
        val unlocked = vaultState.isUnlocked
        homeViewModel.setVaultUnlocked(unlocked)
        if (unlocked != wasVaultUnlocked) {
            wasVaultUnlocked = unlocked
            if (unlocked) {
                val pendingMove = pendingMoveConversationAfterUnlock
                if (pendingMove != null) {
                    pendingMoveConversationAfterUnlock = null
                    moveTargetWorkspaces = homeViewModel.getPrivateWorkspacesSnapshot()
                    movingToPrivateVault = true
                    moveConversationTarget = pendingMove
                } else {
                    val vaultWs = workspaceRepository.ensureDefaultVaultWorkspace()
                    val existingPriv = workspaceRepository.privateWorkspaces.first()
                        .flatMap { ws -> conversationRepository.getConversations(ws.id).first() }
                        .maxByOrNull { it.updatedAt }
                    val targetConvId = existingPriv?.id ?: run {
                        val profiles = endpointRepository.allProfiles.first()
                        val activeMap = endpointRepository.activeCategoryProfiles.first()
                        val defaultProfile = profiles.firstOrNull { it.id == activeMap[ProfileCategory.FLASH] }
                            ?: profiles.firstOrNull { it.id == activeMap[ProfileCategory.ASTRA] }
                            ?: profiles.firstOrNull()
                        conversationRepository.getOrCreateEmptyConversation(
                            workspaceId = vaultWs.id,
                            profileId = defaultProfile?.id ?: "",
                            title = "Vault Chat"
                        ).id
                    }
                    navigateTo(Screen.Chat(targetConvId))
                }
            } else {
                pendingMoveConversationAfterUnlock = null
                moveConversationTarget = null
                val active = currentScreen
                val viewingPrivateChat = if (active is Screen.Chat) {
                    val conv = conversationRepository.getConversation(active.conversationId)
                    conv?.workspaceId?.let { workspaceRepository.isWorkspacePrivate(it) } == true
                } else {
                    false
                }
                val viewingPrivateWorkspaces = active is Screen.Workspaces ||
                    (active is Screen.WorkspaceDetail && workspaceRepository.isWorkspacePrivate(active.workspaceId))
                if (viewingPrivateChat || viewingPrivateWorkspaces) {
                    val safeId = conversationRepository.getLatestPublicConversation()?.id
                        ?: resolveStarterConversationId()
                    navigateTo(Screen.Chat(safeId))
                }
            }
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
            is Screen.VoiceAudioSettings -> "VoiceAudioSettings"
            is Screen.PermissionsDiagnostics -> "PermissionsDiagnostics"
            is Screen.RonovaSettings -> "RonovaSettings"
            is Screen.RoTeViaAuditLog -> "RoTeViaAuditLog"
            is Screen.UsageAndContext -> "UsageAndContext"
            is Screen.Studio -> if (active.isLibraryMode) "Library" else "Studio"
            is Screen.Agent -> "Agent"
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
            containerColor = palette.surfaceCard,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textPrimary,
            title = { Text("Rename Conversation") },
            text = {
                OutlinedTextField(
                    value = homeState.newConversationTitle,
                    onValueChange = { homeViewModel.updateNewConversationTitle(it) },
                    label = { Text("Title") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.borderSubtle,
                        focusedLabelColor = palette.accentFlare,
                        unfocusedLabelColor = palette.textMuted,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    onClick = { homeViewModel.saveRenamedConversation() },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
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
                    Text("Cancel", color = palette.textMuted)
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
                .background(palette.background)
        )
        return
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(vaultState.isUnlocked) {
                if (vaultState.isUnlocked) {
                    awaitPointerEventScope {
                        while (true) {
                            awaitPointerEvent()
                            resolvedVaultManager.recordUserActivity()
                        }
                    }
                }
            }
    ) {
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
                    onOpenVoiceAudioSettings = {
                        navigateTo(Screen.VoiceAudioSettings(returnToConversationId = screen.returnToConversationId))
                    },
                    onOpenPermissionsDiagnostics = {
                        navigateTo(Screen.PermissionsDiagnostics(returnToConversationId = screen.returnToConversationId))
                    },
                    onOpenRonovaSettings = {
                        navigateTo(Screen.RonovaSettings(returnToConversationId = screen.returnToConversationId))
                    },
                    onOpenRoTeViaAuditLog = {
                        navigateTo(Screen.RoTeViaAuditLog(returnToConversationId = screen.returnToConversationId))
                    },
                    floatingOverlaySettings = floatingOverlaySettings,
                    onToggleFloatingOverlay = { enabled ->
                        if (enabled) {
                            if (AgentPermissionsHelper.isOverlayPermissionGranted(appContext)) {
                                floatingOverlayStore.setOverlayEnabled(true)
                                RonovaFloatingOverlayService.start(appContext)
                            } else {
                                Toast.makeText(
                                    appContext,
                                    "Allow Display Over Other Apps first.",
                                    Toast.LENGTH_LONG
                                ).show()
                                AgentPermissionsHelper.openOverlaySettings(appContext)
                            }
                        } else {
                            floatingOverlayStore.setOverlayEnabled(false)
                            RonovaFloatingOverlayService.stop(appContext)
                        }
                    },
                    onSelectFloatingMode = { mode ->
                        floatingOverlayStore.setFloatingMode(mode)
                    },
                    onSelectQuickChatModel = { model ->
                        floatingOverlayStore.setQuickChatModel(model)
                    },
                    onSelectQuickChatThinking = { level ->
                        floatingOverlayStore.setQuickChatThinkingLevel(level)
                    },
                    clientUiToolsConfig = clientUiToolsConfig,
                    onToggleUiTool = { component, enabled ->
                        clientUiToolsStore.setComponentEnabled(component, enabled)
                    },
                    onSwitchServerUrl = { url, slotHint ->
                        ronovaServerStore.switchActiveServerUrl(url, slotHint)
                        syncRonovaServerAndEndpoint(url)
                    },
                    onSaveServerPassword = { url, password ->
                        ronovaServerStore.savePasswordForUrl(url, password)
                        syncRonovaServerAndEndpoint(url)
                    },
                    onClearServerPassword = { url ->
                        ronovaServerStore.clearPasswordForUrl(url)
                    },
                    onSyncRonovaServer = {
                        syncRonovaServerAndEndpoint()
                    },
                    activeThemeMode = activeThemeMode,
                    onSelectThemeMode = { mode ->
                        resolvedAppearanceStore.setThemeMode(mode)
                    },
                    showWelcomeArtwork = showWelcomeArtwork,
                    onToggleWelcomeArtwork = { show ->
                        resolvedAppearanceStore.setShowWelcomeArtwork(show)
                    },
                    completionAlertsEnabled = completionAlertsEnabled,
                    onToggleCompletionAlerts = { enabled ->
                        GenerationCompletionNotifier.setCompletionAlertsEnabled(appContext, enabled)
                    },
                    hasPrivateVaultCredential = vaultState.isConfigured,
                    onOpenPrivateVaultSecurity = {
                        isVaultSecurityDialogOpen = true
                    },
                    onBack = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    }
                )
            }

            is Screen.VoiceAudioSettings -> {
                VoiceAudioSettingsScreen(
                    serverState = ronovaServerState,
                    audioApiClient = audioApiClient,
                    playbackController = ttsPlaybackController,
                    recorderController = sttRecorderController,
                    onCatalogLoaded = { loaded -> ronovaServerStore.saveAudioCatalog(loaded) },
                    onSelectVoice = { voiceId -> ronovaServerStore.saveActiveVoice(voiceId) },
                    onSelectSttModel = { sttId -> ronovaServerStore.saveActiveSttModel(sttId) },
                    onChangeTtsSpeed = { speed -> ronovaServerStore.saveTtsSpeed(speed) },
                    onBack = {
                        navigateTo(Screen.Settings(screen.returnToConversationId))
                    }
                )
            }

            is Screen.PermissionsDiagnostics -> {
                PermissionsDiagnosticsScreen(
                    onBack = {
                        navigateTo(Screen.Settings(screen.returnToConversationId))
                    }
                )
            }

            is Screen.RonovaSettings -> {
                val installedApps = remember(appContext) {
                    AgentPermissionsHelper.collectInstalledLauncherApps(appContext)
                }
                RonovaSettingsScreen(
                    initialSettings = roteviaSettings,
                    serverBaseUrl = ronovaServerState.serverBaseUrl,
                    shizukuStatus = shizukuStatus,
                    installedApps = installedApps,
                    schedules = roteviaSchedules,
                    hasStoredAutoUnlockPin = roteviaStore.pinVault.hasStoredPin(),
                    onSyncSettings = {
                        shizukuBridge.refreshStatus()
                        roteviaApiClient.fetchSettings(
                            baseUrl = ronovaServerState.serverBaseUrl,
                            username = ronovaServerState.username,
                            pin = ronovaServerState.pin,
                            fallback = roteviaStore.settings.value
                        ).onSuccess { roteviaStore.updateSettings(it) }
                    },
                    onSaveSettings = { updated ->
                        roteviaStore.updateSettings(updated)
                        roteviaApiClient.saveSettings(
                            baseUrl = ronovaServerState.serverBaseUrl,
                            settings = updated,
                            username = ronovaServerState.username,
                            pin = ronovaServerState.pin
                        ).onSuccess { roteviaStore.updateSettings(it) }
                    },
                    onRequestShizukuPermission = { shizukuBridge.requestPermission() },
                    onSaveAutoUnlockPin = { pin -> roteviaStore.pinVault.savePin(pin) },
                    onClearAutoUnlockPin = { roteviaStore.pinVault.clearPin() },
                    onCreateSchedule = { rawNote, preApproved, target ->
                        roteviaApiClient.createSchedule(
                            baseUrl = ronovaServerState.serverBaseUrl,
                            rawNote = rawNote,
                            preApproved = preApproved,
                            executionTarget = target,
                            username = ronovaServerState.username,
                            pin = ronovaServerState.pin
                        ).onSuccess { created ->
                            roteviaStore.upsertSchedule(created)
                            if (created.executionTarget == "device") {
                                RoTeViaScheduler.scheduleDeviceNote(appContext, created)
                            }
                        }
                    },
                    onDeleteSchedule = { id ->
                        RoTeViaScheduler.cancelScheduledNote(appContext, id)
                        roteviaStore.removeSchedule(id)
                        roteviaApiClient.deleteSchedule(
                            baseUrl = ronovaServerState.serverBaseUrl,
                            scheduleId = id,
                            username = ronovaServerState.username,
                            pin = ronovaServerState.pin
                        )
                    },
                    onTriggerKillSwitch = {
                        ronovaAgentManager.stopFromUser("settings_kill_switch")
                    },
                    onOpenAuditLog = {
                        navigateTo(Screen.RoTeViaAuditLog(returnToConversationId = screen.returnToConversationId))
                    },
                    onBack = {
                        navigateTo(Screen.Settings(screen.returnToConversationId))
                    }
                )
            }

            is Screen.RoTeViaAuditLog -> {
                RoTeViaAuditLogScreen(
                    initialEntries = roteviaLocalAudit,
                    onFetchAudit = {
                        roteviaApiClient.fetchAuditLog(
                            baseUrl = ronovaServerState.serverBaseUrl,
                            username = ronovaServerState.username,
                            pin = ronovaServerState.pin
                        ).map { remote ->
                            (remote + roteviaLocalAudit).distinctBy { it.id }
                        }
                    },
                    onBack = {
                        navigateTo(Screen.Settings(screen.returnToConversationId))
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
                val strings = com.example.localization.LocalAppStrings.current
                StudioScreen(
                    ronovaServerStore = ronovaServerStore,
                    collamExecutionManager = resolvedCollamManager,
                    imageLoader = resolvedCollamImageLoader,
                    returnToConversationId = screen.returnToConversationId,
                    titleOverride = if (screen.isLibraryMode) strings.library else strings.studioTitle,
                    initialCategory = StudioImageCategory.ALL,
                    mozartExecutionManager = resolvedMozartManager,
                    mozartAudioController = resolvedMozartAudioController,
                    mozartClient = mozartClient,
                    onEditQueuedForChat = {
                        navigateTo(Screen.Chat(screen.returnToConversationId, isStudioScope = !screen.isLibraryMode))
                    },
                    onBack = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    },
                    onOpenStudioCreate = if (!screen.isLibraryMode) {
                        {
                            val studioWs = homeState.workspaces.firstOrNull {
                                it.name.equals("Studio", ignoreCase = true)
                            }
                            if (studioWs != null) {
                                homeViewModel.createNewChatInWorkspace(studioWs.id) { newConv ->
                                    navigateTo(Screen.Chat(newConv.id, isStudioScope = true))
                                }
                            } else {
                                homeViewModel.createNewChat { newConv ->
                                    navigateTo(Screen.Chat(newConv.id, isStudioScope = true))
                                }
                            }
                        }
                    } else {
                        null
                    }
                )
            }

            is Screen.Agent -> {
                AgentScreen(
                    uiState = agentState,
                    serverState = ronovaServerState,
                    onGoalChange = { ronovaAgentManager.updateGoal(it) },
                    onSafetyModeChange = { ronovaAgentManager.setSafetyMode(it) },
                    onStartTask = {
                        ronovaAgentManager.startTask(
                            onMinimizeApp = {
                                runCatching { hostActivity?.moveTaskToBack(true) }
                            }
                        )
                    },
                    onStopTask = { ronovaAgentManager.stopFromUser("user_stopped") },
                    onApprovePending = { ronovaAgentManager.approvePendingAction() },
                    onDenyPending = { ronovaAgentManager.denyAndStop() },
                    onDismissError = { ronovaAgentManager.clearError() },
                    onOpenPermissions = {
                        navigateTo(Screen.PermissionsDiagnostics(returnToConversationId = screen.returnToConversationId))
                    },
                    onOpenChat = {
                        navigateTo(Screen.Chat(screen.returnToConversationId))
                    }
                )
            }

            is Screen.Workspaces -> {
                LaunchedEffect(vaultState.isUnlocked) {
                    if (!vaultState.isUnlocked) {
                        homeViewModel.syncWorkspacesFromServer()
                    }
                }
                WorkspacesScreen(
                    workspaces = homeState.workspaces,
                    currentWorkspaceId = homeState.currentWorkspace?.id,
                    workspaceMetadataById = homeState.workspaceMetadataById,
                    isPrivateVaultMode = vaultState.isUnlocked,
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
                        sourceProgressById = homeState.sourceProgressById,
                        isUploadingSource = homeState.isUploadingSource,
                        isIndexingSources = targetWorkspace.id in homeState.indexingWorkspaceIds,
                        indexingStatusMessage = homeState.indexingStatusMessage,
                        errorMessage = homeState.workspaceErrorMessage,
                        isPrivateVaultMode = vaultState.isUnlocked,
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
                            launchRoLiVaSession(chatId = null, workspaceId = targetWorkspace.id)
                        },
                        onVoiceClick = {
                            launchRoLiVaSession(chatId = null, workspaceId = targetWorkspace.id)
                        }
                    )
                }
            }

            is Screen.Chat -> {
                val chatViewModel = remember(screen.conversationId, screen.isStudioScope, sessionModelState) {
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
                        mozartAudioController = resolvedMozartAudioController,
                        audioApiClient = audioApiClient,
                        ttsPlaybackController = ttsPlaybackController,
                        sttRecorderController = sttRecorderController,
                        sessionModelState = sessionModelState,
                        initialStudioScope = screen.isStudioScope,
                        clientUiToolsStore = clientUiToolsStore,
                        appContext = appContext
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
                    onOpenAgent = {
                        navigateTo(Screen.Agent(returnToConversationId = screen.conversationId))
                    },
                    isAgentRunning = agentState.isRunning,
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
                    },
                    onOpenRoLiVa = {
                        launchRoLiVaSession(
                            chatId = screen.conversationId,
                            workspaceId = homeState.currentWorkspace?.id
                        )
                    },
                    showWelcomeArtwork = showWelcomeArtwork,
                    isPrivateVaultUnlocked = vaultState.isUnlocked,
                    onClickPrivateVault = {
                        when {
                            !vaultState.isConfigured -> isVaultSetupDialogOpen = true
                            !vaultState.isUnlocked -> {
                                isVaultUnlockDialogOpen = true
                                if (vaultState.biometricAvailable && vaultState.biometricEnabled && hostActivity != null) {
                                    resolvedVaultManager.promptBiometricUnlock(
                                        activityContext = hostActivity,
                                        onSuccess = { isVaultUnlockDialogOpen = false },
                                        onError = { /* user can enter PIN in dialog */ }
                                    )
                                }
                            }
                            else -> resolvedVaultManager.lockVault()
                        }
                    },
                    onLockAndExitVault = {
                        resolvedVaultManager.lockVault()
                    },
                    onMoveConversation = { conv ->
                        val isCurrentlyPrivate = vaultState.isUnlocked ||
                            homeState.workspaces.firstOrNull { it.id == conv.workspaceId }?.isPrivate == true
                        if (isCurrentlyPrivate) {
                            coroutineScope.launch {
                                moveTargetWorkspaces = homeViewModel.getPublicWorkspacesSnapshot()
                                movingToPrivateVault = false
                                moveConversationTarget = conv
                            }
                        } else if (!vaultState.isConfigured) {
                            pendingMoveConversationAfterUnlock = conv
                            isVaultSetupDialogOpen = true
                        } else if (!vaultState.isUnlocked) {
                            pendingMoveConversationAfterUnlock = conv
                            isVaultUnlockDialogOpen = true
                        } else {
                            coroutineScope.launch {
                                moveTargetWorkspaces = homeViewModel.getPrivateWorkspacesSnapshot()
                                movingToPrivateVault = true
                                moveConversationTarget = conv
                            }
                        }
                    },
                    focusInputNonce = focusInputNonce,
                    onFocusInputConsumed = { focusInputNonce = 0 }
                )
            }
        }
    }

        if (rolivaState.isActive) {
            RoLiVaLiveScreen(
                sessionManager = rolivaSessionManager,
                onExitFinished = {}
            )
        }

        pendingScheduleApproval?.let { dueNote ->
            AlertDialog(
                onDismissRequest = { RoTeViaScheduler.dismissPendingApproval() },
                containerColor = Color.Transparent,
                title = null,
                text = {
                    RoTeViaWriteApprovalCard(
                        payload = WaitingApprovalPayload(
                            approvalId = dueNote.id,
                            layer = "rotevia_schedule",
                            command = dueNote.rawNote,
                            classification = "write",
                            reason = "Scheduled for ${dueNote.timeHhMm} (${dueNote.executionTarget})"
                        ),
                        onApprove = {
                            RoTeViaScheduler.dismissPendingApproval()
                            coroutineScope.launch {
                                RoTeViaScheduler.executeApprovedDeviceNote(appContext, dueNote)
                            }
                        },
                        onReject = {
                            RoTeViaScheduler.dismissPendingApproval()
                        }
                    )
                },
                confirmButton = {}
            )
        }

        if (isVaultSetupDialogOpen) {
            PrivateVaultSetupDialog(
                biometricAvailable = vaultState.biometricAvailable,
                onConfirmSetup = { passcode, enableBiometric ->
                    val ok = resolvedVaultManager.setupPasscode(passcode, enableBiometric)
                    if (ok) {
                        isVaultSetupDialogOpen = false
                    }
                    ok
                },
                onDismiss = {
                    isVaultSetupDialogOpen = false
                    pendingMoveConversationAfterUnlock = null
                }
            )
        }

        if (isVaultUnlockDialogOpen) {
            PrivateVaultUnlockDialog(
                biometricAvailable = vaultState.biometricAvailable,
                biometricEnabled = vaultState.biometricEnabled,
                failedAttempts = vaultState.failedAttempts,
                onVerifyPasscode = { passcode ->
                    val ok = resolvedVaultManager.verifyPasscode(passcode)
                    if (ok) {
                        isVaultUnlockDialogOpen = false
                    }
                    ok
                },
                onRequestBiometric = {
                    if (hostActivity != null) {
                        resolvedVaultManager.promptBiometricUnlock(
                            activityContext = hostActivity,
                            onSuccess = { isVaultUnlockDialogOpen = false },
                            onError = { msg ->
                                Toast.makeText(appContext, msg, Toast.LENGTH_SHORT).show()
                            }
                        )
                    }
                },
                onDismiss = {
                    isVaultUnlockDialogOpen = false
                    pendingMoveConversationAfterUnlock = null
                }
            )
        }

        if (isVaultSecurityDialogOpen) {
            PrivateVaultSecurityDialog(
                isConfigured = vaultState.isConfigured,
                isUnlocked = vaultState.isUnlocked,
                biometricAvailable = vaultState.biometricAvailable,
                biometricEnabled = vaultState.biometricEnabled,
                onSetupPasscode = { passcode, enableBio ->
                    val ok = resolvedVaultManager.setupPasscode(passcode, enableBio)
                    if (ok) isVaultSecurityDialogOpen = false
                    ok
                },
                onChangePasscode = { cur, nxt ->
                    resolvedVaultManager.changePasscode(cur, nxt)
                },
                onToggleBiometric = { enabled ->
                    resolvedVaultManager.setBiometricEnabled(enabled)
                },
                onLockVaultNow = {
                    resolvedVaultManager.lockVault()
                },
                onDismiss = {
                    isVaultSecurityDialogOpen = false
                }
            )
        }

        moveConversationTarget?.let { convToMove ->
            MoveToWorkspaceDialog(
                conversationTitle = convToMove.title,
                movingToPrivateVault = movingToPrivateVault,
                targetWorkspaces = moveTargetWorkspaces,
                currentWorkspaceId = convToMove.workspaceId,
                onSelectWorkspace = { targetWs ->
                    moveConversationTarget = null
                    homeViewModel.moveConversationToWorkspace(
                        conversationId = convToMove.id,
                        targetWorkspaceId = targetWs.id
                    ) {
                        Toast.makeText(
                            appContext,
                            "Moved to ${targetWs.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                        val currentChatId = (currentScreen as? Screen.Chat)?.conversationId
                        if (currentChatId == convToMove.id) {
                            coroutineScope.launch {
                                val nextFallback = homeState.conversations.firstOrNull { it.id != convToMove.id }
                                if (nextFallback != null) {
                                    navigateTo(Screen.Chat(nextFallback.id))
                                } else {
                                    val fallbackWsId = homeState.currentWorkspace?.id
                                        ?: if (vaultState.isUnlocked) AppDatabase.DEFAULT_VAULT_WORKSPACE_ID else AppDatabase.DEFAULT_WORKSPACE_ID
                                    homeViewModel.createNewChatInWorkspace(fallbackWsId) { newConv ->
                                        navigateTo(Screen.Chat(newConv.id))
                                    }
                                }
                            }
                        }
                    }
                },
                onCreatePrivateWorkspaceAndMove = if (movingToPrivateVault) {
                    { newWsName ->
                        moveConversationTarget = null
                        homeViewModel.createPrivateWorkspaceAndMove(
                            name = newWsName,
                            conversationId = convToMove.id
                        ) { createdWs ->
                            Toast.makeText(
                                appContext,
                                "Moved to ${createdWs.name}",
                                Toast.LENGTH_SHORT
                            ).show()
                            navigateTo(Screen.Chat(convToMove.id))
                        }
                    }
                } else {
                    null
                },
                onDismiss = {
                    moveConversationTarget = null
                }
            )
        }

        pendingAuthChallenge?.let { challenge ->
            ServerPasswordDialog(
                serverUrl = challenge.normalizedServerUrl,
                title = "Server Password Required",
                subtitle = challenge.reason,
                hasExistingPassword = ronovaServerStore.hasPasswordForUrl(challenge.normalizedServerUrl),
                confirmLabel = "Save & Connect",
                onSave = { newPassword ->
                    ronovaServerStore.savePasswordForUrl(challenge.normalizedServerUrl, newPassword)
                    val activeOrigin = RonovaServerClient.extractServerOrigin(
                        ronovaServerStore.state.value.serverBaseUrl
                    )
                    val challengeOrigin = RonovaServerClient.extractServerOrigin(
                        challenge.normalizedServerUrl
                    )
                    if (activeOrigin.isBlank() || activeOrigin.equals(challengeOrigin, ignoreCase = true)) {
                        coroutineScope.launch {
                            syncRonovaServerAndEndpoint(challenge.normalizedServerUrl)
                        }
                    }
                },
                onClear = {
                    ronovaServerStore.clearPasswordForUrl(challenge.normalizedServerUrl)
                    ronovaServerStore.dismissAuthChallenge()
                },
                onDismiss = {
                    ronovaServerStore.dismissAuthChallenge()
                }
            )
        }
    }
}
