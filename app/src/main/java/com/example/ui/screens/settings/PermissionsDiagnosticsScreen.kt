package com.example.ui.screens.settings

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import com.example.localization.LocalAppStrings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.agent.RonovaAgentAccessibilityService
import com.example.domain.agent.AgentPermissionsHelper
import com.example.domain.overlay.MediaProjectionConsentHolder
import com.example.domain.overlay.ScreenCaptureManager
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
import com.example.ui.theme.StatusSuccessEmerald
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class PermissionStatusState(val label: String) {
    GRANTED("Granted"),
    DENIED("Denied"),
    RESTRICTED("Restricted")
}

data class MicLevelReading(
    val isTesting: Boolean = false,
    val dbFs: Float = -60f,
    val normalizedLevel: Float = 0f,
    val sampleRateHz: Int = 16_000,
    val errorMessage: String? = null
)

interface MicLevelMeterController {
    val state: StateFlow<MicLevelReading>
    fun start()
    fun stop()
    fun release()
}

class AndroidMicLevelMeterController(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : MicLevelMeterController {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow(MicLevelReading())
    override val state: StateFlow<MicLevelReading> = _state.asStateFlow()

    @Volatile
    private var audioRecord: AudioRecord? = null
    private var meterJob: Job? = null

    @SuppressLint("MissingPermission")
    override fun start() {
        stop()
        val candidateRates = intArrayOf(16_000, 48_000, 44_100)
        var chosenRecord: AudioRecord? = null
        var chosenRate = 16_000

        for (rate in candidateRates) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) continue
            val candidate = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf.coerceAtLeast(rate / 10 * 2) * 2
                )
            } catch (_: Exception) {
                null
            }
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                chosenRecord = candidate
                chosenRate = rate
                break
            } else {
                runCatching { candidate?.release() }
            }
        }

        val recorder = chosenRecord ?: run {
            _state.value = MicLevelReading(
                isTesting = false,
                errorMessage = "Microphone unavailable or permission denied."
            )
            return
        }

        audioRecord = recorder
        _state.value = MicLevelReading(
            isTesting = true,
            dbFs = -60f,
            normalizedLevel = 0f,
            sampleRateHz = chosenRate
        )

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            runCatching { recorder.release() }
            audioRecord = null
            _state.value = MicLevelReading(
                isTesting = false,
                errorMessage = e.localizedMessage ?: "Unable to start microphone meter."
            )
            return
        }

        meterJob = scope.launch(Dispatchers.IO) {
            val buf = ShortArray((chosenRate / 25).coerceAtLeast(512))
            while (isActive && _state.value.isTesting) {
                val read = recorder.read(buf, 0, buf.size)
                if (read > 0) {
                    val (db, normalized) = computeDbAndNormalized(buf, read)
                    _state.value = _state.value.copy(
                        dbFs = db,
                        normalizedLevel = normalized,
                        errorMessage = null
                    )
                } else {
                    delay(15L)
                }
            }
        }
    }

    override fun stop() {
        meterJob?.cancel()
        meterJob = null
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        _state.value = MicLevelReading(isTesting = false)
    }

    override fun release() {
        stop()
    }

    companion object {
        fun computeDbAndNormalized(samples: ShortArray, count: Int): Pair<Float, Float> {
            if (count <= 0 || samples.isEmpty()) return -60f to 0f
            val n = count.coerceAtMost(samples.size)
            var sumSq = 0.0
            for (i in 0 until n) {
                val v = samples[i].toDouble() / 32768.0
                sumSq += v * v
            }
            val rms = sqrt(sumSq / n)
            val db = if (rms <= 1e-6) -60f else (20.0 * log10(rms)).toFloat().coerceIn(-60f, 0f)
            val normalized = ((db + 60f) / 60f).coerceIn(0f, 1f)
            return db to normalized
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PermissionsDiagnosticsScreen(
    onBack: () -> Unit,
    micMeterController: MicLevelMeterController? = null
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val ownedController = remember(micMeterController) {
        if (micMeterController == null) AndroidMicLevelMeterController() else null
    }
    val resolvedMeterController = micMeterController ?: ownedController!!
    val meterState by resolvedMeterController.state.collectAsState()

    var refreshTick by remember { mutableIntStateOf(0) }
    var startMicTestAfterGrant by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner, resolvedMeterController, ownedController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                resolvedMeterController.stop()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            resolvedMeterController.stop()
            ownedController?.release()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        refreshTick++
        if (granted && startMicTestAfterGrant) {
            startMicTestAfterGrant = false
            resolvedMeterController.start()
        } else {
            startMicTestAfterGrant = false
        }
    }

    val notificationsPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        refreshTick++
    }

    val screenCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        MediaProjectionConsentHolder.setConsentResult(res.resultCode, res.data)
        refreshTick++
    }

    val hasProjectionConsent by MediaProjectionConsentHolder.hasConsent.collectAsState()

    val isMicGranted = remember(refreshTick, context) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }
    val micStatus = if (isMicGranted) PermissionStatusState.GRANTED else PermissionStatusState.DENIED

    val isPhotoPickerReady = remember(refreshTick, context) {
        runCatching { PickVisualMedia.isPhotoPickerAvailable(context) }.getOrDefault(true)
    }
    val mediaStatus = if (isPhotoPickerReady) PermissionStatusState.GRANTED else PermissionStatusState.RESTRICTED

    val notificationsEnabledCompat = remember(refreshTick, context) {
        runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(true)
    }
    val isPostNotifGranted = remember(refreshTick, context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }
    val notificationStatus = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isPostNotifGranted -> PermissionStatusState.DENIED
        !notificationsEnabledCompat -> PermissionStatusState.RESTRICTED
        else -> PermissionStatusState.GRANTED
    }

    val isAccessibilityGranted = remember(refreshTick, context) {
        AgentPermissionsHelper.isAccessibilityServiceEnabled(context)
    }
    val overlayAllowed = remember(refreshTick, context) {
        AgentPermissionsHelper.isOverlayPermissionGranted(context)
    }
    val isBatteryExempt = remember(refreshTick, context) {
        AgentPermissionsHelper.isIgnoringBatteryOptimizations(context)
    }
    val isExactAlarmGranted = remember(refreshTick, context) {
        AgentPermissionsHelper.isExactAlarmPermissionGranted(context)
    }
    val isScreenCaptureReady = hasProjectionConsent ||
        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && isAccessibilityGranted && RonovaAgentAccessibilityService.isServiceConnected())

    val openAppSettings: () -> Unit = {
        runCatching {
            val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.fromParts("package", context.packageName, null)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = AbyssObsidian,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(AbyssObsidian)
                    .statusBarsPadding()
            ) {
                val strings = LocalAppStrings.current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    IconButton(
                        onClick = {
                            resolvedMeterController.stop()
                            onBack()
                        },
                        modifier = Modifier.testTag("permissions_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.back,
                            tint = PaleSilverIvory
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = strings.permissionsAndDiagnostics,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = PaleSilverIvory
                        )
                        Text(
                            text = "Hardware permissions, live mic meter & system readiness",
                            style = MaterialTheme.typography.bodySmall,
                            color = MutedAsh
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
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .testTag("permissions_diagnostics_list"),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 1. Microphone Card + Live dB Level Meter
                PermissionStatusCard(
                    icon = Icons.Default.Mic,
                    title = "Microphone",
                    subtitle = "Used for Speech-to-Text dictation and RoLiVa Live Voice.",
                    status = micStatus,
                    testTag = "perm_card_microphone"
                ) {
                    // Inline Live Audio Level Meter (dB bar)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(ElevatedCrimsonSlate)
                            .border(
                                width = 1.dp,
                                color = if (meterState.isTesting) RonovaCrimson else CrimsonBorderSubtle,
                                shape = RoundedCornerShape(12.dp)
                            )
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = null,
                                    tint = if (meterState.isTesting) HorizonFlare else MutedAsh,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (meterState.isTesting) {
                                        "Live Input Level (${meterState.sampleRateHz / 1000}kHz)"
                                    } else {
                                        "Microphone Level Test"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = PaleSilverIvory
                                )
                            }
                            Text(
                                text = "${meterState.dbFs.roundToInt()} dBFS",
                                style = RonovaMonospaceStyle.copy(fontSize = 11.sp),
                                color = if (meterState.isTesting) HorizonFlare else MutedAsh,
                                modifier = Modifier.testTag("perm_mic_db_readout")
                            )
                        }

                        val animatedLevel by animateFloatAsState(
                            targetValue = if (meterState.isTesting) meterState.normalizedLevel else 0f,
                            animationSpec = tween(durationMillis = 70),
                            label = "mic_db_bar_level"
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(10.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(AbyssObsidian)
                                .testTag("perm_mic_db_bar")
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(animatedLevel.coerceIn(0f, 1f))
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            colors = listOf(
                                                StatusSuccessEmerald,
                                                GazeGold,
                                                RonovaCrimson
                                            )
                                        )
                                    )
                            )
                        }

                        meterState.errorMessage?.let { err ->
                            Text(
                                text = err,
                                style = MaterialTheme.typography.labelSmall,
                                color = HorizonFlare
                            )
                        }
                    }

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                if (meterState.isTesting) {
                                    resolvedMeterController.stop()
                                } else if (isMicGranted) {
                                    resolvedMeterController.start()
                                } else {
                                    startMicTestAfterGrant = true
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (meterState.isTesting) ElevatedCrimsonSlate else RonovaCrimson,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("perm_mic_live_meter_toggle")
                        ) {
                            Icon(
                                imageVector = if (meterState.isTesting) Icons.Default.Stop else Icons.Default.GraphicEq,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (meterState.isTesting) "Stop Mic Test" else "Test Mic Meter")
                        }

                        if (!isMicGranted) {
                            OutlinedButton(
                                onClick = { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                                border = BorderStroke(1.dp, RonovaCrimson),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = HorizonFlare),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("perm_mic_request_button")
                            ) {
                                Text("Request Permission")
                            }
                        }

                        OutlinedButton(
                            onClick = openAppSettings,
                            border = BorderStroke(1.dp, CrimsonBorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PaleSilverIvory),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("perm_mic_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("App Settings")
                        }
                    }
                }

                // 2. Media & Files Card (Zero-Permission Photo Picker & SAF)
                PermissionStatusCard(
                    icon = Icons.Default.FolderOpen,
                    title = "Media & Files",
                    subtitle = "Uses Android Photo Picker & Document Picker (SAF) with zero broad storage permissions.",
                    status = mediaStatus,
                    testTag = "perm_card_media"
                ) {
                    Text(
                        text = if (isPhotoPickerReady) {
                            "Zero-permission Photo Picker & Storage Access Framework ready."
                        } else {
                            "System Document Picker fallback active."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MutedAsh
                    )
                    OutlinedButton(
                        onClick = openAppSettings,
                        border = BorderStroke(1.dp, CrimsonBorderSubtle),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = PaleSilverIvory),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("perm_media_settings_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Open Android App Settings")
                    }
                }

                // 3. Notifications Card
                PermissionStatusCard(
                    icon = Icons.Default.Notifications,
                    title = "Notifications",
                    subtitle = "Keeps long-running background AI generation & Studio jobs active.",
                    status = notificationStatus,
                    testTag = "perm_card_notifications"
                ) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isPostNotifGranted) {
                            Button(
                                onClick = {
                                    notificationsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = RonovaCrimson,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .testTag("perm_notifications_request_button")
                            ) {
                                Text("Request Permission")
                            }
                        }

                        OutlinedButton(
                            onClick = openAppSettings,
                            border = BorderStroke(1.dp, CrimsonBorderSubtle),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = PaleSilverIvory),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("perm_notifications_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Open Android App Settings")
                        }
                    }
                }

                // 4. Ronova Agent System Permissions (3 live actionable requirements)
                Text(
                    text = "RONOVA AGENT REQUIREMENTS",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = HorizonFlare,
                    modifier = Modifier.padding(top = 6.dp)
                )

                // 4a. Accessibility Service (Ronova Agent Service)
                PermissionStatusCard(
                    icon = Icons.Default.AccessibilityNew,
                    title = "Accessibility Service",
                    subtitle = "Enables Ronova Agent Service to inspect screen controls and perform gestures.",
                    status = if (isAccessibilityGranted) PermissionStatusState.GRANTED else PermissionStatusState.RESTRICTED,
                    customStatusLabel = if (isAccessibilityGranted) "Granted" else "Disabled",
                    testTag = "perm_card_agent_accessibility"
                ) {
                    Button(
                        onClick = { AgentPermissionsHelper.openAccessibilitySettings(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isAccessibilityGranted) ElevatedCrimsonSlate else RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("perm_agent_accessibility_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isAccessibilityGranted) "Manage Accessibility Settings" else "Enable Ronova Agent Service"
                        )
                    }
                }

                // 4b. Display Over Other Apps (SYSTEM_ALERT_WINDOW)
                PermissionStatusCard(
                    icon = Icons.Default.Layers,
                    title = "Display Over Other Apps",
                    subtitle = "Powers the Floating Crimson Orb, Dynamic Radial Arc, Quick Chat, and Agent Kill Switch.",
                    status = if (overlayAllowed) PermissionStatusState.GRANTED else PermissionStatusState.RESTRICTED,
                    customStatusLabel = if (overlayAllowed) "Granted" else "Disabled",
                    testTag = "perm_card_agent_overlay"
                ) {
                    Button(
                        onClick = { AgentPermissionsHelper.openOverlaySettings(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (overlayAllowed) ElevatedCrimsonSlate else RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("perm_agent_overlay_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (overlayAllowed) "Manage Overlay Permission" else "Allow Display Over Apps"
                        )
                    }
                }

                // 4c. Exact Alarms (SCHEDULE_EXACT_ALARM)
                PermissionStatusCard(
                    icon = Icons.Default.Alarm,
                    title = "Exact Alarms & Timers",
                    subtitle = "Triggers Orb 3 Scheduled Automated Agent Tasks reliably at exact HH:MM times.",
                    status = if (isExactAlarmGranted) PermissionStatusState.GRANTED else PermissionStatusState.RESTRICTED,
                    customStatusLabel = if (isExactAlarmGranted) "Granted" else "Disabled",
                    testTag = "perm_card_exact_alarms"
                ) {
                    Button(
                        onClick = { AgentPermissionsHelper.openExactAlarmSettings(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isExactAlarmGranted) ElevatedCrimsonSlate else RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("perm_exact_alarms_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isExactAlarmGranted) "Manage Exact Alarms" else "Allow Exact Alarms"
                        )
                    }
                }

                // 4d. Screen Capture (MediaProjection / API 30+ Accessibility Screenshot)
                PermissionStatusCard(
                    icon = Icons.Default.ScreenshotMonitor,
                    title = "Screen Capture & OCR",
                    subtitle = "Used by Orb 2 Full-Screen Translate, Region Translate, and Screenshot + Voice Ask.",
                    status = if (isScreenCaptureReady) PermissionStatusState.GRANTED else PermissionStatusState.RESTRICTED,
                    customStatusLabel = if (isScreenCaptureReady) "Ready" else "Consent Needed",
                    testTag = "perm_card_screen_capture"
                ) {
                    Button(
                        onClick = {
                            ScreenCaptureManager.createProjectionConsentIntent(context)?.let { intent ->
                                screenCaptureLauncher.launch(intent)
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isScreenCaptureReady) ElevatedCrimsonSlate else RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("perm_screen_capture_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ScreenshotMonitor,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (hasProjectionConsent) "Screen Projection Granted" else "Grant Screen Capture"
                        )
                    }
                }

                // 4e. Ignore Battery Optimizations
                PermissionStatusCard(
                    icon = Icons.Default.BatteryChargingFull,
                    title = "Ignore Battery Optimizations",
                    subtitle = "Prevents Android from killing Ronova Agent in the background while automating apps.",
                    status = if (isBatteryExempt) PermissionStatusState.GRANTED else PermissionStatusState.RESTRICTED,
                    customStatusLabel = if (isBatteryExempt) "Granted" else "Disabled",
                    testTag = "perm_card_agent_battery"
                ) {
                    Button(
                        onClick = { AgentPermissionsHelper.requestIgnoreBatteryOptimizations(context) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isBatteryExempt) ElevatedCrimsonSlate else RonovaCrimson,
                            contentColor = Color.White
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("perm_agent_battery_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isBatteryExempt) "Battery Unrestricted" else "Disable Battery Optimization"
                        )
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun PermissionStatusCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    status: PermissionStatusState,
    customStatusLabel: String? = null,
    testTag: String,
    content: @Composable () -> Unit
) {
    val badgeColor = when (status) {
        PermissionStatusState.GRANTED -> StatusSuccessEmerald
        PermissionStatusState.DENIED -> RonovaCrimson
        PermissionStatusState.RESTRICTED -> GazeGold
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = SmokedCrimsonSlate,
        border = BorderStroke(1.dp, CrimsonBorderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(ElevatedCrimsonSlate),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = HorizonFlare,
                        modifier = Modifier.size(20.dp)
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
                        color = MutedAsh
                    )
                }
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = badgeColor.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, badgeColor.copy(alpha = 0.65f))
                ) {
                    Text(
                        text = customStatusLabel ?: status.label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            content()
        }
    }
}
