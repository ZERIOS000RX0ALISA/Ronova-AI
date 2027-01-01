package com.example.ui.screens.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import com.example.domain.safety.SafetyMode
import com.example.localization.LocalAppStrings
import com.example.ui.safety.KidsModeTopStatusPill
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ReasoningMode
import com.example.domain.ronova.RonovaServerClient
import com.example.data.model.Workspace
import com.example.domain.ronova.RonovaServerState
import com.example.ui.components.RonovaHorizonDivider
import com.example.ui.components.RonovaPresetAvatar
import com.example.ui.theme.GazeGold
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.StatusWarningOrange
import com.example.ui.theme.ronovaPalette
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal val HairlineDividerColor = Color.White.copy(alpha = 0.08f)

internal fun resolveActiveTierLabel(
    currentProfile: EndpointProfile?,
    activeCategory: String,
    ronovaServerState: RonovaServerState,
    isRonovaServerActive: Boolean
): String {
    val category = activeCategory.trim().lowercase()
    when (category) {
        ProfileCategory.FLASH -> return "Flash"
        ProfileCategory.SYSTEM -> return "Think"
        ProfileCategory.ASTRA -> return "Astra"
    }
    val selectedModel = currentProfile?.selectedModel?.trim().orEmpty()
    if ((isRonovaServerActive || ronovaServerState.isConnected) && selectedModel.isNotEmpty()) {
        val sel = ronovaServerState.selection
        when {
            sel.flash.equals(selectedModel, ignoreCase = true) -> return "Flash"
            sel.think.equals(selectedModel, ignoreCase = true) -> return "Think"
            sel.astra.equals(selectedModel, ignoreCase = true) -> return "Astra"
        }
    }
    val fallbackCategory = currentProfile?.category.orEmpty()
    return when {
        fallbackCategory.equals(ProfileCategory.FLASH, ignoreCase = true) -> "Flash"
        fallbackCategory.equals(ProfileCategory.SYSTEM, ignoreCase = true) -> "Think"
        fallbackCategory.equals(ProfileCategory.ASTRA, ignoreCase = true) -> "Astra"
        currentProfile != null -> currentProfile.name.ifBlank { "Model" }
        else -> "Model"
    }
}

internal fun resolveServerPort(
    ronovaServerState: RonovaServerState,
    currentProfile: EndpointProfile?
): Int? {
    return runCatching { ronovaServerState.serverBaseUrl.toHttpUrlOrNull()?.port }.getOrNull()
        ?: runCatching { currentProfile?.baseUrl?.toHttpUrlOrNull()?.port }.getOrNull()
        ?: ronovaServerState.catalog?.controllerPort?.takeIf { it > 0 }
        ?: ronovaServerState.catalog?.portModel?.takeIf { it > 0 }
}

