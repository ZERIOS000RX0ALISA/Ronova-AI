package com.example.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyRow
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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.Workspace
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.ui.components.RonovaHorizonDivider
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CategoryAstra
import com.example.ui.theme.CategoryFlash
import com.example.ui.theme.CategorySystem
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun RonovaTopBar(
    currentProfile: EndpointProfile?,
    activeCategory: String,
    isTransparentBackground: Boolean,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    isRonovaServerActive: Boolean = false,
    onOpenDrawer: () -> Unit,
    onOpenModelPicker: () -> Unit,
    onNewChat: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tierDisplay = if ((isRonovaServerActive || ronovaServerState.isConnected) &&
        activeCategory.equals(ProfileCategory.SYSTEM, ignoreCase = true)
    ) {
        "Think"
    } else {
        ProfileCategory.getDisplayName(activeCategory)
    }
    val modelLabel = currentProfile?.name ?: "No model selected"
    val subtitle = if (currentProfile != null) {
        if (isRonovaServerActive) {
            val portSuffix = ronovaServerState.catalog?.takeIf { it.portModel > 0 }?.let { " • Port ${it.portModel}" } ?: ""
            val statusWord = if (ronovaServerState.isConnected) "Connected" else "Saved"
            "${currentProfile.selectedModel}$portSuffix • $statusWord"
        } else {
            val providerLabel = when (currentProfile.providerType.lowercase()) {
                ProviderType.GEMINI -> "Gemini Cloud"
                ProviderType.ANTHROPIC -> "Anthropic Cloud"
                else -> if (currentProfile.baseUrl.contains("10.0.2.2") ||
                    currentProfile.baseUrl.contains("127.0.0.1") ||
                    currentProfile.baseUrl.contains("192.168.")
                ) {
                    "Ronova Server"
                } else {
                    "Cloud Endpoint"
                }
            }
            "$providerLabel • Connected"
        }
    } else {
        "Tap to configure endpoint"
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(
                if (isTransparentBackground) Color.Transparent
                else AbyssObsidian.copy(alpha = 0.94f)
            )
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        // Start: Sleek rounded-square Hamburger button (48.dp touch target)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onOpenDrawer)
                .testTag("drawer_menu_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SmokedCrimsonSlate.copy(alpha = 0.88f))
                    .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Menu,
                    contentDescription = "Open Navigation Drawer",
                    tint = PaleSilverIvory,
                    modifier = Modifier.size(22.dp)
                )
            }
        }

        // Center: Unified Model & Server Pill
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .widthIn(max = 276.dp)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(SmokedCrimsonSlate.copy(alpha = 0.90f))
                    .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(16.dp))
                    .clickable(onClick = onOpenModelPicker)
                    .padding(horizontal = 14.dp, vertical = 7.dp)
                    .testTag("open_model_picker"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val dotColor = if (currentProfile != null) HorizonFlare else MutedAsh
                Box(
                    modifier = Modifier
                        .size(16.dp)
                        .clip(CircleShape)
                        .background(dotColor.copy(alpha = 0.18f)),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f, fill = false),
                    verticalArrangement = Arrangement.Center
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (currentProfile != null) "$modelLabel • $tierDisplay" else "No model selected",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowDown,
                            contentDescription = "Switch Model and Tier",
                            tint = MutedAsh,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        color = MutedAsh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // End: Compact New Chat rounded-square button (48.dp touch target)
        Box(
            modifier = Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(14.dp))
                .clickable(onClick = onNewChat)
                .testTag("top_bar_new_chat_button"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(SmokedCrimsonSlate.copy(alpha = 0.88f))
                    .border(1.dp, RonovaCrimson.copy(alpha = 0.50f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.EditNote,
                    contentDescription = "New Chat",
                    tint = HorizonFlare,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}

@Composable
internal fun RonovaEmptyChatBackdrop(
    modifier: Modifier = Modifier
) {
    Box(modifier = modifier.background(AbyssObsidian)) {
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
                modifier = Modifier.fillMaxSize()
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
                                AbyssObsidian.copy(alpha = 0.78f),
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
                            0.0f to AbyssObsidian.copy(alpha = 0.65f),
                            0.2f to Color.Transparent,
                            0.8f to Color.Transparent,
                            1.0f to AbyssObsidian.copy(alpha = 0.65f)
                        )
                    )
            )
            // Smooth bottom vertical fade into AbyssObsidian
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.42f to AbyssObsidian.copy(alpha = 0.25f),
                            0.74f to AbyssObsidian.copy(alpha = 0.76f),
                            1.0f to AbyssObsidian
                        )
                    )
            )
        }
    }
}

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
            Spacer(modifier = Modifier.height(72.dp))

            // Winged crimson eye emblem seamlessly feathered into the faded backdrop
            Box(
                modifier = Modifier.size(124.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(124.dp)
                        .background(
                            Brush.radialGradient(
                                colors = listOf(
                                    HorizonFlare.copy(alpha = 0.24f),
                                    RonovaCrimson.copy(alpha = 0.10f),
                                    Color.Transparent
                                )
                            )
                        )
                )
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
                color = PaleSilverIvory,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = if (profile != null) {
                    "Ready with ${profile.name} • ${profile.selectedModel}"
                } else {
                    "No model endpoint connected yet"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MutedAsh,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Spacer(modifier = Modifier.height(14.dp))

            RonovaHorizonDivider(
                modifier = Modifier
                    .fillMaxWidth(0.75f)
                    .height(16.dp)
            )

            Spacer(modifier = Modifier.height(16.dp))

            if (profile == null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(onClick = onNavigateToAddModel)
                        .testTag("hero_add_model_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = RonovaCrimson.copy(alpha = 0.16f)),
                    border = BorderStroke(1.dp, RonovaCrimson.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = HorizonFlare,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Connect Model Endpoint",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            // 3 Quick-Access Tier Cards
            val showRonovaModels = isRonovaServerActive || ronovaServerState.isConnected
            val thinkSubtitle = if (showRonovaModels) {
                val m = RonovaServerClient.resolveModelForCategory(
                    ProfileCategory.SYSTEM,
                    ronovaServerState.selection,
                    ronovaServerState.catalog
                )
                "Think tier • $m"
            } else {
                "System tier • Complex analysis"
            }
            val astraSubtitle = if (showRonovaModels) {
                val m = RonovaServerClient.resolveModelForCategory(
                    ProfileCategory.ASTRA,
                    ronovaServerState.selection,
                    ronovaServerState.catalog
                )
                "Astra tier • $m"
            } else {
                "Astra tier • Private & self-hosted"
            }
            val flashSubtitle = if (showRonovaModels) {
                val m = RonovaServerClient.resolveModelForCategory(
                    ProfileCategory.FLASH,
                    ronovaServerState.selection,
                    ronovaServerState.catalog
                )
                "Flash tier • $m"
            } else {
                "Flash tier • Rapid answers"
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                HeroTierCard(
                    title = if (showRonovaModels) "Deep Reasoning (Think)" else "Deep Reasoning",
                    subtitle = thinkSubtitle,
                    icon = Icons.Default.Psychology,
                    accentColor = CategorySystem,
                    isSelected = activeCategory.equals(ProfileCategory.SYSTEM, ignoreCase = true) && profile != null,
                    onClick = { onSelectTier(ProfileCategory.SYSTEM) },
                    testTag = "hero_tier_system"
                )
                HeroTierCard(
                    title = "Astra Local Engine",
                    subtitle = astraSubtitle,
                    icon = Icons.Default.AutoAwesome,
                    accentColor = CategoryAstra,
                    isSelected = activeCategory.equals(ProfileCategory.ASTRA, ignoreCase = true) && profile != null,
                    onClick = { onSelectTier(ProfileCategory.ASTRA) },
                    testTag = "hero_tier_astra"
                )
                HeroTierCard(
                    title = "Fast Flash Response",
                    subtitle = flashSubtitle,
                    icon = Icons.Default.Bolt,
                    accentColor = CategoryFlash,
                    isSelected = activeCategory.equals(ProfileCategory.FLASH, ignoreCase = true) && profile != null,
                    onClick = { onSelectTier(ProfileCategory.FLASH) },
                    testTag = "hero_tier_flash"
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun HeroTierCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    accentColor: Color,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (isSelected) ElevatedCrimsonSlate else SmokedCrimsonSlate
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) RonovaCrimson.copy(alpha = 0.72f) else CrimsonBorderSubtle
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(accentColor.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(18.dp)
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 11.sp,
                    color = MutedAsh,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(HorizonFlare)
                )
            }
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
    onCloseDrawer: () -> Unit,
    onNewChat: () -> Unit,
    onSelectConversation: (String) -> Unit,
    onRenameConversation: (Conversation) -> Unit,
    onDeleteConversation: (Conversation) -> Unit,
    onSelectWorkspace: (Workspace) -> Unit,
    onOpenCreateWorkspace: () -> Unit,
    onNavigateToAddModel: () -> Unit,
    onOpenRonovaServerPanel: () -> Unit = onNavigateToAddModel,
    onOpenSettings: () -> Unit
) {
    var skillNotice by remember { mutableStateOf<String?>(null) }

    ModalDrawerSheet(
        drawerContainerColor = AbyssObsidian,
        drawerContentColor = PaleSilverIvory,
        modifier = Modifier
            .widthIn(max = 312.dp)
            .border(
                width = 1.dp,
                color = CrimsonBorderSubtle,
                shape = RoundedCornerShape(topEnd = 16.dp, bottomEnd = 16.dp)
            )
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Drawer Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.ic_ronova_emblem),
                        contentDescription = "Ronova Emblem",
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .border(1.dp, CrimsonBorderSubtle, CircleShape)
                    )
                    Column {
                        Text(
                            text = "RONOVA AI",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Sovereign Workspace",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh
                        )
                    }
                }
                IconButton(onClick = onCloseDrawer) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Drawer",
                        tint = MutedAsh
                    )
                }
            }

            HorizontalDivider(color = CrimsonBorderSubtle)

            // Scrollable Drawer Body
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Section: CHAT + New Chat CTA
                item(key = "section_chat_header") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        DrawerSectionLabel(title = "CHAT")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(RonovaCrimson.copy(alpha = 0.16f))
                                .border(1.dp, RonovaCrimson.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                                .clickable {
                                    onCloseDrawer()
                                    onNewChat()
                                }
                                .padding(horizontal = 14.dp, vertical = 11.dp)
                                .testTag("drawer_new_chat_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = null,
                                tint = HorizonFlare,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = "New Chat",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = PaleSilverIvory
                            )
                        }
                    }
                }

                if (conversations.isEmpty()) {
                    item(key = "empty_conversations") {
                        Text(
                            text = "No conversations in this workspace yet.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    items(conversations, key = { it.id }) { conv ->
                        val isActive = conv.id == currentConversationId
                        DrawerConversationRow(
                            conversation = conv,
                            isActive = isActive,
                            onClick = {
                                onCloseDrawer()
                                onSelectConversation(conv.id)
                            },
                            onRename = { onRenameConversation(conv) },
                            onDelete = { onDeleteConversation(conv) }
                        )
                    }
                }

                // Section: WORKSPACE
                item(key = "section_workspace") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            DrawerSectionLabel(title = "WORKSPACE")
                            Row(
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable(onClick = onOpenCreateWorkspace)
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                                    .testTag("drawer_new_workspace_button"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "New Workspace",
                                    tint = HorizonFlare,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "New",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = HorizonFlare
                                )
                            }
                        }

                        if (workspaces.isEmpty()) {
                            Text(
                                text = "Default Workspace",
                                style = MaterialTheme.typography.bodySmall,
                                color = MutedAsh
                            )
                        } else {
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                contentPadding = PaddingValues(horizontal = 2.dp)
                            ) {
                                items(workspaces, key = { it.id }) { ws ->
                                    val isSelected = ws.id == currentWorkspace?.id
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { onSelectWorkspace(ws) },
                                        leadingIcon = {
                                            Icon(
                                                imageVector = Icons.Default.Folder,
                                                contentDescription = null,
                                                modifier = Modifier.size(15.dp)
                                            )
                                        },
                                        label = {
                                            Text(
                                                text = ws.name,
                                                style = MaterialTheme.typography.labelMedium,
                                                maxLines = 1
                                            )
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = RonovaCrimson.copy(alpha = 0.2f),
                                            selectedLabelColor = PaleSilverIvory,
                                            selectedLeadingIconColor = HorizonFlare,
                                            containerColor = SmokedCrimsonSlate,
                                            labelColor = MutedAsh,
                                            iconColor = MutedAsh
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true,
                                            selected = isSelected,
                                            borderColor = if (isSelected) RonovaCrimson else CrimsonBorderSubtle
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                // Section: SKILLS (Phone Agent tools & Ronova Server plugins)
                item(key = "section_skills") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                        DrawerSectionLabel(title = "SKILLS")
                        DrawerSkillRow(
                            name = "Collam",
                            description = "Phone Agent tools & device actions",
                            icon = Icons.Default.SmartToy,
                            badge = "Soon",
                            onClick = {
                                skillNotice = "Collam phone Agent tools are scheduled for an upcoming release."
                            }
                        )
                        DrawerSkillRow(
                            name = "Miyo",
                            description = "Ronova Server plugin orchestrator",
                            icon = Icons.Default.Extension,
                            badge = "Plugin",
                            onClick = {
                                skillNotice = "Miyo Ronova Server plugins will connect automatically once configured on your server."
                            }
                        )
                        skillNotice?.let { notice ->
                            Text(
                                text = notice,
                                style = MaterialTheme.typography.bodySmall,
                                fontSize = 11.sp,
                                color = GazeGold,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GazeGold.copy(alpha = 0.10f))
                                    .border(1.dp, GazeGold.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp)
                            )
                        }
                    }
                }

                // Section: ENDPOINTS
                item(key = "section_endpoints") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        HorizontalDivider(color = CrimsonBorderSubtle.copy(alpha = 0.7f))
                        DrawerSectionLabel(title = "ENDPOINTS")
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SmokedCrimsonSlate)
                                .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
                                .clickable {
                                    onCloseDrawer()
                                    onNavigateToAddModel()
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                                .testTag("drawer_endpoints_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Dns,
                                    contentDescription = null,
                                    tint = RonovaCrimson,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column {
                                    Text(
                                        text = "Add / Manage Endpoints",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = PaleSilverIvory
                                    )
                                    Text(
                                        text = "$totalEndpointsCount configured model(s)",
                                        style = MaterialTheme.typography.bodySmall,
                                        fontSize = 11.sp,
                                        color = MutedAsh
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                tint = MutedAsh,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            // Drawer Footer: Ronova Server status card + Settings
            HorizontalDivider(color = CrimsonBorderSubtle)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SmokedCrimsonSlate.copy(alpha = 0.5f))
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SmokedCrimsonSlate)
                        .border(
                            width = 1.dp,
                            color = if (ronovaServerState.isConnected) StatusSuccessEmerald.copy(alpha = 0.45f) else CrimsonBorderSubtle,
                            shape = RoundedCornerShape(12.dp)
                        )
                        .clickable {
                            onCloseDrawer()
                            onOpenRonovaServerPanel()
                        }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("drawer_ronova_server_card"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val isServerConnected = ronovaServerState.isConnected
                    val serverUrlDisplay = ronovaServerState.serverBaseUrl
                    val portTag = ronovaServerState.catalog?.takeIf { it.portModel > 0 }?.let { " • Port ${it.portModel}" } ?: ""
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (isServerConnected) StatusSuccessEmerald else MutedAsh)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isServerConnected) "Ronova Server • Connected" else "Ronova Server • Offline",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = if (serverUrlDisplay.isNotBlank()) {
                                "$serverUrlDisplay$portTag"
                            } else {
                                "Tap to connect Ronova Server"
                            },
                            style = RonovaMonospaceStyle.copy(fontSize = 10.sp),
                            color = MutedAsh,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = "Open Ronova Server Panel",
                        tint = MutedAsh,
                        modifier = Modifier.size(15.dp)
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ElevatedCrimsonSlate)
                        .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
                        .clickable {
                            onCloseDrawer()
                            onOpenSettings()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("drawer_settings_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = null,
                            tint = PaleSilverIvory,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Settings & Preferences",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = PaleSilverIvory
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        tint = MutedAsh,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun DrawerSectionLabel(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelSmall,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.1.sp,
        color = MutedAsh
    )
}

@Composable
private fun DrawerConversationRow(
    conversation: Conversation,
    isActive: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val formattedDate = remember(conversation.updatedAt) {
        SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(conversation.updatedAt))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isActive) ElevatedCrimsonSlate else SmokedCrimsonSlate.copy(alpha = 0.65f))
            .border(
                width = 1.dp,
                color = if (isActive) RonovaCrimson.copy(alpha = 0.65f) else CrimsonBorderSubtle,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
            .testTag("drawer_conversation_${conversation.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Icons.Default.ChatBubbleOutline,
                contentDescription = null,
                tint = if (isActive) HorizonFlare else MutedAsh,
                modifier = Modifier.size(16.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = conversation.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = formattedDate,
                    style = MaterialTheme.typography.bodySmall,
                    fontSize = 10.sp,
                    color = MutedAsh,
                    maxLines = 1
                )
            }
        }

        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Default.MoreVert,
                    contentDescription = "Conversation Options",
                    tint = MutedAsh,
                    modifier = Modifier.size(18.dp)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text("Rename") },
                    leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onRename()
                    }
                )
                DropdownMenuItem(
                    text = { Text("Delete", color = StatusErrorCrimson) },
                    leadingIcon = {
                        Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = StatusErrorCrimson)
                    },
                    onClick = {
                        menuExpanded = false
                        onDelete()
                    }
                )
            }
        }
    }
}

