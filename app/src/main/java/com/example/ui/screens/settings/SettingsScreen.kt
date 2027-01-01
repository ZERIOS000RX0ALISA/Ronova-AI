package com.example.ui.screens.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ColorLens
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.data.model.ReasoningMode
import com.example.domain.mozart.MozartEngineStatus
import com.example.domain.notifications.GenerationCompletionNotifier
import com.example.domain.overlay.FloatingOverlayMode
import com.example.domain.overlay.FloatingOverlaySettings
import com.example.domain.overlay.QuickChatThinkingLevel
import com.example.domain.ronova.CatalogEntry
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaUserSelection
import com.example.domain.ronova.ServerUrlSlot
import com.example.domain.safety.SafetyMode
import com.example.domain.uitools.ClientUiToolsConfig
import com.example.domain.uitools.UiToolComponent
import com.example.domain.workspaces.IndexingEngineInfo
import com.example.domain.workspaces.IndexingStatusResponse
import com.example.localization.LocalAppStrings
import com.example.localization.RonovaLocalization
import com.example.ui.components.RonovaLogDialog
import com.example.ui.components.RonovaPresetAvatar
import com.example.ui.components.ServerPasswordDialog
import com.example.ui.safety.SafetyPinDialog
import com.example.ui.safety.SafetyPinDialogMode
import com.example.ui.theme.GazeGold
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.RonovaThemeMode
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import com.example.ui.theme.paletteForMode
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SettingsSubDialog {
    AI_PERSONA,
    GENERATION_REASONING,
    APPEARANCE_LANGUAGE,
    SKILLS_PLUGINS,
    VOICE_AUDIO,
    FLOATING_ASSISTANT,
    DIAGNOSTICS
}