@Composable
internal fun RonovaTopBar(
    currentProfile: EndpointProfile?,
    activeCategory: String,
    isTransparentBackground: Boolean,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    isRonovaServerActive: Boolean = false,
    connectionHealth: ConnectionHealthStatus = ConnectionHealthStatus.DISCONNECTED,
    isAutoReconnecting: Boolean = false,
    isPrivateVaultActive: Boolean = false,
    onLockAndExitVault: () -> Unit = {},
    onOpenDrawer: () -> Unit,
    onOpenServerStatus: () -> Unit = {},
    onOpenModelPicker: () -> Unit = onOpenServerStatus,
    onOpenChatOptions: () -> Unit = {},
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    val controllerLabel = when {
        isRonovaServerActive -> strings.ronovaServer
        currentProfile != null -> currentProfile.name.ifBlank { "Endpoint" }
        ronovaServerState.isConnected -> strings.ronovaServer
        else -> "No endpoint"
    }
    val parsedPort = remember(ronovaServerState, currentProfile) {
        resolveServerPort(ronovaServerState, currentProfile)
    }
    val tierLabel = remember(currentProfile, activeCategory, ronovaServerState, isRonovaServerActive) {
        if (currentProfile == null && !isRonovaServerActive && !ronovaServerState.isConnected) {
            null
        } else {
            resolveActiveTierLabel(
                currentProfile = currentProfile,
                activeCategory = activeCategory,
                ronovaServerState = ronovaServerState,
                isRonovaServerActive = isRonovaServerActive
            )
        }
    }

    val effectiveHealth = if (isAutoReconnecting) {
        ConnectionHealthStatus.WEAK_OR_CONNECTING
    } else {
        connectionHealth
    }

    val (dotColor, statusDescription) = when (effectiveHealth) {
        ConnectionHealthStatus.CONNECTED_STRONG -> StatusSuccessEmerald to strings.connected
        ConnectionHealthStatus.WEAK_OR_CONNECTING -> StatusWarningOrange to if (isAutoReconnecting) "Reconnecting" else "Connecting or weak connection"
        ConnectionHealthStatus.DISCONNECTED -> StatusErrorCrimson to "Disconnected"
    }

    val pulseTransition = rememberInfiniteTransition(label = "topbar_connection_pulse")
    val pulseFraction by pulseTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "topbar_dot_pulse_fraction"
    )
    val isPulsing = effectiveHealth == ConnectionHealthStatus.WEAK_OR_CONNECTING

    val statusCompactText = buildString {
        append(
            when {
                isAutoReconnecting -> "Reconnecting"
                effectiveHealth == ConnectionHealthStatus.CONNECTED_STRONG -> strings.connected
                effectiveHealth == ConnectionHealthStatus.WEAK_OR_CONNECTING -> "Connecting"
                else -> strings.offline
            }
        )
        if ((isRonovaServerActive || ronovaServerState.isConnected || ronovaServerState.serverBaseUrl.isNotBlank()) && parsedPort != null) {
            append(" • :$parsedPort")
        }
    }

    val handleCenterClick = if (onOpenServerStatus != onOpenModelPicker) {
        onOpenServerStatus
    } else {
        onOpenModelPicker
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (isTransparentBackground) Color.Transparent
                else palette.background.copy(alpha = 0.96f)
            )
            .statusBarsPadding()
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Start: Borderless Hamburger IconButton (48.dp touch target)
        IconButton(
            onClick = onOpenDrawer,
            modifier = Modifier.testTag("drawer_menu_button")
        ) {
            Icon(
                imageVector = Icons.Default.Menu,
                contentDescription = "Open Navigation Drawer",
                tint = palette.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }

        // Center: Borderless Server Status Header -> Opens Server Status & Connection Sheet
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = handleCenterClick)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("open_server_status_header"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .graphicsLayer {
                                if (isPulsing) {
                                    val s = 0.85f + 0.35f * pulseFraction
                                    scaleX = s
                                    scaleY = s
                                    alpha = 0.45f + 0.55f * pulseFraction
                                }
                            }
                            .clip(CircleShape)
                            .background(dotColor)
                            .semantics { contentDescription = statusDescription }
                            .testTag("topbar_connection_dot")
                    )
                    Text(
                        text = controllerLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = statusCompactText,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 11.sp,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!tierLabel.isNullOrBlank()) {
                        Text(
                            text = tierLabel,
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = palette.textPrimary.copy(alpha = 0.78f),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .padding(horizontal = 6.dp, vertical = 1.dp)
                                .testTag("topbar_tier_tag")
                        )
                    }
                }
                if (isPrivateVaultActive) {
                    Row(
                        modifier = Modifier
                            .padding(top = 3.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(palette.accentMuted.copy(alpha = 0.55f))
                            .border(0.75.dp, palette.accent.copy(alpha = 0.45f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                            .testTag("topbar_private_vault_badge"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Lock,
                            contentDescription = "Private Vault Active",
                            tint = palette.accentFlare,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "Private Vault",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1
                        )
                    }
                } else if (ronovaServerState.isConnected && ronovaServerState.safetyMode == SafetyMode.KIDS) {
                    KidsModeTopStatusPill(modifier = Modifier.padding(top = 3.dp))
                }
            }
        }

        // End: Lock & Exit Vault (if active) + Chat Options + New Chat IconButtons (48.dp touch targets)
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isPrivateVaultActive) {
                Row(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .clickable(onClick = onLockAndExitVault)
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                        .testTag("topbar_lock_exit_vault_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = "Lock and Exit Private Vault",
                        tint = palette.accentFlare,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Lock & Exit",
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }

            IconButton(
                onClick = onOpenChatOptions,
                modifier = Modifier.testTag("chat_options_button")
            ) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Chat Options and SilverPlace Memory",
                    tint = palette.textPrimary.copy(alpha = 0.85f),
                    modifier = Modifier.size(20.dp)
                )
            }

            IconButton(
                onClick = onNewChat,
                modifier = Modifier.testTag("top_bar_new_chat_button")
            ) {
                Icon(
                    imageVector = Icons.Default.EditNote,
                    contentDescription = strings.newChat,
                    tint = palette.accentFlare,
                    modifier = Modifier.size(23.dp)
                )
            }
        }
    }
}

@Composable
internal fun RonovaEmptyChatBackdrop(
    modifier: Modifier = Modifier,
    showWelcomeArtwork: Boolean = true
) {
    val palette = ronovaPalette
    Box(modifier = modifier.background(palette.background)) {
        if (showWelcomeArtwork) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.56f)
                    .align(Alignment.TopCenter)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.bg_ronova_eye),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alpha = 0.88f,
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("empty_chat_eye_artwork")
                )
                // Top subtle scrim so top bar controls stay crisp
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    palette.background.copy(alpha = 0.78f),
                                    Color.Transparent
                                )
                            )
                        )
                )
                // Side vignette for clean lateral framing
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.horizontalGradient(
                                0.0f to palette.background.copy(alpha = 0.65f),
                                0.2f to Color.Transparent,
                                0.8f to Color.Transparent,
                                1.0f to palette.background.copy(alpha = 0.65f)
                            )
                        )
                )
                // Smooth bottom vertical fade into theme background
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0.0f to Color.Transparent,
                                0.42f to palette.background.copy(alpha = 0.25f),
                                0.74f to palette.background.copy(alpha = 0.76f),
                                1.0f to palette.background
                            )
                        )
                )
            }
        }
    }
}

private val ENGLISH_WELCOME_PHRASES = listOf(
    "A new day's idea.",
    "Lunch suggestions?",
    "Discuss a project?",
    "Good afternoon, let's begin."
)

