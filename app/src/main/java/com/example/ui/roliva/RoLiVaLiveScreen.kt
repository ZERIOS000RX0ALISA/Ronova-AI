package com.example.ui.roliva

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.ClosedCaptionOff
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.domain.roliva.RoLiVaAudioOutputRoute
import com.example.domain.roliva.RoLiVaConnectionState
import com.example.domain.roliva.RoLiVaSessionManager
import com.example.domain.roliva.RoLiVaState
import com.example.domain.roliva.RoLiVaVadMode
import com.example.ui.theme.CrimsonBorderSubtle
import com.example.ui.theme.ElevatedCrimsonSlate
import com.example.ui.theme.GazeGold
import com.example.ui.theme.HorizonFlare
import com.example.ui.theme.MutedAsh
import com.example.ui.theme.PaleSilverIvory
import com.example.ui.theme.RonovaCrimson
import com.example.ui.theme.SmokedCrimsonSlate
import com.example.ui.theme.StatusSuccessEmerald
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

private class RoLiVaFrameClockHolder(
    var lastFrameNs: Long = 0L,
    var exitStartNs: Long? = null,
    var hapticFired: Boolean = false
)

@Composable
fun RoLiVaLiveScreen(
    sessionManager: RoLiVaSessionManager,
    onExitFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by sessionManager.uiState.collectAsState()
    val context = LocalContext.current
    val view = LocalView.current
    val haptic = LocalHapticFeedback.current

    val glSupported = remember(context) { RoLiVaShaderShaders.isOpenGlEs20Supported(context) }
    var shaderFailed by remember { mutableStateOf(false) }
    val useGpuShader = glSupported && !shaderFailed

    val physics = remember { RoLiVaPhysicsEngine() }
    val fallbackRenderer = remember { RoLiVaPersistenceRenderer() }
    val clockHolder = remember { RoLiVaFrameClockHolder() }
    var exitProgress by remember { mutableFloatStateOf(0f) }

    // Acquire Screen Wake Lock while RoLiVa is open and release cleanly on exit/dispose
    DisposableEffect(view, context) {
        val prevKeepScreenOn = view.keepScreenOn
        view.keepScreenOn = true
        val activity = context.findActivity()
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose {
            view.keepScreenOn = prevKeepScreenOn
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(fallbackRenderer) {
        onDispose {
            fallbackRenderer.release()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            sessionManager.onMicPermissionGranted()
        }
    }

    LaunchedEffect(Unit) {
        physics.reset()
        clockHolder.lastFrameNs = 0L
        clockHolder.exitStartNs = null
        clockHolder.hapticFired = false
        exitProgress = 0f
        val hasMic = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMic) {
            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val initiateExit: () -> Unit = {
        if (uiState.sessionState != RoLiVaState.EXITING) {
            clockHolder.exitStartNs = System.nanoTime()
            sessionManager.beginExit()
        }
    }

    BackHandler(enabled = uiState.isActive) {
        initiateExit()
    }

    LaunchedEffect(uiState.sessionState, useGpuShader) {
        if (uiState.sessionState == RoLiVaState.EXITING) {
            val startNs = clockHolder.exitStartNs ?: System.nanoTime().also { clockHolder.exitStartNs = it }
            val targetDurationMs = if (useGpuShader) {
                RoLiVaShaderShaders.EXIT_DURATION_MS
            } else {
                RoLiVaPhysicsEngine.EXIT_DURATION_MS
            }
            if (!clockHolder.hapticFired) {
                clockHolder.hapticFired = true
                runCatching { haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
                triggerSupernovaPulse(context)
            }
            while (true) {
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
                exitProgress = (elapsedMs.toFloat() / targetDurationMs.toFloat()).coerceIn(0f, 1f)
                if (elapsedMs >= targetDurationMs) break
                delay(16L)
            }
            sessionManager.finishExit()
            onExitFinished()
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "roliva_clock")
    val animPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "roliva_frame_phase"
    )
    val dotPulse by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "roliva_reconnect_pulse"
    )

    val overlayAlpha = if (uiState.sessionState == RoLiVaState.EXITING) {
        if (useGpuShader) {
            (1f - ((exitProgress - 0.55f) / 0.45f).coerceIn(0f, 1f))
        } else {
            physics.overlayAlpha
        }
    } else {
        1f
    }

    val liveAudioEnergy = when (uiState.sessionState) {
        RoLiVaState.LISTENING -> uiState.micRms
        RoLiVaState.SPEAKING -> uiState.ttsAmplitude
        RoLiVaState.THINKING -> 0.28f
        RoLiVaState.READY, RoLiVaState.EXITING -> 0f
    }.coerceIn(0f, 1f)
    val smoothedWaveEnergy by animateFloatAsState(
        targetValue = max(liveAudioEnergy, if (!useGpuShader) physics.smoothedAudioEnergy else 0f),
        animationSpec = tween(durationMillis = 75),
        label = "roliva_wave_energy"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha }
            .background(Color.Black)
            .testTag("roliva_live_screen")
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top Header with Back, Title, Speaker/Earpiece Toggle & Live Captions Toggle
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            ) {
                IconButton(
                    onClick = initiateExit,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .testTag("roliva_back_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = "Exit RoLiVa Live Voice",
                        tint = PaleSilverIvory,
                        modifier = Modifier.size(28.dp)
                    )
                }

                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 96.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "RoLiVa",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = PaleSilverIvory
                    )
                    Text(
                        text = uiState.sessionState.bilingualSubtitle,
                        style = MaterialTheme.typography.labelMedium.copy(
                            textDirection = TextDirection.Content
                        ),
                        color = when (uiState.sessionState) {
                            RoLiVaState.SPEAKING -> GazeGold
                            RoLiVaState.LISTENING -> HorizonFlare
                            else -> MutedAsh
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("roliva_status_subtitle")
                    )
                }

                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val isSpeaker = uiState.audioOutputRoute == RoLiVaAudioOutputRoute.SPEAKER
                    IconButton(
                        onClick = { sessionManager.toggleAudioOutputRoute() },
                        modifier = Modifier.testTag("roliva_audio_route_button")
                    ) {
                        Icon(
                            imageVector = if (isSpeaker) Icons.Default.VolumeUp else Icons.Default.PhoneInTalk,
                            contentDescription = if (isSpeaker) {
                                "Audio output: Speaker. Tap for Earpiece"
                            } else {
                                "Audio output: Earpiece. Tap for Speaker"
                            },
                            tint = if (isSpeaker) PaleSilverIvory else HorizonFlare,
                            modifier = Modifier.size(21.dp)
                        )
                    }

                    IconButton(
                        onClick = { sessionManager.toggleCaptions() },
                        modifier = Modifier.testTag("roliva_captions_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (uiState.captionsEnabled) {
                                Icons.Default.ClosedCaption
                            } else {
                                Icons.Default.ClosedCaptionOff
                            },
                            contentDescription = if (uiState.captionsEnabled) {
                                "Hide live captions"
                            } else {
                                "Show live captions"
                            },
                            tint = if (uiState.captionsEnabled) HorizonFlare else MutedAsh,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }
            }

            // Status Pills Row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isPulsingSocket = uiState.isAutoReconnecting ||
                    uiState.connectionState == RoLiVaConnectionState.CONNECTING ||
                    uiState.connectionState == RoLiVaConnectionState.ERROR
                val connectionDotColor = when (uiState.connectionState) {
                    RoLiVaConnectionState.CONNECTED -> StatusSuccessEmerald
                    RoLiVaConnectionState.CONNECTING -> GazeGold
                    RoLiVaConnectionState.DISCONNECTED, RoLiVaConnectionState.ERROR -> HorizonFlare
                }
                val connectionLabel = if (uiState.isAutoReconnecting) {
                    "Reconnecting"
                } else {
                    uiState.connectionState.pillLabel
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SmokedCrimsonSlate,
                    border = BorderStroke(1.dp, CrimsonBorderSubtle)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .graphicsLayer {
                                    if (isPulsingSocket) {
                                        alpha = dotPulse
                                        val s = 0.85f + 0.3f * dotPulse
                                        scaleX = s
                                        scaleY = s
                                    }
                                }
                                .clip(CircleShape)
                                .background(connectionDotColor)
                        )
                        Text(
                            text = "RoLiVa Live • $connectionLabel",
                            style = MaterialTheme.typography.labelSmall,
                            color = PaleSilverIvory,
                            maxLines = 1
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = SmokedCrimsonSlate,
                    border = BorderStroke(1.dp, CrimsonBorderSubtle)
                ) {
                    Text(
                        text = "${uiState.speakerDisplayName} • ${uiState.audioOutputRoute.displayLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MutedAsh,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .widthIn(max = 200.dp)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("roliva_speaker_pill")
                    )
                }
            }

            // Optional error pill
            uiState.errorMessage?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = HorizonFlare,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
                )
            }

            // Center GPU Cosmic Liquid Shader (or graceful Canvas fallback)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .pointerInput(uiState.sessionState) {
                        detectTapGestures(
                            onTap = {
                                if (uiState.sessionState == RoLiVaState.SPEAKING) {
                                    sessionManager.triggerBargeIn()
                                }
                            }
                        )
                    }
                    .testTag("roliva_physics_canvas")
            ) {
                if (useGpuShader) {
                    RoLiVaCosmicShaderView(
                        sessionState = uiState.sessionState,
                        micRms = uiState.micRms,
                        ttsAmplitude = uiState.ttsAmplitude,
                        exitProgress = exitProgress,
                        onShaderUnavailable = { shaderFailed = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        @Suppress("UNUSED_VARIABLE")
                        val phase = animPhase
                        val nowNs = System.nanoTime()
                        val dt = if (clockHolder.lastFrameNs == 0L) {
                            0.016f
                        } else {
                            ((nowNs - clockHolder.lastFrameNs) / 1_000_000_000f).coerceIn(0.001f, 0.033f)
                        }
                        clockHolder.lastFrameNs = nowNs

                        val currentSessionState = uiState.sessionState
                        val exitElapsedMs = if (currentSessionState == RoLiVaState.EXITING) {
                            val startNs = clockHolder.exitStartNs ?: nowNs.also { clockHolder.exitStartNs = it }
                            (nowNs - startNs) / 1_000_000L
                        } else {
                            0L
                        }

                        physics.step(
                            dtSeconds = dt,
                            state = currentSessionState,
                            micRms = uiState.micRms,
                            ttsAmplitude = uiState.ttsAmplitude,
                            exitElapsedMs = exitElapsedMs
                        )

                        drawIntoCanvas { canvas ->
                            fallbackRenderer.renderToNativeCanvas(
                                targetCanvas = canvas.nativeCanvas,
                                targetWidth = size.width,
                                targetHeight = size.height,
                                density = density,
                                physics = physics,
                                state = currentSessionState
                            )
                        }
                    }
                }
            }

            // Collapsible 2-Line Translucent Live Captions Strip above Waveform
            val captionText = when {
                uiState.sessionState == RoLiVaState.SPEAKING && uiState.assistantTranscript.isNotBlank() ->
                    uiState.assistantTranscript
                uiState.userTranscript.isNotBlank() -> uiState.userTranscript
                uiState.assistantTranscript.isNotBlank() -> uiState.assistantTranscript
                else -> ""
            }
            AnimatedVisibility(
                visible = uiState.captionsEnabled && captionText.isNotBlank(),
                enter = fadeIn(tween(180)) + expandVertically(),
                exit = fadeOut(tween(150)) + shrinkVertically()
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = SmokedCrimsonSlate.copy(alpha = 0.72f),
                    border = BorderStroke(1.dp, CrimsonBorderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 6.dp)
                        .testTag("roliva_live_captions_strip")
                ) {
                    Text(
                        text = captionText,
                        style = MaterialTheme.typography.bodySmall.copy(
                            textDirection = TextDirection.Content
                        ),
                        color = PaleSilverIvory.copy(alpha = 0.92f),
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            // Bottom Crimson Reactive Waveform driven by real-time mic RMS / TTS amplitude
            val waveTimeSec = remember { mutableFloatStateOf(0f) }
            LaunchedEffect(Unit) {
                var last = System.nanoTime()
                while (true) {
                    val now = System.nanoTime()
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0.004f, 0.04f)
                    last = now
                    waveTimeSec.floatValue += dt
                    delay(16L)
                }
            }
            RoLiVaBottomWaveform(
                energy = smoothedWaveEnergy,
                timeSec = waveTimeSec.floatValue,
                isReadyFlat = uiState.sessionState == RoLiVaState.READY,
                isSpeaking = uiState.sessionState == RoLiVaState.SPEAKING,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .padding(horizontal = 28.dp)
                    .testTag("roliva_bottom_waveform")
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Push-to-Talk Hold Strip (streams strictly while held, sends ptt_end immediately on release/cancel)
            if (uiState.vadMode == RoLiVaVadMode.PTT) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = if (uiState.isPttPressed) RonovaCrimson.copy(alpha = 0.22f) else SmokedCrimsonSlate,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (uiState.isPttPressed) RonovaCrimson else CrimsonBorderSubtle
                    ),
                    modifier = Modifier
                        .padding(bottom = 10.dp)
                        .heightIn(min = 48.dp)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false)
                                sessionManager.startPttPress()
                                try {
                                    waitForUpOrCancellation()
                                } finally {
                                    sessionManager.endPttPress()
                                }
                            }
                        }
                        .testTag("roliva_ptt_hold_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.TouchApp,
                            contentDescription = "Hold to Talk",
                            tint = if (uiState.isPttPressed) HorizonFlare else PaleSilverIvory,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = if (uiState.isPttPressed) "Release to Send" else "Hold to Talk",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = PaleSilverIvory
                        )
                    }
                }
            }

            // Bottom Control Dock: Mute / Unmute, VAD <-> PTT Toggle, Crimson End Call
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Mute / Unmute Mic
                val muteActive = uiState.isMuted
                Surface(
                    shape = CircleShape,
                    color = if (muteActive) RonovaCrimson.copy(alpha = 0.18f) else SmokedCrimsonSlate,
                    border = BorderStroke(1.dp, if (muteActive) RonovaCrimson else CrimsonBorderSubtle),
                    modifier = Modifier
                        .size(56.dp)
                        .clip(CircleShape)
                        .clickable { sessionManager.toggleMute() }
                        .testTag("roliva_mute_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (muteActive) Icons.Default.MicOff else Icons.Default.Mic,
                            contentDescription = if (muteActive) "Unmute microphone" else "Mute microphone",
                            tint = if (muteActive) HorizonFlare else PaleSilverIvory,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                // VAD / Push-to-Talk Mode Toggle
                val isPtt = uiState.vadMode == RoLiVaVadMode.PTT
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = ElevatedCrimsonSlate,
                    border = BorderStroke(1.dp, if (isPtt) RonovaCrimson else CrimsonBorderSubtle),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { sessionManager.toggleVadMode() }
                        .testTag("roliva_vad_toggle_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.RecordVoiceOver,
                            contentDescription = "Voice detection mode",
                            tint = if (isPtt) HorizonFlare else PaleSilverIvory,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = uiState.vadMode.displayLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = PaleSilverIvory
                        )
                    }
                }

                // Crimson End Call Button
                Surface(
                    shape = CircleShape,
                    color = RonovaCrimson,
                    modifier = Modifier
                        .size(60.dp)
                        .clip(CircleShape)
                        .clickable { initiateExit() }
                        .testTag("roliva_end_call_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.CallEnd,
                            contentDescription = "End Call",
                            tint = Color.White,
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RoLiVaBottomWaveform(
    energy: Float,
    timeSec: Float,
    isReadyFlat: Boolean,
    isSpeaking: Boolean,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val midY = size.height * 0.5f
        val width = size.width
        val effectiveAmp = if (isReadyFlat) {
            size.height * (0.04f + 0.03f * sin(timeSec * 2.4f))
        } else {
            size.height * (0.08f + energy * 0.40f)
        }

        val path = Path()
        val steps = 64
        for (s in 0..steps) {
            val t = s.toFloat() / steps.toFloat()
            val x = t * width
            val envelope = sin(t * PI).toFloat()
            val wave1 = sin(t * 14f - timeSec * (if (isSpeaking) 9.5f else 5.8f))
            val wave2 = sin(t * 23f + timeSec * 4.2f) * 0.45f
            val y = midY + (wave1 + wave2) * effectiveAmp * envelope
            if (s == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }

        drawPath(
            path = path,
            color = RonovaCrimson.copy(alpha = if (isReadyFlat) 0.55f else 0.92f),
            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
        )
    }
}

private tailrec fun Context.findActivity(): Activity? {
    return when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}

private fun triggerSupernovaPulse(context: Context) {
    runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            vm?.defaultVibrator?.vibrate(
                VibrationEffect.createOneShot(26L, VibrationEffect.DEFAULT_AMPLITUDE)
            )
        } else {
            @Suppress("DEPRECATION")
            val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v?.vibrate(VibrationEffect.createOneShot(26L, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                v?.vibrate(26L)
            }
        }
    }
}
