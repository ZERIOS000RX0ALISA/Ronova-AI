package com.example.ui.studio

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.example.domain.collam.CollamClient
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.CollamUrlHelper
import com.example.domain.collam.PendingCollamEditIntent
import com.example.domain.collam.StudioImageCategory
import com.example.domain.collam.StudioImageItem
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.safety.SafetyMode
import com.example.ui.collam.CollamImageViewerDialog
import com.example.ui.collam.CollamNetworkImage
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    ronovaServerStore: RonovaServerStore,
    collamExecutionManager: CollamExecutionManager,
    imageLoader: ImageLoader,
    returnToConversationId: String,
    onEditQueuedForChat: () -> Unit,
    onBack: () -> Unit,
    titleOverride: String = "Studio",
    initialCategory: StudioImageCategory = StudioImageCategory.ALL,
    collamClient: CollamClient = remember { CollamClient() }
) {
    val serverState by ronovaServerStore.state.collectAsState()
    val studioState by collamExecutionManager.studioState.collectAsState()
    val viewerUpscaleJob by collamExecutionManager.viewerActiveUpscaleJob.collectAsState()
    var selectedImage by remember { mutableStateOf<StudioImageItem?>(null) }

    BackHandler(enabled = selectedImage == null) {
        onBack()
    }

    LaunchedEffect(initialCategory) {
        if (studioState.selectedCategory != initialCategory) {
            collamExecutionManager.setStudioCategory(initialCategory, ronovaServerStore)
        }
    }

    LaunchedEffect(serverState.serverBaseUrl, serverState.isConnected) {
        collamExecutionManager.refreshStudioImages(ronovaServerStore, isPullToRefresh = false)
    }

    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ronovaServerStore) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                collamExecutionManager.reattachActiveJobsIfNeeded(ronovaServerStore)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            collamExecutionManager.clearViewerUpscaleState()
        }
    }

    Scaffold(
        containerColor = AbyssObsidian,
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AbyssObsidian.copy(alpha = 0.96f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("studio_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Chat",
                            tint = PaleSilverIvory
                        )
                    }
                    Column {
                        Text(
                            text = titleOverride,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = if (serverState.isConnected) {
                                "${studioState.images.size} creations"
                            } else {
                                "Ronova Server offline"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MutedAsh
                        )
                    }
                }

                IconButton(
                    onClick = {
                        collamExecutionManager.refreshStudioImages(
                            serverStore = ronovaServerStore,
                            isPullToRefresh = true
                        )
                    },
                    modifier = Modifier.testTag("studio_refresh_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Refresh Studio Gallery",
                        tint = HorizonFlare
                    )
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
        ) {
            // Category Filter Chips: All | Generated | Upscaled
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudioImageCategory.entries.forEach { category ->
                    val isSelected = studioState.selectedCategory == category
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            collamExecutionManager.setStudioCategory(category, ronovaServerStore)
                        },
                        label = {
                            Text(
                                text = category.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = ElevatedCrimsonSlate,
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
                            .testTag("studio_filter_${category.name.lowercase()}")
                    )
                }
            }

            // Error notice
            studioState.errorMessage?.let { err ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(StatusErrorCrimson.copy(alpha = 0.12f))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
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
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = PaleSilverIvory,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            PullToRefreshBox(
                isRefreshing = studioState.isRefreshing,
                onRefresh = {
                    collamExecutionManager.refreshStudioImages(
                        serverStore = ronovaServerStore,
                        isPullToRefresh = true
                    )
                },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                when {
                    studioState.isLoading && studioState.images.isEmpty() -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = HorizonFlare)
                        }
                    }

                    studioState.images.isEmpty() -> {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(32.dp)
                                .testTag("studio_empty_state"),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(64.dp)
                                        .clip(RoundedCornerShape(18.dp))
                                        .background(Color.White.copy(alpha = 0.05f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Collections,
                                        contentDescription = null,
                                        tint = HorizonFlare,
                                        modifier = Modifier.size(30.dp)
                                    )
                                }
                                Text(
                                    text = if (serverState.isConnected) {
                                        "No Studio images yet"
                                    } else {
                                        "Connect to Ronova Server"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = PaleSilverIvory,
                                    textAlign = TextAlign.Center
                                )
                                Text(
                                    text = if (serverState.isConnected) {
                                        "Generate images with Collam in chat or pull down to refresh."
                                    } else {
                                        "Connect Ronova Server in Settings to view and manage generated images."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MutedAsh,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }
                    }

                    else -> {
                        LazyVerticalGrid(
                            columns = GridCells.Fixed(2),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("studio_images_grid")
                        ) {
                            items(studioState.images, key = { it.id }) { item ->
                                StudioGridImageTile(
                                    item = item,
                                    serverBaseUrl = serverState.serverBaseUrl,
                                    imageLoader = imageLoader,
                                    onClick = { selectedImage = item }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    selectedImage?.let { activeItem ->
        CollamImageViewerDialog(
            initialItem = activeItem,
            serverBaseUrl = serverState.serverBaseUrl,
            imageLoader = imageLoader,
            upscaleJob = viewerUpscaleJob,
            onDownloadImageBytes = { img ->
                val url = CollamUrlHelper.resolveStudioImageUrl(serverState.serverBaseUrl, img)
                collamClient.downloadImageBytes(
                    imageUrl = url,
                    username = serverState.username,
                    pin = serverState.pin
                )
            },
            onUploadMarkupBytes = { bytes ->
                collamClient.uploadImage(
                    baseUrl = serverState.serverBaseUrl,
                    bytes = bytes,
                    fileName = "markup_${activeItem.id}.png",
                    mimeType = "image/png",
                    username = serverState.username,
                    pin = serverState.pin
                ).map { it.refId }
            },
            onSubmitEdit = { item, instruction, strength, explicitRefId, markedImageBytes ->
                collamExecutionManager.queuePendingChatEdit(
                    PendingCollamEditIntent(
                        sourceImage = item,
                        instruction = instruction,
                        strength = strength,
                        refImageId = explicitRefId,
                        markedImageBytes = markedImageBytes
                    )
                )
                selectedImage = null
                onEditQueuedForChat()
            },
            onStartUpscale = { item, scale, targetSize ->
                collamExecutionManager.startViewerUpscale(
                    sourceImage = item,
                    scale = scale,
                    targetSize = targetSize,
                    conversationId = returnToConversationId,
                    serverStore = ronovaServerStore
                ) { completed ->
                    selectedImage = completed
                }
            },
            onCancelUpscale = {
                collamExecutionManager.cancelViewerUpscale(ronovaServerStore)
            },
            onDeleteImage = { item ->
                collamExecutionManager.deleteStudioImage(item.id, ronovaServerStore)
            },
            onUnlockSafetyWithPin = { pin ->
                if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
                    Result.failure(IllegalStateException("Ronova Server is not connected."))
                } else {
                    RonovaServerClient().setSafetyMode(
                        baseUrl = serverState.serverBaseUrl,
                        mode = SafetyMode.NSFW,
                        safetyPin = pin,
                        username = serverState.username,
                        pin = serverState.pin
                    ).map { status ->
                        ronovaServerStore.saveSafetyStatus(status)
                    }
                }
            },
            onDismissUpscaleSafety = {
                collamExecutionManager.clearViewerUpscaleSafetyEvent()
            },
            onDismiss = {
                collamExecutionManager.clearViewerUpscaleState()
                selectedImage = null
            }
        )
    }
}

@Composable
private fun StudioGridImageTile(
    item: StudioImageItem,
    serverBaseUrl: String,
    imageLoader: ImageLoader,
    onClick: () -> Unit
) {
    val thumbUrl = CollamUrlHelper.resolveStudioThumbnailUrl(serverBaseUrl, item)

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
        border = null,
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 4f)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("studio_image_tile_${item.id}")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            CollamNetworkImage(
                imageUrl = thumbUrl,
                imageLoader = imageLoader,
                contentDescription = item.prompt.ifBlank { "Studio creation" },
                contentScale = ContentScale.Crop,
                compactErrorUi = true,
                modifier = Modifier.fillMaxSize()
            )

            // Top-start category/mode badge
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(AbyssObsidian.copy(alpha = 0.72f))
                    .padding(horizontal = 7.dp, vertical = 3.dp)
            ) {
                Text(
                    text = if (item.isUpscaled) "4x" else item.mode.ifBlank { "T2I" },
                    style = RonovaMonospaceStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = if (item.isUpscaled) GazeGold else HorizonFlare
                )
            }

            // Bottom subtle prompt/model caption
            if (item.model.isNotBlank() || item.prompt.isNotBlank()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .background(AbyssObsidian.copy(alpha = 0.76f))
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = item.prompt.ifBlank { item.model },
                        style = MaterialTheme.typography.labelSmall,
                        color = PaleSilverIvory,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (item.model.isNotBlank() && item.prompt.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = HorizonFlare,
                                modifier = Modifier.size(10.dp)
                            )
                            Text(
                                text = item.model,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = MutedAsh,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}