@Composable
internal fun RonovaEmptyChatHero(
    profile: EndpointProfile?,
    activeCategory: String,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    isRonovaServerActive: Boolean = false,
    onSelectTier: (String) -> Unit,
    onNavigateToAddModel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = ronovaPalette
    val greetingPhrase = remember { ENGLISH_WELCOME_PHRASES.random() }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(modifier = Modifier.height(32.dp))

            // Winged emblem cleanly feathered into the matte backdrop
            Box(
                modifier = Modifier.size(124.dp),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(id = R.drawable.ic_ronova_emblem),
                    contentDescription = "Ronova AI Emblem",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(118.dp)
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.radialGradient(
                                    0.0f to Color.White,
                                    0.68f to Color.White,
                                    1.0f to Color.Transparent
                                ),
                                blendMode = BlendMode.DstIn
                            )
                        }
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "RONOVA AI",
                style = MaterialTheme.typography.displaySmall,
                color = palette.textPrimary,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(14.dp))

            RonovaHorizonDivider(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(16.dp)
            )

            Spacer(modifier = Modifier.height(20.dp))

            Text(
                text = greetingPhrase,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Normal,
                color = palette.textPrimary.copy(alpha = 0.78f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag("empty_hero_greeting")
            )

            if (profile == null) {
                val heroStrings = LocalAppStrings.current
                Spacer(modifier = Modifier.height(20.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surfaceElevated)
                        .border(1.dp, palette.borderSubtle, RoundedCornerShape(14.dp))
                        .clickable(onClick = onNavigateToAddModel)
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("hero_add_model_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = palette.accentFlare,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = heroStrings.connectModelEndpoint,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
internal fun RonovaNavigationDrawerSheet(
    currentConversationId: String?,
    currentProfile: EndpointProfile?,
    totalEndpointsCount: Int,
    workspaces: List<Workspace>,
    currentWorkspace: Workspace?,
    conversations: List<Conversation>,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    pinnedConversationIds: Set<String> = emptySet(),
    isPrivateVaultUnlocked: Boolean = false,
    onClickPrivateVault: () -> Unit = {},
    onMoveConversation: ((Conversation) -> Unit)? = null,
    onCloseDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onOpenAgent: () -> Unit = {},
    isAgentRunning: Boolean = false,
    onOpenStudio: () -> Unit = {},
    onOpenWorkspaces: () -> Unit = {},
    onOpenLibrary: () -> Unit = onOpenStudio,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (Conversation) -> Unit,
    onDeleteConversation: (Conversation) -> Unit,
    onExportConversation: (Conversation) -> Unit = {},
    onTogglePinConversation: (String) -> Unit = {},
    onSelectWorkspace: (Workspace) -> Unit,
    onOpenCreateWorkspace: () -> Unit,
    onNavigateToAddModel: () -> Unit,
    onOpenRonovaServerPanel: () -> Unit = onNavigateToAddModel,
    onOpenLocalProfile: () -> Unit = {},
    onOpenSettings: () -> Unit
) {
    val palette = ronovaPalette
    val strings = LocalAppStrings.current
    var isSearchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var isPinnedExpanded by remember { mutableStateOf(true) }

    val sortedConversations = remember(conversations) {
        conversations.sortedByDescending { it.updatedAt }
    }
    val filteredConversations = remember(sortedConversations, searchQuery) {
        val query = searchQuery.trim()
        if (query.isEmpty()) {
            sortedConversations
        } else {
            sortedConversations.filter { it.title.contains(query, ignoreCase = true) }
        }
    }
    val pinnedConversations = remember(filteredConversations, pinnedConversationIds) {
        filteredConversations.filter { it.id in pinnedConversationIds }
    }
    val unpinnedConversations = remember(filteredConversations, pinnedConversationIds) {
        filteredConversations.filterNot { it.id in pinnedConversationIds }
    }

    ModalDrawerSheet(
        drawerContainerColor = palette.background,
        drawerContentColor = palette.textPrimary,
        modifier = Modifier.widthIn(max = 312.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Clean Header: RONOVA AI + discreet Private Vault Lock + Search icon on the right
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_ronova_emblem),
                        contentDescription = "Ronova Emblem",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                    )
                    Text(
                        text = if (isPrivateVaultUnlocked) "PRIVATE VAULT" else "RONOVA AI",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = if (isPrivateVaultUnlocked) palette.accentFlare else palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = onClickPrivateVault,
                        modifier = Modifier.testTag("drawer_private_vault_button")
                    ) {
                        Icon(
                            imageVector = if (isPrivateVaultUnlocked) Icons.Default.LockOpen else Icons.Default.Lock,
                            contentDescription = if (isPrivateVaultUnlocked) "Lock and Exit Private Vault" else "Open Private Vault",
                            tint = if (isPrivateVaultUnlocked) palette.accentFlare else palette.textMuted,
                            modifier = Modifier.size(19.dp)
                        )
                    }

                    IconButton(
                        onClick = {
                            if (isSearchVisible) {
                                isSearchVisible = false
                                searchQuery = ""
                            } else {
                                isSearchVisible = true
                            }
                        },
                        modifier = Modifier.testTag("drawer_search_toggle_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = if (isPrivateVaultUnlocked) "Search Vault Chats" else "Search Chats",
                            tint = if (isSearchVisible) palette.accentFlare else palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }

            if (isPrivateVaultUnlocked) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.accentMuted.copy(alpha = 0.35f))
                        .border(0.75.dp, palette.accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("drawer_private_vault_banner"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Lock,
                        contentDescription = null,
                        tint = palette.accentFlare,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "Strict local & memory isolation active",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            // Inline Search Input
            AnimatedVisibility(visible = isSearchVisible) {
                TextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = if (isPrivateVaultUnlocked) "Search Vault chats" else strings.searchChats,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    },
                    singleLine = true,
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Clear Search",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    } else null,
                    shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = palette.surfaceElevated,
                        unfocusedContainerColor = palette.surfaceCard,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        cursorColor = palette.accentFlare
                    ),
                    textStyle = MaterialTheme.typography.bodySmall.copy(
                        textDirection = TextDirection.Content
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 4.dp)
                        .testTag("drawer_search_input")
                )
            }

            // Top Navigation Items: Studio, Workspaces, Library (collapsed while searching chats)
            AnimatedVisibility(visible = !isSearchVisible) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        if (!isPrivateVaultUnlocked) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    DrawerNavRow(
                                        icon = Icons.Default.PhoneAndroid,
                                        label = strings.agent,
                                        showActiveDot = isAgentRunning,
                                        testTag = "drawer_agent_button",
                                        onClick = {
                                            onCloseDrawer()
                                            onOpenAgent()
                                        }
                                    )
                                }
                                Box(modifier = Modifier.weight(1f)) {
                                    DrawerNavRow(
                                        icon = Icons.Default.Collections,
                                        label = strings.studio,
                                        testTag = "drawer_studio_button",
                                        onClick = {
                                            onCloseDrawer()
                                            onOpenStudio()
                                        }
                                    )
                                }
                            }
                        }
                        DrawerNavRow(
                            icon = Icons.Default.Folder,
                            label = if (isPrivateVaultUnlocked) "Vault Workspaces" else strings.workspaces,
                            trailingBadge = currentWorkspace?.name?.takeIf {
                                it.isNotBlank() && it != "Default Workspace"
                            },
                            testTag = "drawer_workspaces_button",
                            onClick = {
                                onCloseDrawer()
                                onOpenWorkspaces()
                            }
                        )
                        if (!isPrivateVaultUnlocked) {
                            DrawerNavRow(
                                icon = Icons.Default.PhotoLibrary,
                                label = strings.library,
                                testTag = "drawer_library_button",
                                onClick = {
                                    onCloseDrawer()
                                    onOpenLibrary()
                                }
                            )
                        }
                    }

                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = HairlineDividerColor,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
                    )
                }
            }

            // Scrollable Chats List with Collapsible Pinned Dropdown
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("drawer_lazy_list"),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                val moveLabel = if (isPrivateVaultUnlocked) {
                    "Move to Public Workspace"
                } else {
                    "Move to Private Vault"
                }

                if (pinnedConversations.isNotEmpty()) {
                    item(key = "pinned_chats_dropdown_header") {
                        val chevronRotation by animateFloatAsState(
                            targetValue = if (isPinnedExpanded) 0f else -90f,
                            label = "pinned_chevron_rotation"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { isPinnedExpanded = !isPinnedExpanded }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("drawer_pinned_dropdown_toggle"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PushPin,
                                    contentDescription = null,
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Pinned (${pinnedConversations.size})",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.textMuted
                                )
                            }
                            Icon(
                                imageVector = Icons.Default.KeyboardArrowDown,
                                contentDescription = if (isPinnedExpanded) "Collapse pinned chats" else "Expand pinned chats",
                                tint = palette.textMuted,
                                modifier = Modifier
                                    .size(18.dp)
                                    .rotate(chevronRotation)
                            )
                        }
                    }
                    if (isPinnedExpanded) {
                        items(pinnedConversations, key = { "pinned_${it.id}" }) { conv ->
                            DrawerConversationRow(
                                conversation = conv,
                                isActive = conv.id == currentConversationId,
                                isPinned = true,
                                moveActionLabel = if (onMoveConversation != null) moveLabel else null,
                                onMove = if (onMoveConversation != null) {
                                    {
                                        onCloseDrawer()
                                        onMoveConversation(conv)
                                    }
                                } else null,
                                onClick = {
                                    onCloseDrawer()
                                    onSelectConversation(conv.id)
                                },
                                onTogglePin = { onTogglePinConversation(conv.id) },
                                onRename = { onRenameConversation(conv) },
                                onExport = {
                                    onCloseDrawer()
                                    onExportConversation(conv)
                                },
                                onDelete = { onDeleteConversation(conv) }
                            )
                        }
                    }
                }

                if (filteredConversations.isEmpty()) {
                    item(key = "empty_conversations") {
                        Text(
                            text = if (searchQuery.isNotBlank()) {
                                "No chats match \"${searchQuery.trim()}\"."
                            } else if (isPrivateVaultUnlocked) {
                                "No private conversations in this Vault workspace yet."
                            } else {
                                "No conversations yet."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                } else if (unpinnedConversations.isNotEmpty()) {
                    if (pinnedConversations.isNotEmpty()) {
                        item(key = "recent_chats_group_label") {
                            Text(
                                text = "Chats",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = palette.textMuted,
                                modifier = Modifier.padding(start = 10.dp, end = 10.dp, top = 8.dp, bottom = 2.dp)
                            )
                        }
                    }
                    items(unpinnedConversations, key = { it.id }) { conv ->
                        DrawerConversationRow(
                            conversation = conv,
                            isActive = conv.id == currentConversationId,
                            isPinned = false,
                            moveActionLabel = if (onMoveConversation != null) moveLabel else null,
                            onMove = if (onMoveConversation != null) {
                                {
                                    onCloseDrawer()
                                    onMoveConversation(conv)
                                }
                            } else null,
                            onClick = {
                                onCloseDrawer()
                                onSelectConversation(conv.id)
                            },
                            onTogglePin = { onTogglePinConversation(conv.id) },
                            onRename = { onRenameConversation(conv) },
                            onExport = {
                                onCloseDrawer()
                                onExportConversation(conv)
                            },
                            onDelete = { onDeleteConversation(conv) }
                        )
                    }
                }
            }

            // Bottom Footer: Matte + New Chat pill + Ronova Server status bar + User Profile row
            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(palette.surfaceCard.copy(alpha = 0.55f))
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val newChatInteraction = remember { MutableInteractionSource() }
                val isNewChatPressed by newChatInteraction.collectIsPressedAsState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(palette.surfaceElevated)
                        .border(
                            width = 1.dp,
                            color = if (isNewChatPressed) palette.accent else palette.borderSubtle,
                            shape = RoundedCornerShape(14.dp)
                        )
                        .clickable(
                            interactionSource = newChatInteraction,
                            indication = null
                        ) {
                            onCloseDrawer()
                            onNewChat()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("drawer_new_chat_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = null,
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.newChat,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                // Slim Ronova Server Status Row
                val isServerConnected = ronovaServerState.isConnected
                val parsedPort = remember(ronovaServerState.serverBaseUrl, ronovaServerState.catalog) {
                    runCatching { ronovaServerState.serverBaseUrl.toHttpUrlOrNull()?.port }.getOrNull()
                        ?: ronovaServerState.catalog?.controllerPort?.takeIf { it > 0 }
                        ?: ronovaServerState.catalog?.portModel?.takeIf { it > 0 }
                }
                val serverStatusLabel = if (parsedPort != null) {
                    "${strings.ronovaServer} • :$parsedPort"
                } else if (isServerConnected) {
                    "${strings.ronovaServer} • ${strings.connected}"
                } else {
                    "${strings.ronovaServer} • :1234"
                }

                val serverInteraction = remember { MutableInteractionSource() }
                val isServerPressed by serverInteraction.collectIsPressedAsState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surfaceCard)
                        .border(
                            width = 1.dp,
                            color = if (isServerPressed) palette.accent else palette.borderSubtle,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable(
                            interactionSource = serverInteraction,
                            indication = null
                        ) {
                            onCloseDrawer()
                            onOpenRonovaServerPanel()
                        }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                        .testTag("drawer_ronova_server_card"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val dotColor = if (isServerConnected) StatusSuccessEmerald else StatusErrorCrimson
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    Text(
                        text = serverStatusLabel,
                        style = RonovaMonospaceStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Medium),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Open Ronova Server and Models",
                        tint = palette.textMuted,
                        modifier = Modifier.size(15.dp)
                    )
                }

                // User Profile Row + Settings Gear
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onCloseDrawer()
                                onOpenLocalProfile()
                            }
                            .padding(horizontal = 6.dp, vertical = 4.dp)
                            .testTag("drawer_local_profile_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        RonovaPresetAvatar(
                            avatarIndex = ronovaServerState.avatarIndex,
                            size = 30.dp,
                            showSelectionRing = false
                        )
                        Text(
                            text = ronovaServerState.username.ifBlank { "Alexander" },
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = {
                            onCloseDrawer()
                            onOpenSettings()
                        },
                        modifier = Modifier.testTag("drawer_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = strings.settings,
                            tint = palette.textPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerNavRow(
    icon: ImageVector,
    label: String,
    trailingBadge: String? = null,
    showActiveDot: Boolean = false,
    testTag: String,
    onClick: () -> Unit
) {
    val palette = ronovaPalette
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(if (isPressed) palette.surfaceElevated else Color.Transparent)
            .then(
                if (isPressed) Modifier.border(1.dp, palette.accent, RoundedCornerShape(11.dp))
                else Modifier
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.weight(1f)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = palette.textPrimary.copy(alpha = 0.85f),
                modifier = Modifier.size(19.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = palette.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (showActiveDot) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(palette.accent)
                        .testTag("${testTag}_active_dot")
                )
            }
        }
        if (!trailingBadge.isNullOrBlank()) {
            Text(
                text = trailingBadge,
                style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content),
                color = palette.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 110.dp)
                    .padding(start = 8.dp)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun DrawerConversationRow(
    conversation: Conversation,
    isActive: Boolean,
    isPinned: Boolean,
    moveActionLabel: String? = null,
    onMove: (() -> Unit)? = null,
    onClick: () -> Unit,
    onTogglePin: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit = {},
    onDelete: () -> Unit
) {
    val palette = ronovaPalette
    var menuExpanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    Box(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(if (isActive || isPressed) palette.surfaceElevated else Color.Transparent)
                .then(
                    if (isActive || isPressed) {
                        Modifier.border(1.dp, palette.accent, RoundedCornerShape(10.dp))
                    } else {
                        Modifier
                    }
                )
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = null,
                    onClick = onClick,
                    onLongClick = { menuExpanded = true }
                )
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("drawer_conversation_${conversation.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ChatBubbleOutline,
                contentDescription = null,
                tint = if (isActive) palette.textPrimary else palette.textMuted,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = conversation.title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    textDirection = TextDirection.Content
                ),
                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                color = if (isActive) palette.textPrimary else palette.textPrimary.copy(alpha = 0.88f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            containerColor = palette.surfaceCard
        ) {
            DropdownMenuItem(
                text = { Text(if (isPinned) "Unpin" else "Pin", color = palette.textPrimary) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.PushPin,
                        contentDescription = null,
                        tint = if (isPinned) GazeGold else palette.textMuted
                    )
                },
                onClick = {
                    menuExpanded = false
                    onTogglePin()
                },
                modifier = Modifier.testTag("drawer_pin_conversation_${conversation.id}")
            )
            DropdownMenuItem(
                text = { Text("Rename", color = palette.textPrimary) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Edit,
                        contentDescription = null,
                        tint = palette.textMuted
                    )
                },
                onClick = {
                    menuExpanded = false
                    onRename()
                },
                modifier = Modifier.testTag("drawer_rename_conversation_${conversation.id}")
            )
            if (!moveActionLabel.isNullOrBlank() && onMove != null) {
                DropdownMenuItem(
                    text = { Text(moveActionLabel, color = palette.textPrimary) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.DriveFileMove,
                            contentDescription = null,
                            tint = palette.accentFlare
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onMove()
                    },
                    modifier = Modifier.testTag("drawer_move_conversation_${conversation.id}")
                )
            }
            DropdownMenuItem(
                text = { Text("Export", color = palette.textPrimary) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.FileDownload,
                        contentDescription = null,
                        tint = palette.textMuted
                    )
                },
                onClick = {
                    menuExpanded = false
                    onExport()
                },
                modifier = Modifier.testTag("drawer_export_conversation_${conversation.id}")
            )
            DropdownMenuItem(
                text = { Text("Delete", color = StatusErrorCrimson) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.DeleteOutline,
                        contentDescription = null,
                        tint = StatusErrorCrimson
                    )
                },
                onClick = {
                    menuExpanded = false
                    onDelete()
                },
                modifier = Modifier.testTag("drawer_delete_conversation_${conversation.id}")
            )
        }
    }
}