internal fun requiresSafetyPinToSwitchMode(
    currentMode: SafetyMode,
    targetMode: SafetyMode
): Boolean {
    if (currentMode == targetMode) return false
    return targetMode == SafetyMode.NSFW || currentMode == SafetyMode.KIDS
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    currentSettings: AppSettings,
    serverState: RonovaServerState,
    onOpenLocalProfile: () -> Unit,
    onOpenUsageAndContext: () -> Unit,
    onOpenRonovaServer: () -> Unit,
    onSavePersonaTraits: (Set<String>) -> Unit,
    onSaveGenerationPreferences: (temperature: Float, autoTierReasoningDefaults: Boolean) -> Unit,
    onSaveGenerationReasoningPreferences: ((temperature: Float, defaultReasoningMode: ReasoningMode) -> Unit)? = null,
    onSaveContextWindowTurns: (Int) -> Unit = {},
    onToggleMiyoEnabled: (Boolean) -> Unit = {},
    onSaveAppSettings: (AppSettings) -> Unit,
    onSyncSafetyStatus: () -> Unit = {},
    onChangeSafetyMode: suspend (targetMode: SafetyMode, safetyPin: String?) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onSetSafetyPin: suspend (newPin: String, currentPin: String?) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onSyncIndexingStatus: () -> Unit = {},
    onTriggerGlobalIndexing: suspend () -> Result<Unit> = { Result.success(Unit) },
    onUpdateIndexingConfig: suspend (engineId: String, activeModel: String?, paths: List<String>?) -> Result<Unit> = { _, _, _ -> Result.success(Unit) },
    onSyncMozartStatus: () -> Unit = {},
    onOpenVoiceAudioSettings: (() -> Unit)? = null,
    onOpenPermissionsDiagnostics: (() -> Unit)? = null,
    onOpenRonovaSettings: (() -> Unit)? = null,
    onOpenRoTeViaAuditLog: (() -> Unit)? = null,
    floatingOverlaySettings: FloatingOverlaySettings = FloatingOverlaySettings(),
    onToggleFloatingOverlay: (Boolean) -> Unit = {},
    onSelectFloatingMode: (FloatingOverlayMode) -> Unit = {},
    onSelectQuickChatModel: (String) -> Unit = {},
    onSelectQuickChatThinking: (QuickChatThinkingLevel) -> Unit = {},
    clientUiToolsConfig: ClientUiToolsConfig = ClientUiToolsConfig(),
    onToggleUiTool: (UiToolComponent, Boolean) -> Unit = { _, _ -> },
    onSwitchServerUrl: suspend (url: String, slotHint: ServerUrlSlot?) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onSaveServerPassword: suspend (url: String, password: String) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    onClearServerPassword: (url: String) -> Unit = {},
    onSyncRonovaServer: suspend () -> Result<Unit> = { Result.success(Unit) },
    activeThemeMode: RonovaThemeMode = RonovaThemeMode.CRIMSON,
    onSelectThemeMode: (RonovaThemeMode) -> Unit = {},
    showWelcomeArtwork: Boolean = true,
    onToggleWelcomeArtwork: (Boolean) -> Unit = {},
    completionAlertsEnabled: Boolean = true,
    onToggleCompletionAlerts: (Boolean) -> Unit = {},
    hasPrivateVaultCredential: Boolean = false,
    onOpenPrivateVaultSecurity: (() -> Unit)? = null,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    val coroutineScope = rememberCoroutineScope()
    var notificationPermissionGranted by remember(context) {
        mutableStateOf(GenerationCompletionNotifier.hasNotificationPermission(context))
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        notificationPermissionGranted = granted
    }
    val toggleCompletionAlertsWithPermission: (Boolean) -> Unit = { enabled ->
        onToggleCompletionAlerts(enabled)
        if (enabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !GenerationCompletionNotifier.hasNotificationPermission(context)
        ) {
            runCatching {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    var activeDialog by remember { mutableStateOf<SettingsSubDialog?>(null) }
    var isServerPasswordDialogOpen by remember { mutableStateOf(false) }
    var isServerSwitchingOrSyncing by remember { mutableStateOf(false) }
    var serverConnectionFeedback by remember { mutableStateOf<String?>(null) }
    var pendingTargetSafetyMode by remember { mutableStateOf<SafetyMode?>(null) }
    var pendingModeAfterPinSetup by remember { mutableStateOf<SafetyMode?>(null) }
    var isSafetyPinSetDialogOpen by remember { mutableStateOf(false) }
    var isSafetyActionSubmitting by remember { mutableStateOf(false) }
    var safetyPinDialogError by remember { mutableStateOf<String?>(null) }
    var safetySectionFeedback by remember { mutableStateOf<String?>(null) }
    var isGlobalIndexingSubmitting by remember { mutableStateOf(false) }
    var isPollingGlobalQueue by remember { mutableStateOf(false) }
    var updatingIndexingEngineId by remember { mutableStateOf<String?>(null) }
    var indexingSectionFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(serverState.isConnected, serverState.serverBaseUrl) {
        if (serverState.isConnected) {
            onSyncSafetyStatus()
            onSyncIndexingStatus()
            onSyncMozartStatus()
        }
    }

    LaunchedEffect(serverState.indexingStatus) {
        val status = serverState.indexingStatus
        if (status != null && !status.isIndexing && status.queuedCount == 0) {
            isPollingGlobalQueue = false
        }
    }

    LaunchedEffect(isPollingGlobalQueue, serverState.isConnected) {
        if (isPollingGlobalQueue && serverState.isConnected) {
            repeat(60) {
                delay(3_000L)
                onSyncIndexingStatus()
            }
            isPollingGlobalQueue = false
        }
    }

    val maxContext = serverState.catalog?.contextSize?.takeIf { it > 0 }
        ?: serverState.usageTelemetry.contextSizeLimit.takeIf { it > 0 }
        ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
    val usedContext = serverState.usageTelemetry.contextUsedTokens
    val usageSummary = "${formatCompactTokens(usedContext.toLong())} / ${formatCompactTokens(maxContext.toLong())}"

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = palette.background,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.background)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                            tint = palette.textPrimary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.settingsTitle,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = strings.settingsSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Section: Identity & Usage (flat list directly on obsidian canvas)
                SettingsSectionHeader(title = strings.identityAndUsage)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onOpenLocalProfile)
                        .padding(horizontal = 6.dp, vertical = 10.dp)
                        .testTag("settings_row_local_profile"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    RonovaPresetAvatar(
                        avatarIndex = serverState.avatarIndex,
                        size = 32.dp,
                        showSelectionRing = false
                    )
                    Text(
                        text = strings.localProfile,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = serverState.username.ifBlank { "Set Profile" },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = palette.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                RowDivider()

                SettingsGroupRow(
                    icon = Icons.Default.DataUsage,
                    iconTint = palette.accentFlare,
                    title = strings.usageAndContext,
                    valueText = usageSummary,
                    testTag = "settings_row_usage_context",
                    onClick = onOpenUsageAndContext
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Preferences
                SettingsSectionHeader(title = strings.preferences)

                SettingsGroupRow(
                    icon = Icons.Default.Dns,
                    iconTint = if (serverState.isConnected) StatusSuccessEmerald else palette.accent,
                    title = strings.ronovaServerAndModels,
                    valueText = if (serverState.isConnected) strings.connected else "Setup",
                    testTag = "settings_row_ronova_server",
                    onClick = onOpenRonovaServer
                )

                GeneralServerQuickSwitchCard(
                    serverState = serverState,
                    isSyncing = isServerSwitchingOrSyncing,
                    feedbackMessage = serverConnectionFeedback,
                    onSelectUrl = { targetUrl, slotHint ->
                        serverConnectionFeedback = null
                        coroutineScope.launch {
                            isServerSwitchingOrSyncing = true
                            onSwitchServerUrl(targetUrl, slotHint)
                                .onSuccess {
                                    isServerSwitchingOrSyncing = false
                                    serverConnectionFeedback = "Connected to ${RonovaServerClient.normalizeServerBaseUrl(targetUrl)}"
                                }
                                .onFailure { err ->
                                    isServerSwitchingOrSyncing = false
                                    serverConnectionFeedback = err.localizedMessage ?: "Unable to connect."
                                }
                        }
                    },
                    onSyncNow = {
                        serverConnectionFeedback = null
                        coroutineScope.launch {
                            isServerSwitchingOrSyncing = true
                            onSyncRonovaServer()
                                .onSuccess {
                                    isServerSwitchingOrSyncing = false
                                    serverConnectionFeedback = "Synced with server."
                                }
                                .onFailure { err ->
                                    isServerSwitchingOrSyncing = false
                                    serverConnectionFeedback = err.localizedMessage ?: "Sync failed."
                                }
                        }
                    },
                    onOpenPasswordDialog = { isServerPasswordDialogOpen = true },
                    onClearPassword = {
                        val activeNorm = RonovaServerClient.normalizeServerBaseUrl(serverState.serverBaseUrl)
                        if (activeNorm.isNotBlank()) {
                            onClearServerPassword(activeNorm)
                            serverConnectionFeedback = "Saved password cleared."
                        }
                    },
                    onOpenConfigure = onOpenRonovaServer
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Shield,
                    iconTint = palette.accentFlare,
                    title = strings.ronovaAndRoTeVia,
                    valueText = "Brain • Layers • Blacklist",
                    testTag = "settings_row_ronova_rotevia",
                    onClick = { onOpenRonovaSettings?.invoke() }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Layers,
                    iconTint = if (floatingOverlaySettings.overlayEnabled) StatusSuccessEmerald else palette.accent,
                    title = strings.floatingAssistantAndArc,
                    valueText = "${if (floatingOverlaySettings.overlayEnabled) "ON" else "OFF"} • ${floatingOverlaySettings.floatingMode.displayName}",
                    testTag = "settings_row_floating_assistant",
                    onClick = { activeDialog = SettingsSubDialog.FLOATING_ASSISTANT }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.BugReport,
                    iconTint = GazeGold,
                    title = strings.roteviaAuditLog,
                    valueText = "History & outcomes",
                    testTag = "settings_row_rotevia_audit",
                    onClick = { onOpenRoTeViaAuditLog?.invoke() }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.AutoAwesome,
                    iconTint = palette.accentFlare,
                    title = strings.aiPersona,
                    valueText = "${serverState.personaTraits.size} traits",
                    testTag = "settings_row_ai_persona",
                    onClick = { activeDialog = SettingsSubDialog.AI_PERSONA }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Psychology,
                    iconTint = palette.accentFlare,
                    title = strings.generationAndReasoning,
                    valueText = "${serverState.defaultReasoningMode.chipLabel} • ${formatContextTurnsLabel(serverState.contextWindowTurns)} • T ${String.format(Locale.US, "%.1f", serverState.generationTemperature)}",
                    testTag = "settings_row_generation_reasoning",
                    onClick = { activeDialog = SettingsSubDialog.GENERATION_REASONING }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Language,
                    iconTint = palette.accentFlare,
                    title = strings.appearanceAndLanguage,
                    valueText = "${activeThemeMode.displayName} • ${AppLanguage.fromCode(currentSettings.language).displayName}",
                    testTag = "settings_row_appearance_language",
                    onClick = { activeDialog = SettingsSubDialog.APPEARANCE_LANGUAGE }
                )

                // Theme Engine 5-Theme Selector Strip
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                        .testTag("settings_theme_selector_section"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ColorLens,
                            contentDescription = "Theme",
                            tint = palette.accentFlare,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "App Theme",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = activeThemeMode.displayName,
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted,
                            modifier = Modifier.testTag("settings_active_theme_label")
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RonovaThemeMode.entries.forEach { mode ->
                            val previewPalette = paletteForMode(mode)
                            val isSelected = activeThemeMode == mode
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(
                                        if (isSelected) palette.accent.copy(alpha = 0.22f)
                                        else palette.surfaceCard
                                    )
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) palette.accent else palette.borderSubtle,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelectThemeMode(mode) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp)
                                    .testTag("settings_theme_${mode.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(previewPalette.background)
                                        .border(1.5.dp, previewPalette.accent, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(previewPalette.accent)
                                    )
                                }
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) palette.textPrimary else palette.textMuted,
                                    maxLines = 1
                                )
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = palette.accentFlare,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Welcome Screen Stealth Mode Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onToggleWelcomeArtwork(!showWelcomeArtwork) }
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                        .testTag("settings_show_welcome_artwork_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Visibility,
                        contentDescription = null,
                        tint = if (showWelcomeArtwork) palette.accentFlare else palette.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Show Welcome Artwork",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Display eye illustration on empty chat screen (turn off for minimal stealth)",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = showWelcomeArtwork,
                        onCheckedChange = onToggleWelcomeArtwork,
                        modifier = Modifier.testTag("settings_show_welcome_artwork_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            uncheckedThumbColor = palette.textMuted,
                            uncheckedTrackColor = palette.surfaceElevated
                        )
                    )
                }

                // Completion Alerts (Foreground Haptic & Background Notification for >8s generations)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { toggleCompletionAlertsWithPermission(!completionAlertsEnabled) }
                        .padding(horizontal = 6.dp, vertical = 8.dp)
                        .testTag("settings_completion_alerts_row"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Notifications,
                        contentDescription = null,
                        tint = if (completionAlertsEnabled) palette.accentFlare else palette.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Completion Alerts",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary
                        )
                        val alertSubtext = if (completionAlertsEnabled &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            !notificationPermissionGranted
                        ) {
                            "Foreground haptic pulse active (notification permission not granted)"
                        } else {
                            "Haptic pulse or background notification when long tasks (>8s) finish"
                        }
                        Text(
                            text = alertSubtext,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = completionAlertsEnabled,
                        onCheckedChange = toggleCompletionAlertsWithPermission,
                        modifier = Modifier.testTag("settings_completion_alerts_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            uncheckedThumbColor = palette.textMuted,
                            uncheckedTrackColor = palette.surfaceElevated
                        )
                    )
                }

                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Extension,
                    iconTint = palette.accentFlare,
                    title = strings.skillsAndPlugins,
                    valueText = if (serverState.miyoEnabled) "SilverPlace ON • Collam" else "SilverPlace OFF • Collam",
                    testTag = "settings_row_skills_plugins",
                    onClick = { activeDialog = SettingsSubDialog.SKILLS_PLUGINS }
                )
                RowDivider()
                val activeVoiceSummary = remember(
                    serverState.audioCatalog,
                    serverState.activeVoiceId,
                    serverState.selection.tts
                ) {
                    val item = serverState.resolveActiveVoiceItem()
                    if (item != null) {
                        "${item.personality} • ${item.tier.badgeLabel}"
                    } else if (serverState.activeVoiceId.isNotBlank()) {
                        serverState.activeVoiceId
                    } else {
                        "TTS / STT"
                    }
                }
                SettingsGroupRow(
                    icon = Icons.Default.GraphicEq,
                    iconTint = palette.accentFlare,
                    title = strings.voiceAndAudio,
                    valueText = activeVoiceSummary,
                    testTag = "settings_row_voice_audio",
                    onClick = {
                        if (onOpenVoiceAudioSettings != null) {
                            onOpenVoiceAudioSettings()
                        } else {
                            activeDialog = SettingsSubDialog.VOICE_AUDIO
                        }
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Section: UI Tools (On-Demand Client Specs)
                SettingsSectionHeader(title = strings.uiToolsSection)

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_section_ui_tools")
                ) {
                    UiToolComponent.entries.forEachIndexed { idx, component ->
                        val isEnabled = clientUiToolsConfig.isEnabled(component)
                        val titleText = when (component) {
                            UiToolComponent.CHART -> strings.uiToolCharts
                            UiToolComponent.MERMAID -> strings.uiToolMermaid
                            UiToolComponent.SVG -> strings.uiToolSvg
                            UiToolComponent.CHECKLIST -> strings.uiToolChecklist
                        }
                        val rowIcon = when (component) {
                            UiToolComponent.CHART -> Icons.Default.DataUsage
                            UiToolComponent.MERMAID -> Icons.Default.AutoAwesome
                            UiToolComponent.SVG -> Icons.Default.Extension
                            UiToolComponent.CHECKLIST -> Icons.Default.Check
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { onToggleUiTool(component, !isEnabled) }
                                .padding(horizontal = 6.dp, vertical = 8.dp)
                                .testTag("ui_tool_row_${component.wireName}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = rowIcon,
                                contentDescription = null,
                                tint = if (isEnabled) palette.accentFlare else palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = titleText,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = component.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = isEnabled,
                                onCheckedChange = { checked -> onToggleUiTool(component, checked) },
                                modifier = Modifier.testTag("ui_tool_toggle_${component.wireName}"),
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = palette.onAccent,
                                    checkedTrackColor = palette.accent,
                                    uncheckedThumbColor = palette.textMuted,
                                    uncheckedTrackColor = palette.surfaceElevated
                                )
                            )
                        }
                        if (idx < UiToolComponent.entries.lastIndex) {
                            RowDivider()
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Section: SilverPlace Engines & Mapping
                SettingsSectionHeader(title = "SILVERPLACE ENGINES & MAPPING")

                SilverPlaceEnginesSection(
                    isConnected = serverState.isConnected,
                    indexingStatus = serverState.indexingStatus ?: IndexingStatusResponse(),
                    isTriggering = isGlobalIndexingSubmitting || isPollingGlobalQueue,
                    updatingEngineId = updatingIndexingEngineId,
                    feedbackMessage = indexingSectionFeedback,
                    onSelectEngineModel = { engineId, modelName ->
                        indexingSectionFeedback = null
                        if (!serverState.isConnected) {
                            indexingSectionFeedback = "Connect to Ronova Server first to update model selection."
                            return@SilverPlaceEnginesSection
                        }
                        coroutineScope.launch {
                            updatingIndexingEngineId = engineId
                            onUpdateIndexingConfig(engineId, modelName, null)
                                .onSuccess {
                                    updatingIndexingEngineId = null
                                }
                                .onFailure { err ->
                                    updatingIndexingEngineId = null
                                    indexingSectionFeedback = err.localizedMessage ?: "Unable to update active model."
                                }
                        }
                    },
                    onUpdateEnginePaths = { engineId, updatedPaths ->
                        indexingSectionFeedback = null
                        if (!serverState.isConnected) {
                            indexingSectionFeedback = "Connect to Ronova Server first to update model paths."
                            return@SilverPlaceEnginesSection
                        }
                        coroutineScope.launch {
                            updatingIndexingEngineId = engineId
                            onUpdateIndexingConfig(engineId, null, updatedPaths)
                                .onSuccess {
                                    updatingIndexingEngineId = null
                                }
                                .onFailure { err ->
                                    updatingIndexingEngineId = null
                                    indexingSectionFeedback = err.localizedMessage ?: "Unable to save model path."
                                }
                        }
                    },
                    onTriggerGlobalQueue = {
                        indexingSectionFeedback = null
                        if (!serverState.isConnected) {
                            indexingSectionFeedback = "Connect to Ronova Server first to start SilverPlace queue."
                            return@SilverPlaceEnginesSection
                        }
                        coroutineScope.launch {
                            isGlobalIndexingSubmitting = true
                            onTriggerGlobalIndexing()
                                .onSuccess {
                                    isGlobalIndexingSubmitting = false
                                    isPollingGlobalQueue = true
                                    onSyncIndexingStatus()
                                }
                                .onFailure { err ->
                                    isGlobalIndexingSubmitting = false
                                    indexingSectionFeedback = err.localizedMessage ?: "Unable to start SilverPlace queue."
                                }
                        }
                    }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Mozart Music Engine Status
                SettingsSectionHeader(title = "MOZART MUSIC ENGINE")

                MozartEngineStatusCard(
                    isConnected = serverState.isConnected,
                    engineStatus = serverState.mozartEngineStatus,
                    selectedMusicModel = serverState.selection.music,
                    catalogMusicModels = serverState.catalog?.musicModels.orEmpty(),
                    catalogMusicEngines = serverState.catalog?.musicEngines.orEmpty()
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Safety & Protection
                SettingsSectionHeader(title = "SAFETY & PROTECTION")

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                        .testTag("settings_safety_mode_section"),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shield,
                            contentDescription = "Safety Mode",
                            tint = palette.accentFlare,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Safety Mode",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = serverState.safetyMode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        SafetyMode.entries.forEach { modeOption ->
                            val isSelected = serverState.safetyMode == modeOption
                            FilterChip(
                                selected = isSelected,
                                enabled = !isSafetyActionSubmitting,
                                onClick = {
                                    safetySectionFeedback = null
                                    if (modeOption == serverState.safetyMode) return@FilterChip
                                    if (!serverState.isConnected) {
                                        safetySectionFeedback = "Connect to Ronova Server first to update Safety Mode."
                                        return@FilterChip
                                    }
                                    if (requiresSafetyPinToSwitchMode(serverState.safetyMode, modeOption)) {
                                        safetyPinDialogError = null
                                        if (!serverState.hasSafetyPin) {
                                            pendingModeAfterPinSetup = modeOption
                                            isSafetyPinSetDialogOpen = true
                                        } else {
                                            pendingTargetSafetyMode = modeOption
                                        }
                                    } else {
                                        coroutineScope.launch {
                                            isSafetyActionSubmitting = true
                                            onChangeSafetyMode(modeOption, null)
                                                .onSuccess {
                                                    isSafetyActionSubmitting = false
                                                    safetySectionFeedback = "Safety Mode set to ${modeOption.displayLabel}."
                                                }
                                                .onFailure { err ->
                                                    isSafetyActionSubmitting = false
                                                    val msg = err.localizedMessage ?: "Failed to switch Safety Mode."
                                                    if (msg.contains("pin", ignoreCase = true)) {
                                                        safetyPinDialogError = null
                                                        if (!serverState.hasSafetyPin) {
                                                            pendingModeAfterPinSetup = modeOption
                                                            isSafetyPinSetDialogOpen = true
                                                        } else {
                                                            pendingTargetSafetyMode = modeOption
                                                        }
                                                    } else {
                                                        safetySectionFeedback = msg
                                                    }
                                                }
                                        }
                                    }
                                },
                                label = {
                                    Text(
                                        text = modeOption.displayLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.24f),
                                    selectedLabelColor = palette.textPrimary,
                                    containerColor = palette.surfaceCard,
                                    labelColor = palette.textMuted
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = palette.borderSubtle,
                                    selectedBorderColor = palette.accent
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_safety_mode_${modeOption.wireValue}")
                            )
                        }
                    }

                    if (!safetySectionFeedback.isNullOrBlank()) {
                        Text(
                            text = safetySectionFeedback.orEmpty(),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (safetySectionFeedback.orEmpty().contains("set to", ignoreCase = true) ||
                                safetySectionFeedback.orEmpty().contains("updated", ignoreCase = true)
                            ) {
                                StatusSuccessEmerald
                            } else {
                                StatusErrorCrimson
                            },
                            modifier = Modifier.testTag("settings_safety_feedback_text")
                        )
                    }
                }

                RowDivider()

                // Permanent Read-Only Self-Safety Protection Indicator
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .padding(horizontal = 6.dp, vertical = 10.dp)
                        .testTag("settings_self_safety_always_active"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.VerifiedUser,
                        contentDescription = "Self-Safety Protection Always Active",
                        tint = StatusSuccessEmerald,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Self-Safety Protection: Always Active",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Mandatory crisis & self-harm safeguard enabled in all modes",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Text(
                        text = "Always On",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = StatusSuccessEmerald
                    )
                }

                RowDivider()

                SettingsGroupRow(
                    icon = Icons.Default.Lock,
                    iconTint = if (serverState.hasSafetyPin) StatusSuccessEmerald else palette.accentFlare,
                    title = "Set / Change Safety PIN",
                    valueText = if (serverState.hasSafetyPin) "PIN Active" else "Set 4–6 digits",
                    testTag = "settings_row_safety_pin",
                    onClick = {
                        safetySectionFeedback = null
                        if (!serverState.isConnected) {
                            safetySectionFeedback = "Connect to Ronova Server first to configure your Safety PIN."
                        } else {
                            safetyPinDialogError = null
                            isSafetyPinSetDialogOpen = true
                        }
                    }
                )

                if (onOpenPrivateVaultSecurity != null) {
                    RowDivider()
                    SettingsGroupRow(
                        icon = Icons.Default.Lock,
                        iconTint = if (hasPrivateVaultCredential) StatusSuccessEmerald else palette.accentFlare,
                        title = "Private Vault Security",
                        valueText = if (hasPrivateVaultCredential) "PIN / Biometric" else "Setup Vault",
                        testTag = "settings_row_private_vault_security",
                        onClick = onOpenPrivateVaultSecurity
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Diagnostics
                SettingsSectionHeader(title = "DIAGNOSTICS")

                SettingsGroupRow(
                    icon = Icons.Default.Security,
                    iconTint = palette.accentFlare,
                    title = "Permissions & Diagnostics",
                    valueText = "Mic Meter • App Access",
                    testTag = "settings_row_permissions_diagnostics",
                    onClick = { onOpenPermissionsDiagnostics?.invoke() }
                )

                RowDivider()

                SettingsGroupRow(
                    icon = Icons.Default.BugReport,
                    iconTint = palette.accent,
                    title = "Ronova Log",
                    valueText = "Inspect & Export",
                    testTag = "open_ronova_log_button",
                    onClick = { activeDialog = SettingsSubDialog.DIAGNOSTICS }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Info / About
                SettingsInfoSection()

                Spacer(modifier = Modifier.height(20.dp))
            }
        }
    }

    // Sub-Dialogs
    when (activeDialog) {
        SettingsSubDialog.AI_PERSONA -> {
            AiPersonaEditDialog(
                initialTraits = serverState.personaTraits,
                onSave = { updated ->
                    onSavePersonaTraits(updated)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null }
            )
        }

        SettingsSubDialog.GENERATION_REASONING -> {
            GenerationReasoningDialog(
                initialTemperature = serverState.generationTemperature,
                initialDefaultMode = serverState.defaultReasoningMode,
                initialContextWindowTurns = serverState.contextWindowTurns,
                onSave = { temp, selectedMode, selectedTurns ->
                    val autoTier = selectedMode == ReasoningMode.AUTO
                    if (onSaveGenerationReasoningPreferences != null) {
                        onSaveGenerationReasoningPreferences(temp, selectedMode)
                    } else {
                        onSaveGenerationPreferences(temp, autoTier)
                    }
                    onSaveContextWindowTurns(selectedTurns)
                    onSaveAppSettings(currentSettings.copy(defaultThinkingEnabled = selectedMode.enableThinking))
                    activeDialog = null
                },
                onDismiss = { activeDialog = null }
            )
        }

        SettingsSubDialog.APPEARANCE_LANGUAGE -> {
            AppearanceLanguageDialog(
                currentSettings = currentSettings,
                activeThemeMode = activeThemeMode,
                onSelectThemeMode = onSelectThemeMode,
                onSave = { updated ->
                    onSaveAppSettings(updated)
                    activeDialog = null
                },
                onDismiss = { activeDialog = null }
            )
        }

        SettingsSubDialog.SKILLS_PLUGINS -> {
            SkillsPluginsDialog(
                miyoEnabled = serverState.miyoEnabled,
                onToggleMiyoEnabled = onToggleMiyoEnabled,
                onDismiss = { activeDialog = null }
            )
        }

        SettingsSubDialog.VOICE_AUDIO -> {
            VoiceAudioDialog(
                serverState = serverState,
                onDismiss = { activeDialog = null }
            )
        }

        SettingsSubDialog.FLOATING_ASSISTANT -> {
            FloatingAssistantSettingsDialog(
                overlaySettings = floatingOverlaySettings,
                catalogModels = serverState.catalog?.llmModels.orEmpty(),
                onToggleOverlay = onToggleFloatingOverlay,
                onSelectMode = onSelectFloatingMode,
                onSelectQuickChatModel = onSelectQuickChatModel,
                onSelectThinkingLevel = onSelectQuickChatThinking,
                onOpenPermissions = {
                    activeDialog = null
                    onOpenPermissionsDiagnostics?.invoke()
                },
                onDismiss = { activeDialog = null }
            )
        }

        SettingsSubDialog.DIAGNOSTICS -> {
            RonovaLogDialog(onDismiss = { activeDialog = null })
        }

        null -> Unit
    }

    pendingTargetSafetyMode?.let { targetMode ->
        val leavingKids = serverState.safetyMode == SafetyMode.KIDS && targetMode != SafetyMode.KIDS
        val title = if (leavingKids && targetMode != SafetyMode.NSFW) {
            "Exit Kids Mode"
        } else {
            "Verify Safety PIN"
        }
        val subtitle = if (!serverState.hasSafetyPin) {
            "A Safety PIN is required to switch to ${targetMode.displayLabel}. Enter your PIN or configure one in Set / Change Safety PIN first."
        } else {
            "Enter your 4–6 digit Safety PIN to switch Safety Mode to ${targetMode.displayLabel}."
        }
        SafetyPinDialog(
            mode = SafetyPinDialogMode.VERIFY_TO_SWITCH,
            title = title,
            subtitle = subtitle,
            confirmLabel = "Switch Mode",
            isSubmitting = isSafetyActionSubmitting,
            externalError = safetyPinDialogError,
            onDismiss = {
                pendingTargetSafetyMode = null
                safetyPinDialogError = null
            },
            onSubmitVerify = { enteredPin ->
                coroutineScope.launch {
                    isSafetyActionSubmitting = true
                    safetyPinDialogError = null
                    onChangeSafetyMode(targetMode, enteredPin)
                        .onSuccess {
                            isSafetyActionSubmitting = false
                            pendingTargetSafetyMode = null
                            safetySectionFeedback = "Safety Mode set to ${targetMode.displayLabel}."
                        }
                        .onFailure { err ->
                            isSafetyActionSubmitting = false
                            safetyPinDialogError = err.localizedMessage ?: "Incorrect Safety PIN."
                        }
                }
            }
        )
    }

    if (isSafetyPinSetDialogOpen) {
        val queuedTargetMode = pendingModeAfterPinSetup
        SafetyPinDialog(
            mode = SafetyPinDialogMode.SET_OR_CHANGE_PIN,
            title = when {
                queuedTargetMode != null -> "Create Safety PIN First"
                serverState.hasSafetyPin -> "Change Safety PIN"
                else -> "Set Safety PIN"
            },
            subtitle = if (queuedTargetMode != null) {
                "Set a 4–6 digit Safety PIN before switching to ${queuedTargetMode.displayLabel}."
            } else {
                "Use a 4 to 6 digit numeric PIN to protect Adult Mode and Kids Mode settings."
            },
            hasExistingPin = serverState.hasSafetyPin,
            confirmLabel = if (queuedTargetMode != null) "Save PIN & Switch" else "Save PIN",
            isSubmitting = isSafetyActionSubmitting,
            externalError = safetyPinDialogError,
            onDismiss = {
                isSafetyPinSetDialogOpen = false
                pendingModeAfterPinSetup = null
                safetyPinDialogError = null
            },
            onSubmitSetPin = { newPin, currentPin ->
                coroutineScope.launch {
                    isSafetyActionSubmitting = true
                    safetyPinDialogError = null
                    onSetSafetyPin(newPin, currentPin)
                        .onSuccess {
                            if (queuedTargetMode != null) {
                                onChangeSafetyMode(queuedTargetMode, newPin)
                                    .onSuccess {
                                        isSafetyActionSubmitting = false
                                        isSafetyPinSetDialogOpen = false
                                        pendingModeAfterPinSetup = null
                                        safetySectionFeedback = "Safety PIN saved and mode set to ${queuedTargetMode.displayLabel}."
                                    }
                                    .onFailure { modeErr ->
                                        isSafetyActionSubmitting = false
                                        isSafetyPinSetDialogOpen = false
                                        pendingModeAfterPinSetup = null
                                        safetySectionFeedback = modeErr.localizedMessage ?: "Safety PIN saved, please tap ${queuedTargetMode.displayLabel} again."
                                    }
                            } else {
                                isSafetyActionSubmitting = false
                                isSafetyPinSetDialogOpen = false
                                safetySectionFeedback = "Safety PIN updated."
                            }
                        }
                        .onFailure { err ->
                            isSafetyActionSubmitting = false
                            safetyPinDialogError = err.localizedMessage ?: "Unable to update Safety PIN."
                        }
                }
            }
        )
    }

    if (isServerPasswordDialogOpen && serverState.serverBaseUrl.isNotBlank()) {
        val activeUrl = RonovaServerClient.normalizeServerBaseUrl(serverState.serverBaseUrl)
        ServerPasswordDialog(
            serverUrl = activeUrl,
            title = if (serverState.hasSavedPasswordForActiveUrl) "Update Server Password" else "Set Server Password",
            subtitle = "Saved passwords are encrypted per server URL and attached automatically as Authorization: Bearer.",
            hasExistingPassword = serverState.hasSavedPasswordForActiveUrl,
            confirmLabel = "Save & Sync",
            onSave = { newPassword ->
                isServerPasswordDialogOpen = false
                coroutineScope.launch {
                    isServerSwitchingOrSyncing = true
                    onSaveServerPassword(activeUrl, newPassword)
                        .onSuccess {
                            isServerSwitchingOrSyncing = false
                            serverConnectionFeedback = "Password updated and server synced."
                        }
                        .onFailure { err ->
                            isServerSwitchingOrSyncing = false
                            serverConnectionFeedback = err.localizedMessage ?: "Password saved; sync failed."
                        }
                }
            },
            onClear = {
                isServerPasswordDialogOpen = false
                onClearServerPassword(activeUrl)
                serverConnectionFeedback = "Saved password cleared."
            },
            onDismiss = { isServerPasswordDialogOpen = false }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GeneralServerQuickSwitchCard(
    serverState: RonovaServerState,
    isSyncing: Boolean,
    feedbackMessage: String?,
    onSelectUrl: (String, ServerUrlSlot?) -> Unit,
    onSyncNow: () -> Unit,
    onOpenPasswordDialog: () -> Unit,
    onClearPassword: () -> Unit,
    onOpenConfigure: () -> Unit
) {
    val palette = ronovaPalette
    val activeNorm = RonovaServerClient.normalizeServerBaseUrl(serverState.serverBaseUrl)
    val localNorm = RonovaServerClient.normalizeServerBaseUrl(serverState.localServerUrl)
    val remoteNorm = RonovaServerClient.normalizeServerBaseUrl(serverState.remoteServerUrl)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .testTag("settings_server_quick_switch_card"),
        colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
        border = BorderStroke(1.dp, palette.borderSubtle),
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                isSyncing -> palette.accentFlare
                                serverState.isConnected -> StatusSuccessEmerald
                                else -> StatusWarningOrange
                            }
                        )
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (activeNorm.isNotBlank()) activeNorm else "No active server URL",
                        style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                        color = if (activeNorm.isNotBlank()) palette.textPrimary else palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("settings_active_server_url_text")
                    )
                    Text(
                        text = when {
                            isSyncing -> "Connecting..."
                            serverState.isConnected -> "Connected • ${serverState.activeServerSlot?.label ?: "Server"}"
                            activeNorm.isNotBlank() -> "Disconnected"
                            else -> "Configure Local or Remote URL"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                }
                IconButton(
                    onClick = {
                        if (activeNorm.isNotBlank()) onSyncNow() else onOpenConfigure()
                    },
                    enabled = !isSyncing,
                    modifier = Modifier.testTag("settings_sync_server_button")
                ) {
                    if (isSyncing) {
                        CircularProgressIndicator(
                            color = palette.accentFlare,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Sync Server",
                            tint = palette.accentFlare,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (localNorm.isNotBlank() || remoteNorm.isNotBlank() || serverState.savedServerPresets.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (localNorm.isNotBlank()) {
                        val selected = activeNorm.equals(localNorm, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            enabled = !isSyncing,
                            onClick = { onSelectUrl(localNorm, ServerUrlSlot.LOCAL) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Home,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = if (serverState.hasPasswordFor(localNorm)) "Local 🔒" else "Local",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.24f),
                                selectedLabelColor = palette.textPrimary,
                                containerColor = palette.surfaceElevated,
                                labelColor = palette.textMuted
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = palette.borderSubtle,
                                selectedBorderColor = palette.accent
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("settings_switch_local_button")
                        )
                    }

                    if (remoteNorm.isNotBlank()) {
                        val selected = activeNorm.equals(remoteNorm, ignoreCase = true)
                        FilterChip(
                            selected = selected,
                            enabled = !isSyncing,
                            onClick = { onSelectUrl(remoteNorm, ServerUrlSlot.REMOTE) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Public,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = if (serverState.hasPasswordFor(remoteNorm)) "Remote 🔒" else "Remote",
                                    style = MaterialTheme.typography.labelMedium
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.24f),
                                selectedLabelColor = palette.textPrimary,
                                containerColor = palette.surfaceElevated,
                                labelColor = palette.textMuted
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = palette.borderSubtle,
                                selectedBorderColor = palette.accent
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("settings_switch_remote_button")
                        )
                    }

                    serverState.savedServerPresets.forEach { preset ->
                        val isSameAsSlot = preset.url.equals(localNorm, ignoreCase = true) ||
                            preset.url.equals(remoteNorm, ignoreCase = true)
                        if (!isSameAsSlot) {
                            val selected = activeNorm.equals(preset.url, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                enabled = !isSyncing,
                                onClick = { onSelectUrl(preset.url, preset.slot) },
                                label = {
                                    Text(
                                        text = if (serverState.hasPasswordFor(preset.url)) "${preset.label} 🔒" else preset.label,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.24f),
                                    selectedLabelColor = palette.textPrimary,
                                    containerColor = palette.surfaceElevated,
                                    labelColor = palette.textMuted
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = selected,
                                    borderColor = palette.borderSubtle,
                                    selectedBorderColor = palette.accent
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_preset_chip_${preset.id}")
                            )
                        }
                    }
                }
            }

            if (activeNorm.isNotBlank()) {
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = if (serverState.hasSavedPasswordForActiveUrl) StatusSuccessEmerald else palette.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (serverState.hasSavedPasswordForActiveUrl) {
                            "Password saved"
                        } else {
                            "No server password saved"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (serverState.hasSavedPasswordForActiveUrl) palette.textPrimary else palette.textMuted,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onOpenPasswordDialog,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("settings_update_server_password_button")
                    ) {
                        Text(
                            text = if (serverState.hasSavedPasswordForActiveUrl) "Update" else "Set",
                            color = palette.accentFlare
                        )
                    }
                    if (serverState.hasSavedPasswordForActiveUrl) {
                        TextButton(
                            onClick = onClearPassword,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("settings_clear_server_password_button")
                        ) {
                            Text("Clear", color = StatusErrorCrimson)
                        }
                    }
                }
            }

            if (!feedbackMessage.isNullOrBlank()) {
                Text(
                    text = feedbackMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (feedbackMessage.contains("Connected", ignoreCase = true) ||
                        feedbackMessage.contains("Synced", ignoreCase = true) ||
                        feedbackMessage.contains("updated", ignoreCase = true) ||
                        feedbackMessage.contains("cleared", ignoreCase = true)
                    ) {
                        StatusSuccessEmerald
                    } else {
                        StatusErrorCrimson
                    },
                    modifier = Modifier.testTag("settings_server_feedback_text")
                )
            }
        }
    }
}

@Composable
private fun SilverPlaceEnginesSection(
    isConnected: Boolean,
    indexingStatus: IndexingStatusResponse,
    isTriggering: Boolean,
    updatingEngineId: String?,
    feedbackMessage: String?,
    onSelectEngineModel: (engineId: String, model: String) -> Unit,
    onUpdateEnginePaths: (engineId: String, paths: List<String>) -> Unit,
    onTriggerGlobalQueue: () -> Unit
) {
    val palette = ronovaPalette
    val isQueueActive = isTriggering || indexingStatus.isIndexing
    val queuedCount = indexingStatus.queuedCount
    var expandedEngineIds by remember { mutableStateOf(emptySet<String>()) }
    var addPathTargetEngine by remember { mutableStateOf<IndexingEngineInfo?>(null) }
    var draftPathInput by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 2.dp)
            .testTag("settings_silverplace_section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        indexingStatus.engines.forEach { engine ->
            val isExpanded = engine.id in expandedEngineIds
            IndexingEngineCard(
                engine = engine,
                isConnected = isConnected,
                isExpanded = isExpanded,
                isSaving = updatingEngineId == engine.id,
                onToggleExpand = {
                    expandedEngineIds = if (isExpanded) {
                        expandedEngineIds - engine.id
                    } else {
                        expandedEngineIds + engine.id
                    }
                },
                onSelectModel = { model -> onSelectEngineModel(engine.id, model) },
                onOpenAddPath = {
                    draftPathInput = ""
                    addPathTargetEngine = engine
                },
                onRemovePath = { pathToRemove ->
                    onUpdateEnginePaths(engine.id, engine.resolvedPaths - pathToRemove)
                }
            )
        }

        val triggerInteraction = remember { MutableInteractionSource() }
        val isPressed by triggerInteraction.collectIsPressedAsState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(if (isQueueActive) palette.surfaceCard else palette.surfaceElevated)
                .border(
                    width = 1.dp,
                    color = if (!isQueueActive && isPressed) palette.accent else palette.borderSubtle,
                    shape = RoundedCornerShape(12.dp)
                )
                .clickable(
                    interactionSource = triggerInteraction,
                    indication = null,
                    enabled = !isQueueActive,
                    onClick = onTriggerGlobalQueue
                )
                .padding(horizontal = 14.dp, vertical = 10.dp)
                .testTag("settings_start_indexing_queue_button"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            if (isQueueActive) {
                CircularProgressIndicator(
                    color = palette.textMuted,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (queuedCount > 0) "Indexing ($queuedCount waiting)..." else "Indexing...",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = palette.textMuted
                )
            } else {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Start SilverPlace Queue Now",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    if (queuedCount > 0) {
                        Text(
                            text = "$queuedCount ${if (queuedCount == 1) "file" else "files"} waiting across workspaces",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                    }
                }
            }
        }

        if (!feedbackMessage.isNullOrBlank()) {
            Text(
                text = feedbackMessage,
                style = MaterialTheme.typography.bodySmall,
                color = StatusErrorCrimson,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .testTag("settings_indexing_feedback_text")
            )
        }
    }

    addPathTargetEngine?.let { target ->
        AlertDialog(
            onDismissRequest = { addPathTargetEngine = null },
            containerColor = palette.surfaceCard,
            titleContentColor = palette.textPrimary,
            textContentColor = palette.textPrimary,
            modifier = Modifier.testTag("indexing_add_path_dialog"),
            title = {
                Text(
                    text = "Add Path / Folder",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Add a model file or folder path for ${target.displayLabel}.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                    OutlinedTextField(
                        value = draftPathInput,
                        onValueChange = { draftPathInput = it },
                        label = { Text("Folder or Model Path") },
                        placeholder = { Text("/opt/models/${target.modelName}") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = palette.accent,
                            unfocusedBorderColor = palette.borderSubtle,
                            focusedLabelColor = palette.accent,
                            unfocusedLabelColor = palette.textMuted,
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary,
                            focusedContainerColor = palette.surfaceElevated,
                            unfocusedContainerColor = palette.surfaceElevated,
                            cursorColor = palette.accent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("indexing_add_path_input")
                    )
                }
            },
            confirmButton = {
                val cleanDraft = draftPathInput.trim()
                Button(
                    onClick = {
                        if (cleanDraft.isNotEmpty()) {
                            onUpdateEnginePaths(
                                target.id,
                                (target.resolvedPaths + cleanDraft).distinct()
                            )
                            addPathTargetEngine = null
                        }
                    },
                    enabled = cleanDraft.isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.surfaceElevated,
                        contentColor = palette.textPrimary
                    ),
                    border = BorderStroke(1.dp, palette.accent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("indexing_add_path_save_button")
                ) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { addPathTargetEngine = null },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = palette.textMuted)
                }
            }
        )
    }
}

