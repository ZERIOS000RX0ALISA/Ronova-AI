package com.example.ui.mozart

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.mozart.MozartJobState
import com.example.domain.mozart.MozartPlaybackState
import com.example.domain.mozart.MozartTrackItem
import com.example.domain.mozart.formatAudioDurationMs
import com.example.domain.mozart.normalizeMozartStageLabel
import com.example.domain.safety.SafetyEvent
import com.example.ui.safety.CollamSanitizedNoticeBadge
import com.example.ui.safety.RonovaSafetyBlockCard
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.RonovaMonospaceStyle
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusErrorCrimson
import com.example.ui.theme.StatusSuccessEmerald
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private val MozartFrameSurface = Color(0xFF141417)
private val MozartFrameBorder = Color(0xFF26262C)

@Composable
fun MozartGenerationPlayerCard(
    job: MozartJobState?,
    persistedTrack: MozartTrackItem?,
    playbackState: MozartPlaybackState,
    onTogglePlayPause: (MozartTrackItem) -> Unit,
    onSeekTrack: (trackId: String, fraction: Float) -> Unit,
    onDownloadTrack: (MozartTrackItem) -> Unit,
    onRegenerate: (() -> Unit)? = null,
    onCancelJob: (() -> Unit)? = null,
    onRetryJob: (() -> Unit)? = null,
    onUnlockWithPin: ((SafetyEvent) -> Unit)? = null,
    onOpenSupportResources: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val activeTrack = job?.track ?: persistedTrack
    val isRunning = job?.isRunning == true && activeTrack == null
    val isCancelled = job?.isCancelled == true && activeTrack == null
    val errorMsg = if (activeTrack == null) job?.errorMessage else null
    val safetyEvent = if (activeTrack == null) job?.safetyEvent else null
    val sanitizedNotice = job?.sanitizedNotice

    if (!isRunning &&
        !isCancelled &&
        activeTrack == null &&
        errorMsg == null &&
        (safetyEvent == null || !safetyEvent.isBlock) &&
        sanitizedNotice.isNullOrBlank()
    ) {
        return
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!sanitizedNotice.isNullOrBlank()) {
            CollamSanitizedNoticeBadge(notice = sanitizedNotice)
        }

        // Morphing horizontal ~82dp container for Generating -> Completed Track (Zero Layout Jump)
        val isHorizontalFrameVisible = isRunning || activeTrack != null
        if (isHorizontalFrameVisible) {
            val activeAccentBorder = if (isRunning || playbackState.activeTrackId == activeTrack?.id && playbackState.isPlaying) {
                RonovaCrimson.copy(alpha = 0.45f)
            } else {
                MozartFrameBorder
            }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MozartFrameSurface,
                border = BorderStroke(1.dp, activeAccentBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .testTag("mozart_horizontal_frame")
            ) {
                AnimatedContent(
                    targetState = if (activeTrack != null) 1 else 0,
                    transitionSpec = {
                        fadeIn(animationSpec = tween(260)) togetherWith fadeOut(animationSpec = tween(220))
                    },
                    label = "mozart_frame_player_morph"
                ) { mode ->
                    if (mode == 1 && activeTrack != null) {
                        MozartInlineAudioPlayerContent(
                            track = activeTrack,
                            playbackState = playbackState,
                            onTogglePlayPause = { onTogglePlayPause(activeTrack) },
                            onSeek = { fraction -> onSeekTrack(activeTrack.id, fraction) },
                            onDownload = { onDownloadTrack(activeTrack) },
                            onRegenerate = onRegenerate
                        )
                    } else {
                        val stageLabel = normalizeMozartStageLabel(job?.progress?.stage)
                        MozartHorizontalGeneratingContent(
                            stageLabel = stageLabel,
                            percent = job?.progress?.percent ?: 0,
                            onCancel = onCancelJob
                        )
                    }
                }
            }
        } else if (safetyEvent != null && safetyEvent.isBlock) {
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
        } else if (isCancelled) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(1.dp, CrimsonBorderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mozart_generation_cancelled_card")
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
                                text = "Music generation stopped.",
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
                                .testTag("mozart_cancelled_retry_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Run music generation again",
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
        } else if (errorMsg != null) {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SmokedCrimsonSlate),
                border = BorderStroke(1.dp, CrimsonBorderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mozart_generation_error_card")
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
                            text = errorMsg,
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
                                .padding(horizontal = 10.dp)
                                .testTag("mozart_error_retry_button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Retry music generation",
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
    }
}

@Composable
private fun MozartHorizontalGeneratingContent(
    stageLabel: String,
    percent: Int,
    onCancel: (() -> Unit)?
) {
    val transition = rememberInfiniteTransition(label = "mozart_generating_anim")
    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mozart_wave_phase"
    )
    val noteDrift by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mozart_note_drift"
    )
    val crimsonPulse by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.9f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "mozart_crimson_pulse"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("mozart_generating_frame")
    ) {
        // Minimalist monochrome line-art instruments + floating notes + pulsing waveform
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawMinimalistLineArtInstruments()
            drawPulsingWaveform(phase = wavePhase, pulseAlpha = crimsonPulse)
            drawFloatingNotes(progress = noteDrift, crimsonGlowAlpha = crimsonPulse)
        }

        // Foreground compact stage pill + subtle Cancel button
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0xCC0B0B0D))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("mozart_stage_pill"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(RonovaCrimson.copy(alpha = crimsonPulse))
                )
                Text(
                    text = if (percent > 0) "$stageLabel ($percent%)" else stageLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1
                )
            }

            if (onCancel != null) {
                Row(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onCancel)
                        .padding(horizontal = 10.dp)
                        .testTag("mozart_cancel_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Cancel music generation",
                        tint = MutedAsh,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Cancel",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = PaleSilverIvory.copy(alpha = 0.85f)
                    )
                }
            }
        }
    }
}

