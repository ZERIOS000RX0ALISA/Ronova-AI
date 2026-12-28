package com.example.ui.screens.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.DataUsage
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.model.AppLanguage
import com.example.data.model.AppSettings
import com.example.data.model.ReasoningMode
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerState
import com.example.domain.safety.SafetyMode
import com.example.ui.components.RonovaLogDialog
import com.example.ui.components.RonovaPresetAvatar
import com.example.ui.safety.SafetyPinDialog
import com.example.ui.safety.SafetyPinDialogMode
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import kotlinx.coroutines.launch
import java.util.Locale

private enum class SettingsSubDialog {
    AI_PERSONA,
    GENERATION_REASONING,
    APPEARANCE_LANGUAGE,
    SKILLS_PLUGINS,
    VOICE_AUDIO,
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
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val coroutineScope = rememberCoroutineScope()
    var activeDialog by remember { mutableStateOf<SettingsSubDialog?>(null) }
    var pendingTargetSafetyMode by remember { mutableStateOf<SafetyMode?>(null) }
    var pendingModeAfterPinSetup by remember { mutableStateOf<SafetyMode?>(null) }
    var isSafetyPinSetDialogOpen by remember { mutableStateOf(false) }
    var isSafetyActionSubmitting by remember { mutableStateOf(false) }
    var safetyPinDialogError by remember { mutableStateOf<String?>(null) }
    var safetySectionFeedback by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(serverState.isConnected, serverState.serverBaseUrl) {
        if (serverState.isConnected) {
            onSyncSafetyStatus()
        }
    }