private data class TierSlotEntry(
    val category: String,
    val tagSuffix: String,
    val title: String,
    val assignedModel: String,
    val icon: ImageVector,
    val isSelected: Boolean
)

internal fun resolveTierAssignedModelName(
    tierCategory: String,
    activeCategory: String,
    activeModelName: String,
    profiles: List<EndpointProfile>,
    activeCategoryProfiles: Map<String, String>,
    ronovaServerState: RonovaServerState,
    isRonovaServerActive: Boolean
): String {
    val mappedProfileId = activeCategoryProfiles[tierCategory]
    val mappedProfile = profiles.firstOrNull { it.id == mappedProfileId }
        ?: profiles.firstOrNull { it.category.equals(tierCategory, ignoreCase = true) }
    val isMappedRonova = mappedProfile != null && (
        mappedProfile.id == ronovaServerState.endpointProfileId ||
            mappedProfile.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
        )
    val ronovaRaw = when (tierCategory.lowercase()) {
        ProfileCategory.FLASH -> ronovaServerState.selection.flash
        ProfileCategory.SYSTEM -> ronovaServerState.selection.think
        else -> ronovaServerState.selection.astra
    }.trim()
    val hasExplicitRonovaModel = ronovaRaw.isNotEmpty() &&
        !ronovaRaw.equals(com.example.domain.ronova.RonovaUserSelection.AUTO, ignoreCase = true)

    if (ronovaServerState.isConnected || isRonovaServerActive) {
        if (hasExplicitRonovaModel) {
            return ronovaRaw
        }
        if (mappedProfile != null && !isMappedRonova) {
            return mappedProfile.selectedModel.ifBlank { mappedProfile.name.ifBlank { "Configured" } }
        }
        val resolvedFromCatalog = RonovaServerClient.resolveModelForCategory(
            category = tierCategory,
            selection = ronovaServerState.selection,
            catalog = ronovaServerState.catalog
        )
        if (resolvedFromCatalog.isNotBlank()) {
            return resolvedFromCatalog
        }
    }

    if (mappedProfile != null) {
        return mappedProfile.selectedModel.ifBlank { mappedProfile.name.ifBlank { "Configured" } }
    }
    if (hasExplicitRonovaModel) {
        return ronovaRaw
    }
    if (activeCategory.equals(tierCategory, ignoreCase = true) && activeModelName.isNotBlank()) {
        return activeModelName
    }
    return "Not configured"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerBottomSheet(
    profiles: List<EndpointProfile>,
    selectedProfileId: String?,
    activeModelName: String = "",
    activeCategory: String,
    activeCategoryProfiles: Map<String, String> = emptyMap(),
    selectedReasoningMode: ReasoningMode = ReasoningMode.LOW,
    effectiveReasoningMode: ReasoningMode = ReasoningMode.LOW,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    isRonovaServerActive: Boolean = false,
    onSelectTier: (String) -> Unit = {},
    onSelectReasoningMode: (ReasoningMode) -> Unit = {},
    onSelectRonovaModel: (String) -> Unit = {},
    onSelect: (EndpointProfile) -> Unit = {},
    onDismiss: () -> Unit,
    onAddNew: () -> Unit,
    onOpenRonovaServerPanel: () -> Unit = onAddNew
) {
    val palette = ronovaPalette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val effectiveActiveTier = activeCategory.ifBlank { ProfileCategory.FLASH }

    val tierEntries = remember(
        profiles,
        activeCategoryProfiles,
        activeModelName,
        effectiveActiveTier,
        ronovaServerState,
        isRonovaServerActive
    ) {
        listOf(
            TierSlotEntry(
                category = ProfileCategory.FLASH,
                tagSuffix = "FLASH",
                title = "Flash",
                assignedModel = resolveTierAssignedModelName(
                    tierCategory = ProfileCategory.FLASH,
                    activeCategory = effectiveActiveTier,
                    activeModelName = activeModelName,
                    profiles = profiles,
                    activeCategoryProfiles = activeCategoryProfiles,
                    ronovaServerState = ronovaServerState,
                    isRonovaServerActive = isRonovaServerActive
                ),
                icon = Icons.Default.Bolt,
                isSelected = effectiveActiveTier.equals(ProfileCategory.FLASH, ignoreCase = true)
            ),
            TierSlotEntry(
                category = ProfileCategory.SYSTEM,
                tagSuffix = "SYSTEM",
                title = "Think",
                assignedModel = resolveTierAssignedModelName(
                    tierCategory = ProfileCategory.SYSTEM,
                    activeCategory = effectiveActiveTier,
                    activeModelName = activeModelName,
                    profiles = profiles,
                    activeCategoryProfiles = activeCategoryProfiles,
                    ronovaServerState = ronovaServerState,
                    isRonovaServerActive = isRonovaServerActive
                ),
                icon = Icons.Default.Psychology,
                isSelected = effectiveActiveTier.equals(ProfileCategory.SYSTEM, ignoreCase = true)
            ),
            TierSlotEntry(
                category = ProfileCategory.ASTRA,
                tagSuffix = "ASTRA",
                title = "Astra",
                assignedModel = resolveTierAssignedModelName(
                    tierCategory = ProfileCategory.ASTRA,
                    activeCategory = effectiveActiveTier,
                    activeModelName = activeModelName,
                    profiles = profiles,
                    activeCategoryProfiles = activeCategoryProfiles,
                    ronovaServerState = ronovaServerState,
                    isRonovaServerActive = isRonovaServerActive
                ),
                icon = Icons.Default.AutoAwesome,
                isSelected = effectiveActiveTier.equals(ProfileCategory.ASTRA, ignoreCase = true)
            )
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
                .navigationBarsPadding()
                .testTag("select_model_bottom_sheet"),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "Select model",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = palette.textPrimary
            )

            // Compact 3-Tier Slot Selector: Flash / Think / Astra
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("model_sheet_tier_list"),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                tierEntries.forEach { tier ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (tier.isSelected) palette.surfaceElevated
                                else Color.Transparent
                            )
                            .then(
                                if (tier.isSelected) {
                                    Modifier.border(1.dp, palette.accent, RoundedCornerShape(12.dp))
                                } else {
                                    Modifier.border(0.75.dp, HairlineDividerColor, RoundedCornerShape(12.dp))
                                }
                            )
                            .clickable { onSelectTier(tier.category) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("select_tier_item_${tier.tagSuffix}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = tier.icon,
                                contentDescription = null,
                                tint = if (tier.isSelected) palette.accentFlare else palette.textMuted,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tier.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (tier.isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = palette.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = tier.assignedModel,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        textDirection = TextDirection.Content
                                    ),
                                    fontSize = 11.sp,
                                    color = palette.textMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (tier.isSelected) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = "Selected",
                                tint = palette.accentFlare,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            // Compact Flat Effort Segmented Row: Off / Low / Medium / High
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Effort",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    modifier = Modifier.padding(end = 12.dp)
                )

                val effortOptions = listOf(
                    ReasoningMode.OFF,
                    ReasoningMode.LOW,
                    ReasoningMode.MEDIUM,
                    ReasoningMode.HIGH
                )
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(palette.surfaceElevated.copy(alpha = 0.72f))
                        .padding(3.dp)
                        .testTag("model_sheet_effort_row"),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    effortOptions.forEach { mode ->
                        val activeMode = if (selectedReasoningMode == ReasoningMode.AUTO) {
                            effectiveReasoningMode
                        } else {
                            selectedReasoningMode
                        }
                        val isOptionSelected = activeMode == mode ||
                            (mode == ReasoningMode.HIGH && activeMode == ReasoningMode.XHIGH)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(
                                    if (isOptionSelected) palette.surfaceElevated
                                    else Color.Transparent
                                )
                                .then(
                                    if (isOptionSelected) {
                                        Modifier.border(1.dp, palette.accent, RoundedCornerShape(9.dp))
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable { onSelectReasoningMode(mode) }
                                .testTag("effort_option_${mode.name}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 11.sp,
                                fontWeight = if (isOptionSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isOptionSelected) palette.textPrimary else palette.textMuted,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            // Subtle More / Manage endpoints row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenRonovaServerPanel)
                    .padding(horizontal = 6.dp, vertical = 6.dp)
                    .testTag("sheet_manage_endpoints_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        tint = palette.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "More / Manage endpoints",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = palette.textMuted
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Manage endpoints",
                    tint = palette.textMuted,
                    modifier = Modifier.size(16.dp)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServerStatusBottomSheet(
    currentProfile: EndpointProfile?,
    activeCategory: String,
    ronovaServerState: RonovaServerState,
    isRonovaServerActive: Boolean,
    connectionHealth: ConnectionHealthStatus,
    isRefreshing: Boolean = false,
    statusFeedback: String? = null,
    onReconnect: () -> Unit,
    onOpenServerSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val controllerLabel = when {
        isRonovaServerActive -> "Ronova Server"
        currentProfile != null -> currentProfile.name.ifBlank { "Endpoint" }
        ronovaServerState.isConnected -> "Ronova Server"
        else -> "Server Not Configured"
    }
    val (dotColor, healthTitle) = when (connectionHealth) {
        ConnectionHealthStatus.CONNECTED_STRONG -> StatusSuccessEmerald to "Connected"
        ConnectionHealthStatus.WEAK_OR_CONNECTING -> StatusWarningOrange to "Connecting or weak signal"
        ConnectionHealthStatus.DISCONNECTED -> StatusErrorCrimson to "Disconnected"
    }
    val parsedPort = remember(ronovaServerState, currentProfile) {
        resolveServerPort(ronovaServerState, currentProfile)
    }
    val hostText = remember(ronovaServerState, currentProfile) {
        ronovaServerState.serverBaseUrl.ifBlank {
            currentProfile?.baseUrl.orEmpty()
        }.ifBlank { "Not configured" }
    }
    val tierLabel = resolveActiveTierLabel(
        currentProfile = currentProfile,
        activeCategory = activeCategory,
        ronovaServerState = ronovaServerState,
        isRonovaServerActive = isRonovaServerActive
    )
    val modelText = currentProfile?.selectedModel?.ifBlank { "Auto" } ?: "None"

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding()
                .testTag("server_status_bottom_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = controllerLabel,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = if (parsedPort != null) "$healthTitle • Port $parsedPort" else healthTitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }
                Text(
                    text = tierLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(palette.surfaceElevated.copy(alpha = 0.72f))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Endpoint",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                    Text(
                        text = hostText,
                        style = RonovaMonospaceStyle.copy(fontSize = 12.sp),
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 240.dp)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Active model",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                    Text(
                        text = modelText,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 220.dp)
                    )
                }
            }

            if (!statusFeedback.isNullOrBlank()) {
                Text(
                    text = statusFeedback,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (connectionHealth == ConnectionHealthStatus.DISCONNECTED) {
                        StatusErrorCrimson
                    } else {
                        palette.textPrimary.copy(alpha = 0.85f)
                    },
                    modifier = Modifier.testTag("server_status_feedback")
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isRefreshing, onClick = onReconnect)
                        .padding(horizontal = 6.dp, vertical = 10.dp)
                        .testTag("server_status_reconnect_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (isRefreshing) {
                        CircularProgressIndicator(
                            color = palette.accentFlare,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reconnect and Check Health",
                            tint = palette.accentFlare,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isRefreshing) "Checking connection..." else "Reconnect & Health Check",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.textPrimary
                        )
                        Text(
                            text = "Ping server and sync available models",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }

                HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onDismiss()
                            onOpenServerSettings()
                        }
                        .padding(horizontal = 6.dp, vertical = 10.dp)
                        .testTag("server_status_settings_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Dns,
                            contentDescription = null,
                            tint = palette.textMuted,
                            modifier = Modifier.size(20.dp)
                        )
                        Column {
                            Text(
                                text = "Server & Endpoint Settings",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Configure host IP, port, credentials, and endpoints",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = palette.textMuted,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatOptionsBottomSheet(
    conversationTitle: String,
    initialExcludeFromMemory: Boolean,
    initialPinnedNote: String,
    isPrivateVaultChat: Boolean = false,
    onSave: (excludeFromMemory: Boolean, pinnedNote: String) -> Unit,
    onRenameChat: (() -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val palette = ronovaPalette
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var excludeFromMemory by remember(initialExcludeFromMemory, isPrivateVaultChat) {
        mutableStateOf(if (isPrivateVaultChat) true else initialExcludeFromMemory)
    }
    var pinnedNote by remember(initialPinnedNote) { mutableStateOf(initialPinnedNote) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.surfaceCard,
        contentColor = palette.textPrimary
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding()
                .testTag("chat_options_sheet"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isPrivateVaultChat) "Private Vault Chat Options" else "Chat Options & SilverPlace Memory",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = conversationTitle.ifBlank { "Current Chat" },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (onRenameChat != null) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onRenameChat()
                        },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Edit,
                            contentDescription = null,
                            tint = palette.accentFlare,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Rename", color = palette.accentFlare)
                    }
                }
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = !isPrivateVaultChat) { excludeFromMemory = !excludeFromMemory }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp)
                ) {
                    Text(
                        text = "Exclude from SilverPlace memory",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = if (isPrivateVaultChat) {
                            "Locked ON automatically for Private Vault isolation"
                        } else {
                            "Skip storing or recalling long-term SilverPlace memory for this chat"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                }
                Switch(
                    checked = excludeFromMemory,
                    enabled = !isPrivateVaultChat,
                    onCheckedChange = { if (!isPrivateVaultChat) excludeFromMemory = it },
                    modifier = Modifier.testTag("chat_exclude_memory_toggle"),
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = palette.onAccent,
                        checkedTrackColor = palette.accent,
                        uncheckedThumbColor = palette.textMuted,
                        uncheckedTrackColor = palette.surfaceElevated
                    )
                )
            }

            HorizontalDivider(thickness = 0.5.dp, color = HairlineDividerColor)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "Pinned chat note",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                TextField(
                    value = pinnedNote,
                    onValueChange = { pinnedNote = it },
                    placeholder = {
                        Text(
                            text = "Add a persistent 1–2 line context note for this chat...",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    },
                    minLines = 2,
                    maxLines = 3,
                    shape = RoundedCornerShape(12.dp),
                    colors = TextFieldDefaults.colors(
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedContainerColor = palette.surfaceElevated,
                        unfocusedContainerColor = palette.surfaceElevated,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        cursorColor = palette.accentFlare
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("chat_pinned_note_input")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = palette.textMuted)
                }
                Button(
                    onClick = {
                        onSave(if (isPrivateVaultChat) true else excludeFromMemory, pinnedNote)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.accent,
                        contentColor = palette.onAccent
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("chat_memory_save_button")
                ) {
                    Text("Save", fontWeight = FontWeight.SemiBold)
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
