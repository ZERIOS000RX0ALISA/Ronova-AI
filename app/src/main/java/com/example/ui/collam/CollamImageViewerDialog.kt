package com.example.ui.collam

import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AspectRatio
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import com.example.domain.collam.CollamImageHelper
import com.example.domain.collam.CollamJobState
import com.example.domain.collam.CollamUrlHelper
import com.example.domain.collam.MarkupStrokeData
import com.example.domain.collam.StudioImageItem
import com.example.domain.safety.SafetyEvent
import com.example.ui.safety.RonovaSafetyBlockCard
import com.example.ui.safety.SafetyPinDialog
import com.example.ui.safety.SafetyPinDialogMode
import com.example.ui.safety.SupportResourcesBottomSheet
import com.example.ui.theme.AbyssObsidian
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import kotlinx.coroutines.launch

@Composable
fun CollamImageViewerDialog(
    initialItem: StudioImageItem,
    serverBaseUrl: String,
    imageLoader: ImageLoader,
    upscaleJob: CollamJobState? = null,
    onDownloadImageBytes: suspend (StudioImageItem) -> Result<ByteArray>,
    onUploadMarkupBytes: suspend (ByteArray) -> Result<String>,
    onSubmitEdit: (
        item: StudioImageItem,
        instruction: String,
        strength: Float,
        explicitRefId: String?,
        markedImageBytes: ByteArray?
    ) -> Unit,
    onStartUpscale: (item: StudioImageItem, scale: String, targetSize: Int?) -> Unit,
    onCancelUpscale: () -> Unit,
    onDeleteImage: suspend (StudioImageItem) -> Result<Unit>,
    onUnlockSafetyWithPin: (suspend (pin: String) -> Result<Unit>)? = null,
    onDismissUpscaleSafety: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var activeItem by remember(initialItem.id) { mutableStateOf(initialItem) }

    LaunchedEffect(upscaleJob?.results) {
        val finished = upscaleJob?.results?.lastOrNull()
        if (finished != null && upscaleJob.isRunning == false) {
            activeItem = finished
        }
    }

    var zoomScale by remember(activeItem.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(activeItem.id) { mutableStateOf(Offset.Zero) }
    var imageAspectRatio by remember(activeItem.id) {
        mutableFloatStateOf(
            if (activeItem.width != null && activeItem.height != null && activeItem.height!! > 0) {
                (activeItem.width!!.toFloat() / activeItem.height!!.toFloat()).coerceIn(0.35f, 3.0f)
            } else {
                3f / 4f
            }
        )
    }

    var isMarkupMode by remember { mutableStateOf(false) }
    val markupStrokes = remember(activeItem.id) { mutableStateListOf<MarkupStrokeData>() }
    var activeStrokePoints by remember { mutableStateOf<List<Pair<Float, Float>>>(emptyList()) }
    var markupCanvasSize by remember { mutableStateOf(IntSize.Zero) }
    var pendingMarkedBytes by remember { mutableStateOf<ByteArray?>(null) }
    var pendingMarkedRefId by remember { mutableStateOf<String?>(null) }

    var isMetadataOpen by remember { mutableStateOf(false) }
    var isEditSheetOpen by remember { mutableStateOf(false) }
    var isUpscaleSheetOpen by remember { mutableStateOf(false) }
    var isDeleteConfirmOpen by remember { mutableStateOf(false) }
    var isActionBusy by remember { mutableStateOf(false) }
    var safetyPinTargetEvent by remember { mutableStateOf<SafetyEvent?>(null) }
    var safetyPinError by remember { mutableStateOf<String?>(null) }
    var isSafetyUnlocking by remember { mutableStateOf(false) }
    var isSupportSheetOpen by remember { mutableStateOf(false) }

    val resolvedUrl = CollamUrlHelper.resolveStudioImageUrl(serverBaseUrl, activeItem)
    val isUpscalingNow = upscaleJob?.isRunning == true

    Dialog(
        onDismissRequest = {
            if (!isActionBusy) onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(AbyssObsidian)
                .testTag("collam_fullscreen_viewer")
        ) {
            // Center Zoomable Image or Markup Canvas
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = 74.dp, bottom = 92.dp, start = 12.dp, end = 12.dp)
                    .then(
                        if (!isMarkupMode && !isUpscalingNow) {
                            Modifier
                                .pointerInput(activeItem.id) {
                                    detectTransformGestures { _, pan, zoom, _ ->
                                        val nextScale = (zoomScale * zoom).coerceIn(1f, 5f)
                                        zoomScale = nextScale
                                        panOffset = if (nextScale > 1f) {
                                            panOffset + pan
                                        } else {
                                            Offset.Zero
                                        }
                                    }
                                }
                                .pointerInput(activeItem.id) {
                                    detectTapGestures(
                                        onDoubleTap = {
                                            if (zoomScale > 1.05f) {
                                                zoomScale = 1f
                                                panOffset = Offset.Zero
                                            } else {
                                                zoomScale = 2.4f
                                            }
                                        }
                                    )
                                }
                        } else {
                            Modifier
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                val containerAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else 1f
                val fittedModifier = if (imageAspectRatio >= containerAspect) {
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(imageAspectRatio)
                } else {
                    Modifier
                        .fillMaxSize()
                        .let {
                            Modifier
                                .aspectRatio(imageAspectRatio, matchHeightConstraintsFirst = true)
                        }
                }

                Box(
                    modifier = fittedModifier
                        .graphicsLayer(
                            scaleX = if (isMarkupMode) 1f else zoomScale,
                            scaleY = if (isMarkupMode) 1f else zoomScale,
                            translationX = if (isMarkupMode) 0f else panOffset.x,
                            translationY = if (isMarkupMode) 0f else panOffset.y
                        )
                        .onSizeChanged { markupCanvasSize = it },
                    contentAlignment = Alignment.Center
                ) {
                    CollamNetworkImage(
                        imageUrl = resolvedUrl,
                        imageLoader = imageLoader,
                        contentDescription = activeItem.prompt.ifBlank { "Studio image" },
                        contentScale = ContentScale.Fit,
                        onIntrinsicRatio = { ratio ->
                            imageAspectRatio = ratio
                        },
                        modifier = Modifier.fillMaxSize()
                    )

                    if (isMarkupMode) {
                        Canvas(
                            modifier = Modifier
                                .fillMaxSize()
                                .pointerInput(activeItem.id, markupCanvasSize) {
                                    detectDragGestures(
                                        onDragStart = { start ->
                                            val w = markupCanvasSize.width.toFloat().coerceAtLeast(1f)
                                            val h = markupCanvasSize.height.toFloat().coerceAtLeast(1f)
                                            val pt = (start.x / w).coerceIn(0f, 1f) to (start.y / h).coerceIn(0f, 1f)
                                            activeStrokePoints = listOf(pt)
                                        },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            val w = markupCanvasSize.width.toFloat().coerceAtLeast(1f)
                                            val h = markupCanvasSize.height.toFloat().coerceAtLeast(1f)
                                            val pt = (change.position.x / w).coerceIn(0f, 1f) to
                                                (change.position.y / h).coerceIn(0f, 1f)
                                            activeStrokePoints = activeStrokePoints + pt
                                        },
                                        onDragEnd = {
                                            if (activeStrokePoints.isNotEmpty()) {
                                                markupStrokes.add(
                                                    MarkupStrokeData(normalizedPoints = activeStrokePoints)
                                                )
                                                activeStrokePoints = emptyList()
                                            }
                                        },
                                        onDragCancel = {
                                            activeStrokePoints = emptyList()
                                        }
                                    )
                                }
                                .testTag("collam_markup_canvas")
                        ) {
                            val strokePx = (minOf(size.width, size.height) * 0.018f).coerceAtLeast(8f)
                            val highlightColor = HorizonFlare.copy(alpha = 0.62f)

                            val allStrokes = if (activeStrokePoints.isNotEmpty()) {
                                markupStrokes + MarkupStrokeData(normalizedPoints = activeStrokePoints)
                            } else {
                                markupStrokes.toList()
                            }

                            allStrokes.forEach { stroke ->
                                if (stroke.normalizedPoints.size == 1) {
                                    val (nx, ny) = stroke.normalizedPoints[0]
                                    drawCircle(
                                        color = highlightColor,
                                        radius = strokePx / 2f,
                                        center = Offset(nx * size.width, ny * size.height)
                                    )
                                } else if (stroke.normalizedPoints.size > 1) {
                                    val path = Path()
                                    val first = stroke.normalizedPoints.first()
                                    path.moveTo(first.first * size.width, first.second * size.height)
                                    for (i in 1 until stroke.normalizedPoints.size) {
                                        val pt = stroke.normalizedPoints[i]
                                        path.lineTo(pt.first * size.width, pt.second * size.height)
                                    }
                                    drawPath(
                                        path = path,
                                        color = highlightColor,
                                        style = Stroke(
                                            width = strokePx,
                                            cap = StrokeCap.Round,
                                            join = StrokeJoin.Round
                                        )
                                    )
                                }
                            }
                        }
                    }
                }

                // Live 4x AnimeSharp Dotted-Grid Progress Overlay directly over the viewer
                if (isUpscalingNow && upscaleJob != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.90f)
                            .aspectRatio(imageAspectRatio.coerceIn(0.65f, 1.6f))
                    ) {
                        CollamLiveDottedGridCard(
                            stageLabel = upscaleJob.progress.stage,
                            percent = upscaleJob.progress.percent,
                            step = upscaleJob.progress.step,
                            totalSteps = upscaleJob.progress.totalSteps,
                            onCancel = onCancelUpscale,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }

                val upscaleSafetyEvent = upscaleJob?.safetyEvent
                if (!isUpscalingNow && upscaleSafetyEvent != null && upscaleSafetyEvent.isBlock) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .align(Alignment.Center)
                    ) {
                        RonovaSafetyBlockCard(
                            safetyEvent = upscaleSafetyEvent,
                            compact = true,
                            onUnlockWithPin = if (upscaleSafetyEvent.canUnlockWithPin && !upscaleSafetyEvent.showSupportResources && onUnlockSafetyWithPin != null) {
                                {
                                    safetyPinError = null
                                    safetyPinTargetEvent = upscaleSafetyEvent
                                }
                            } else {
                                null
                            },
                            onOpenSupportResources = if (upscaleSafetyEvent.showSupportResources) {
                                { isSupportSheetOpen = true }
                            } else {
                                null
                            },
                            onDismiss = onDismissUpscaleSafety
                        )
                    }
                }
            }

            // Top Chrome Bar: Close | Download | Share | Overflow Metadata
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .background(AbyssObsidian.copy(alpha = 0.80f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                IconButton(
                    onClick = {
                        if (isMarkupMode) {
                            isMarkupMode = false
                            markupStrokes.clear()
                        } else {
                            onDismiss()
                        }
                    },
                    modifier = Modifier.testTag("collam_viewer_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close Viewer",
                        tint = PaleSilverIvory
                    )
                }

                if (isMarkupMode) {
                    Text(
                        text = "Draw to highlight edit area",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = HorizonFlare
                    )
                    Spacer(modifier = Modifier.size(48.dp))
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                if (isActionBusy) return@IconButton
                                coroutineScope.launch {
                                    isActionBusy = true
                                    onDownloadImageBytes(activeItem)
                                        .onSuccess { bytes ->
                                            CollamImageHelper.saveImageToMediaStoreGallery(
                                                context = context,
                                                bytes = bytes,
                                                fileNameStem = "ronova_${activeItem.id}"
                                            ).onSuccess { savedName ->
                                                Toast.makeText(
                                                    context,
                                                    "Saved to Gallery: $savedName",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }.onFailure { err ->
                                                Toast.makeText(
                                                    context,
                                                    err.localizedMessage ?: "Save failed",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "Download failed",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    isActionBusy = false
                                }
                            },
                            modifier = Modifier.testTag("collam_viewer_download_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Download to Gallery",
                                tint = PaleSilverIvory
                            )
                        }

                        IconButton(
                            onClick = {
                                if (isActionBusy) return@IconButton
                                coroutineScope.launch {
                                    isActionBusy = true
                                    onDownloadImageBytes(activeItem)
                                        .onSuccess { bytes ->
                                            CollamImageHelper.prepareShareImageIntent(
                                                context = context,
                                                bytes = bytes,
                                                fileNameStem = "ronova_${activeItem.id}"
                                            ).onSuccess { chooser ->
                                                context.startActivity(chooser)
                                            }.onFailure { err ->
                                                Toast.makeText(
                                                    context,
                                                    err.localizedMessage ?: "Share failed",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                        .onFailure { err ->
                                            Toast.makeText(
                                                context,
                                                err.localizedMessage ?: "Unable to fetch image",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    isActionBusy = false
                                }
                            },
                            modifier = Modifier.testTag("collam_viewer_share_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share Image",
                                tint = PaleSilverIvory
                            )
                        }

                        IconButton(
                            onClick = { isMetadataOpen = true },
                            modifier = Modifier.testTag("collam_viewer_overflow_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MoreVert,
                                contentDescription = "Image Metadata",
                                tint = PaleSilverIvory
                            )
                        }
                    }
                }
            }

            // Busy Spinner Indicator
            if (isActionBusy) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(CircleShape)
                        .background(SmokedCrimsonSlate.copy(alpha = 0.90f))
                        .padding(14.dp)
                ) {
                    CircularProgressIndicator(
                        color = HorizonFlare,
                        modifier = Modifier.size(28.dp),
                        strokeWidth = 2.5.dp
                    )
                }
            }

            // Bottom Action Bar (Viewer Actions OR Markup Drawing Controls)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .background(AbyssObsidian.copy(alpha = 0.88f))
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                if (isMarkupMode) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ViewerActionPill(
                            icon = Icons.AutoMirrored.Filled.Undo,
                            label = "Undo",
                            tint = PaleSilverIvory,
                            enabled = markupStrokes.isNotEmpty() && !isActionBusy,
                            testTag = "collam_markup_undo_button",
                            onClick = {
                                if (markupStrokes.isNotEmpty()) {
                                    markupStrokes.removeAt(markupStrokes.lastIndex)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                        ViewerActionPill(
                            icon = Icons.Default.DeleteOutline,
                            label = "Clear",
                            tint = MutedAsh,
                            enabled = markupStrokes.isNotEmpty() && !isActionBusy,
                            testTag = "collam_markup_clear_button",
                            onClick = { markupStrokes.clear() },
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                if (markupStrokes.isEmpty() || isActionBusy) return@Button
                                coroutineScope.launch {
                                    isActionBusy = true
                                    val bytesResult = onDownloadImageBytes(activeItem)
                                    val sourceBytes = bytesResult.getOrNull()
                                    if (sourceBytes == null) {
                                        Toast.makeText(
                                            context,
                                            bytesResult.exceptionOrNull()?.localizedMessage ?: "Failed to load image",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                        isActionBusy = false
                                        return@launch
                                    }
                                    val composited = CollamImageHelper.compositeMarkupOntoImageBytes(
                                        sourceImageBytes = sourceBytes,
                                        strokes = markupStrokes.toList()
                                    ).getOrNull()
                                    if (composited == null) {
                                        Toast.makeText(context, "Unable to render markup.", Toast.LENGTH_SHORT).show()
                                        isActionBusy = false
                                        return@launch
                                    }
                                    val uploadRes = onUploadMarkupBytes(composited)
                                    isActionBusy = false
                                    uploadRes.onSuccess { refId ->
                                        pendingMarkedBytes = composited
                                        pendingMarkedRefId = refId
                                        isMarkupMode = false
                                        isEditSheetOpen = true
                                    }.onFailure { err ->
                                        Toast.makeText(
                                            context,
                                            err.localizedMessage ?: "Markup upload failed",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            enabled = markupStrokes.isNotEmpty() && !isActionBusy,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = RonovaCrimson,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1.2f)
                                .heightIn(min = 48.dp)
                                .testTag("collam_markup_done_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.size(4.dp))
                            Text(
                                text = "Done",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        ViewerActionPill(
                            icon = Icons.Default.Edit,
                            label = "Edit",
                            tint = HorizonFlare,
                            enabled = !isActionBusy && !isUpscalingNow,
                            testTag = "collam_viewer_edit_button",
                            onClick = {
                                pendingMarkedBytes = null
                                pendingMarkedRefId = null
                                isEditSheetOpen = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                        ViewerActionPill(
                            icon = Icons.Default.Brush,
                            label = "Markup",
                            tint = GazeGold,
                            enabled = !isActionBusy && !isUpscalingNow,
                            testTag = "collam_viewer_markup_button",
                            onClick = {
                                zoomScale = 1f
                                panOffset = Offset.Zero
                                markupStrokes.clear()
                                isMarkupMode = true
                            },
                            modifier = Modifier.weight(1f)
                        )
                        ViewerActionPill(
                            icon = Icons.Default.AspectRatio,
                            label = "Resize",
                            tint = PaleSilverIvory,
                            enabled = !isActionBusy && !isUpscalingNow,
                            testTag = "collam_viewer_resize_button",
                            onClick = { isUpscaleSheetOpen = true },
                            modifier = Modifier.weight(1f)
                        )
                        ViewerActionPill(
                            icon = Icons.Default.DeleteOutline,
                            label = "Remove",
                            tint = StatusErrorCrimson,
                            enabled = !isActionBusy && !isUpscalingNow,
                            testTag = "collam_viewer_remove_button",
                            onClick = { isDeleteConfirmOpen = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    if (isMetadataOpen) {
        CollamMetadataBottomSheet(
            item = activeItem,
            onDismiss = { isMetadataOpen = false }
        )
    }

    if (isEditSheetOpen) {
        CollamEditBottomSheet(
            item = activeItem,
            hasMarkupOverlay = pendingMarkedBytes != null,
            onSubmitEdit = { instruction, strength ->
                val refOverride = pendingMarkedRefId
                val markedBytes = pendingMarkedBytes
                isEditSheetOpen = false
                pendingMarkedRefId = null
                pendingMarkedBytes = null
                onSubmitEdit(activeItem, instruction, strength, refOverride, markedBytes)
                onDismiss()
            },
            onDismiss = {
                isEditSheetOpen = false
                pendingMarkedRefId = null
                pendingMarkedBytes = null
            }
        )
    }

    if (isUpscaleSheetOpen) {
        CollamUpscaleBottomSheet(
            item = activeItem,
            onStartUpscale = { scale, targetSize ->
                isUpscaleSheetOpen = false
                onStartUpscale(activeItem, scale, targetSize)
            },
            onDismiss = { isUpscaleSheetOpen = false }
        )
    }

    if (isDeleteConfirmOpen) {
        AlertDialog(
            onDismissRequest = { if (!isActionBusy) isDeleteConfirmOpen = false },
            containerColor = SmokedCrimsonSlate,
            titleContentColor = PaleSilverIvory,
            textContentColor = PaleSilverIvory,
            title = { Text("Remove Studio Image?") },
            text = {
                Text(
                    text = "This permanently deletes the image from Ronova Studio on the server.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MutedAsh
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (isActionBusy) return@Button
                        coroutineScope.launch {
                            isActionBusy = true
                            val delResult = onDeleteImage(activeItem)
                            isActionBusy = false
                            delResult.onSuccess {
                                isDeleteConfirmOpen = false
                                onDismiss()
                            }.onFailure { err ->
                                isDeleteConfirmOpen = false
                                Toast.makeText(
                                    context,
                                    err.localizedMessage ?: "Failed to delete image.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = StatusErrorCrimson,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("collam_viewer_confirm_delete_button")
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { isDeleteConfirmOpen = false },
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text("Cancel", color = MutedAsh)
                }
            }
        )
    }

    if (safetyPinTargetEvent != null && onUnlockSafetyWithPin != null) {
        SafetyPinDialog(
            mode = SafetyPinDialogMode.VERIFY_TO_SWITCH,
            title = "Unlock Adult Mode",
            subtitle = "Enter your 4–6 digit Safety PIN to switch to Adult Mode and continue.",
            confirmLabel = "Unlock",
            isSubmitting = isSafetyUnlocking,
            externalError = safetyPinError,
            onDismiss = {
                safetyPinTargetEvent = null
                safetyPinError = null
            },
            onSubmitVerify = { pin ->
                coroutineScope.launch {
                    isSafetyUnlocking = true
                    safetyPinError = null
                    onUnlockSafetyWithPin(pin).onSuccess {
                        isSafetyUnlocking = false
                        safetyPinTargetEvent = null
                        onDismissUpscaleSafety()
                        onStartUpscale(activeItem, "4x AnimeSharp", null)
                    }.onFailure { err ->
                        isSafetyUnlocking = false
                        safetyPinError = err.localizedMessage ?: "Incorrect Safety PIN."
                    }
                }
            }
        )
    }

    if (isSupportSheetOpen) {
        SupportResourcesBottomSheet(
            onDismiss = { isSupportSheetOpen = false }
        )
    }
}

@Composable
private fun ViewerActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else MutedAsh.copy(alpha = 0.4f),
            modifier = Modifier.size(18.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (enabled) PaleSilverIvory else MutedAsh.copy(alpha = 0.4f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
