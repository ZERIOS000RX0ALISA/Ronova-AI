package com.example.ui.collam

import android.util.Log
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BrokenImage
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Compare
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import coil.compose.AsyncImage
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.collam.CollamImageHelper
import com.example.domain.collam.CollamJobState
import com.example.domain.collam.CollamUrlHelper
import com.example.domain.collam.StudioImageItem
import com.example.domain.collam.cleanCollamStageLabel
import com.example.domain.collam.extractCollamStepPair
import com.example.domain.collam.formatCollamProgressBadge
import com.example.domain.safety.SafetyEvent
import com.example.ui.safety.CollamSanitizedNoticeBadge
import com.example.ui.safety.RonovaSafetyBlockCard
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
import kotlin.math.PI
import kotlin.math.sin

@Composable
fun CollamGenerationCard(
    job: CollamJobState?,
    persistedResults: List<StudioImageItem>,
    serverBaseUrl: String,
    imageLoader: ImageLoader,
    onOpenViewer: (StudioImageItem) -> Unit,
    onEditResult: (StudioImageItem) -> Unit,
    onCompareWithOriginal: (StudioImageItem) -> Unit,
    onCancelJob: (() -> Unit)? = null,
    onRetryJob: (() -> Unit)? = null,
    onUnlockWithPin: ((SafetyEvent) -> Unit)? = null,
    onOpenSupportResources: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val activeResults = if (job != null && job.results.isNotEmpty()) {
        job.results
    } else {
        persistedResults
    }
    val isRunning = job?.isRunning == true
    val isCancelled = job?.isCancelled == true
    val errorMsg = job?.errorMessage
    val safetyEvent = job?.safetyEvent
    val sanitizedNotice = job?.sanitizedNotice

    if (!isRunning &&
        !isCancelled &&
        activeResults.isEmpty() &&
        errorMsg == null &&
        (safetyEvent == null || !safetyEvent.isBlock) &&
        sanitizedNotice.isNullOrBlank()
    ) {
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (!sanitizedNotice.isNullOrBlank()) {
            CollamSanitizedNoticeBadge(notice = sanitizedNotice)
        }

        // Render any already-completed images first
        activeResults.forEach { item ->
            CollamRenderedResultCard(
                item = item,
                serverBaseUrl = serverBaseUrl,
                imageLoader = imageLoader,
                onOpenViewer = { onOpenViewer(item) },
                onEditResult = { onEditResult(item) },
                onCompareWithOriginal = { onCompareWithOriginal(item) }
            )
        }

        // Render live dotted-grid generation box while actively generating (key only on card mode so progress ticks never recreate the card)
        val displayMode = when {
            isRunning && job?.progress != null -> 1
            !isRunning && safetyEvent != null && safetyEvent.isBlock && activeResults.isEmpty() -> 4
            !isRunning && isCancelled && activeResults.isEmpty() -> 3
            !isRunning && errorMsg != null && activeResults.isEmpty() -> 2
            else -> 0
        }
        AnimatedContent(
            targetState = displayMode,
            transitionSpec = {
                fadeIn(animationSpec = tween(240)) togetherWith fadeOut(animationSpec = tween(200))
            },
            label = "collam_generation_card_transition"
        ) { mode ->
            when (mode) {
                1 -> {
                    val progress = job?.progress
                    if (progress != null) {
                        CollamLiveDottedGridCard(
                            stageLabel = progress.stage,
                            percent = progress.percent,
                            step = progress.step,
                            totalSteps = progress.totalSteps,
                            jobIndex = progress.jobIndex,
                            jobTotal = progress.jobTotal,
                            onCancel = onCancelJob,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(3f / 4f)
                        )
                    }
                }
                4 -> {
                    if (safetyEvent != null) {
                        RonovaSafetyBlockCard(
                            safetyEvent = safetyEvent,
                            onUnlockWithPin = if (safetyEvent.canUnlockWithPin && !safetyEvent.showSupportResources && onUnlockWithPin != null) {
                                { onUnlockWithPin(safetyEvent) }
                            } else {
                                null
                            },
                            onOpenSupportResources = if (safetyEvent.showSupportResources) onOpenSupportResources else null,
                            onRetry = if (!safetyEvent.showSupportResources) onRetryJob else null
                        )
                    }
                }
                2 -> {
                    val error = errorMsg ?: "Collam generation failed."
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                        border = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("collam_generation_error_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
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
                                    text = error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = PaleSilverIvory
                                )
                            }
                            if (onRetryJob != null) {
                                Row(
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onRetryJob)
                                        .padding(horizontal = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Retry generation",
                                        tint = HorizonFlare,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Retry",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = HorizonFlare
                                    )
                                }
                            }
                        }
                    }
                }
                3 -> {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                        border = null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("collam_generation_cancelled_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = null,
                                    tint = MutedAsh,
                                    modifier = Modifier.size(18.dp)
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = "Cancelled",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = PaleSilverIvory
                                    )
                                    Text(
                                        text = "Image generation stopped.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MutedAsh
                                    )
                                }
                            }
                            if (onRetryJob != null) {
                                Row(
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(onClick = onRetryJob)
                                        .padding(horizontal = 10.dp)
                                        .testTag("collam_cancelled_retry_button"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "Run generation again",
                                        tint = HorizonFlare,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "Run Again",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = HorizonFlare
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
fun CollamLiveDottedGridCard(
    stageLabel: String,
    percent: Int,
    step: Int? = null,
    totalSteps: Int? = null,
    jobIndex: Int? = null,
    jobTotal: Int? = null,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val extractedPair = remember(stageLabel) { extractCollamStepPair(stageLabel) }
    val resolvedStep = step?.takeIf { it > 0 } ?: extractedPair?.first
    val resolvedTotalSteps = totalSteps?.takeIf { it > 0 } ?: extractedPair?.second
    val resolvedStage = remember(stageLabel) { cleanCollamStageLabel(stageLabel) }
    val clampedPercent = percent.coerceIn(0, 100)
    val effectivePercent = if (clampedPercent == 0 && resolvedStep != null && resolvedTotalSteps != null && resolvedTotalSteps > 0) {
        ((resolvedStep.toFloat() / resolvedTotalSteps.toFloat()) * 100f).toInt().coerceIn(0, 100)
    } else {
        clampedPercent
    }
    val badgeText = remember(resolvedStage, clampedPercent, resolvedStep, resolvedTotalSteps) {
        formatCollamProgressBadge(
            stage = resolvedStage,
            percent = clampedPercent,
            step = resolvedStep,
            totalSteps = resolvedTotalSteps
        )
    }
    val animatedPercentRatio by animateFloatAsState(
        targetValue = effectivePercent / 100f,
        animationSpec = tween(durationMillis = 260),
        label = "collam_dot_progress_ratio"
    )
    val transition = rememberInfiniteTransition(label = "collam_dotted_grid_shimmer")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dot_wave_phase"
    )

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = AbyssObsidian),
        border = null,
        modifier = modifier.testTag("collam_live_dotted_grid_card")
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            // Subtle radial backdrop glow
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                RonovaCrimson.copy(alpha = 0.16f),
                                SmokedCrimsonSlate.copy(alpha = 0.88f),
                                AbyssObsidian
                            )
                        )
                    )
            )

            // Animated glowing dot-matrix canvas
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(18.dp)
            ) {
                val spacingPx = 22.dp.toPx()
                val cols = (size.width / spacingPx).toInt().coerceIn(8, 22)
                val rows = (size.height / spacingPx).toInt().coerceIn(8, 22)
                val stepX = if (cols > 1) size.width / (cols - 1) else size.width
                val stepY = if (rows > 1) size.height / (rows - 1) else size.height
                val baseRadius = 2.1.dp.toPx()
                val progressRatio = animatedPercentRatio

                for (r in 0 until rows) {
                    for (c in 0 until cols) {
                        val normX = if (cols > 1) c.toFloat() / (cols - 1) else 0.5f
                        val normY = if (rows > 1) r.toFloat() / (rows - 1) else 0.5f
                        val wave = (sin(phase + (normX * 4.5f) + (normY * 3.8f)) + 1f) * 0.5f
                        val revealed = normY <= (progressRatio + 0.18f)
                        val dotAlpha = if (revealed) {
                            0.22f + (wave * 0.58f)
                        } else {
                            0.08f + (wave * 0.20f)
                        }.coerceIn(0.06f, 0.90f)
                        val dotColor = if (wave > 0.82f && revealed) {
                            GazeGold.copy(alpha = dotAlpha * 0.78f)
                        } else if (revealed) {
                            HorizonFlare.copy(alpha = dotAlpha)
                        } else {
                            RonovaCrimson.copy(alpha = dotAlpha)
                        }
                        drawCircle(
                            color = dotColor,
                            radius = baseRadius * (0.78f + wave * 0.55f),
                            center = Offset(x = c * stepX, y = r * stepY)
                        )
                    }
                }
            }

            // Top bar: live stage pill + queue counter + optional Cancel
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopStart)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .clip(RoundedCornerShape(12.dp))
                        .background(SmokedCrimsonSlate.copy(alpha = 0.88f))
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = HorizonFlare,
                        modifier = Modifier.size(14.dp)
                    )
                    AnimatedContent(
                        targetState = resolvedStage,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(220)) togetherWith fadeOut(animationSpec = tween(180))
                        },
                        label = "collam_stage_label_crossfade"
                    ) { animatedStage ->
                        Text(
                            text = animatedStage,
                            style = MaterialTheme.typography.labelMedium.copy(
                                textDirection = TextDirection.Content
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("collam_progress_stage_label")
                        )
                    }
                    if (jobIndex != null && jobTotal != null && jobTotal > 1) {
                        Text(
                            text = "• $jobIndex/$jobTotal",
                            style = RonovaMonospaceStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                            color = GazeGold,
                            maxLines = 1
                        )
                    }
                }

                if (onCancel != null) {
                    IconButton(
                        onClick = onCancel,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(SmokedCrimsonSlate.copy(alpha = 0.85f))
                            .testTag("collam_cancel_job_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Cancel Image Generation",
                            tint = PaleSilverIvory,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Bottom-right step counter / percentage / stage badge pill
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(SmokedCrimsonSlate.copy(alpha = 0.88f))
                    .padding(horizontal = 10.dp, vertical = 5.dp)
                    .testTag("collam_progress_percent_pill")
            ) {
                Text(
                    text = badgeText,
                    style = RonovaMonospaceStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    color = HorizonFlare
                )
            }
        }
    }
}