@Composable
private fun DrawerSkillRow(
    name: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    badge: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(SmokedCrimsonSlate)
            .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = GazeGold,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = PaleSilverIvory
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                fontSize = 11.sp,
                color = MutedAsh,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = badge,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = MutedAsh,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(ElevatedCrimsonSlate)
                .border(1.dp, CrimsonBorderSubtle, RoundedCornerShape(6.dp))
                .padding(horizontal = 7.dp, vertical = 3.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModelPickerBottomSheet(
    profiles: List<EndpointProfile>,
    selectedProfileId: String?,
    activeCategory: String,
    isReasoningEnabled: Boolean,
    ronovaServerState: RonovaServerState = RonovaServerState(),
    isRonovaServerActive: Boolean = false,
    onToggleReasoning: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onSelect: (EndpointProfile) -> Unit,
    onDismiss: () -> Unit,
    onAddNew: () -> Unit,
    onOpenRonovaServerPanel: () -> Unit = onAddNew
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val useRonovaLabels = isRonovaServerActive || ronovaServerState.isConnected

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = SmokedCrimsonSlate,
        contentColor = PaleSilverIvory
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Model & Tier Switcher",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = PaleSilverIvory
                    )
                    Text(
                        text = "Switch reasoning tier or select an endpoint",
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh
                    )
                }
                IconButton(onClick = onAddNew) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = "Add New Model",
                        tint = HorizonFlare
                    )
                }
            }

            // Direct shortcut to Local Cloud / Ronova Server Controller Panel
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedCrimsonSlate)
                    .border(
                        width = 1.dp,
                        color = if (ronovaServerState.isConnected) StatusSuccessEmerald.copy(alpha = 0.45f) else CrimsonBorderSubtle,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable(onClick = onOpenRonovaServerPanel)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("sheet_ronova_server_panel_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (ronovaServerState.isConnected) StatusSuccessEmerald else MutedAsh)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (ronovaServerState.isConnected) "Ronova Server • Connected" else "Ronova Server (Local Cloud)",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory
                    )
                    Text(
                        text = ronovaServerState.serverBaseUrl.ifBlank { "Tap to configure Ronova Server & model tiers" },
                        style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                        color = MutedAsh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = "Configure Ronova Server",
                    tint = HorizonFlare,
                    modifier = Modifier.size(16.dp)
                )
            }

            // Tier Quick Selector inside Bottom Sheet
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ProfileCategory.ALL.forEach { cat ->
                    val isTierSelected = activeCategory.equals(cat, ignoreCase = true)
                    val tierColor = when (cat) {
                        ProfileCategory.FLASH -> CategoryFlash
                        ProfileCategory.SYSTEM -> CategorySystem
                        else -> CategoryAstra
                    }
                    val tierName = if (useRonovaLabels && cat == ProfileCategory.SYSTEM) {
                        "Think"
                    } else {
                        ProfileCategory.getDisplayName(cat)
                    }
                    FilterChip(
                        selected = isTierSelected,
                        onClick = { onSelectCategory(cat) },
                        label = {
                            Text(
                                text = "${ProfileCategory.getIconEmoji(cat)} $tierName",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (isTierSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("sheet_tier_chip_$cat"),
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = tierColor.copy(alpha = 0.2f),
                            selectedLabelColor = PaleSilverIvory,
                            containerColor = ElevatedCrimsonSlate,
                            labelColor = MutedAsh
                        ),
                        border = FilterChipDefaults.filterChipBorder(
                            enabled = true,
                            selected = isTierSelected,
                            borderColor = if (isTierSelected) tierColor else CrimsonBorderSubtle
                        )
                    )
                }
            }

            // Reasoning Toggle Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(ElevatedCrimsonSlate)
                    .border(
                        width = 1.dp,
                        color = if (isReasoningEnabled) GazeGold.copy(alpha = 0.45f) else CrimsonBorderSubtle,
                        shape = RoundedCornerShape(12.dp)
                    )
                    .clickable(onClick = onToggleReasoning)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("toggle_thinking_mode"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.Psychology,
                        contentDescription = null,
                        tint = if (isReasoningEnabled) GazeGold else MutedAsh,
                        modifier = Modifier.size(20.dp)
                    )
                    Column {
                        Text(
                            text = "Thinking / Reasoning Mode",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = if (isReasoningEnabled) "Expanded thinking traces enabled" else "Direct fast responses",
                            style = MaterialTheme.typography.bodySmall,
                            fontSize = 11.sp,
                            color = MutedAsh
                        )
                    }
                }
                Switch(
                    checked = isReasoningEnabled,
                    onCheckedChange = { onToggleReasoning() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AbyssObsidian,
                        checkedTrackColor = GazeGold,
                        uncheckedThumbColor = MutedAsh,
                        uncheckedTrackColor = SmokedCrimsonSlate,
                        uncheckedBorderColor = CrimsonBorderSubtle
                    )
                )
            }

            HorizontalDivider(color = CrimsonBorderSubtle)

            if (profiles.isEmpty()) {
                Text(
                    text = "No saved models found. Tap + Add Model Endpoint below to configure one.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedAsh
                )
            } else {
                ProfileCategory.ALL.forEach { category ->
                    val categoryProfiles = profiles.filter { it.category.equals(category, ignoreCase = true) }
                    if (categoryProfiles.isNotEmpty()) {
                        Text(
                            text = "${ProfileCategory.getIconEmoji(category)} ${ProfileCategory.getDisplayName(category).uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh,
                            letterSpacing = 1.sp
                        )
                        categoryProfiles.forEach { profile ->
                            val isSelected = profile.id == selectedProfileId
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 52.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (isSelected) RonovaCrimson.copy(alpha = 0.16f) else ElevatedCrimsonSlate.copy(alpha = 0.6f))
                                    .border(
                                        width = 1.dp,
                                        color = if (isSelected) RonovaCrimson else CrimsonBorderSubtle,
                                        shape = RoundedCornerShape(12.dp)
                                    )
                                    .clickable { onSelect(profile) }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = PaleSilverIvory
                                    )
                                    Text(
                                        text = "${profile.selectedModel} • ${profile.baseUrl}",
                                        style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                                        color = MutedAsh,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Default.Check,
                                        contentDescription = "Selected",
                                        tint = HorizonFlare
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(RonovaCrimson.copy(alpha = 0.16f))
                    .border(1.dp, RonovaCrimson.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
                    .clickable(onClick = onAddNew)
                    .padding(horizontal = 14.dp, vertical = 12.dp)
                    .testTag("sheet_add_model_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = null,
                    tint = HorizonFlare,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Add Model Endpoint",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}
