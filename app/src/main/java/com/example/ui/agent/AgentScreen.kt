package com.example.ui.agent

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.domain.agent.AgentPermissionsHelper
import com.example.domain.agent.AgentSafetyMode
import com.example.domain.agent.AgentSessionUiState
import com.example.domain.agent.AgentStepLogEntry
import com.example.domain.agent.AgentStepStatus
import com.example.domain.ronova.RonovaServerState
import com.example.localization.LocalAppStrings
import com.example.ui.theme.GazeGold
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import com.example.ui.theme.ronovaPalette

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AgentScreen(
    uiState: AgentSessionUiState,
    serverState: RonovaServerState,
    onGoalChange: (String) -> Unit,
    onSafetyModeChange: (AgentSafetyMode) -> Unit,
    onStartTask: () -> Unit,
    onStopTask: () -> Unit,
    onApprovePending: () -> Unit,
    onDenyPending: () -> Unit,
    onDismissError: () -> Unit,
    onOpenPermissions: () -> Unit,
    onOpenChat: () -> Unit,
    accessibilityGrantedOverride: Boolean? = null,
    overlayGrantedOverride: Boolean? = null,
    batteryExemptOverride: Boolean? = null
) {
    BackHandler(onBack = onOpenChat)

    val context = LocalContext.current
    val strings = LocalAppStrings.current
    val palette = ronovaPalette
    val lifecycleOwner = LocalLifecycleOwner.current
    var refreshTick by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val isAccessibilityGranted = accessibilityGrantedOverride ?: remember(refreshTick, context) {
        AgentPermissionsHelper.isAccessibilityServiceEnabled(context)
    }
    val isOverlayGranted = overlayGrantedOverride ?: remember(refreshTick, context) {
        AgentPermissionsHelper.isOverlayPermissionGranted(context)
    }
    val isBatteryExempt = batteryExemptOverride ?: remember(refreshTick, context) {
        AgentPermissionsHelper.isIgnoringBatteryOptimizations(context)
    }
    val hasCriticalPermissionGap = !isAccessibilityGranted || !isOverlayGranted

    val listState = rememberLazyListState()
    LaunchedEffect(uiState.logs.size) {
        if (uiState.logs.isNotEmpty()) {
            listState.animateScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0))
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "agent_active_dot")
    val pulseFraction by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "agent_dot_alpha"
    )

    val showTaskCard = uiState.isRunning ||
        uiState.logs.isNotEmpty() ||
        !uiState.finalResult.isNullOrBlank() ||
        !uiState.statusMessage.isNullOrBlank()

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
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(
                        onClick = onOpenChat,
                        modifier = Modifier.testTag("agent_top_nav_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                            tint = palette.textPrimary
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            uiState.isRunning -> palette.accent
                                            serverState.isConnected -> StatusSuccessEmerald
                                            else -> StatusErrorCrimson
                                        }
                                    )
                                    .graphicsLayer {
                                        alpha = if (uiState.isRunning) pulseFraction else 1f
                                    }
                            )
                            Text(
                                text = strings.ronovaAgentTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = palette.textPrimary
                            )
                        }
                        Text(
                            text = if (serverState.isConnected) {
                                "${strings.phoneControlLabel} • ${uiState.safetyMode.label}"
                            } else {
                                strings.serverOfflineConnectSettings
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 11.sp,
                            color = palette.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = onOpenPermissions,
                        modifier = Modifier.testTag("agent_top_permissions_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = "Agent Permissions",
                            tint = if (hasCriticalPermissionGap) GazeGold else palette.textPrimary
                        )
                    }
                }

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = Color.White.copy(alpha = 0.08f),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .imePadding(),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .fillMaxSize()
                    .testTag("agent_screen_scroll_list"),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (hasCriticalPermissionGap || !isBatteryExempt) {
                    item(key = "preflight_banner") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = palette.surfaceCard,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (hasCriticalPermissionGap) GazeGold.copy(alpha = 0.65f) else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("agent_preflight_permissions_banner")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.WarningAmber,
                                    contentDescription = null,
                                    tint = if (hasCriticalPermissionGap) GazeGold else palette.accentFlare,
                                    modifier = Modifier.size(20.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    val missingParts = buildList {
                                        if (!isAccessibilityGranted) add("Accessibility Service")
                                        if (!isOverlayGranted) add("Display Over Other Apps")
                                        if (!isBatteryExempt) add("Battery Exemption")
                                    }
                                    Text(
                                        text = if (hasCriticalPermissionGap) {
                                            "Agent Permissions Needed"
                                        } else {
                                            "Recommended System Setting"
                                        },
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.textPrimary
                                    )
                                    Text(
                                        text = "Missing: ${missingParts.joinToString(" • ")}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = palette.textMuted
                                    )
                                }
                                OutlinedButton(
                                    onClick = onOpenPermissions,
                                    border = BorderStroke(1.dp, if (hasCriticalPermissionGap) GazeGold else palette.accent),
                                    colors = ButtonDefaults.outlinedButtonColors(
                                        contentColor = if (hasCriticalPermissionGap) GazeGold else palette.accentFlare
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .testTag("agent_open_permissions_button")
                                ) {
                                    Text("Permissions", maxLines = 1)
                                }
                            }
                        }
                    }
                }

                if (!uiState.errorMessage.isNullOrBlank()) {
                    item(key = "error_banner") {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = StatusErrorCrimson.copy(alpha = 0.14f),
                            border = BorderStroke(1.dp, StatusErrorCrimson.copy(alpha = 0.55f)),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("agent_error_banner")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = StatusErrorCrimson,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = uiState.errorMessage,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textPrimary,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = onDismissError,
                                    modifier = Modifier.testTag("agent_dismiss_error_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss error",
                                        tint = palette.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // Goal Input & Safety Mode Card (compacts while actively running)
                item(key = "goal_card") {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = palette.surfaceCard,
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("agent_goal_card")
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (uiState.isRunning) {
                                Text(
                                    text = uiState.goal,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            } else {
                                OutlinedTextField(
                                    value = uiState.goal,
                                    onValueChange = onGoalChange,
                                    placeholder = {
                                        Text(
                                            text = "What should Ronova do on your phone?",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = palette.textMuted
                                        )
                                    },
                                    maxLines = 3,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(
                                        onGo = {
                                            if (uiState.goal.isNotBlank()) {
                                                onStartTask()
                                            }
                                        }
                                    ),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = palette.accent,
                                        unfocusedBorderColor = palette.borderSubtle,
                                        focusedTextColor = palette.textPrimary,
                                        unfocusedTextColor = palette.textPrimary,
                                        cursorColor = palette.accentFlare,
                                        focusedContainerColor = palette.background.copy(alpha = 0.65f),
                                        unfocusedContainerColor = palette.background.copy(alpha = 0.65f)
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("agent_goal_input")
                                )

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Shield,
                                            contentDescription = null,
                                            tint = if (uiState.safetyMode == AgentSafetyMode.ASK) palette.accentFlare else palette.textMuted,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Text(
                                            text = "Safety",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = palette.textMuted
                                        )
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(palette.background)
                                                .border(1.dp, palette.borderSubtle, RoundedCornerShape(10.dp))
                                                .padding(2.dp),
                                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                                        ) {
                                            AgentSafetyMode.entries.forEach { mode ->
                                                val selected = uiState.safetyMode == mode
                                                Box(
                                                    modifier = Modifier
                                                        .heightIn(min = 48.dp)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .background(
                                                            if (selected) palette.surfaceElevated else Color.Transparent
                                                        )
                                                        .then(
                                                            if (selected) Modifier.border(1.dp, palette.accent, RoundedCornerShape(8.dp))
                                                            else Modifier
                                                        )
                                                        .clickable { onSafetyModeChange(mode) }
                                                        .padding(horizontal = 12.dp)
                                                        .testTag(
                                                            if (mode == AgentSafetyMode.ASK) "agent_safety_ask" else "agent_safety_auto"
                                                        ),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = mode.label,
                                                        style = MaterialTheme.typography.labelMedium,
                                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                                        color = if (selected) palette.textPrimary else palette.textMuted,
                                                        maxLines = 1
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Button(
                                        onClick = onStartTask,
                                        enabled = uiState.goal.isNotBlank(),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = palette.accent,
                                            contentColor = Color.White,
                                            disabledContainerColor = palette.surfaceElevated,
                                            disabledContentColor = palette.textMuted
                                        ),
                                        shape = RoundedCornerShape(12.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("agent_start_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Run")
                                    }
                                }

                                if (uiState.logs.isEmpty()) {
                                    val quickPrompts = listOf(
                                        "Set an alarm for 7:30 AM",
                                        "Open Wi-Fi settings",
                                        "Open YouTube and search ambient music"
                                    )
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        quickPrompts.forEachIndexed { idx, sample ->
                                            Surface(
                                                shape = RoundedCornerShape(999.dp),
                                                color = palette.background,
                                                border = BorderStroke(1.dp, palette.borderSubtle),
                                                modifier = Modifier
                                                    .heightIn(min = 48.dp)
                                                    .clip(RoundedCornerShape(999.dp))
                                                    .clickable { onGoalChange(sample) }
                                                    .testTag("agent_sample_goal_$idx")
                                            ) {
                                                Box(
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = sample,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = palette.textPrimary.copy(alpha = 0.88f),
                                                        maxLines = 1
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

                if (showTaskCard) {
                    item(key = "live_task_card_header") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surfaceCard,
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (uiState.isRunning) palette.accent else palette.borderSubtle
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("agent_live_task_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Step ${uiState.currentStep} / ${uiState.maxSteps}",
                                            style = RonovaMonospaceStyle.copy(
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            ),
                                            color = if (uiState.isRunning) palette.accentFlare else palette.textPrimary,
                                            modifier = Modifier.testTag("agent_step_counter")
                                        )
                                        Text(
                                            text = uiState.statusMessage ?: uiState.currentThought.ifBlank { "Ready" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = palette.textMuted,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    if (uiState.isRunning) {
                                        Button(
                                            onClick = onStopTask,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = StatusErrorCrimson,
                                                contentColor = Color.White
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("agent_stop_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Stop,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(strings.stop)
                                        }
                                    }
                                }

                                val progressFraction = (uiState.currentStep.toFloat() / uiState.maxSteps.coerceAtLeast(1).toFloat())
                                    .coerceIn(0f, 1f)
                                LinearProgressIndicator(
                                    progress = { progressFraction },
                                    color = if (uiState.isRunning) palette.accent else StatusSuccessEmerald,
                                    trackColor = palette.background,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(5.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                )

                                AnimatedVisibility(visible = uiState.isWaitingApproval) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = palette.surfaceElevated,
                                        border = BorderStroke(1.dp, palette.accent),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("agent_in_app_approval_card")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(12.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "APPROVAL REQUIRED • ${uiState.pendingApprovalActionLabel.orEmpty()}",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = palette.accentFlare
                                            )
                                            Text(
                                                text = uiState.pendingApprovalReason ?: "Confirm before proceeding.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.textPrimary
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedButton(
                                                    onClick = onDenyPending,
                                                    border = BorderStroke(1.dp, palette.borderSubtle),
                                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.textPrimary),
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 48.dp)
                                                        .testTag("agent_deny_button")
                                                ) {
                                                    Text(strings.deny)
                                                }
                                                Button(
                                                    onClick = onApprovePending,
                                                    colors = ButtonDefaults.buttonColors(
                                                        containerColor = palette.accent,
                                                        contentColor = Color.White
                                                    ),
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .weight(1f)
                                                        .heightIn(min = 48.dp)
                                                        .testTag("agent_approve_button")
                                                ) {
                                                    Text(strings.approve)
                                                }
                                            }
                                        }
                                    }
                                }

                                if (!uiState.finalResult.isNullOrBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = StatusSuccessEmerald.copy(alpha = 0.12f),
                                        border = BorderStroke(1.dp, StatusSuccessEmerald.copy(alpha = 0.5f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("agent_final_result_card")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.CheckCircle,
                                                contentDescription = null,
                                                tint = StatusSuccessEmerald,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Text(
                                                text = uiState.finalResult,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = palette.textPrimary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    items(uiState.logs, key = { it.stepId }) { entry ->
                        AgentStepLogRow(entry = entry)
                    }
                } else {
                    item(key = "idle_overview") {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = palette.surfaceCard.copy(alpha = 0.65f),
                            border = BorderStroke(1.dp, palette.borderSubtle),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("agent_idle_overview_card")
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(CircleShape)
                                        .background(palette.surfaceElevated)
                                        .border(1.dp, palette.borderSubtle, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PhoneAndroid,
                                        contentDescription = null,
                                        tint = palette.accentFlare,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.height(14.dp))
                                Text(
                                    text = "On-Device Phone Automation",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textPrimary
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Ronova inspects screen elements via Accessibility, switches smoothly to a floating Kill Switch pill, and pauses for approval before risky actions.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = palette.textMuted
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun isRawJsonPayload(detail: String?): Boolean {
    val trimmed = detail?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    return (trimmed.startsWith("{") && trimmed.endsWith("}")) ||
        (trimmed.startsWith("[") && trimmed.endsWith("]"))
}

@Composable
private fun AgentStepLogRow(entry: AgentStepLogEntry) {
    val palette = ronovaPalette
    val badgeColor = when (entry.status) {
        AgentStepStatus.RUNNING -> palette.accentFlare
        AgentStepStatus.SUCCEEDED, AgentStepStatus.COMPLETED -> StatusSuccessEmerald
        AgentStepStatus.WAITING_APPROVAL -> GazeGold
        AgentStepStatus.DENIED -> StatusWarningOrange
        AgentStepStatus.FAILED -> StatusErrorCrimson
    }
    val rawDetail = entry.detail?.trim().orEmpty()
    val hasRawJson = remember(rawDetail) { isRawJsonPayload(rawDetail) }
    var isJsonExpanded by remember(entry.stepId) { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = palette.surfaceCard,
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("agent_step_log_${entry.stepId}")
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = "#${entry.stepId}",
                        style = RonovaMonospaceStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = palette.accentFlare
                    )
                    Text(
                        text = entry.actionLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (entry.usedVisionFallback) {
                        Icon(
                            imageVector = Icons.Default.Visibility,
                            contentDescription = "Vision fallback used",
                            tint = GazeGold,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (hasRawJson) {
                        Box(
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (isJsonExpanded) palette.accent.copy(alpha = 0.22f)
                                    else palette.surfaceElevated
                                )
                                .border(
                                    width = 1.dp,
                                    color = if (isJsonExpanded) palette.accent else palette.borderSubtle,
                                    shape = RoundedCornerShape(6.dp)
                                )
                                .clickable { isJsonExpanded = !isJsonExpanded }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                .testTag("agent_step_json_toggle_${entry.stepId}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "</>",
                                style = RonovaMonospaceStyle.copy(
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = if (isJsonExpanded) palette.accentFlare else palette.textMuted
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = badgeColor.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.65f))
                    ) {
                        Text(
                            text = entry.status.badgeLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = badgeColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            if (entry.thought.isNotBlank()) {
                Text(
                    text = entry.thought,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )
            }
            if (rawDetail.isNotEmpty() && !hasRawJson) {
                Text(
                    text = rawDetail,
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textPrimary.copy(alpha = 0.78f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            AnimatedVisibility(visible = hasRawJson && isJsonExpanded) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, palette.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("agent_step_json_payload_${entry.stepId}")
                ) {
                    Text(
                        text = rawDetail,
                        style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                        color = palette.textPrimary.copy(alpha = 0.84f),
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        }
    }
}