@Composable
private fun IndexingEngineCard(
    engine: IndexingEngineInfo,
    isConnected: Boolean,
    isExpanded: Boolean,
    isSaving: Boolean,
    onToggleExpand: () -> Unit,
    onSelectModel: (String) -> Unit,
    onOpenAddPath: () -> Unit,
    onRemovePath: (String) -> Unit
) {
    val palette = ronovaPalette
    val statusColor = if (engine.isReady) StatusSuccessEmerald else StatusWarningOrange
    val statusLabel = if (engine.isReady) "Ready" else "Not Found"
    val resolvedPaths = engine.resolvedPaths
    val summaryPath = when {
        resolvedPaths.size > 1 -> "${resolvedPaths.first()} (+${resolvedPaths.size - 1} more)"
        resolvedPaths.size == 1 -> resolvedPaths.first()
        isConnected -> "No path configured"
        else -> "Connect server to inspect"
    }
    val headerInteraction = remember { MutableInteractionSource() }
    val isHeaderPressed by headerInteraction.collectIsPressedAsState()
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        label = "indexing_card_chevron"
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (isExpanded) palette.surfaceElevated else palette.surfaceCard)
            .border(
                width = 1.dp,
                color = if (isExpanded || isHeaderPressed) palette.accent else palette.borderSubtle,
                shape = RoundedCornerShape(12.dp)
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(
                    interactionSource = headerInteraction,
                    indication = null,
                    onClick = onToggleExpand
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("settings_indexing_engine_${engine.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = engine.displayLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = engine.modelName,
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = summaryPath,
                    style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor
                )
                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = if (isExpanded) "Collapse ${engine.displayLabel}" else "Expand ${engine.displayLabel}",
                    tint = palette.textMuted,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(chevronRotation)
                )
            }
        }

        AnimatedVisibility(visible = isExpanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                if (isSaving) {
                    LinearProgressIndicator(
                        color = palette.accent,
                        trackColor = palette.surfaceCard,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Active Model Dropdown/Selector
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Active Model",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                    var modelMenuExpanded by remember { mutableStateOf(false) }
                    val selectorInteraction = remember { MutableInteractionSource() }
                    val isSelectorPressed by selectorInteraction.collectIsPressedAsState()
                    val availableModels = engine.resolvedAvailableModels
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surfaceCard)
                                .border(
                                    width = 1.dp,
                                    color = if (modelMenuExpanded || isSelectorPressed) palette.accent else palette.borderSubtle,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable(
                                    interactionSource = selectorInteraction,
                                    indication = null,
                                    enabled = !isSaving
                                ) {
                                    modelMenuExpanded = true
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                                .testTag("indexing_model_selector_${engine.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = engine.modelName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = "Select active model",
                                tint = palette.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = modelMenuExpanded,
                            onDismissRequest = { modelMenuExpanded = false },
                            containerColor = palette.surfaceCard
                        ) {
                            if (availableModels.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("No models discovered", color = palette.textMuted) },
                                    onClick = { modelMenuExpanded = false },
                                    enabled = false
                                )
                            } else {
                                availableModels.forEach { candidate ->
                                    val isCurrent = candidate == engine.modelName
                                    DropdownMenuItem(
                                        text = {
                                            Text(
                                                text = candidate,
                                                color = if (isCurrent) palette.textPrimary else palette.textMuted,
                                                fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal
                                            )
                                        },
                                        trailingIcon = if (isCurrent) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = StatusSuccessEmerald,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                        onClick = {
                                            modelMenuExpanded = false
                                            if (!isCurrent) {
                                                onSelectModel(candidate)
                                            }
                                        },
                                        modifier = Modifier.testTag("indexing_model_option_${engine.id}_$candidate")
                                    )
                                }
                            }
                        }
                    }
                }

                // Configured Paths / Folders
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Configured Paths",
                            style = MaterialTheme.typography.labelSmall,
                            color = palette.textMuted
                        )
                        val addPathInteraction = remember { MutableInteractionSource() }
                        val isAddPathPressed by addPathInteraction.collectIsPressedAsState()
                        Row(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(palette.surfaceCard)
                                .border(
                                    width = 1.dp,
                                    color = if (isAddPathPressed) palette.accent else palette.borderSubtle,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable(
                                    interactionSource = addPathInteraction,
                                    indication = null,
                                    enabled = !isSaving,
                                    onClick = onOpenAddPath
                                )
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("indexing_add_path_${engine.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = palette.textPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "Add Path / Folder",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textPrimary
                            )
                        }
                    }

                    if (resolvedPaths.isEmpty()) {
                        Text(
                            text = "No folders configured yet. Tap + Add Path / Folder to discover models.",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    } else {
                        resolvedPaths.forEachIndexed { index, pathValue ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.surfaceCard)
                                    .border(1.dp, palette.borderSubtle, RoundedCornerShape(8.dp))
                                    .padding(start = 10.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = pathValue,
                                    style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onRemovePath(pathValue) },
                                    enabled = !isSaving,
                                    modifier = Modifier.testTag("indexing_remove_path_${engine.id}_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove path $pathValue",
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MozartEngineStatusCard(
    isConnected: Boolean,
    engineStatus: MozartEngineStatus?,
    selectedMusicModel: String,
    catalogMusicModels: List<CatalogEntry>,
    catalogMusicEngines: List<CatalogEntry>
) {
    val palette = ronovaPalette
    val resolvedModelsDir = engineStatus?.modelsDir?.takeIf { it.isNotBlank() }
        ?: catalogMusicModels.firstOrNull()?.path?.takeIf { it.isNotBlank() }
        ?: catalogMusicEngines.firstOrNull()?.path?.takeIf { it.isNotBlank() }
        ?: if (isConnected) "Default server models directory" else "Connect server to inspect"

    val resolvedActiveModel = engineStatus?.activeModel?.takeIf { it.isNotBlank() }
        ?: selectedMusicModel.takeIf { it.isNotBlank() && !it.equals(RonovaUserSelection.AUTO, ignoreCase = true) }
        ?: catalogMusicModels.firstOrNull()?.name?.takeIf { it.isNotBlank() }
        ?: engineStatus?.availableModels?.firstOrNull()?.takeIf { it.isNotBlank() }
        ?: "acestep-v1.5-xl-turbo"

    val resolvedReady = engineStatus?.isReady
        ?: (isConnected && (catalogMusicEngines.isNotEmpty() || catalogMusicModels.isNotEmpty()))
    val resolvedDevice = engineStatus?.device?.takeIf { it.isNotBlank() }
        ?: if (isConnected) "Auto" else "Offline"

    val statusColor = when {
        resolvedReady -> StatusSuccessEmerald
        isConnected -> StatusWarningOrange
        else -> palette.textMuted
    }
    val statusLabel = when {
        resolvedReady -> "Ready"
        isConnected -> "Standby"
        else -> "Offline"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(palette.surfaceCard)
            .border(1.dp, palette.borderSubtle, RoundedCornerShape(12.dp))
            .padding(12.dp)
            .testTag("settings_mozart_engine_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = "Mozart Music Engine",
                tint = palette.accentFlare,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = engineStatus?.engineName?.ifBlank { "Mozart" } ?: "Mozart",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = resolvedActiveModel,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.testTag("settings_mozart_ready_badge")
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor)
                )
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = statusColor
                )
            }
        }

        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Device",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted
            )
            Text(
                text = resolvedDevice,
                style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("settings_mozart_device_text")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Models Dir",
                style = MaterialTheme.typography.labelSmall,
                color = palette.textMuted,
                modifier = Modifier.padding(end = 12.dp)
            )
            Text(
                text = resolvedModelsDir,
                style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag("settings_mozart_models_dir_text")
            )
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    val palette = ronovaPalette
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        color = palette.textMuted,
        modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp)
    )
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        thickness = 0.5.dp,
        color = Color.White.copy(alpha = 0.08f),
        modifier = Modifier.padding(horizontal = 6.dp)
    )
}