    val maxContext = serverState.catalog?.contextSize?.takeIf { it > 0 }
        ?: serverState.usageTelemetry.contextSizeLimit.takeIf { it > 0 }
        ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
    val usedContext = serverState.usageTelemetry.contextUsedTokens
    val usageSummary = "${formatCompactTokens(usedContext.toLong())} / ${formatCompactTokens(maxContext.toLong())}"

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = AbyssObsidian,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AbyssObsidian)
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
                            contentDescription = "Back",
                            tint = PaleSilverIvory
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Identity, telemetry & model preferences",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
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
                SettingsSectionHeader(title = "IDENTITY & USAGE")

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
                        text = "Local Profile",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = PaleSilverIvory,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        text = serverState.username.ifBlank { "Set Profile" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        tint = MutedAsh,
                        modifier = Modifier.size(18.dp)
                    )
                }

                RowDivider()

                SettingsGroupRow(
                    icon = Icons.Default.DataUsage,
                    iconTint = HorizonFlare,
                    title = "Usage & Context",
                    valueText = usageSummary,
                    testTag = "settings_row_usage_context",
                    onClick = onOpenUsageAndContext
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Preferences
                SettingsSectionHeader(title = "PREFERENCES")

                SettingsGroupRow(
                    icon = Icons.Default.Dns,
                    iconTint = if (serverState.isConnected) StatusSuccessEmerald else RonovaCrimson,
                    title = "Ronova Server & Models",
                    valueText = if (serverState.isConnected) "Connected" else "Setup",
                    testTag = "settings_row_ronova_server",
                    onClick = onOpenRonovaServer
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.AutoAwesome,
                    iconTint = HorizonFlare,
                    title = "AI Persona",
                    valueText = "${serverState.personaTraits.size} traits",
                    testTag = "settings_row_ai_persona",
                    onClick = { activeDialog = SettingsSubDialog.AI_PERSONA }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Psychology,
                    iconTint = HorizonFlare,
                    title = "Generation & Reasoning",
                    valueText = "${serverState.defaultReasoningMode.chipLabel} • ${formatContextTurnsLabel(serverState.contextWindowTurns)} • T ${String.format(Locale.US, "%.1f", serverState.generationTemperature)}",
                    testTag = "settings_row_generation_reasoning",
                    onClick = { activeDialog = SettingsSubDialog.GENERATION_REASONING }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Language,
                    iconTint = HorizonFlare,
                    title = "Appearance & Language",
                    valueText = AppLanguage.fromCode(currentSettings.language).displayName,
                    testTag = "settings_row_appearance_language",
                    onClick = { activeDialog = SettingsSubDialog.APPEARANCE_LANGUAGE }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.Extension,
                    iconTint = HorizonFlare,
                    title = "Skills & Plugins",
                    valueText = if (serverState.miyoEnabled) "Miyo ON • Collam" else "Miyo OFF • Collam",
                    testTag = "settings_row_skills_plugins",
                    onClick = { activeDialog = SettingsSubDialog.SKILLS_PLUGINS }
                )
                RowDivider()
                SettingsGroupRow(
                    icon = Icons.Default.GraphicEq,
                    iconTint = MutedAsh,
                    title = "Voice & Audio",
                    valueText = "TTS / STT",
                    testTag = "settings_row_voice_audio",
                    onClick = { activeDialog = SettingsSubDialog.VOICE_AUDIO }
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
                            tint = HorizonFlare,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Safety Mode",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                                color = PaleSilverIvory
                            )
                            Text(
                                text = serverState.safetyMode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedAsh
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
                                    selectedContainerColor = RonovaCrimson.copy(alpha = 0.24f),
                                    selectedLabelColor = PaleSilverIvory,
                                    containerColor = SmokedCrimsonSlate,
                                    labelColor = MutedAsh
                                ),
                                border = FilterChipDefaults.filterChipBorder(
                                    enabled = true,
                                    selected = isSelected,
                                    borderColor = CrimsonBorderSubtle,
                                    selectedBorderColor = RonovaCrimson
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
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Mandatory crisis & self-harm safeguard enabled in all modes",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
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
                    iconTint = if (serverState.hasSafetyPin) StatusSuccessEmerald else HorizonFlare,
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

                Spacer(modifier = Modifier.height(10.dp))

                // Section: Diagnostics
                SettingsSectionHeader(title = "DIAGNOSTICS")

                SettingsGroupRow(
                    icon = Icons.Default.BugReport,
                    iconTint = RonovaCrimson,
                    title = "Ronova Log",
                    valueText = "Inspect & Export",
                    testTag = "open_ronova_log_button",
                    onClick = { activeDialog = SettingsSubDialog.DIAGNOSTICS }
                )

                Spacer(modifier = Modifier.height(16.dp))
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
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.sp,
        color = MutedAsh,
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
                color = PaleSilverIvory,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (!valueText.isNullOrBlank()) {
            Text(
                text = valueText,
                style = MaterialTheme.typography.bodySmall,
                color = MutedAsh,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 128.dp)
            )
        }
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = MutedAsh,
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
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = { Text("AI Persona") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Select style traits or add a custom persona directive.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh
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
                                selectedContainerColor = RonovaCrimson.copy(alpha = 0.22f),
                                selectedLabelColor = PaleSilverIvory,
                                containerColor = Color.White.copy(alpha = 0.05f),
                                labelColor = MutedAsh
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
                            focusedTextColor = PaleSilverIvory,
                            unfocusedTextColor = PaleSilverIvory,
                            focusedLabelColor = HorizonFlare,
                            unfocusedLabelColor = MutedAsh,
                            cursorColor = HorizonFlare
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
                            tint = HorizonFlare
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(selectedTraits) },
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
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
                Text("Cancel", color = MutedAsh)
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
    var temperature by remember { mutableFloatStateOf(initialTemperature) }
    var selectedMode by remember { mutableStateOf(initialDefaultMode) }
    var selectedContextTurns by remember { mutableIntStateOf(initialContextWindowTurns) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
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
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Flash: Off • Think: Med • Astra: High",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                    }
                    Switch(
                        checked = selectedMode == ReasoningMode.AUTO,
                        onCheckedChange = { checked ->
                            selectedMode = if (checked) ReasoningMode.AUTO else ReasoningMode.MEDIUM
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = RonovaCrimson
                        )
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Default Reasoning Level",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory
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
                                    selectedContainerColor = RonovaCrimson.copy(alpha = 0.22f),
                                    selectedLabelColor = PaleSilverIvory,
                                    containerColor = Color.White.copy(alpha = 0.05f),
                                    labelColor = MutedAsh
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
                        color = MutedAsh
                    )
                }

                HorizontalDivider(thickness = 0.5.dp, color = Color.White.copy(alpha = 0.08f))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Context Window Turns",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory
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
                                    selectedContainerColor = RonovaCrimson.copy(alpha = 0.22f),
                                    selectedLabelColor = PaleSilverIvory,
                                    containerColor = Color.White.copy(alpha = 0.05f),
                                    labelColor = MutedAsh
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
                        color = MutedAsh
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
                            color = PaleSilverIvory
                        )
                        Text(
                            text = String.format(Locale.US, "%.2f", temperature),
                            style = RonovaMonospaceStyle.copy(fontWeight = FontWeight.Bold),
                            color = HorizonFlare
                        )
                    }
                    Slider(
                        value = temperature,
                        onValueChange = { temperature = it },
                        valueRange = 0.0f..2.0f,
                        steps = 19,
                        colors = SliderDefaults.colors(
                            thumbColor = RonovaCrimson,
                            activeTrackColor = RonovaCrimson,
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
                        color = MutedAsh
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(temperature, selectedMode, selectedContextTurns) },
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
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
                Text("Cancel", color = MutedAsh)
            }
        }
    )
}