@Composable
private fun CollamRenderedResultCard(
    item: StudioImageItem,
    serverBaseUrl: String,
    imageLoader: ImageLoader,
    onOpenViewer: () -> Unit,
    onEditResult: () -> Unit,
    onCompareWithOriginal: () -> Unit
) {
    val resolvedUrl = CollamUrlHelper.resolveStudioImageUrl(serverBaseUrl, item)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("collam_result_card_${item.id}"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
            border = null,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenViewer)
                .testTag("collam_result_image_${item.id}")
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                var aspectRatio by remember(item.id, item.width, item.height) {
                    val w = item.width
                    val h = item.height
                    val initialAspect = if (w != null && h != null && w > 0 && h > 0) {
                        (w.toFloat() / h.toFloat()).coerceIn(0.5f, 2.0f)
                    } else {
                        3f / 4f
                    }
                    mutableFloatStateOf(initialAspect)
                }
                CollamNetworkImage(
                    imageUrl = resolvedUrl,
                    imageLoader = imageLoader,
                    contentDescription = item.prompt.ifBlank { "Generated Studio image" },
                    contentScale = ContentScale.Crop,
                    onIntrinsicRatio = { intrinsic ->
                        if (item.width == null || item.height == null || item.width <= 0 || item.height <= 0) {
                            aspectRatio = intrinsic.coerceIn(0.5f, 2.0f)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(aspectRatio)
                )

                if (item.model.isNotBlank() || item.isUpscaled) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(AbyssObsidian.copy(alpha = 0.72f))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (item.isUpscaled) item.scaleFactor ?: "4x Upscaled" else item.mode,
                            style = RonovaMonospaceStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                            color = if (item.isUpscaled) GazeGold else HorizonFlare
                        )
                        if (item.model.isNotBlank()) {
                            Text(
                                text = item.model,
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = PaleSilverIvory,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }

        // Action Pills beneath result image: [Edit Result] and (if I2I) [Compare with Original]
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ResultActionPill(
                icon = Icons.Default.Edit,
                label = "Edit Result",
                accentColor = HorizonFlare,
                testTag = "collam_edit_result_${item.id}",
                onClick = onEditResult,
                modifier = Modifier.weight(1f)
            )
            if (item.isI2I) {
                ResultActionPill(
                    icon = Icons.Default.Compare,
                    label = "Compare with Original",
                    accentColor = HorizonFlare,
                    testTag = "collam_compare_result_${item.id}",
                    onClick = onCompareWithOriginal,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun ResultActionPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    accentColor: Color,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.size(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = PaleSilverIvory,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun CollamNetworkImage(
    imageUrl: String,
    imageLoader: ImageLoader,
    contentDescription: String,
    contentScale: ContentScale,
    modifier: Modifier = Modifier,
    compactErrorUi: Boolean = false,
    onIntrinsicRatio: ((Float) -> Unit)? = null
) {
    val context = LocalContext.current
    var retryNonce by remember(imageUrl) { mutableIntStateOf(0) }
    var isLoading by remember(imageUrl, retryNonce) {
        mutableStateOf(imageUrl.isNotBlank())
    }
    var errorMessage by remember(imageUrl, retryNonce) {
        mutableStateOf(
            if (imageUrl.isBlank()) "Image URL is empty or server disconnected." else null
        )
    }

    LaunchedEffect(imageUrl) {
        if (imageUrl.isBlank()) {
            Log.e("CollamImage", "Blank Collam image URL passed to CollamNetworkImage")
            runCatching {
                RonovaLogManager.getInstance().log(
                    level = LogLevel.ERROR,
                    category = LogCategory.NETWORK,
                    eventName = "COLLAM_IMAGE_EMPTY_URL",
                    message = "Cannot render Collam image because resolved URL is empty.",
                    component = "CollamNetworkImage"
                )
            }
        }
    }

    val imageRequest = remember(imageUrl, retryNonce, context) {
        CollamImageHelper.buildImageRequest(
            context = context,
            imageUrl = imageUrl,
            retryNonce = retryNonce
        )
    }

    Box(
        modifier = modifier.background(SmokedCrimsonSlate),
        contentAlignment = Alignment.Center
    ) {
        if (imageUrl.isNotBlank() && errorMessage == null) {
            AsyncImage(
                model = imageRequest,
                imageLoader = imageLoader,
                contentDescription = contentDescription,
                contentScale = contentScale,
                onLoading = {
                    isLoading = true
                    errorMessage = null
                },
                onSuccess = { success ->
                    isLoading = false
                    errorMessage = null
                    val sz = success.painter.intrinsicSize
                    if (sz.width > 0f && sz.height > 0f) {
                        onIntrinsicRatio?.invoke((sz.width / sz.height).coerceIn(0.35f, 3.0f))
                    }
                },
                onError = { error ->
                    isLoading = false
                    val throwable = error.result.throwable
                    val reason = throwable.localizedMessage?.takeIf { it.isNotBlank() }
                        ?: throwable.javaClass.simpleName
                    errorMessage = reason
                    Log.e("CollamImage", "Failed to load Collam image URL=$imageUrl", throwable)
                    runCatching {
                        RonovaLogManager.getInstance().log(
                            level = LogLevel.ERROR,
                            category = LogCategory.NETWORK,
                            eventName = "COLLAM_IMAGE_LOAD_FAILED",
                            message = "URL=$imageUrl | reason=$reason",
                            component = "CollamNetworkImage"
                        )
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (isLoading && errorMessage == null) {
            CollamImageLoadingShimmer(modifier = Modifier.fillMaxSize())
        }

        val currentError = errorMessage
        if (currentError != null) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AbyssObsidian.copy(alpha = 0.86f))
                    .padding(horizontal = if (compactErrorUi) 10.dp else 18.dp, vertical = 14.dp)
                    .testTag("collam_image_error_state"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.BrokenImage,
                    contentDescription = "Image load failed",
                    tint = StatusErrorCrimson,
                    modifier = Modifier.size(if (compactErrorUi) 24.dp else 32.dp)
                )
                Spacer(modifier = Modifier.size(if (compactErrorUi) 6.dp else 8.dp))
                Text(
                    text = "Failed to load image",
                    style = MaterialTheme.typography.labelMedium.copy(
                        textDirection = TextDirection.Content
                    ),
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    textAlign = TextAlign.Center,
                    maxLines = if (compactErrorUi) 1 else 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (!compactErrorUi) {
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        text = currentError,
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.size(if (compactErrorUi) 8.dp else 12.dp))
                Button(
                    onClick = {
                        retryNonce += 1
                        if (imageUrl.isNotBlank()) {
                            isLoading = true
                            errorMessage = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White.copy(alpha = 0.08f),
                        contentColor = HorizonFlare
                    ),
                    border = null,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("collam_image_retry_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = HorizonFlare,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.size(6.dp))
                    Text(
                        text = "Reload",
                        style = MaterialTheme.typography.labelMedium.copy(
                            textDirection = TextDirection.Content
                        ),
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun CollamImageLoadingShimmer(modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "collam_image_shimmer")
    val shift by transition.animateFloat(
        initialValue = -0.4f,
        targetValue = 1.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "collam_shimmer_shift"
    )
    Box(
        modifier = modifier
            .testTag("collam_image_loading_shimmer")
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        SmokedCrimsonSlate,
                        ElevatedCrimsonSlate.copy(alpha = 0.92f),
                        RonovaCrimson.copy(alpha = 0.18f),
                        SmokedCrimsonSlate
                    ),
                    start = Offset(x = shift * 500f - 220f, y = 0f),
                    end = Offset(x = shift * 500f + 220f, y = 420f)
                )
            )
    )
}