@Composable
private fun SettingsGroupRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    valueText: String? = null,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = ronovaPalette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!valueText.isNullOrBlank()) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                color = palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 128.dp)
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = palette.textMuted,
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AiPersonaEditDialog(
    initialTraits: Set<String>,
    onSave: (Set<String>) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    val presetTraits = remember {
        listOf("Technical", "Concise", "Creative", "Formal", "Analytical", "Direct", "Sovereign")
    }
    var selectedTraits by remember { mutableStateOf(initialTraits) }
    var customTrait by remember { mutableStateOf("") }
    val allDisplayedTraits = remember(presetTraits, selectedTraits) {
        (presetTraits + selectedTraits).distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text("AI Persona") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Select style traits or add a custom persona directive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    allDisplayedTraits.forEach { trait ->
                        val isSelected = trait in selectedTraits
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                selectedTraits = if (isSelected) {
                                    selectedTraits - trait
                                } else {
                                    selectedTraits + trait
                                }
                            },
                            label = { Text(trait) },
                            modifier = Modifier.heightIn(min = 48.dp),
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                selectedLabelColor = palette.textPrimary,
                                containerColor = Color.White.copy(alpha = 0.05f),
                                labelColor = palette.textMuted
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = isSelected,
                                borderColor = Color.Transparent,
                                selectedBorderColor = Color.Transparent
                            )
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    TextField(
                        value = customTrait,
                        onValueChange = { customTrait = it },
                        label = { Text("Custom Trait") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        colors = TextFieldDefaults.colors(
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                            focusedContainerColor = Color.White.copy(alpha = 0.05f),
                            unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
                            focusedTextColor = palette.textPrimary,
                            unfocusedTextColor = palette.textPrimary,
                            focusedLabelColor = palette.accentFlare,
                            unfocusedLabelColor = palette.textMuted,
                            cursorColor = palette.accentFlare
                        ),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = {
                            val clean = customTrait.trim()
                            if (clean.isNotEmpty()) {
                                selectedTraits = selectedTraits + clean
                                customTrait = ""
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = "Add Trait",
                            tint = palette.accentFlare
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedTraits) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        }
    )
}

private fun formatContextTurnsLabel(turns: Int): String {
    return if (turns <= 0) "All turns" else "${turns}T"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GenerationReasoningDialog(
    initialTemperature: Float,
    initialDefaultMode: ReasoningMode,
    initialContextWindowTurns: Int = RonovaServerState.DEFAULT_CONTEXT_WINDOW_TURNS,
    onSave: (temperature: Float, defaultReasoningMode: ReasoningMode, contextWindowTurns: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    var temperature by remember { mutableFloatStateOf(initialTemperature) }
    var selectedMode by remember { mutableStateOf(initialDefaultMode) }
    var selectedContextTurns by remember { mutableIntStateOf(initialContextWindowTurns) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text("Generation & Reasoning") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            selectedMode = if (selectedMode == ReasoningMode.AUTO) {
                                ReasoningMode.MEDIUM
                            } else {
                                ReasoningMode.AUTO
                            }
                        }
                        .padding(horizontal = 4.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Auto Tier Reasoning Defaults",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Flash: Off • Think: Med • Astra: High",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = selectedMode == ReasoningMode.AUTO,
                        onCheckedChange = { checked ->
                            selectedMode = if (checked) ReasoningMode.AUTO else ReasoningMode.MEDIUM
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent
                        )
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Default Reasoning Level",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ReasoningMode.entries.forEach { mode ->
                            val isSelected = selectedMode == mode
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedMode = mode },
                                label = { Text(mode.displayName) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("generation_reasoning_mode_${mode.name}"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                    selectedLabelColor = palette.textPrimary,
                                    containerColor = Color.White.copy(alpha = 0.05f),
                                    labelColor = palette.textMuted
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = Color.Transparent,
                                    selectedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }
                    Text(
                        text = selectedMode.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Context Window Turns",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RonovaServerState.CONTEXT_WINDOW_TURN_OPTIONS.forEach { turnsOption ->
                            val isSelected = selectedContextTurns == turnsOption
                            val chipText = if (turnsOption == 0) "All" else "$turnsOption"
                            FilterChip(
                                selected = isSelected,
                                onClick = { selectedContextTurns = turnsOption },
                                label = { Text(chipText) },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("generation_context_turns_$turnsOption"),
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.22f),
                                    selectedLabelColor = palette.textPrimary,
                                    containerColor = Color.White.copy(alpha = 0.05f),
                                    labelColor = palette.textMuted
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = Color.Transparent,
                                    selectedBorderColor = Color.Transparent
                                )
                            )
                        }
                    }
                    Text(
                        text = if (selectedContextTurns <= 0) {
                            "Sends full conversation history plus system prompt."
                        } else {
                            "Sends last $selectedContextTurns complete turns (${selectedContextTurns * 2} history messages) plus system prompt."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Temperature",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = String.format(Locale.US, "%.2f", temperature),
                            style = RonovaMonospaceStyle.copy(fontWeight = FontWeight.Bold),
                            color = palette.accentFlare
                        )
                    }
                    Slider(
                        value = temperature,
                        onValueChange = { temperature = it },
                        valueRange = 0.0f..2.0f,
                        steps = 19,
                        colors = SliderDefaults.colors(
                            thumbColor = palette.accent,
                            activeTrackColor = palette.accent,
                            inactiveTrackColor = Color.White.copy(alpha = 0.12f)
                        )
                    )
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(StatusSuccessEmerald.copy(alpha = 0.08f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "Infinite Stream Timeout (∞)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = StatusSuccessEmerald
                    )
                    Text(
                        text = "Streaming requests never time out on long reasoning or large prompts (connect 15s, read ∞, call ∞). Tap Stop at any time to abort.",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(temperature, selectedMode, selectedContextTurns) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceLanguageDialog(
    currentSettings: AppSettings,
    activeThemeMode: RonovaThemeMode = RonovaThemeMode.CRIMSON,
    onSelectThemeMode: (RonovaThemeMode) -> Unit = {},
    onSave: (AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    var selectedLanguage by remember { mutableStateOf(AppLanguage.fromCode(currentSettings.language)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text(strings.appearanceAndLanguage) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Theme Palette",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RonovaThemeMode.entries.forEach { mode ->
                            val previewPalette = paletteForMode(mode)
                            val isSelected = activeThemeMode == mode
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(
                                        if (isSelected) palette.accent.copy(alpha = 0.22f)
                                        else palette.surfaceElevated
                                    )
                                    .border(
                                        width = if (isSelected) 1.5.dp else 1.dp,
                                        color = if (isSelected) palette.accent else palette.borderSubtle,
                                        shape = RoundedCornerShape(10.dp)
                                    )
                                    .clickable { onSelectThemeMode(mode) }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                    .testTag("dialog_theme_${mode.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .clip(CircleShape)
                                        .background(previewPalette.background)
                                        .border(1.5.dp, previewPalette.accent, CircleShape)
                                )
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (isSelected) palette.textPrimary else palette.textMuted
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                AppLanguage.entries.forEach { lang ->
                    val isSelected = selectedLanguage == lang
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) palette.accent.copy(alpha = 0.14f) else Color.Transparent
                            )
                            .clickable { selectedLanguage = lang }
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("language_option_${lang.code}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = lang.displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            val dirSubtitle = RonovaLocalization.directionSubtitle(lang, strings)
                            Text(
                                text = dirSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = palette.textMuted
                            )
                        }
                        RadioButton(
                            selected = isSelected,
                            onClick = { selectedLanguage = lang },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = palette.accent,
                                unselectedColor = palette.textMuted
                            )
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(currentSettings.copy(language = selectedLanguage.code)) },
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("save_language_dialog_button")
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(strings.cancel, color = palette.textMuted)
            }
        }
    )
}

@Composable
private fun SkillsPluginsDialog(
    miyoEnabled: Boolean,
    onToggleMiyoEnabled: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text("Skills & Plugins") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onToggleMiyoEnabled(!miyoEnabled) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Extension,
                        contentDescription = null,
                        tint = if (miyoEnabled) palette.accentFlare else palette.textMuted,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "SilverPlace",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "SilverPlace search, retrieval & archive mapping engine",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = miyoEnabled,
                        onCheckedChange = onToggleMiyoEnabled,
                        modifier = Modifier.testTag("skills_silverplace_toggle"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            uncheckedThumbColor = palette.textMuted,
                            uncheckedTrackColor = palette.surfaceElevated
                        )
                    )
                }
                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))
                SkillInfoCard(
                    icon = Icons.Default.SmartToy,
                    name = "Collam",
                    description = "Image generation & editing orchestrator",
                    badge = "Active"
                )
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@Composable
private fun SkillInfoCard(
    icon: ImageVector,
    name: String,
    description: String,
    badge: String
) {
    val palette = ronovaPalette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = palette.accentFlare, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = palette.textPrimary)
            Text(description, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
        Text(
            text = badge,
            style = MaterialTheme.typography.labelSmall,
            color = palette.accentFlare
        )
    }
}

