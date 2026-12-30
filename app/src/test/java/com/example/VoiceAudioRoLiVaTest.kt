package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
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
import com.example.domain.roliva.RoLiVaAudioHardware
import com.example.domain.roliva.RoLiVaConnectionState
import com.example.domain.roliva.RoLiVaSessionConfig
import com.example.domain.roliva.RoLiVaSessionManager
import com.example.domain.roliva.RoLiVaSocketTransport
import com.example.domain.roliva.RoLiVaState
import com.example.domain.roliva.RoLiVaVadMode
import com.example.domain.ronova.RonovaServerState
import com.example.ui.roliva.RoLiVaLiveScreen
import com.example.ui.roliva.RoLiVaPersistenceRenderer
import com.example.ui.roliva.RoLiVaPhysicsEngine
import com.example.ui.screens.chat.ChatMessageItem
import com.example.ui.screens.settings.VoiceAudioSettingsScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VoiceAudioRoLiVaTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun audioCatalogParserClassifiesTiersAndEnginesCorrectly() {
        val raw = """
            {
              "active_voice_id": "sarzex",
              "active_stt_model": "whisper-large-v3",
              "tts_speed": 1.15,
              "tts_voices": [
                {"id": "sarzex", "personality": "Sarzex", "engine": "Supertonic3", "language": "en", "tier": "fast_live"},
                {"id": "piper_ar", "personality": "Nadia", "engine": "Piper", "language": "ar"},
                {"id": "clone_1", "personality": "Tariq Studio", "engine": "XTTS-v2", "language": "multi", "is_custom": true},
                {"id": "silma_1", "personality": "Salma", "engine": "SILMA", "language": "ar"},
                {"id": "audar_1", "personality": "Audar Pro", "engine": "Audar", "language": "en"},
                {"id": "cb_1", "personality": "Nova", "engine": "Chatterbox-V3", "language": "en"},
                {"id": "magpie_1", "personality": "Amina", "engine": "MagpieTTS", "language": "en"}
              ],
              "stt_models": [
                {"id": "whisper-large-v3", "name": "Whisper Large V3"},
                "faster-whisper-medium"
              ]
            }
        """.trimIndent()

        val parsed = AudioCatalogResponse.fromJsonString(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals("sarzex", parsed.activeVoiceId)
        assertEquals("whisper-large-v3", parsed.activeSttModel)
        assertEquals(1.15f, parsed.ttsSpeed, 0.001f)
        assertEquals(7, parsed.ttsVoices.size)
        assertEquals(AudioTier.FAST_LIVE, parsed.ttsVoices[0].tier)
        assertEquals(AudioTier.FAST_LIVE, parsed.ttsVoices[1].tier)
        assertEquals(AudioTier.STUDIO_CLONE, parsed.ttsVoices[2].tier)
        assertTrue(parsed.ttsVoices[2].isCustom)
        assertEquals(AudioTier.STUDIO_CLONE, parsed.ttsVoices[3].tier)
        assertEquals(AudioTier.STUDIO_CLONE, parsed.ttsVoices[4].tier)
        assertEquals(AudioTier.STUDIO_CLONE, parsed.ttsVoices[5].tier)
        assertEquals(AudioTier.STUDIO_CLONE, parsed.ttsVoices[6].tier)
        assertEquals(2, parsed.sttModels.size)
        assertEquals("Whisper Large V3", parsed.sttModels[0].name)
        assertEquals("faster-whisper-medium", parsed.sttModels[1].id)
    }

    @Test
    fun audioApiClientHandlesCatalogUploadDeleteTtsSttAndWsUrl() = runBlocking {
        assertEquals("ws://192.168.1.10:8080/api/roliva/live", AudioApiClient.buildRoLiVaWebSocketUrl("http://192.168.1.10:8080/"))
        assertEquals("wss://ronova.local/api/roliva/live", AudioApiClient.buildRoLiVaWebSocketUrl("https://ronova.local"))

        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = AudioApiClient()

            // 1. Upload custom voice
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"id":"custom_layla","personality":"Layla","engine":"XTTS-v2","is_custom":true}""")
            )
            val wav = AndroidVoiceRecorderController.encodePcm16ToWav(ByteArray(320))
            assertEquals('R'.code.toByte(), wav[0])
            assertEquals('I'.code.toByte(), wav[1])
            assertEquals('F'.code.toByte(), wav[2])
            assertEquals('F'.code.toByte(), wav[3])

            val uploadRes = client.uploadCustomVoice(baseUrl, "Layla", wav)
            assertTrue(uploadRes.isSuccess)
            val uploadReq = server.takeRequest()
            assertEquals("/api/audio/voices/upload", uploadReq.path)
            assertTrue(uploadReq.body.readUtf8().contains("Layla"))

            // 2. TTS synthesis
            val fakeAudio = byteArrayOf(82, 73, 70, 70, 1, 2, 3, 4)
            server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(fakeAudio)))
            val ttsRes = client.synthesizeTts(baseUrl, text = "Hello world", voiceId = "sarzex", speed = 1.25f)
            assertTrue(ttsRes.isSuccess)
            assertEquals(fakeAudio.size, ttsRes.getOrNull()?.size)
            val ttsReq = server.takeRequest()
            assertEquals("/api/audio/tts", ttsReq.path)
            val ttsJson = JSONObject(ttsReq.body.readUtf8())
            assertEquals("Hello world", ttsJson.getString("text"))
            assertEquals("sarzex", ttsJson.getString("voice_id"))
            assertEquals(1.25, ttsJson.getDouble("speed"), 0.01)

            // 3. STT transcription
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"Open workspace settings"}"""))
            val sttRes = client.transcribeStt(baseUrl, wav, sttModel = "whisper-large-v3")
            assertEquals("Open workspace settings", sttRes.getOrNull())
            val sttReq = server.takeRequest()
            assertEquals("/api/audio/stt", sttReq.path)

            // 4. Delete custom voice
            server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
            val delRes = client.deleteCustomVoice(baseUrl, "custom_layla")
            assertTrue(delRes.isSuccess)
            val delReq = server.takeRequest()
            assertEquals("DELETE", delReq.method)
            assertEquals("/api/audio/voices/custom_layla", delReq.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rolivaPhysicsEngineExhibitsStandbyRk4ChaosKeplerianCaptureAndSupernovaExit() {
        assertEquals(200, RoLiVaPhysicsEngine.PENDULUM_COUNT)
        assertEquals(240, RoLiVaPhysicsEngine.DISK_STREAM_COUNT)
        assertEquals(40, RoLiVaPhysicsEngine.STAR_COUNT)
        assertEquals(160, RoLiVaPhysicsEngine.SPARK_COUNT)
        assertEquals(0.36f, RoLiVaPhysicsEngine.SINGLE_ARM_NORM * 2f, 0.001f)
        assertEquals(-18.0, RoLiVaPhysicsEngine.TILT_ANGLE_DEG, 0.001)
        assertEquals(0.36f, RoLiVaPhysicsEngine.DISK_SQUASH_Y, 0.001f)
        assertEquals(0.11f, RoLiVaPhysicsEngine.EVENT_HORIZON_RADIUS_NORM, 0.001f)
        assertEquals(750L, RoLiVaPhysicsEngine.EXIT_DURATION_MS)

        val engine = RoLiVaPhysicsEngine()

        // 1. Standby horizontal 90-degree alignment
        engine.step(0.016f, RoLiVaState.READY, micRms = 0f, ttsAmplitude = 0f)
        assertEquals(0f, engine.orbitBlend, 0.001f)
        assertEquals(Math.PI / 2.0, abs(engine.theta1[0]), 1e-6)
        assertEquals(Math.PI / 2.0, abs(engine.theta2[0]), 1e-6)

        // 2. Listening -> RK4 butterfly divergence with 0.0012 deg offset across 200 pendulums
        for (frame in 0 until 150) {
            engine.step(0.016f, RoLiVaState.LISTENING, micRms = 0.45f, ttsAmplitude = 0f)
        }
        val divergence = abs(engine.theta1[0] - engine.theta1[199]) + abs(engine.theta2[0] - engine.theta2[199])
        assertTrue("Expected butterfly chaos divergence across 200 pendulums, got $divergence", divergence > 0.01)

        // 3. Thinking & Speaking -> gravitational capture into 3D-tilted Keplerian accretion disk
        for (frame in 0 until 150) {
            engine.step(0.016f, RoLiVaState.SPEAKING, micRms = 0f, ttsAmplitude = 0.8f)
        }
        assertTrue("Expected orbitBlend close to 1.0, was ${engine.orbitBlend}", engine.orbitBlend > 0.9f)
        assertTrue("Expected back disk streams (sin < 0)", engine.diskSinAngle.any { it < 0f })
        assertTrue("Expected front disk streams (sin >= 0)", engine.diskSinAngle.any { it >= 0f })

        // 4. 3-Stage Supernova Exit Collapse timeline (0..750ms)
        // Phase 1 (0..240ms): easeInExpo spiral implosion into singularity
        engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 120L)
        assertEquals(1, engine.exitPhase)
        assertFalse(engine.hapticTriggeredInExit)
        assertTrue(engine.singularityIntensity > 0f)
        assertEquals(1.0f, engine.overlayAlpha, 0.01f)

        // Phase 2 (240..480ms): flash, shockwave & 160 high-velocity sparks with v *= 0.94 drag
        engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 300L)
        assertEquals(2, engine.exitPhase)
        assertTrue(engine.hapticTriggeredInExit)
        assertTrue(engine.flashIntensity > 0.2f)
        assertTrue(engine.shockwaveRadiusNorm > 0.1f)
        val initialSpeed0 = kotlin.math.hypot(engine.sparkVx[0].toDouble(), engine.sparkVy[0].toDouble())
        engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 316L)
        val decayedSpeed0 = kotlin.math.hypot(engine.sparkVx[0].toDouble(), engine.sparkVy[0].toDouble())
        assertTrue("Expected spark velocity drag decay", decayedSpeed0 < initialSpeed0)

        // Phase 3 (480..750ms): white -> gold -> crimson cooling sparks and smooth overlay fade to 0
        engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 600L)
        assertEquals(3, engine.exitPhase)
        assertTrue(engine.sparkTempProgress > 0.5f)
        engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 750L)
        assertEquals(3, engine.exitPhase)
        assertEquals(0.0f, engine.overlayAlpha, 0.02f)

        // Verify thermal & spark color helpers produce valid opaque RGB ints
        val whiteHot = RoLiVaPhysicsEngine.interpolateSparkCoolingColor(0f)
        val cooledCrimson = RoLiVaPhysicsEngine.interpolateSparkCoolingColor(1f)
        assertTrue(android.graphics.Color.red(whiteHot) >= android.graphics.Color.red(cooledCrimson))
        assertTrue(android.graphics.Color.blue(whiteHot) > android.graphics.Color.blue(cooledCrimson))
    }

    @Test
    fun rolivaPersistenceRendererRendersAllPhasesAndReleasesCleanly() {
        val engine = RoLiVaPhysicsEngine()
        val renderer = RoLiVaPersistenceRenderer()
        val outBitmap = android.graphics.Bitmap.createBitmap(480, 720, android.graphics.Bitmap.Config.ARGB_8888)
        val targetCanvas = android.graphics.Canvas(outBitmap)

        try {
            engine.step(0.016f, RoLiVaState.READY, micRms = 0f, ttsAmplitude = 0f)
            renderer.renderToNativeCanvas(targetCanvas, 480f, 720f, 2f, engine, RoLiVaState.READY)

            repeat(5) {
                engine.step(0.016f, RoLiVaState.LISTENING, micRms = 0.6f, ttsAmplitude = 0f)
                renderer.renderToNativeCanvas(targetCanvas, 480f, 720f, 2f, engine, RoLiVaState.LISTENING)
            }

            repeat(5) {
                engine.step(0.016f, RoLiVaState.SPEAKING, micRms = 0f, ttsAmplitude = 0.85f)
                renderer.renderToNativeCanvas(targetCanvas, 480f, 720f, 2f, engine, RoLiVaState.SPEAKING)
            }

            engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 150L)
            renderer.renderToNativeCanvas(targetCanvas, 480f, 720f, 2f, engine, RoLiVaState.EXITING)
            engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 340L)
            renderer.renderToNativeCanvas(targetCanvas, 480f, 720f, 2f, engine, RoLiVaState.EXITING)
            engine.step(0.016f, RoLiVaState.EXITING, micRms = 0f, ttsAmplitude = 0f, exitElapsedMs = 700L)
            renderer.renderToNativeCanvas(targetCanvas, 480f, 720f, 2f, engine, RoLiVaState.EXITING)
        } finally {
            renderer.release()
            outBitmap.recycle()
        }
    }

    @Test
    fun rolivaSessionManagerProtocolConfigPttBargeInAndExit() {
        val transport = FakeRoLiVaTransport()
        val hardware = FakeRoLiVaHardware()
        val manager = RoLiVaSessionManager(
            transport = transport,
            hardware = hardware,
            enableMicCapture = true
        )

        manager.startSession(
            RoLiVaSessionConfig(
                baseUrl = "http://127.0.0.1:8080",
                voiceId = "sarzex",
                speakerDisplayName = "Sarzex",
                speakerTierLabel = "Fast • Live",
                chatId = "chat_42",
                workspaceId = "ws_7",
                username = "Tester",
                pin = "1234"
            )
        )
        transport.triggerOpen()

        assertEquals(RoLiVaConnectionState.CONNECTED, manager.uiState.value.connectionState)
        assertTrue(hardware.micStarted)
        val configMsg = JSONObject(transport.sentTexts.first())
        assertEquals("config", configMsg.getString("type"))
        assertEquals("sarzex", configMsg.getString("voice_id"))
        assertEquals("chat_42", configMsg.getString("chat_id"))
        assertEquals("ws_7", configMsg.getString("workspace_id"))
        assertEquals("auto", configMsg.getString("vad_mode"))

        // Switch to PTT, press & release -> emits ptt_end
        manager.toggleVadMode()
        assertEquals(RoLiVaVadMode.PTT, manager.uiState.value.vadMode)
        manager.startPttPress()
        assertTrue(manager.uiState.value.isPttPressed)
        manager.endPttPress()
        assertFalse(manager.uiState.value.isPttPressed)
        assertEquals(RoLiVaState.THINKING, manager.uiState.value.sessionState)
        assertTrue(transport.sentTexts.any { JSONObject(it).getString("type") == "ptt_end" })

        // Incoming audio transitions to SPEAKING; instant barge-in flushes audio & sends cancel
        manager.handleIncomingBinaryAudio(ByteArray(64) { 12 })
        assertEquals(RoLiVaState.SPEAKING, manager.uiState.value.sessionState)
        assertEquals(1, hardware.enqueuedChunks)

        manager.triggerBargeIn()
        assertEquals(RoLiVaState.LISTENING, manager.uiState.value.sessionState)
        assertTrue(hardware.flushedCount >= 1)
        assertTrue(transport.sentTexts.any { JSONObject(it).getString("type") == "cancel" })

        // Clean exit stops mic & closes WebSocket immediately
        manager.beginExit()
        assertEquals(RoLiVaState.EXITING, manager.uiState.value.sessionState)
        assertTrue(hardware.micStopped)
        assertTrue(transport.closed)
    }

    @Test
    fun voiceAudioSettingsScreenDisplaysVoicesAndSupportsSelectionAndPreview() {
        val fakePlayback = FakeTtsPlaybackController()
        val fakeRecorder = FakeVoiceRecorderController()
        val catalog = AudioCatalogResponse(
            ttsVoices = listOf(
                TtsVoiceItem(
                    id = "sarzex",
                    personality = "Sarzex",
                    engine = "Supertonic3",
                    language = "en",
                    tier = AudioTier.FAST_LIVE
                ),
                TtsVoiceItem(
                    id = "custom_layla",
                    personality = "Layla",
                    engine = "XTTS-v2",
                    language = "ar",
                    tier = AudioTier.STUDIO_CLONE,
                    isCustom = true
                )
            ),
            activeVoiceId = "sarzex",
            sttModels = listOf(SttModelItem(id = "whisper-large-v3", name = "Whisper V3")),
            activeSttModel = "whisper-large-v3",
            ttsSpeed = 1.0f
        )

        var selectedVoice = "sarzex"
        composeRule.setContent {
            RonovaTheme(darkTheme = true) {
                VoiceAudioSettingsScreen(
                    serverState = RonovaServerState(
                        serverBaseUrl = "http://127.0.0.1:8080",
                        isConnected = false,
                        audioCatalog = catalog,
                        activeVoiceId = selectedVoice,
                        activeSttModel = "whisper-large-v3",
                        ttsSpeed = 1.0f
                    ),
                    playbackController = fakePlayback,
                    recorderController = fakeRecorder,
                    onSelectVoice = { selectedVoice = it },
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("active_voice_card").assertIsDisplayed()
        composeRule.onNodeWithText("Sarzex (Fast • Live)").assertIsDisplayed()
        composeRule.onNodeWithTag("record_custom_voice_button").assertIsDisplayed()

        composeRule.onNodeWithTag("voice_audio_list").performScrollToNode(hasTestTag("tts_voice_row_custom_layla"))
        composeRule.onNodeWithTag("tts_voice_row_custom_layla").performClick()
        assertEquals("custom_layla", selectedVoice)

        composeRule.onNodeWithTag("voice_audio_list").performScrollToNode(hasTestTag("tts_voice_preview_sarzex"))
        composeRule.onNodeWithTag("tts_voice_preview_sarzex").performClick()
        assertEquals("preview:sarzex", fakePlayback.state.value.activeKey)
    }

    @Test
    fun rolivaScreenAndChatTtsSpeakerButtonRenderAndRespondToInteractions() {
        val transport = FakeRoLiVaTransport()
        val hardware = FakeRoLiVaHardware()
        val manager = RoLiVaSessionManager(transport = transport, hardware = hardware, enableMicCapture = false)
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

        composeRule.setContent {
            RonovaTheme(darkTheme = true) {
                RoLiVaLiveScreen(
                    sessionManager = manager,
                    onExitFinished = {}
                )
            }
        }

        composeRule.onNodeWithTag("roliva_live_screen").assertIsDisplayed()
        composeRule.onNodeWithText("Ready... / جاهز للاستماع...").assertIsDisplayed()
        composeRule.onNodeWithTag("roliva_speaker_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("roliva_mute_button").performClick()
        assertTrue(manager.uiState.value.isMuted)
        composeRule.onNodeWithTag("roliva_vad_toggle_button").performClick()
        assertEquals(RoLiVaVadMode.PTT, manager.uiState.value.vadMode)
        composeRule.onNodeWithTag("roliva_ptt_hold_button").assertIsDisplayed()
    }

    @Test
    fun assistantMessageFooterDisplaysTtsSpeakerActionButton() {
        var spokenText: String? = null
        val assistantMsg = Message(
            id = "m_tts_1",
            conversationId = "c1",
            role = "assistant",
            content = "Hello from Ronova",
            generationStatus = MessageGenerationStatus.COMPLETED
        )

        composeRule.setContent {
            RonovaTheme(darkTheme = true) {
                ChatMessageItem(
                    message = assistantMsg,
                    ttsPlaybackState = AudioPlaybackState(),
                    onToggleSpeakMessage = { _, text -> spokenText = text }
                )
            }
        }

        composeRule.onNodeWithTag("tts_message_button_m_tts_1").assertIsDisplayed().performClick()
        assertEquals("Hello from Ronova", spokenText)
    }

    private class FakeRoLiVaTransport : RoLiVaSocketTransport {
        val sentTexts = mutableListOf<String>()
        var closed = false
        private var onOpenCb: (() -> Unit)? = null

        override fun connect(
            wsUrl: String,
            headers: Map<String, String>,
            onOpen: () -> Unit,
            onTextMessage: (String) -> Unit,
            onBinaryMessage: (ByteArray) -> Unit,
            onFailure: (String) -> Unit,
            onClosed: () -> Unit
        ) {
            onOpenCb = onOpen
        }

        fun triggerOpen() {
            onOpenCb?.invoke()
        }

        override fun sendText(text: String): Boolean {
            sentTexts.add(text)
            return true
        }

        override fun sendBinary(bytes: ByteArray): Boolean = true

        override fun closeImmediate() {
            closed = true
        }
    }

    private class FakeRoLiVaHardware : RoLiVaAudioHardware {
        var micStarted = false
        var micStopped = false
        var enqueuedChunks = 0
        var flushedCount = 0

        override fun startMicCapture(onPcmChunk: (ByteArray, Float) -> Unit) {
            micStarted = true
        }

        override fun stopMicCapture() {
            micStopped = true
        }

        override fun enqueueTtsPcm(pcmBytes: ByteArray, sampleRateHz: Int, onAmplitude: (Float) -> Unit) {
            enqueuedChunks++
            onAmplitude(0.6f)
        }

        override fun flushTtsPlayback() {
            flushedCount++
        }

        override fun release() {
            micStopped = true
        }
    }

    private class FakeTtsPlaybackController : TtsAudioPlaybackController {
        private val _state = MutableStateFlow(AudioPlaybackState())
        override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

        override fun setLoading(key: String) {
            _state.value = AudioPlaybackState(activeKey = key, isLoading = true)
        }

        override fun playAudioBytes(key: String, bytes: ByteArray, fileExtension: String) {
            _state.value = AudioPlaybackState(activeKey = key, isPlaying = true)
        }

        override fun playStreamUrl(key: String, url: String, username: String, pin: String) {
            _state.value = AudioPlaybackState(activeKey = key, isPlaying = true)
        }

        override fun setError(key: String, message: String) {
            _state.value = AudioPlaybackState(activeKey = key, errorMessage = message)
        }

        override fun stop() {
            _state.value = AudioPlaybackState()
        }

        override fun release() {
            stop()
        }
    }

    private class FakeVoiceRecorderController : VoiceRecorderController {
        private val _state = MutableStateFlow(VoiceCaptureState())
        override val state: StateFlow<VoiceCaptureState> = _state.asStateFlow()

        override fun startRecording(maxDurationSeconds: Float) {
            _state.value = VoiceCaptureState(isRecording = true, elapsedSeconds = 2.0f, amplitude = 0.4f)
        }

        override suspend fun stopRecording(): ByteArray? {
            val wav = AndroidVoiceRecorderController.encodePcm16ToWav(ByteArray(320))
            _state.value = VoiceCaptureState(isRecording = false, elapsedSeconds = 8.0f, recordedWavBytes = wav)
            return wav
        }

        override fun cancelRecording() {
            _state.value = VoiceCaptureState()
        }

        override fun clearRecordedAudio() {
            _state.value = VoiceCaptureState()
        }

        override fun release() {}
    }
}