@Composable
private fun AppearanceLanguageDialog(
    currentSettings: AppSettings,
    onSave: (AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedLanguage by remember { mutableStateOf(AppLanguage.fromCode(currentSettings.language)) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = { Text("Appearance & Language") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Ronova Obsidian",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Obsidian & Crimson theme active",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(AbyssObsidian)
                        )
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(RonovaCrimson)
                        )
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
                                if (isSelected) RonovaCrimson.copy(alpha = 0.14f) else Color.Transparent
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
                                color = PaleSilverIvory
                            )
                            val dirSubtitle = when (lang) {
                                AppLanguage.SYSTEM -> "Follows Android system language"
                                AppLanguage.ENGLISH -> "Left-to-Right (LTR) interface"
                                AppLanguage.ARABIC -> "Right-to-Left (RTL) interface"
                            }
                            Text(
                                text = dirSubtitle,
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = MutedAsh
                            )
                        }
                        RadioButton(
                            selected = isSelected,
                            onClick = { selectedLanguage = lang },
                            colors = RadioButtonDefaults.colors(
                                selectedColor = RonovaCrimson,
                                unselectedColor = MutedAsh
                            )
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(currentSettings.copy(language = selectedLanguage.code)) },
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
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
                Text("Cancel", color = MutedAsh)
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
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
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
                        tint = if (miyoEnabled) HorizonFlare else MutedAsh,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Miyo",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Ronova Server memory & plugin orchestrator",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
                        )
                    }
                    Switch(
                        checked = miyoEnabled,
                        onCheckedChange = onToggleMiyoEnabled,
                        modifier = Modifier.testTag("skills_miyo_toggle"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = RonovaCrimson,
                            uncheckedThumbColor = MutedAsh,
                            uncheckedTrackColor = ElevatedCrimsonSlate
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
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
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
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .padding(horizontal = 6.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = HorizonFlare, modifier = Modifier.size(20.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = PaleSilverIvory)
            Text(description, style = MaterialTheme.typography.bodySmall, color = MutedAsh)
        }
        Text(
            text = badge,
            style = MaterialTheme.typography.labelSmall,
            color = HorizonFlare
        )
    }
}

@Composable
private fun VoiceAudioDialog(
    serverState: RonovaServerState,
    onDismiss: () -> Unit
) {
    val ttsModels = serverState.catalog?.ttsModels?.size ?: 0
    val sttModels = serverState.catalog?.sttModels?.size ?: 0
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = SmokedCrimsonSlate,
        titleContentColor = PaleSilverIvory,
        textContentColor = PaleSilverIvory,
        title = { Text("Voice & Audio") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Voice pipeline integration with Ronova Server TTS & STT models is scheduled for the next update.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MutedAsh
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
                        color = PaleSilverIvory
                    )
                    Text(
                        text = "STT Selection: ${serverState.selection.stt} ($sttModels cataloged)",
                        style = RonovaMonospaceStyle.copy(fontSize = 12.sp),
                        color = PaleSilverIvory
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                colors = ButtonDefaults.buttonColors(containerColor = RonovaCrimson, contentColor = Color.White),
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Close")
            }
        }
    )
}
