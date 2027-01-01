package com.example.ui.rotevia

import androidx.activity.compose.BackHandler
import com.example.localization.LocalAppStrings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.agent.InstalledAppInfo
import com.example.domain.rotevia.CalibratedSendProfile
import com.example.domain.rotevia.RonovaSettings
import com.example.domain.rotevia.ScheduledNote
import com.example.domain.rotevia.ShizukuStatus
import com.example.domain.rotevia.isLocalHomeNetworkUrl
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun RonovaSettingsScreen(
    initialSettings: RonovaSettings,
    serverBaseUrl: String,
    shizukuStatus: ShizukuStatus,
    installedApps: List<InstalledAppInfo>,
    schedules: List<ScheduledNote>,
    hasStoredAutoUnlockPin: Boolean,
    onSyncSettings: suspend () -> Result<RonovaSettings>,
    onSaveSettings: suspend (RonovaSettings) -> Result<RonovaSettings>,
    onRequestShizukuPermission: () -> Unit,
    onSaveAutoUnlockPin: (String) -> Boolean,
    onClearAutoUnlockPin: () -> Unit,
    onCreateSchedule: suspend (rawNote: String, preApproved: Boolean, executionTarget: String) -> Result<ScheduledNote>,
    onDeleteSchedule: suspend (String) -> Result<Unit>,
    onTriggerKillSwitch: () -> Unit,
    onOpenAuditLog: () -> Unit,
    onBack: () -> Unit
) {
    val palette = ronovaPalette
    BackHandler(onBack = onBack)
    val scope = rememberCoroutineScope()
    var settings by remember(initialSettings) { mutableStateOf(initialSettings) }
    val latestSettings by rememberUpdatedState(settings)
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    var showBlacklistDialog by remember { mutableStateOf(false) }
    var showCalibrateDialog by remember { mutableStateOf(false) }
    var editingProfile by remember { mutableStateOf<CalibratedSendProfile?>(null) }
    var showAutoUnlockPinDialog by remember { mutableStateOf(false) }
    var showAddScheduleDialog by remember { mutableStateOf(false) }

    val isLocalNet = remember(serverBaseUrl) { isLocalHomeNetworkUrl(serverBaseUrl) }

    LaunchedEffect(Unit) {
        onSyncSettings().onSuccess { settings = it }
    }

    fun persist(updated: RonovaSettings) {
        settings = updated
        scope.launch {
            isSaving = true
            feedbackMessage = null
            onSaveSettings(updated)
                .onSuccess {
                    settings = it
                    feedbackMessage = "Saved to Ronova"
                }
                .onFailure { err ->
                    feedbackMessage = err.localizedMessage ?: "Saved locally; server sync failed."
                }
            isSaving = false
        }
    }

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
                val strings = LocalAppStrings.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("ronova_settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                            tint = palette.textPrimary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.ronovaAndRoTeVia,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = if (isSaving) "Syncing..." else feedbackMessage ?: "Brain, RoTeVia, Bridges & Safety",
                            style = MaterialTheme.typography.bodySmall,
                            color = when {
                                feedbackMessage == "Saved to Ronova" -> StatusSuccessEmerald
                                feedbackMessage != null -> StatusWarningOrange
                                else -> palette.textMuted
                            }
                        )
                    }
                    IconButton(
                        onClick = onOpenAuditLog,
                        modifier = Modifier.testTag("ronova_settings_open_audit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.History,
                            contentDescription = "Open RoTeVia Audit Log",
                            tint = palette.accentFlare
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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. BRAIN
                SectionCard(title = "BRAIN", testTag = "ronova_section_brain") {
                    SliderRow(
                        label = "Context Size",
                        valueText = "${settings.brain.contextSize}",
                        value = settings.brain.contextSize.toFloat(),
                        valueRange = 2048f..32768f,
                        onValueChange = { v ->
                            val snapped = ((v / 512f).toInt() * 512).coerceAtLeast(2048)
                            settings = latestSettings.copy(brain = latestSettings.brain.copy(contextSize = snapped))
                        },
                        onValueChangeFinished = {
                            persist(latestSettings)
                        }
                    )
                    ToggleRow(
                        title = "Prompt Caching",
                        subtitle = "Keep KV cache warm across turns",
                        checked = settings.brain.cachePrompt,
                        testTag = "ronova_brain_cache_prompt",
                        onCheckedChange = { persist(settings.copy(brain = settings.brain.copy(cachePrompt = it))) }
                    )
                    ToggleRow(
                        title = "Auto Compaction",
                        subtitle = "Compact context seamlessly with handoff badge",
                        checked = settings.brain.autoCompaction,
                        testTag = "ronova_brain_auto_compaction",
                        onCheckedChange = { persist(settings.copy(brain = settings.brain.copy(autoCompaction = it))) }
                    )
                    SliderRow(
                        label = "Compaction Trigger",
                        valueText = String.format(Locale.US, "%.0f%%", settings.brain.compactionTriggerRatio * 100f),
                        value = settings.brain.compactionTriggerRatio,
                        valueRange = 0.50f..0.95f,
                        onValueChange = { v ->
                            settings = latestSettings.copy(brain = latestSettings.brain.copy(compactionTriggerRatio = v))
                        },
                        onValueChangeFinished = {
                            persist(latestSettings)
                        }
                    )
                    Text(
                        text = "Startup timeout: ${settings.brain.startupTimeoutSecs}s • Max handoffs: ${settings.brain.maxHandoffs}",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                    if (settings.brain.mmprojPaths.isNotEmpty()) {
                        HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)
                        Text(
                            text = "Vision mmproj Paths",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary
                        )
                        settings.brain.mmprojPaths.forEach { (model, path) ->
                            Text(
                                text = "$model -> $path",
                                style = RonovaMonospaceStyle,
                                color = palette.textMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // 2. ROTEVIA
                SectionCard(title = "ROTEVIA (3-LAYER ENGINE)", testTag = "ronova_section_rotevia") {
                    ToggleRow(
                        title = "Layer 1 • Native Fast-Path",
                        subtitle = "Battery, storage/network, notifications, alarms, safe files",
                        checked = settings.rotevia.nativeLayerEnabled,
                        testTag = "rotevia_toggle_native",
                        onCheckedChange = { persist(settings.copy(rotevia = settings.rotevia.copy(nativeLayerEnabled = it))) }
                    )
                    ToggleRow(
                        title = "Layer 2 • Read-Only Screen",
                        subtitle = "Accessibility tree (read-only) + hybrid ML Kit OCR",
                        checked = settings.rotevia.readLayerEnabled,
                        testTag = "rotevia_toggle_read",
                        onCheckedChange = { persist(settings.copy(rotevia = settings.rotevia.copy(readLayerEnabled = it))) }
                    )
                    ToggleRow(
                        title = "Layer 3 • Shizuku Authority",
                        subtitle = "Approved shell commands & calibrated Send taps",
                        checked = settings.rotevia.authorityLayerEnabled,
                        testTag = "rotevia_toggle_authority",
                        onCheckedChange = { enabled ->
                            if (enabled && shizukuStatus.isBinderAlive && !shizukuStatus.isPermissionGranted) {
                                onRequestShizukuPermission()
                            }
                            persist(latestSettings.copy(rotevia = latestSettings.rotevia.copy(authorityLayerEnabled = enabled)))
                        }
                    )
                    SliderRow(
                        label = "Output Buffer Threshold",
                        valueText = "${settings.rotevia.bufferThresholdChars} chars",
                        value = settings.rotevia.bufferThresholdChars.toFloat(),
                        valueRange = 500f..8000f,
                        sliderTestTag = "rotevia_buffer_threshold_slider",
                        onValueChange = { v ->
                            settings = latestSettings.copy(
                                rotevia = latestSettings.rotevia.copy(bufferThresholdChars = v.toInt())
                            )
                        },
                        onValueChangeFinished = {
                            persist(latestSettings)
                        }
                    )

                    AgentTimeoutRow(
                        timeoutSecs = settings.rotevia.agentTimeoutSecs,
                        onApply = { newTimeoutSecs ->
                            persist(settings.copy(rotevia = settings.rotevia.copy(agentTimeoutSecs = newTimeoutSecs)))
                        }
                    )

                    // Shizuku status badge
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Shizuku Bridge", style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
                            Text(
                                text = shizukuStatus.label,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (shizukuStatus.isPermissionGranted) StatusSuccessEmerald else StatusWarningOrange,
                                modifier = Modifier.testTag("rotevia_shizuku_status_text")
                            )
                        }
                        if (shizukuStatus.isBinderAlive && !shizukuStatus.isPermissionGranted) {
                            OutlinedButton(
                                onClick = onRequestShizukuPermission,
                                border = BorderStroke(1.dp, palette.accent),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("rotevia_request_shizuku_button")
                            ) {
                                Text("Grant", color = palette.accentFlare, maxLines = 1, softWrap = false)
                            }
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                    // App Blacklist button
                    OutlinedButton(
                        onClick = { showBlacklistDialog = true },
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("rotevia_open_blacklist_button")
                    ) {
                        Icon(Icons.Default.Shield, contentDescription = null, tint = StatusErrorCrimson, modifier = Modifier.size(18.dp))
                        Text(
                            text = "  App Blacklist (${settings.rotevia.appBlacklist.size} blocked)",
                            color = palette.textPrimary
                        )
                    }

                    // Calibrated Send Buttons manager
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Calibrated Send Buttons (${settings.rotevia.calibratedActions.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        OutlinedButton(
                            onClick = {
                                editingProfile = null
                                showCalibrateDialog = true
                            },
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("rotevia_add_calibration_button")
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, tint = palette.accentFlare, modifier = Modifier.size(16.dp))
                            Text(
                                text = " Calibrate",
                                color = palette.textPrimary,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    settings.rotevia.calibratedActions.values.forEach { profile ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.surfaceElevated, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(profile.appLabel.ifBlank { profile.packageName }, color = palette.textPrimary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                Text(profile.resourceId.ifBlank { "rel (${profile.relX}, ${profile.relY})" }, color = palette.textMuted, style = RonovaMonospaceStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(
                                onClick = {
                                    val next = settings.rotevia.calibratedActions.toMutableMap()
                                    next.remove(profile.packageName)
                                    persist(settings.copy(rotevia = settings.rotevia.copy(calibratedActions = next)))
                                }
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove calibration", tint = palette.textMuted)
                            }
                        }
                    }

                    // Optional Auto Screen Unlock (OFF by default)
                    ToggleRow(
                        title = "Auto Screen Unlock (Optional)",
                        subtitle = if (hasStoredAutoUnlockPin) "Keystore PIN saved • LAN only" else "Disabled by default",
                        checked = settings.rotevia.autoUnlockEnabled,
                        testTag = "rotevia_toggle_auto_unlock",
                        onCheckedChange = { enabled ->
                            if (enabled && !hasStoredAutoUnlockPin) {
                                showAutoUnlockPinDialog = true
                            } else {
                                persist(settings.copy(rotevia = settings.rotevia.copy(autoUnlockEnabled = enabled)))
                            }
                        }
                    )
                    if (settings.rotevia.autoUnlockEnabled || hasStoredAutoUnlockPin) {
                        OutlinedButton(
                            onClick = { showAutoUnlockPinDialog = true },
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("rotevia_manage_pin_button")
                        ) {
                            Text(if (hasStoredAutoUnlockPin) "Manage Encrypted PIN" else "Set Encrypted PIN", color = palette.textPrimary)
                        }
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = palette.borderSubtle)

                    // Scheduled Notes
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Scheduled Notes (${schedules.size})",
                            style = MaterialTheme.typography.labelMedium,
                            color = palette.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                        OutlinedButton(
                            onClick = { showAddScheduleDialog = true },
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("rotevia_add_schedule_button")
                        ) {
                            Icon(Icons.Default.Schedule, contentDescription = null, tint = palette.accentFlare, modifier = Modifier.size(16.dp))
                            Text(" Add Note", color = palette.textPrimary, maxLines = 1, softWrap = false)
                        }
                    }
                    schedules.forEach { note ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(palette.surfaceElevated, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${note.timeHhMm} • ${note.executionTarget.uppercase()} • ${if (note.preApproved) "Auto" else "Ask"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = palette.accentFlare
                                )
                                Text(
                                    text = note.rawNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            IconButton(
                                onClick = {
                                    scope.launch { onDeleteSchedule(note.id) }
                                }
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = "Delete schedule", tint = palette.textMuted)
                            }
                        }
                    }
                }

                // 3. BRIDGES
                SectionCard(title = "BRIDGES", testTag = "ronova_section_bridges") {
                    ToggleRow(
                        title = "IMAP Read-Only",
                        subtitle = "Allow scheduled email digest summaries",
                        checked = settings.bridges.imapReadOnlyEnabled,
                        testTag = "ronova_bridge_imap",
                        onCheckedChange = { persist(settings.copy(bridges = settings.bridges.copy(imapReadOnlyEnabled = it))) }
                    )
                    ToggleRow(
                        title = "Web Tools",
                        subtitle = "Allow live web search and page reads",
                        checked = settings.bridges.webToolsEnabled,
                        testTag = "ronova_bridge_web",
                        onCheckedChange = { persist(settings.copy(bridges = settings.bridges.copy(webToolsEnabled = it))) }
                    )
                    ToggleRow(
                        title = "MCP Servers",
                        subtitle = "Enable external Model Context Protocol bridges",
                        checked = settings.bridges.mcpEnabled,
                        testTag = "ronova_bridge_mcp",
                        onCheckedChange = { persist(settings.copy(bridges = settings.bridges.copy(mcpEnabled = it))) }
                    )
                }

                // 4. SAFETY
                SectionCard(title = "SAFETY", testTag = "ronova_section_safety") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ask" to "Ask First", "auto" to "Auto").forEach { (mode, label) ->
                            val selected = settings.safety.autonomyMode.equals(mode, ignoreCase = true)
                            FilterChip(
                                selected = selected,
                                onClick = { persist(settings.copy(safety = settings.safety.copy(autonomyMode = mode))) },
                                label = { Text(label) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = palette.accent.copy(alpha = 0.25f),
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
                                    .testTag("ronova_safety_mode_$mode")
                            )
                        }
                    }
                    ToggleRow(
                        title = "Require Write Approval",
                        subtitle = "Prompt confirmation card before write shell actions",
                        checked = settings.safety.requireWriteApproval,
                        testTag = "ronova_safety_require_write",
                        onCheckedChange = { persist(settings.copy(safety = settings.safety.copy(requireWriteApproval = it))) }
                    )
                    Button(
                        onClick = onTriggerKillSwitch,
                        colors = ButtonDefaults.buttonColors(containerColor = StatusErrorCrimson, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .testTag("ronova_kill_switch_button")
                    ) {
                        Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text("  Trigger Kill Switch", fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (showBlacklistDialog) {
        AppBlacklistPickerDialog(
            installedApps = installedApps,
            initialSelected = settings.rotevia.appBlacklist,
            onSave = { updatedSet ->
                showBlacklistDialog = false
                persist(settings.copy(rotevia = settings.rotevia.copy(appBlacklist = updatedSet)))
            },
            onDismiss = { showBlacklistDialog = false }
        )
    }

    if (showCalibrateDialog) {
        CalibrateSendButtonDialog(
            initialProfile = editingProfile,
            onSave = { profile ->
                showCalibrateDialog = false
                val next = settings.rotevia.calibratedActions.toMutableMap()
                next[profile.packageName] = profile
                persist(settings.copy(rotevia = settings.rotevia.copy(calibratedActions = next)))
            },
            onDismiss = { showCalibrateDialog = false }
        )
    }

    if (showAutoUnlockPinDialog) {
        AutoUnlockPinDialog(
            isLocalNetwork = isLocalNet,
            hasExistingPin = hasStoredAutoUnlockPin,
            onSavePin = { pin ->
                showAutoUnlockPinDialog = false
                if (onSaveAutoUnlockPin(pin)) {
                    persist(settings.copy(rotevia = settings.rotevia.copy(autoUnlockEnabled = true)))
                }
            },
            onClearPin = {
                showAutoUnlockPinDialog = false
                onClearAutoUnlockPin()
                persist(settings.copy(rotevia = settings.rotevia.copy(autoUnlockEnabled = false)))
            },
            onDismiss = { showAutoUnlockPinDialog = false }
        )
    }

    if (showAddScheduleDialog) {
        AddScheduledNoteDialog(
            onSave = { rawNote, preApproved, target ->
                showAddScheduleDialog = false
                scope.launch {
                    onCreateSchedule(rawNote, preApproved, target)
                        .onSuccess { feedbackMessage = "Scheduled for ${it.timeHhMm}" }
                        .onFailure { feedbackMessage = it.localizedMessage ?: "Failed to save schedule" }
                }
            },
            onDismiss = { showAddScheduleDialog = false }
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    testTag: String,
    content: @Composable () -> Unit
) {
    val palette = ronovaPalette
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        color = palette.surfaceCard,
        border = BorderStroke(0.5.dp, palette.borderSubtle)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = palette.accentFlare
            )
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = ronovaPalette
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = palette.textMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = palette.accent,
                uncheckedThumbColor = palette.textMuted,
                uncheckedTrackColor = palette.surfaceElevated
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@Composable
private fun SliderRow(
    label: String,
    valueText: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    sliderTestTag: String? = null,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    val palette = ronovaPalette
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.textPrimary)
            Text(valueText, style = MaterialTheme.typography.labelMedium, color = palette.accentFlare)
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            onValueChangeFinished = onValueChangeFinished,
            colors = SliderDefaults.colors(
                thumbColor = palette.accent,
                activeTrackColor = palette.accent,
                inactiveTrackColor = palette.surfaceElevated
            ),
            modifier = if (sliderTestTag != null) Modifier.testTag(sliderTestTag) else Modifier
        )
    }
}

@Composable
private fun AgentTimeoutRow(
    timeoutSecs: Int,
    onApply: (Int) -> Unit
) {
    val palette = ronovaPalette
    var draftText by remember(timeoutSecs) { mutableStateOf(timeoutSecs.coerceAtLeast(0).toString()) }
    val parsedValue = draftText.toIntOrNull()?.coerceAtLeast(0) ?: 0

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Agent Timeout (seconds)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.textPrimary
                )
                Text(
                    text = "0 = Unlimited",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            }
            OutlinedTextField(
                value = draftText,
                onValueChange = { raw ->
                    draftText = raw.filter { it.isDigit() }.take(5)
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        val normalized = parsedValue
                        draftText = normalized.toString()
                        onApply(normalized)
                    }
                ),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = palette.accent,
                    unfocusedBorderColor = palette.borderSubtle,
                    focusedTextColor = palette.textPrimary,
                    unfocusedTextColor = palette.textPrimary
                ),
                modifier = Modifier
                    .widthIn(min = 84.dp, max = 104.dp)
                    .testTag("rotevia_agent_timeout_input")
            )
            OutlinedButton(
                onClick = {
                    val normalized = parsedValue
                    draftText = normalized.toString()
                    onApply(normalized)
                },
                border = BorderStroke(1.dp, palette.borderSubtle),
                shape = RoundedCornerShape(10.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("rotevia_agent_timeout_apply_button")
            ) {
                Text(
                    text = "Apply",
                    color = palette.accentFlare,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}
