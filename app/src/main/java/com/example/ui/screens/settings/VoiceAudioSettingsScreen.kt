package com.example.ui.screens.settings

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.domain.audio.AndroidTtsAudioPlaybackController
import com.example.domain.audio.AndroidVoiceRecorderController
import com.example.domain.audio.AudioApiClient
import com.example.domain.audio.AudioCatalogResponse
import com.example.domain.audio.AudioPlaybackState
import com.example.domain.audio.AudioTier
import com.example.domain.audio.SttModelItem
import com.example.domain.audio.TtsAudioPlaybackController
import com.example.domain.audio.TtsVoiceItem
import com.example.domain.audio.VoiceCaptureState
import com.example.domain.audio.VoiceRecorderController
import com.example.domain.ronova.RonovaServerState
import com.example.ui.theme.GazeGold
import com.example.ui.theme.StatusSuccessEmerald
import com.example.ui.theme.ronovaPalette
import kotlinx.coroutines.launch
import java.util.Locale

private const val CUSTOM_VOICE_MIN_SEC = 6.0f
private const val CUSTOM_VOICE_MAX_SEC = 15.0f

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VoiceAudioSettingsScreen(
    serverState: RonovaServerState,
    audioApiClient: AudioApiClient = remember { AudioApiClient() },
    playbackController: TtsAudioPlaybackController? = null,
    recorderController: VoiceRecorderController? = null,
    onCatalogLoaded: (AudioCatalogResponse) -> Unit = {},
    onSelectVoice: (String) -> Unit = {},
    onSelectSttModel: (String) -> Unit = {},
    onChangeTtsSpeed: (Float) -> Unit = {},
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val palette = ronovaPalette

    val ownedPlayback = remember(playbackController) {
        if (playbackController == null) AndroidTtsAudioPlaybackController(context) else null
    }
    val resolvedPlayback = playbackController ?: ownedPlayback!!

    val ownedRecorder = remember(recorderController) {
        if (recorderController == null) AndroidVoiceRecorderController() else null
    }
    val resolvedRecorder = recorderController ?: ownedRecorder!!

    DisposableEffect(ownedPlayback, ownedRecorder) {
        onDispose {
            ownedPlayback?.release()
            ownedRecorder?.release()
        }
    }

    val playbackState by resolvedPlayback.state.collectAsState()
    val captureState by resolvedRecorder.state.collectAsState()

    var isLoadingCatalog by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf<String?>(null) }
    var actionFeedback by remember { mutableStateOf<String?>(null) }
    var isRecorderDialogOpen by remember { mutableStateOf(false) }
    var isUploadingCustomVoice by remember { mutableStateOf(false) }
    var deletingVoiceId by remember { mutableStateOf<String?>(null) }

    val catalog = serverState.audioCatalog ?: AudioCatalogResponse(
        activeVoiceId = serverState.activeVoiceId,
        activeSttModel = serverState.activeSttModel,
        ttsSpeed = serverState.ttsSpeed
    )
    val activeVoice = catalog.resolveActiveVoice(serverState.activeVoiceId)
    val activeSttId = catalog.resolveActiveSttModel(serverState.activeSttModel)?.id
        ?: serverState.activeSttModel.ifBlank { catalog.activeSttModel }

    var localSpeed by remember(serverState.ttsSpeed) {
        mutableFloatStateOf(serverState.ttsSpeed.coerceIn(AudioCatalogResponse.MIN_TTS_SPEED, AudioCatalogResponse.MAX_TTS_SPEED))
    }

    fun refreshCatalog() {
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            catalogError = "Connect to Ronova Server to sync audio voices."
            return
        }
        coroutineScope.launch {
            isLoadingCatalog = true
            catalogError = null
            audioApiClient.fetchCatalog(
                baseUrl = serverState.serverBaseUrl,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { loaded ->
                onCatalogLoaded(loaded)
                isLoadingCatalog = false
            }.onFailure { err ->
                catalogError = err.localizedMessage ?: "Failed to load audio catalog."
                isLoadingCatalog = false
            }
        }
    }

    LaunchedEffect(serverState.serverBaseUrl, serverState.isConnected) {
        if (serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
            refreshCatalog()
        }
    }

    fun togglePreviewVoice(voice: TtsVoiceItem) {
        val key = "preview:${voice.id}"
        if (playbackState.activeKey == key && (playbackState.isPlaying || playbackState.isLoading)) {
            resolvedPlayback.stop()
            return
        }
        val url = voice.previewUrl?.takeIf { it.startsWith("http", ignoreCase = true) }
            ?: AudioApiClient.previewUrlFor(serverState.serverBaseUrl, voice.id)
        if (serverState.serverBaseUrl.isBlank()) {
            actionFeedback = "Connect to Ronova Server first to preview voice."
            return
        }
        resolvedPlayback.playStreamUrl(
            key = key,
            url = url,
            username = serverState.username,
            pin = serverState.pin
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            isRecorderDialogOpen = true
        } else {
            actionFeedback = "Microphone permission is required to record a custom voice."
        }
    }

    Scaffold(
        containerColor = palette.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = {
                            resolvedPlayback.stop()
                            onBack()
                        },
                        modifier = Modifier.testTag("voice_audio_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Back to Settings",
                            tint = palette.textPrimary
                        )
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Voice & Audio",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary
                    )
                }

                IconButton(
                    onClick = { refreshCatalog() },
                    enabled = !isLoadingCatalog,
                    modifier = Modifier.testTag("voice_audio_refresh_button")
                ) {
                    if (isLoadingCatalog) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = palette.accentFlare,
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Refresh Audio Catalog",
                            tint = palette.textPrimary
                        )
                    }
                }
            }
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .testTag("voice_audio_list"),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Feedback / Error Banner
            if (catalogError != null || actionFeedback != null || playbackState.errorMessage != null) {
                item(key = "feedback_banner") {
                    val msg = catalogError ?: actionFeedback ?: playbackState.errorMessage.orEmpty()
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = palette.surfaceCard,
                        border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.65f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    catalogError = null
                                    actionFeedback = null
                                }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Dismiss message",
                                    tint = palette.textMuted,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // 1. Active Voice Card + Record Custom Voice Trigger
            item(key = "active_voice_card") {
                ActiveVoiceCard(
                    activeVoice = activeVoice,
                    fallbackVoiceId = serverState.activeVoiceId,
                    playbackState = playbackState,
                    onPreviewClick = {
                        activeVoice?.let { togglePreviewVoice(it) }
                    },
                    onOpenRecordCustomVoice = {
                        val granted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (granted) {
                            resolvedRecorder.clearRecordedAudio()
                            isRecorderDialogOpen = true
                        } else {
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    }
                )
            }

            // 2. TTS Speed & STT Model Controls
            item(key = "stt_and_speed_controls") {
                SttAndSpeedCard(
                    sttModels = catalog.sttModels,
                    activeSttId = activeSttId,
                    ttsSpeed = localSpeed,
                    onSelectSttModel = { sttId ->
                        onSelectSttModel(sttId)
                        coroutineScope.launch {
                            audioApiClient.updateAudioPreferences(
                                baseUrl = serverState.serverBaseUrl,
                                activeSttModel = sttId,
                                username = serverState.username,
                                pin = serverState.pin
                            )
                        }
                    },
                    onSpeedChanging = { localSpeed = it },
                    onSpeedCommitted = { finalSpeed ->
                        onChangeTtsSpeed(finalSpeed)
                        coroutineScope.launch {
                            audioApiClient.updateAudioPreferences(
                                baseUrl = serverState.serverBaseUrl,
                                ttsSpeed = finalSpeed,
                                username = serverState.username,
                                pin = serverState.pin
                            )
                        }
                    }
                )
            }

            // 3. TTS Voices List Section Header
            item(key = "voices_section_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "TTS VOICES (${catalog.ttsVoices.size})",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.textMuted,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = "Tap to select • Preview stream",
                        style = MaterialTheme.typography.labelSmall,
                        color = palette.textMuted
                    )
                }
            }

            if (catalog.ttsVoices.isEmpty() && !isLoadingCatalog) {
                item(key = "empty_voices") {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
                        border = BorderStroke(1.dp, palette.borderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = palette.textMuted,
                                modifier = Modifier.size(28.dp)
                            )
                            Text(
                                text = "No TTS voices cataloged yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.textPrimary
                            )
                            Text(
                                text = "Connect to Ronova Server and tap Refresh, or record a custom voice.",
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.textMuted
                            )
                        }
                    }
                }
            } else {
                items(catalog.ttsVoices, key = { it.id }) { voice ->
                    val isSelected = activeVoice?.id?.equals(voice.id, ignoreCase = true) == true ||
                        serverState.activeVoiceId.equals(voice.id, ignoreCase = true)
                    val previewKey = "preview:${voice.id}"
                    val isPreviewPlaying = playbackState.activeKey == previewKey && playbackState.isPlaying
                    val isPreviewLoading = playbackState.activeKey == previewKey && playbackState.isLoading
                    val isDeleting = deletingVoiceId == voice.id

                    TtsVoiceRowCard(
                        voice = voice,
                        isSelected = isSelected,
                        isPreviewLoading = isPreviewLoading,
                        isPreviewPlaying = isPreviewPlaying,
                        isDeleting = isDeleting,
                        onSelect = {
                            onSelectVoice(voice.id)
                            coroutineScope.launch {
                                audioApiClient.updateAudioPreferences(
                                    baseUrl = serverState.serverBaseUrl,
                                    activeVoiceId = voice.id,
                                    username = serverState.username,
                                    pin = serverState.pin
                                )
                            }
                        },
                        onPreview = { togglePreviewVoice(voice) },
                        onDelete = if (voice.isCustom) {
                            {
                                coroutineScope.launch {
                                    deletingVoiceId = voice.id
                                    audioApiClient.deleteCustomVoice(
                                        baseUrl = serverState.serverBaseUrl,
                                        voiceId = voice.id,
                                        username = serverState.username,
                                        pin = serverState.pin
                                    ).onSuccess {
                                        deletingVoiceId = null
                                        actionFeedback = "Deleted custom voice '${voice.personality}'."
                                        refreshCatalog()
                                    }.onFailure { err ->
                                        deletingVoiceId = null
                                        actionFeedback = err.localizedMessage ?: "Unable to delete custom voice."
                                    }
                                }
                            }
                        } else null
                    )
                }
            }

            item(key = "bottom_spacer") {
                Spacer(modifier = Modifier.height(24.dp))
            }
        }
    }

    if (isRecorderDialogOpen) {
        VoiceCloneRecorderDialog(
            captureState = captureState,
            playbackState = playbackState,
            isUploading = isUploadingCustomVoice,
            onStartRecording = {
                resolvedPlayback.stop()
                resolvedRecorder.startRecording(maxDurationSeconds = CUSTOM_VOICE_MAX_SEC)
            },
            onStopRecording = {
                coroutineScope.launch {
                    resolvedRecorder.stopRecording()
                }
            },
            onPreviewClip = { bytes ->
                val clipKey = "custom_clone_draft"
                if (playbackState.activeKey == clipKey && playbackState.isPlaying) {
                    resolvedPlayback.stop()
                } else {
                    resolvedPlayback.playAudioBytes(clipKey, bytes, "wav")
                }
            },
            onResetClip = {
                resolvedPlayback.stop()
                resolvedRecorder.clearRecordedAudio()
            },
            onUpload = { personalityName, wavBytes ->
                coroutineScope.launch {
                    isUploadingCustomVoice = true
                    audioApiClient.uploadCustomVoice(
                        baseUrl = serverState.serverBaseUrl,
                        name = personalityName,
                        audioBytes = wavBytes,
                        username = serverState.username,
                        pin = serverState.pin
                    ).onSuccess { uploaded ->
                        isUploadingCustomVoice = false
                        isRecorderDialogOpen = false
                        resolvedRecorder.clearRecordedAudio()
                        if (uploaded != null) {
                            onSelectVoice(uploaded.id)
                        }
                        actionFeedback = "Uploaded custom voice '$personalityName'."
                        refreshCatalog()
                    }.onFailure { err ->
                        isUploadingCustomVoice = false
                        actionFeedback = err.localizedMessage ?: "Failed to upload custom voice."
                    }
                }
            },
            onDismiss = {
                if (!isUploadingCustomVoice) {
                    resolvedPlayback.stop()
                    resolvedRecorder.cancelRecording()
                    isRecorderDialogOpen = false
                }
            }
        )
    }
}

