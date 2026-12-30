package com.example

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.example.data.local.AppDatabase
import com.example.data.model.AppSettings
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.domain.roliva.AudioPcmResampler
import com.example.domain.roliva.RoLiVaAudioHardware
import com.example.domain.roliva.RoLiVaAudioOutputRoute
import com.example.domain.roliva.RoLiVaAudioRoutingController
import com.example.domain.roliva.RoLiVaConnectionState
import com.example.domain.roliva.RoLiVaSessionConfig
import com.example.domain.roliva.RoLiVaSessionManager
import com.example.domain.roliva.RoLiVaSocketTransport
import com.example.domain.roliva.RoLiVaState
import com.example.domain.roliva.RoLiVaVadMode
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.roliva.RoLiVaLiveScreen
import com.example.ui.roliva.RoLiVaShaderShaders
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.ConnectionHealthStatus
import com.example.ui.screens.settings.AndroidMicLevelMeterController
import com.example.ui.screens.settings.MicLevelMeterController
import com.example.ui.screens.settings.MicLevelReading
import com.example.ui.screens.settings.PermissionsDiagnosticsScreen
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaUpgradePackTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun audioPcmResampler_downsamples48kAnd44k1To16kMonoInt16() {
        // 48kHz -> 16kHz (480 samples = 10ms -> 160 samples = 320 bytes)
        val input48k = ShortArray(480) { idx ->
            (sin(2.0 * PI * 440.0 * idx / 48_000.0) * 12_000.0).roundToInt().toShort()
        }
        val out16kFrom48k = AudioPcmResampler.resampleMonoPcm16ToTarget(
            input = input48k,
            inputLength = input48k.size,
            inputSampleRateHz = 48_000,
            targetSampleRateHz = 16_000
        )
        assertEquals(160 * 2, out16kFrom48k.size)

        // 44.1kHz -> 16kHz (441 samples = 10ms -> 160 samples = 320 bytes)
        val input44k1 = ShortArray(441) { idx ->
            (sin(2.0 * PI * 440.0 * idx / 44_100.0) * 12_000.0).roundToInt().toShort()
        }
        val out16kFrom44k1 = AudioPcmResampler.resampleMonoPcm16ToTarget(
            input = input44k1,
            inputLength = input44k1.size,
            inputSampleRateHz = 44_100,
            targetSampleRateHz = 16_000
        )
        assertEquals(160 * 2, out16kFrom44k1.size)

        // Compute normalized RMS and dBFS meter helper
        val rms = AudioPcmResampler.computeRmsNormalized(input48k, input48k.size)
        assertTrue(rms > 0.2f && rms <= 1.0f)

        val (db, normalized) = AndroidMicLevelMeterController.computeDbAndNormalized(input48k, input48k.size)
        assertTrue(db > -25f && db < 0f)
        assertTrue(normalized > 0.5f && normalized < 1.0f)
    }

    @Test
    fun glslCosmicShader_containsRequiredUniformsAndStates() {
        val frag = RoLiVaShaderShaders.COSMIC_LIQUID_FRAGMENT_SHADER
        assertTrue(frag.contains("uniform float u_time;"))
        assertTrue(frag.contains("uniform vec2 u_resolution;"))
        assertTrue(frag.contains("uniform float u_state;"))
        assertTrue(frag.contains("uniform float u_audio_in;"))
        assertTrue(frag.contains("uniform float u_audio_out;"))
        assertTrue(frag.contains("uniform float u_exit_progress;"))
        assertEquals(650L, RoLiVaShaderShaders.EXIT_DURATION_MS)
        assertEquals(0f, RoLiVaShaderShaders.stateToFloat(RoLiVaState.READY), 0.001f)
        assertEquals(1f, RoLiVaShaderShaders.stateToFloat(RoLiVaState.LISTENING), 0.001f)
        assertEquals(2f, RoLiVaShaderShaders.stateToFloat(RoLiVaState.THINKING), 0.001f)
        assertEquals(2f, RoLiVaShaderShaders.stateToFloat(RoLiVaState.SPEAKING), 0.001f)
        assertEquals(3f, RoLiVaShaderShaders.stateToFloat(RoLiVaState.EXITING), 0.001f)
    }

    @Test
    fun rolivaSessionManager_gatesMicDuringSpeakingReconnectsSilentlyAndRoutesAudio() = runBlocking {
        val transport = ReconnectFakeTransport()
        val hardware = CapturingFakeHardware()
        val routing = FakeRoutingController(btConnected = false)
        val manager = RoLiVaSessionManager(
            transport = transport,
            hardware = hardware,
            routingController = routing,
            enableMicCapture = true,
            reconnectBackoffDelaysMs = longArrayOf(10L, 20L, 30L),
            dispatcher = kotlinx.coroutines.Dispatchers.Default
        )

        manager.startSession(
            RoLiVaSessionConfig(
                baseUrl = "http://127.0.0.1:8080",
                voiceId = "sarzex",
                speakerDisplayName = "Sarzex",
                speakerTierLabel = "Fast • Live",
                chatId = "c1",
                workspaceId = null
            )
        )
        assertEquals(RoLiVaAudioOutputRoute.SPEAKER, routing.lastAppliedRoute)
        transport.triggerOpen()
        assertEquals(RoLiVaConnectionState.CONNECTED, manager.uiState.value.connectionState)

        // While LISTENING/READY, mic chunks forward over WS
        hardware.emitMicChunk(ByteArray(320) { 3 }, 0.35f)
        assertEquals(1, transport.sentBinaryCount)
        assertEquals(RoLiVaState.LISTENING, manager.uiState.value.sessionState)

        // While SPEAKING, mic chunks are gated so TTS audio does not feed back into STT
        manager.handleIncomingBinaryAudio(ByteArray(128) { 9 })
        assertEquals(RoLiVaState.SPEAKING, manager.uiState.value.sessionState)
        hardware.emitMicChunk(ByteArray(320) { 4 }, 0.50f)
        assertEquals(1, transport.sentBinaryCount)

        // Toggle Speaker <-> Earpiece and CC Captions
        manager.toggleAudioOutputRoute()
        assertEquals(RoLiVaAudioOutputRoute.EARPIECE, manager.uiState.value.audioOutputRoute)
        assertEquals(RoLiVaAudioOutputRoute.EARPIECE, routing.lastAppliedRoute)

        assertTrue(manager.uiState.value.captionsEnabled)
        manager.toggleCaptions()
        assertFalse(manager.uiState.value.captionsEnabled)

        // Simulate transient WS drop -> silent auto-reconnect fires and restores CONNECTED
        transport.triggerFailure("Socket reset")
        val startMs = System.currentTimeMillis()
        while (manager.uiState.value.connectionState != RoLiVaConnectionState.CONNECTED &&
            System.currentTimeMillis() - startMs < 2000L
        ) {
            kotlinx.coroutines.delay(25L)
            if (transport.connectCalls >= 2) {
                transport.triggerOpen()
            }
        }
        assertTrue(transport.connectCalls >= 2)
        assertEquals(RoLiVaConnectionState.CONNECTED, manager.uiState.value.connectionState)
        assertFalse(manager.uiState.value.isAutoReconnecting)

        manager.beginExit()
        assertTrue(routing.released)
    }

    @Test
    fun chatViewModel_silentAutoReconnectRecoversFromTransientServerRestart() = runBlocking {
        val server = MockWebServer()
        // Probe 1 fails (503 restarting), Probe 2 succeeds (200 setting.txt), then fetchSettingTxt + vision + tools succeed
        server.enqueue(MockResponse().setResponseCode(503).setBody("restarting"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("[LLM_MODELS]\nqwen3-flash|/m/qwen3.gguf"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("[LLM_MODELS]\nqwen3-flash|/m/qwen3.gguf"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"available":true,"enabled":true}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"tools":[]}"""))
        server.start()

        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = AppDatabase.getInstance(context)
        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val convRepo = ConversationRepository.create(db)
        val store = RonovaServerStore.getInstance(context)
        val baseUrl = server.url("/").toString().trimEnd('/')
        try {
            store.saveConnection(serverBaseUrl = baseUrl, isConnected = false, catalog = null)
            endpointRepo.saveProfile(
                EndpointProfile(
                    id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                    name = "Ronova Server",
                    category = ProfileCategory.FLASH,
                    baseUrl = "$baseUrl/v1",
                    selectedModel = "qwen3-flash"
                )
            )
            val conv = convRepo.getOrCreateEmptyConversation("default_ws", RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID)
            val vm = ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store,
                reconnectBackoffDelaysMs = longArrayOf(10L, 20L, 30L)
            )
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            vm.scheduleSilentAutoReconnect(reason = "test_llama_restart")
            val deadline = System.currentTimeMillis() + 3_000L
            while ((vm.uiState.value.isAutoReconnecting || !vm.uiState.value.ronovaServerState.isConnected) &&
                System.currentTimeMillis() < deadline
            ) {
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(50, TimeUnit.MILLISECONDS)
                kotlinx.coroutines.delay(25L)
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertFalse(vm.uiState.value.isAutoReconnecting)
            assertTrue(vm.uiState.value.ronovaServerState.isConnected)
            assertEquals(ConnectionHealthStatus.CONNECTED_STRONG, vm.uiState.value.connectionHealth)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun permissionsDiagnosticsScreen_rendersAllFourCardsAndLiveMicMeterToggle() {
        val fakeMeter = FakeMicMeterController()

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                PermissionsDiagnosticsScreen(
                    onBack = {},
                    micMeterController = fakeMeter
                )
            }
        }

        composeTestRule.onNodeWithTag("perm_card_microphone").assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_mic_db_bar").assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_media").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_notifications").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_agent_accessibility").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_agent_overlay").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("perm_card_agent_battery").performScrollTo().assertIsDisplayed()

        // Verify direct SettingsScreen link exists too
        composeTestRule.onNodeWithTag("perm_mic_live_meter_toggle").performScrollTo()
    }

    @Test
    fun settingsScreen_showsPermissionsAndDiagnosticsEntry() {
        var openedPermissions = false
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = RonovaServerState(),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onOpenPermissionsDiagnostics = { openedPermissions = true },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_row_permissions_diagnostics")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(openedPermissions)
    }

    @Test
    fun rolivaLiveScreen_displaysAudioRouteAndCaptionsControlsAndTogglesStrip() {
        val transport = ReconnectFakeTransport()
        val hardware = CapturingFakeHardware()
        val routing = FakeRoutingController(btConnected = false)
        val manager = RoLiVaSessionManager(
            transport = transport,
            hardware = hardware,
            routingController = routing,
            enableMicCapture = false
        )
        manager.startSession(
            RoLiVaSessionConfig(
                baseUrl = "http://127.0.0.1:8080",
                voiceId = "sarzex",
                speakerDisplayName = "Sarzex",
                speakerTierLabel = "Fast • Live",
                chatId = "c1",
                workspaceId = null
            )
        )
        transport.triggerOpen()
        manager.handleIncomingJson("""{"type":"transcript","role":"assistant","text":"Hello from RoLiVa live captions"}""")

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RoLiVaLiveScreen(
                    sessionManager = manager,
                    onExitFinished = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("roliva_audio_route_button").assertIsDisplayed().performClick()
        assertEquals(RoLiVaAudioOutputRoute.EARPIECE, manager.uiState.value.audioOutputRoute)

        composeTestRule.onNodeWithTag("roliva_live_captions_strip").assertIsDisplayed()
        composeTestRule.onNodeWithText("Hello from RoLiVa live captions").assertIsDisplayed()

        composeTestRule.onNodeWithTag("roliva_captions_toggle_button").assertIsDisplayed().performClick()
        assertFalse(manager.uiState.value.captionsEnabled)
        composeTestRule.waitForIdle()
        assertEquals(0, composeTestRule.onAllNodesWithTag("roliva_live_captions_strip").fetchSemanticsNodes().size)
    }

    private class ReconnectFakeTransport : RoLiVaSocketTransport {
        var connectCalls = 0
        var sentBinaryCount = 0
        private var onOpenCb: (() -> Unit)? = null
        private var onFailureCb: ((String) -> Unit)? = null

        override fun connect(
            wsUrl: String,
            headers: Map<String, String>,
            onOpen: () -> Unit,
            onTextMessage: (String) -> Unit,
            onBinaryMessage: (ByteArray) -> Unit,
            onFailure: (String) -> Unit,
            onClosed: () -> Unit
        ) {
            connectCalls++
            onOpenCb = onOpen
            onFailureCb = onFailure
        }

        fun triggerOpen() = onOpenCb?.invoke()
        fun triggerFailure(msg: String) = onFailureCb?.invoke(msg)

        override fun sendText(text: String): Boolean = true
        override fun sendBinary(bytes: ByteArray): Boolean {
            sentBinaryCount++
            return true
        }
        override fun closeImmediate() {}
    }

    private class CapturingFakeHardware : RoLiVaAudioHardware {
        private var chunkCallback: ((ByteArray, Float) -> Unit)? = null

        override fun startMicCapture(onPcmChunk: (ByteArray, Float) -> Unit) {
            chunkCallback = onPcmChunk
        }

        fun emitMicChunk(bytes: ByteArray, rms: Float) {
            chunkCallback?.invoke(bytes, rms)
        }

        override fun stopMicCapture() {
            chunkCallback = null
        }

        override fun enqueueTtsPcm(pcmBytes: ByteArray, sampleRateHz: Int, onAmplitude: (Float) -> Unit) {
            onAmplitude(0.75f)
        }

        override fun flushTtsPlayback() {}
        override fun release() {
            chunkCallback = null
        }
    }

    private class FakeRoutingController(private val btConnected: Boolean) : RoLiVaAudioRoutingController {
        var lastAppliedRoute: RoLiVaAudioOutputRoute? = null
        var released = false

        override fun applyRoute(route: RoLiVaAudioOutputRoute) {
            lastAppliedRoute = route
        }

        override fun isBluetoothHeadsetConnected(): Boolean = btConnected

        override fun release() {
            released = true
        }
    }

    private class FakeMicMeterController : MicLevelMeterController {
        private val _state = MutableStateFlow(MicLevelReading())
        override val state: StateFlow<MicLevelReading> = _state.asStateFlow()

        override fun start() {
            _state.value = MicLevelReading(isTesting = true, dbFs = -18f, normalizedLevel = 0.7f)
        }

        override fun stop() {
            _state.value = MicLevelReading(isTesting = false)
        }

        override fun release() {
            stop()
        }
    }
}