@Composable
fun MozartInlineAudioPlayerCard(
    track: MozartTrackItem,
    playbackState: MozartPlaybackState,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onDownload: () -> Unit,
    onRegenerate: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val isActiveTrack = playbackState.activeTrackId == track.id
    val isPlaying = isActiveTrack && playbackState.isPlaying
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MozartFrameSurface,
        border = BorderStroke(
            1.dp,
            if (isPlaying) RonovaCrimson.copy(alpha = 0.55f) else MozartFrameBorder
        ),
        modifier = modifier
            .fillMaxWidth()
            .height(82.dp)
            .testTag("mozart_audio_player_card_${track.id}")
    ) {
        MozartInlineAudioPlayerContent(
            track = track,
            playbackState = playbackState,
            onTogglePlayPause = onTogglePlayPause,
            onSeek = onSeek,
            onDownload = onDownload,
            onRegenerate = onRegenerate
        )
    }
}

@Composable
private fun MozartInlineAudioPlayerContent(
    track: MozartTrackItem,
    playbackState: MozartPlaybackState,
    onTogglePlayPause: () -> Unit,
    onSeek: (Float) -> Unit,
    onDownload: () -> Unit,
    onRegenerate: (() -> Unit)?
) {
    val isActive = playbackState.activeTrackId == track.id
    val isPlaying = isActive && playbackState.isPlaying
    val isBuffering = isActive && playbackState.isBuffering
    val progressFraction = playbackState.progressFractionFor(track.id, track.durationSeconds)
    val elapsedText = formatAudioDurationMs(playbackState.elapsedMsFor(track.id))
    val totalText = formatAudioDurationMs(playbackState.totalMsFor(track.id, track.durationSeconds))
    val peaks = remember(track.id, track.waveformPeaks) {
        if (track.waveformPeaks.isNotEmpty()) {
            track.waveformPeaks
        } else {
            buildDeterministicWaveform(track.id, barCount = 34)
        }
    }
    var downloadedFeedback by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(downloadedFeedback) {
        if (downloadedFeedback) {
            delay(1800L)
            downloadedFeedback = false
        }
    }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .padding(start = 8.dp, end = 4.dp)
            .testTag("mozart_audio_player_${track.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        // Left: Crimson circular Play / Pause button (48dp touch target, 38dp visual circle)
        Box(
            modifier = Modifier
                .minimumInteractiveComponentSize()
                .size(48.dp)
                .clip(CircleShape)
                .clickable(onClick = onTogglePlayPause)
                .testTag("mozart_player_play_pause_${track.id}"),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(RonovaCrimson),
                contentAlignment = Alignment.Center
            ) {
                if (isBuffering) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(
                        imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (isPlaying) "Pause track" else "Play track",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Center: Truncated prompt title + elapsed/total + interactive waveform scrubber
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = track.displayTitle(),
                    style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Content),
                    fontWeight = FontWeight.SemiBold,
                    color = PaleSilverIvory,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("mozart_player_title_${track.id}")
                )
                Text(
                    text = "$elapsedText / $totalText",
                    style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                    color = MutedAsh,
                    maxLines = 1,
                    modifier = Modifier.testTag("mozart_player_time_${track.id}")
                )
            }

            // Interactive waveform scrubber bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .pointerInput(track.id) {
                        detectTapGestures { offset ->
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            onSeek((offset.x / w).coerceIn(0f, 1f))
                        }
                    }
                    .pointerInput(track.id) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val w = size.width.toFloat().coerceAtLeast(1f)
                            onSeek((change.position.x / w).coerceIn(0f, 1f))
                        }
                    }
                    .testTag("mozart_player_scrubber_${track.id}"),
                contentAlignment = Alignment.Center
            ) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                ) {
                    val count = peaks.size.coerceAtLeast(1)
                    val slotWidth = size.width / count
                    val barWidth = (slotWidth * 0.54f).coerceAtLeast(2.dp.toPx())
                    val centerY = size.height / 2f
                    val maxBarH = size.height * 0.92f
                    peaks.forEachIndexed { idx, amp ->
                        val barFraction = (idx + 0.5f) / count.toFloat()
                        val played = barFraction <= progressFraction
                        val barH = (maxBarH * amp.coerceIn(0.18f, 1f))
                        val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                        val top = centerY - barH / 2f
                        drawRoundRect(
                            color = if (played) HorizonFlare else PaleSilverIvory.copy(alpha = 0.24f),
                            topLeft = Offset(left, top),
                            size = Size(barWidth, barH),
                            cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f)
                        )
                    }
                }
            }
        }

        // Right: Compact Download/Save & Regenerate icons (48dp touch targets)
        Row(
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = {
                    downloadedFeedback = true
                    onDownload()
                },
                modifier = Modifier.testTag("mozart_player_download_${track.id}")
            ) {
                Icon(
                    imageVector = if (downloadedFeedback) Icons.Default.Check else Icons.Default.Download,
                    contentDescription = "Save audio track",
                    tint = if (downloadedFeedback) StatusSuccessEmerald else PaleSilverIvory.copy(alpha = 0.85f),
                    modifier = Modifier.size(19.dp)
                )
            }
            if (onRegenerate != null) {
                IconButton(
                    onClick = onRegenerate,
                    modifier = Modifier.testTag("mozart_player_regenerate_${track.id}")
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Regenerate music track",
                        tint = MutedAsh,
                        modifier = Modifier.size(19.dp)
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawMinimalistLineArtInstruments() {
    val lineColor = PaleSilverIvory.copy(alpha = 0.16f)
    val accentLineColor = HorizonFlare.copy(alpha = 0.22f)
    val stroke = Stroke(width = 1.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)

    // 1. Minimalist piano keys near left-bottom
    val pianoLeft = size.width * 0.05f
    val pianoTop = size.height * 0.50f
    val pianoWidth = 42.dp.toPx()
    val pianoHeight = 24.dp.toPx()
    drawRoundRect(
        color = lineColor,
        topLeft = Offset(pianoLeft, pianoTop),
        size = Size(pianoWidth, pianoHeight),
        cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()),
        style = stroke
    )
    for (i in 1..4) {
        val x = pianoLeft + (pianoWidth / 5f) * i
        drawLine(lineColor, Offset(x, pianoTop), Offset(x, pianoTop + pianoHeight), strokeWidth = 1.dp.toPx())
    }
    for (i in 0..3) {
        if (i == 2) continue
        val bx = pianoLeft + (pianoWidth / 5f) * (i + 0.72f)
        drawLine(accentLineColor, Offset(bx, pianoTop), Offset(bx, pianoTop + pianoHeight * 0.56f), strokeWidth = 2.6.dp.toPx())
    }

    // 2. Minimalist violin/cello figure-8 body + neck silhouette at ~35% width
    val vx = size.width * 0.36f
    val vy = size.height * 0.48f
    val violinPath = Path().apply {
        moveTo(vx, vy - 18.dp.toPx())
        cubicTo(vx - 11.dp.toPx(), vy - 17.dp.toPx(), vx - 6.dp.toPx(), vy - 3.dp.toPx(), vx - 4.dp.toPx(), vy)
        cubicTo(vx - 12.dp.toPx(), vy + 4.dp.toPx(), vx - 13.dp.toPx(), vy + 20.dp.toPx(), vx, vy + 20.dp.toPx())
        cubicTo(vx + 13.dp.toPx(), vy + 20.dp.toPx(), vx + 12.dp.toPx(), vy + 4.dp.toPx(), vx + 4.dp.toPx(), vy)
        cubicTo(vx + 6.dp.toPx(), vy - 3.dp.toPx(), vx + 11.dp.toPx(), vy - 17.dp.toPx(), vx, vy - 18.dp.toPx())
    }
    drawPath(violinPath, color = lineColor, style = stroke)
    drawLine(accentLineColor, Offset(vx, vy - 28.dp.toPx()), Offset(vx, vy + 12.dp.toPx()), strokeWidth = 1.1.dp.toPx())

    // 3. Minimalist saxophone / horn curve around ~67% width
    val sx = size.width * 0.67f
    val sy = size.height * 0.24f
    val saxPath = Path().apply {
        moveTo(sx - 6.dp.toPx(), sy)
        lineTo(sx, sy + 4.dp.toPx())
        lineTo(sx + 5.dp.toPx(), sy + 32.dp.toPx())
        cubicTo(sx + 6.dp.toPx(), sy + 40.dp.toPx(), sx + 16.dp.toPx(), sy + 39.dp.toPx(), sx + 17.dp.toPx(), sy + 27.dp.toPx())
        lineTo(sx + 21.dp.toPx(), sy + 23.dp.toPx())
    }
    drawPath(saxPath, color = lineColor, style = stroke)

    // 4. Brass French horn / trumpet flare around ~85% width
    val hx = size.width * 0.84f
    val hy = size.height * 0.56f
    drawCircle(color = lineColor, radius = 12.dp.toPx(), center = Offset(hx, hy), style = stroke)
    val bellPath = Path().apply {
        moveTo(hx + 8.dp.toPx(), hy - 8.dp.toPx())
        cubicTo(hx + 18.dp.toPx(), hy - 14.dp.toPx(), hx + 24.dp.toPx(), hy - 18.dp.toPx(), hx + 28.dp.toPx(), hy - 10.dp.toPx())
    }
    drawPath(bellPath, color = accentLineColor, style = stroke)
}

private fun DrawScope.drawPulsingWaveform(phase: Float, pulseAlpha: Float) {
    val barCount = 46
    val slot = size.width / barCount
    val barW = (slot * 0.42f).coerceAtLeast(1.8.dp.toPx())
    val midY = size.height * 0.54f
    for (i in 0 until barCount) {
        val ratio = i / barCount.toFloat()
        val wave = sin(phase + ratio * 4.5f * PI.toFloat())
        val secondary = sin(phase * 1.7f - ratio * 7f)
        val amp = (0.22f + 0.34f * abs(wave) + 0.18f * abs(secondary)).coerceIn(0.14f, 0.72f)
        val h = size.height * 0.52f * amp
        val x = i * slot + (slot - barW) / 2f
        val isCrimsonBand = i % 5 == 2
        drawRoundRect(
            color = if (isCrimsonBand) {
                RonovaCrimson.copy(alpha = 0.28f * pulseAlpha)
            } else {
                PaleSilverIvory.copy(alpha = 0.14f)
            },
            topLeft = Offset(x, midY - h / 2f),
            size = Size(barW, h),
            cornerRadius = CornerRadius(barW / 2f, barW / 2f)
        )
    }
}

private fun DrawScope.drawFloatingNotes(progress: Float, crimsonGlowAlpha: Float) {
    val noteCount = 5
    for (i in 0 until noteCount) {
        val p = (progress + i / noteCount.toFloat()) % 1f
        val x = size.width * (0.14f + p * 0.76f)
        val y = size.height * (0.30f + 0.36f * sin((p * 2f * PI + i).toFloat()))
        val fade = sin(p * PI).toFloat().coerceIn(0f, 1f)
        val isHighlight = i % 2 == 0
        val color = if (isHighlight) {
            HorizonFlare.copy(alpha = 0.65f * crimsonGlowAlpha * fade)
        } else {
            PaleSilverIvory.copy(alpha = 0.52f * fade)
        }
        val r = 2.6.dp.toPx()
        // Note head
        drawOval(
            color = color,
            topLeft = Offset(x - r * 1.2f, y - r * 0.8f),
            size = Size(r * 2.4f, r * 1.7f)
        )
        // Stem
        drawLine(
            color = color,
            start = Offset(x + r * 0.9f, y),
            end = Offset(x + r * 0.9f, y - 10.dp.toPx()),
            strokeWidth = 1.3.dp.toPx()
        )
        // Flag
        drawLine(
            color = color,
            start = Offset(x + r * 0.9f, y - 10.dp.toPx()),
            end = Offset(x + r * 2.8f, y - 6.dp.toPx()),
            strokeWidth = 1.3.dp.toPx()
        )
    }
}

private fun buildDeterministicWaveform(seedKey: String, barCount: Int): List<Float> {
    var seed = seedKey.hashCode().toLong() and 0xFFFFFFFFL
    if (seed == 0L) seed = 424242L
    return List(barCount) { idx ->
        seed = (seed * 1664525L + 1013904223L) and 0xFFFFFFFFL
        val rand = ((seed ushr 16) and 0xFF).toFloat() / 255f
        val envelope = 0.55f + 0.45f * sin(idx * 0.45f)
        (0.24f + rand * 0.66f * abs(envelope)).coerceIn(0.22f, 0.98f)
    }
}