@Composable
private fun ActiveVoiceCard(
    activeVoice: TtsVoiceItem?,
    fallbackVoiceId: String,
    playbackState: AudioPlaybackState,
    onPreviewClick: () -> Unit,
    onOpenRecordCustomVoice: () -> Unit
) {
    val activeTitle = activeVoice?.personality
        ?: fallbackVoiceId.ifBlank { "Sarzex" }
    val tierLabel = activeVoice?.tier?.badgeLabel ?: AudioTier.FAST_LIVE.badgeLabel
    val isPreviewPlaying = activeVoice != null &&
        playbackState.activeKey == "preview:${activeVoice.id}" &&
        playbackState.isPlaying
    val isPreviewLoading = activeVoice != null &&
        playbackState.activeKey == "preview:${activeVoice.id}" &&
        playbackState.isLoading
    val palette = ronovaPalette

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
        border = BorderStroke(1.dp, palette.accent),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_voice_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "ACTIVE VOICE",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentFlare,
                        letterSpacing = 0.8.sp
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "$activeTitle ($tierLabel)",
                        style = MaterialTheme.typography.titleMedium.copy(
                            textDirection = TextDirection.Content
                        ),
                        fontWeight = FontWeight.Bold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (activeVoice != null) {
                        Text(
                            text = "${activeVoice.engine} • ${activeVoice.language}",
                            style = MaterialTheme.typography.bodySmall,
                            color = palette.textMuted
                        )
                    }
                }

                // One-tap Play / Stop Preview Button
                Surface(
                    shape = CircleShape,
                    color = palette.surfaceElevated,
                    border = BorderStroke(1.dp, if (isPreviewPlaying) palette.accent else palette.borderSubtle),
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = activeVoice != null) { onPreviewClick() }
                        .testTag("active_voice_preview_button")
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        when {
                            isPreviewLoading -> CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                color = palette.accentFlare,
                                strokeWidth = 2.dp
                            )
                            isPreviewPlaying -> Icon(
                                imageVector = Icons.Default.Stop,
                                contentDescription = "Stop Voice Preview",
                                tint = palette.accentFlare,
                                modifier = Modifier.size(20.dp)
                            )
                            else -> Icon(
                                imageVector = Icons.Default.PlayArrow,
                                contentDescription = "Play Active Voice Preview",
                                tint = palette.textPrimary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onOpenRecordCustomVoice,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, palette.borderSubtle),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = palette.surfaceElevated,
                    contentColor = palette.textPrimary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("record_custom_voice_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Mic,
                    contentDescription = null,
                    tint = palette.accentFlare,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Record Custom Voice (6–15s Clone)",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SttAndSpeedCard(
    sttModels: List<SttModelItem>,
    activeSttId: String,
    ttsSpeed: Float,
    onSelectSttModel: (String) -> Unit,
    onSpeedChanging: (Float) -> Unit,
    onSpeedCommitted: (Float) -> Unit
) {
    val palette = ronovaPalette
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
        border = BorderStroke(1.dp, palette.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("stt_speed_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // TTS Speed Slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Speech Speed",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary
                    )
                    Text(
                        text = String.format(Locale.US, "%.2fx", ttsSpeed),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.accentFlare,
                        modifier = Modifier.testTag("tts_speed_value_label")
                    )
                }
                Slider(
                    value = ttsSpeed,
                    onValueChange = onSpeedChanging,
                    onValueChangeFinished = { onSpeedCommitted(ttsSpeed) },
                    valueRange = AudioCatalogResponse.MIN_TTS_SPEED..AudioCatalogResponse.MAX_TTS_SPEED,
                    steps = 5,
                    colors = SliderDefaults.colors(
                        thumbColor = palette.accent,
                        activeTrackColor = palette.accent,
                        inactiveTrackColor = palette.surfaceElevated
                    ),
                    modifier = Modifier.testTag("tts_speed_slider")
                )
            }

            // STT Models Selector
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "STT Engine (Speech-to-Text)",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.textPrimary
                )
                if (sttModels.isEmpty()) {
                    Text(
                        text = if (activeSttId.isNotBlank()) "Active: $activeSttId" else "Default server STT model",
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.textMuted
                    )
                } else {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        sttModels.forEach { stt ->
                            val selected = activeSttId.equals(stt.id, ignoreCase = true) ||
                                activeSttId.equals(stt.name, ignoreCase = true)
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = palette.surfaceElevated,
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (selected) palette.accent else palette.borderSubtle
                                ),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { onSelectSttModel(stt.id) }
                                    .testTag("stt_model_chip_${stt.id}")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    if (selected) {
                                        Icon(
                                            imageVector = Icons.Default.CheckCircle,
                                            contentDescription = "Selected",
                                            tint = palette.accentFlare,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    Text(
                                        text = stt.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (selected) palette.textPrimary else palette.textMuted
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TtsVoiceRowCard(
    voice: TtsVoiceItem,
    isSelected: Boolean,
    isPreviewLoading: Boolean,
    isPreviewPlaying: Boolean,
    isDeleting: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
    onDelete: (() -> Unit)?
) {
    val palette = ronovaPalette
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = palette.surfaceCard),
        border = BorderStroke(
            width = 1.dp,
            color = if (isSelected) palette.accent else palette.borderSubtle
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onSelect
            )
            .testTag("tts_voice_row_${voice.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = voice.personality,
                        style = MaterialTheme.typography.bodyLarge.copy(
                            textDirection = TextDirection.Content
                        ),
                        fontWeight = FontWeight.SemiBold,
                        color = palette.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (voice.isCustom) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = palette.surfaceElevated,
                            border = BorderStroke(0.75.dp, palette.accent.copy(alpha = 0.7f))
                        ) {
                            Text(
                                text = "Custom",
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accentFlare,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Tier Badge
                    val isFast = voice.tier == AudioTier.FAST_LIVE
                    VoiceBadgePill(
                        text = voice.tier.badgeLabel,
                        textColor = if (isFast) StatusSuccessEmerald else GazeGold
                    )
                    // Engine Badge
                    VoiceBadgePill(
                        text = voice.engine,
                        textColor = palette.textPrimary.copy(alpha = 0.85f)
                    )
                    // Language Tag
                    VoiceBadgePill(
                        text = voice.language.uppercase(Locale.US),
                        textColor = palette.textMuted
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    IconButton(
                        onClick = onDelete,
                        enabled = !isDeleting,
                        modifier = Modifier.testTag("tts_voice_delete_${voice.id}")
                    ) {
                        if (isDeleting) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = palette.accentFlare,
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Delete custom voice ${voice.personality}",
                                tint = palette.textMuted,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                IconButton(
                    onClick = onPreview,
                    modifier = Modifier.testTag("tts_voice_preview_${voice.id}")
                ) {
                    when {
                        isPreviewLoading -> CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            color = palette.accentFlare,
                            strokeWidth = 2.dp
                        )
                        isPreviewPlaying -> Icon(
                            imageVector = Icons.Default.Stop,
                            contentDescription = "Stop preview for ${voice.personality}",
                            tint = palette.accentFlare,
                            modifier = Modifier.size(20.dp)
                        )
                        else -> Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Preview ${voice.personality}",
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
private fun VoiceBadgePill(
    text: String,
    textColor: Color
) {
    val palette = ronovaPalette
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = palette.surfaceElevated,
        border = BorderStroke(0.5.dp, palette.borderSubtle)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun VoiceCloneRecorderDialog(
    captureState: VoiceCaptureState,
    playbackState: AudioPlaybackState,
    isUploading: Boolean,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onPreviewClip: (ByteArray) -> Unit,
    onResetClip: () -> Unit,
    onUpload: (String, ByteArray) -> Unit,
    onDismiss: () -> Unit
) {
    var personalityName by remember { mutableStateOf("") }
    val recordedBytes = captureState.recordedWavBytes
    val elapsed = captureState.elapsedSeconds
    val hasValidDuration = elapsed >= CUSTOM_VOICE_MIN_SEC && recordedBytes != null && recordedBytes.isNotEmpty()
    val isPreviewPlaying = playbackState.activeKey == "custom_clone_draft" && playbackState.isPlaying
    val palette = ronovaPalette

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = palette.surfaceCard,
        titleContentColor = palette.textPrimary,
        textContentColor = palette.textPrimary,
        title = {
            Text(
                text = "Record Custom Voice",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Speak clearly for 6 to 15 seconds to create a clone voice.",
                    style = MaterialTheme.typography.bodySmall,
                    color = palette.textMuted
                )

                OutlinedTextField(
                    value = personalityName,
                    onValueChange = { personalityName = it },
                    label = { Text("Voice Personality Name") },
                    placeholder = { Text("e.g., Layla Studio") },
                    singleLine = true,
                    enabled = !isUploading,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.accent,
                        unfocusedBorderColor = palette.borderSubtle,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary,
                        focusedLabelColor = palette.accentFlare,
                        unfocusedLabelColor = palette.textMuted
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_voice_name_input")
                )

                // Timer & Level Box
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = palette.surfaceElevated,
                    border = BorderStroke(
                        1.dp,
                        if (captureState.isRecording) palette.accent else palette.borderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = String.format(Locale.US, "%.1fs / %.0fs", elapsed, CUSTOM_VOICE_MAX_SEC),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (captureState.isRecording) palette.accentFlare else palette.textPrimary,
                            modifier = Modifier.testTag("custom_voice_timer_text")
                        )

                        LinearProgressIndicator(
                            progress = { (elapsed / CUSTOM_VOICE_MAX_SEC).coerceIn(0f, 1f) },
                            color = if (elapsed >= CUSTOM_VOICE_MIN_SEC) StatusSuccessEmerald else palette.accent,
                            trackColor = palette.background,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                        )

                        if (captureState.isRecording) {
                            LinearProgressIndicator(
                                progress = { captureState.amplitude.coerceIn(0.04f, 1f) },
                                color = palette.accentFlare,
                                trackColor = palette.background,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(2.dp))
                            )
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = {
                                    if (captureState.isRecording) onStopRecording() else onStartRecording()
                                },
                                enabled = !isUploading,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (captureState.isRecording) palette.accent else palette.surfaceCard,
                                    contentColor = palette.textPrimary
                                ),
                                border = BorderStroke(1.dp, palette.accent),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("custom_voice_record_toggle")
                            ) {
                                Icon(
                                    imageVector = if (captureState.isRecording) Icons.Default.Stop else Icons.Default.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (captureState.isRecording) "Stop" else if (recordedBytes != null) "Re-record" else "Record")
                            }

                            if (!captureState.isRecording && recordedBytes != null && recordedBytes.isNotEmpty()) {
                                IconButton(
                                    onClick = { onPreviewClip(recordedBytes) },
                                    modifier = Modifier.testTag("custom_voice_clip_preview")
                                ) {
                                    Icon(
                                        imageVector = if (isPreviewPlaying) Icons.Default.Stop else Icons.Default.PlayArrow,
                                        contentDescription = "Preview Recorded Voice",
                                        tint = palette.accentFlare
                                    )
                                }
                            }
                        }

                        if (!captureState.isRecording && recordedBytes != null && elapsed < CUSTOM_VOICE_MIN_SEC) {
                            Text(
                                text = "Record at least 6 seconds (${String.format(Locale.US, "%.1fs", elapsed)} recorded).",
                                style = MaterialTheme.typography.labelSmall,
                                color = GazeGold
                            )
                        }
                        captureState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = palette.accentFlare
                            )
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onResetClip()
                    onDismiss()
                },
                enabled = !isUploading,
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text("Cancel", color = palette.textMuted)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val bytes = recordedBytes ?: return@Button
                    onUpload(personalityName.trim(), bytes)
                },
                enabled = !isUploading && !captureState.isRecording && hasValidDuration && personalityName.trim().isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent,
                    contentColor = Color.White
                ),
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("custom_voice_upload_button")
            ) {
                if (isUploading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text("Upload Voice")
            }
        }
    )
}