@Composable
private fun VoiceAudioDialog(
    serverState: RonovaServerState,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    val ttsModels = serverState.catalog?.ttsModels?.size ?: 0
    val sttModels = serverState.catalog?.sttModels?.size ?: 0
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text("Voice & Audio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Voice pipeline integration with Ronova Server TTS & STT models is scheduled for the next update.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "TTS Selection: ${serverState.selection.tts} ($ttsModels cataloged)",
                        style = RonovaMonospaceStyle.copy(fontSize = 12.sp),
                        color = palette.textPrimary
                    )
                    Text(
                        text = "STT Selection: ${serverState.selection.stt} ($sttModels cataloged)",
                        style = RonovaMonospaceStyle.copy(fontSize = 12.sp),
                        color = palette.textPrimary
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FloatingAssistantSettingsDialog(
    overlaySettings: FloatingOverlaySettings,
    catalogModels: List<CatalogEntry>,
    onToggleOverlay: (Boolean) -> Unit,
    onSelectMode: (FloatingOverlayMode) -> Unit,
    onSelectQuickChatModel: (String) -> Unit,
    onSelectThinkingLevel: (QuickChatThinkingLevel) -> Unit,
    onOpenPermissions: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    var modelMenuExpanded by remember { mutableStateOf(false) }
    val modelOptions = remember(catalogModels) {
        (listOf(RonovaUserSelection.AUTO) + catalogModels.map { it.name }.filter { it.isNotBlank() }).distinct()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = { Text("Floating Assistant & Arc") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Enable / Disable Floating Overlay
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onToggleOverlay(!overlaySettings.overlayEnabled) }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Enable Floating Orb",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Dynamic Radial Arc over apps, Quick Chat, Translate & Kill Switch",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                    Switch(
                        checked = overlaySettings.overlayEnabled,
                        onCheckedChange = onToggleOverlay,
                        modifier = Modifier.testTag("floating_overlay_enabled_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = palette.onAccent,
                            checkedTrackColor = palette.accent,
                            uncheckedThumbColor = palette.textMuted,
                            uncheckedTrackColor = palette.surfaceElevated
                        )
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                // Floating Mode (Crimson Orb vs Chibi Companion)
                Text(
                    text = "Floating Mode",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accentFlare
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FloatingOverlayMode.entries.forEach { mode ->
                        val selected = overlaySettings.floatingMode == mode
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectMode(mode) },
                            label = { Text(mode.displayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.28f),
                                selectedLabelColor = palette.textPrimary,
                                containerColor = palette.surfaceElevated,
                                labelColor = palette.textMuted
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = palette.borderSubtle,
                                selectedBorderColor = palette.accent
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("floating_mode_${mode.wireValue}")
                        )
                    }
                }

                // Quick Chat Default Model
                Text(
                    text = "Quick Chat Default Model",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accentFlare
                )
                Box {
                    androidx.compose.material3.OutlinedButton(
                        onClick = { modelMenuExpanded = true },
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textPrimary),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("floating_quick_chat_model_selector")
                    ) {
                        Text(
                            text = overlaySettings.quickChatModel,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Select Quick Chat Model",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = modelMenuExpanded,
                        onDismissRequest = { modelMenuExpanded = false },
                        containerColor = palette.surfaceCard
                    ) {
                        modelOptions.forEach { modelName ->
                            DropdownMenuItem(
                                text = { Text(modelName, color = palette.textPrimary) },
                                onClick = {
                                    onSelectQuickChatModel(modelName)
                                    modelMenuExpanded = false
                                },
                                modifier = Modifier.testTag("floating_model_option_$modelName")
                            )
                        }
                    }
                }

                // Thinking Level (low, medium, high)
                Text(
                    text = "Quick Chat Thinking Level",
                    style = MaterialTheme.typography.labelLarge,
                    color = palette.accentFlare
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    QuickChatThinkingLevel.entries.forEach { level ->
                        val selected = overlaySettings.quickChatThinkingLevel == level
                        FilterChip(
                            selected = selected,
                            onClick = { onSelectThinkingLevel(level) },
                            label = { Text(level.displayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = palette.accent.copy(alpha = 0.28f),
                                selectedLabelColor = palette.textPrimary,
                                containerColor = palette.surfaceElevated,
                                labelColor = palette.textMuted
                            ),
                            border = FilterChipDefaults.filterChipBorder(
                                enabled = true,
                                selected = selected,
                                borderColor = palette.borderSubtle,
                                selectedBorderColor = palette.accent
                            ),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("floating_thinking_${level.wireValue}")
                        )
                    }
                }

                androidx.compose.material3.OutlinedButton(
                    onClick = onOpenPermissions,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.accentFlare),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("floating_open_permissions_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Security,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Guided Permissions (Overlay, Alarms, Screen)")
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = palette.accent, contentColor = palette.onAccent),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Done")
            }
        }
    )
}

