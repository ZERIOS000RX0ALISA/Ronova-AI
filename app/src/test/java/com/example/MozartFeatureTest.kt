package com.example

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import coil.ImageLoader
import com.example.data.model.AppSettings
import com.example.data.model.EndpointProfile
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.StudioImageCategory
import com.example.domain.mozart.MozartAudioController
import com.example.domain.mozart.MozartAudioHelper
import com.example.domain.mozart.MozartClient
import com.example.domain.mozart.MozartEngineStatus
import com.example.domain.mozart.MozartExecutionManager
import com.example.domain.mozart.MozartJobState
import com.example.domain.mozart.MozartJsonParser
import com.example.domain.mozart.MozartPlaybackState
import com.example.domain.mozart.MozartProgress
import com.example.domain.mozart.MozartProposal
import com.example.domain.mozart.MozartServerJobStatus
import com.example.domain.mozart.MozartTrackItem
import com.example.domain.mozart.MozartUrlHelper
import com.example.domain.mozart.extractAndStripMozartProposal
import com.example.domain.mozart.normalizeMozartStageLabel
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.mozart.MozartApprovalCard
import com.example.ui.mozart.MozartGenerationPlayerCard
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.studio.StudioScreen
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private class FakeMozartAudioController(
    initialState: MozartPlaybackState = MozartPlaybackState()
) : MozartAudioController {
    private val _playbackState = MutableStateFlow(initialState)
    override val playbackState: StateFlow<MozartPlaybackState> = _playbackState.asStateFlow()

    var lastToggledTrack: MozartTrackItem? = null
    var lastSeekTrackId: String? = null
    var lastSeekFraction: Float? = null

    override fun togglePlayPause(
        track: MozartTrackItem,
        serverBaseUrl: String,
        username: String,
        pin: String
    ) {
        lastToggledTrack = track
        val curr = _playbackState.value
        val nextPlaying = if (curr.activeTrackId == track.id) !curr.isPlaying else true
        _playbackState.value = curr.copy(
            activeTrackId = track.id,
            isPlaying = nextPlaying,
            isBuffering = false,
            durationMs = (track.durationSeconds.coerceAtLeast(1) * 1000L)
        )
    }

    override fun seekToFraction(trackId: String, fraction: Float) {
        lastSeekTrackId = trackId
        lastSeekFraction = fraction
        val curr = _playbackState.value
        val total = if (curr.durationMs > 0L) curr.durationMs else 60_000L
        _playbackState.value = curr.copy(
            activeTrackId = trackId,
            positionMs = (total * fraction.coerceIn(0f, 1f)).toLong(),
            durationMs = total
        )
    }

    override fun stop() {
        _playbackState.value = MozartPlaybackState()
    }

    override fun release() {
        _playbackState.value = MozartPlaybackState()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MozartFeatureTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun mozartJsonParser_extractsStripsProposalsStatusEngineAndTracks() {
        val rawContent = """
            Here is your ambient piano composition proposal:
            ```json
            {
              "mozart_proposal": {
                "proposal_id": "mz_prop_1",
                "model": "acestep-v1.5-xl-turbo",
                "prompt": "Warm felt piano and soft strings in the rain",
                "tags": "ambient, cinematic, lo-fi",
                "duration_seconds": 60,
                "bpm": 64,
                "instrumental": true
              }
            }
            ```
            Ready whenever you hit Execute.
        """.trimIndent()

        val extracted = extractAndStripMozartProposal(rawContent)
        assertNotNull(extracted)
        assertEquals("mz_prop_1", extracted!!.proposal.proposalId)
        assertEquals("acestep-v1.5-xl-turbo", extracted.proposal.model)
        assertEquals(60, extracted.proposal.durationSeconds)
        assertEquals(64, extracted.proposal.bpm)
        assertTrue(extracted.proposal.instrumental)
        assertEquals("60s • 64 BPM • Instrumental", extracted.proposal.metadataSummaryChip())
        assertFalse(extracted.cleanedDisplayText.contains("mozart_proposal"))
        assertTrue(extracted.cleanedDisplayText.contains("ambient piano composition proposal"))
        assertTrue(extracted.cleanedDisplayText.contains("Ready whenever you hit Execute."))

        val status = MozartJsonParser.parseJobStatus(
            """{"job_id":"job_99","status":"running","stage":"Diffusion pass","progress":0.62,"step":12,"total_steps":20}"""
        )
        assertNotNull(status)
        assertEquals(MozartServerJobStatus.RUNNING, status!!.status)
        assertEquals(62, status.percent)
        assertEquals("Synthesizing...", normalizeMozartStageLabel(status.stage))

        val engineStatus = MozartJsonParser.parseEngineStatus(
            """{"ready":true,"device":"cuda:0","models_dir":"/opt/ronova/models/mozart","active_model":"acestep-v1.5-xl-turbo"}"""
        )
        assertNotNull(engineStatus)
        assertTrue(engineStatus!!.isReady)
        assertEquals("cuda:0", engineStatus.device)
        assertEquals("/opt/ronova/models/mozart", engineStatus.modelsDir)

        val tracks = MozartJsonParser.parseTracksList(
            """{"tracks":[{"id":"trk_7","job_id":"job_7","prompt":"Midnight jazz","model":"acestep-v1.5-xl-turbo","duration_seconds":75,"bpm":88,"instrumental":false}]}"""
        )
        assertEquals(1, tracks.size)
        assertEquals("trk_7", tracks[0].id)
        assertEquals("http://127.0.0.1:8080/api/mozart/audio/job_7", MozartUrlHelper.resolveAudioUrl("http://127.0.0.1:8080/v1", tracks[0]))
    }

    @Test
    fun openAiCompatibleAdapter_parsesMozartProposalAndToolEvents() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("event: ronova_tool\n")
                        writeUtf8("data: {\"tool\":\"mozart_prepare\",\"state\":\"running\",\"summary\":\"Preparing music proposal\"}\n\n")
                        writeUtf8("event: mozart_proposal\n")
                        writeUtf8("data: {\"proposal_id\":\"mz_sse_1\",\"model\":\"acestep-v1.5-xl-turbo\",\"prompt\":\"Velvet synthwave drive\",\"duration\":90,\"bpm\":110,\"instrumental\":true}\n\n")
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"Proposal prepared.\"}}]}\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )
        server.start()

        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val profile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                selectedModel = "qwen3-35b"
            )
            val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)
            val chunks = adapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Compose synthwave")),
                    model = "qwen3-35b",
                    isRonovaServer = true
                )
            ).toList()

            val proposalChunk = chunks.firstOrNull { it.mozartProposal != null }?.mozartProposal
            assertNotNull(proposalChunk)
            assertEquals("mz_sse_1", proposalChunk!!.proposalId)
            assertEquals("acestep-v1.5-xl-turbo", proposalChunk.model)
            assertEquals(90, proposalChunk.durationSeconds)
            assertEquals(110, proposalChunk.bpm)
            assertTrue(chunks.any { it.toolEvent?.displayToolName() == "Mozart" })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mozartExecutionManager_pollsStatusFallbackAndCompletesWithoutError() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RonovaServerStore.getInstance(context)
        val server = MockWebServer()
        // 1. POST /api/mozart/execute returns synchronous JSON queued job_id (non-SSE fallback path)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"job_id":"job_poll_1","status":"queued","stage":"Composing"}""")
        )
        // 2. First GET /api/mozart/status/job_poll_1 -> running
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"job_id":"job_poll_1","status":"running","stage":"Synthesizing","progress":55}""")
        )
        // 3. Second GET /api/mozart/status/job_poll_1 -> completed
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """{"job_id":"job_poll_1","status":"completed","track":{"id":"trk_poll_1","job_id":"job_poll_1","audio_url":"/api/mozart/audio/job_poll_1","prompt":"Lofi rain","model":"acestep-v1.5-xl-turbo","duration_seconds":60,"bpm":64,"instrumental":true}}"""
                )
        )
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            store.saveServerBaseUrl(baseUrl)
            val manager = MozartExecutionManager(
                mozartClient = MozartClient(),
                dispatcher = Dispatchers.Unconfined
            )
            val proposal = MozartProposal(
                proposalId = "prop_poll_1",
                model = "acestep-v1.5-xl-turbo",
                prompt = "Lofi rain",
                durationSeconds = 60,
                bpm = 64,
                instrumental = true
            )

            manager.executeProposal(
                conversationId = "conv_m1",
                anchorMessageId = "msg_m1",
                proposal = proposal,
                serverStore = store
            )

            withTimeout(10_000L) {
                while (manager.persistedTracksByMessageId.value["msg_m1"] == null) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    delay(50L)
                }
            }

            val completedTrack = manager.persistedTracksByMessageId.value["msg_m1"]
            assertNotNull(completedTrack)
            assertEquals("trk_poll_1", completedTrack!!.id)
            assertTrue(completedTrack.audioUrl.endsWith("/api/mozart/audio/job_poll_1"))
            assertEquals(null, manager.activeJobsByMessageId.value["msg_m1"]?.errorMessage)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun mozartApprovalCard_rendersMusicBadgeMetadataAndDispatchesActions() {
        val proposal = MozartProposal(
            proposalId = "ui_prop_1",
            model = "acestep-v1.5-xl-turbo",
            prompt = "Calm rain piano melody",
            durationSeconds = 60,
            bpm = 64,
            instrumental = true
        )
        val executedRef = AtomicReference<MozartProposal?>(null)
        val tweakRef = AtomicReference<String?>(null)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                MozartApprovalCard(
                    proposal = proposal,
                    onExecute = { executedRef.set(it) },
                    onQuickTweak = { instruction, _ -> tweakRef.set(instruction) }
                )
            }
        }

        composeTestRule.onNodeWithTag("mozart_music_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("MUSIC").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mozart_model_chip").assertIsDisplayed()
        composeTestRule.onNodeWithText("acestep-v1.5-xl-turbo").assertIsDisplayed()
        composeTestRule.onNodeWithText("60s • 64 BPM • Instrumental").assertIsDisplayed()

        composeTestRule.onNodeWithTag("mozart_execute_button").performClick()
        assertNotNull(executedRef.get())

        composeTestRule.onNodeWithTag("mozart_inline_tweak_input").performTextInput("Make it warmer")
        composeTestRule.onNodeWithTag("mozart_inline_tweak_send").performClick()
        assertEquals("Make it warmer", tweakRef.get())
    }

    @Test
    fun mozartGenerationPlayerCard_maintainsFixed82DpHeightAndMorphsToPlayer() {
        val track = MozartTrackItem(
            id = "trk_ui_1",
            jobId = "job_ui_1",
            prompt = "Nocturne in crimson rain",
            model = "acestep-v1.5-xl-turbo",
            durationSeconds = 60,
            bpm = 64,
            instrumental = true
        )
        val controller = FakeMozartAudioController(
            MozartPlaybackState(
                activeTrackId = "trk_ui_1",
                isPlaying = false,
                positionMs = 18_000L,
                durationMs = 60_000L
            )
        )
        val downloaded = AtomicBoolean(false)
        val regenerated = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        val activeJobState = MutableStateFlow<MozartJobState?>(
            MozartJobState(
                jobId = "local_1",
                serverJobId = "job_ui_1",
                isRunning = true,
                progress = MozartProgress(stage = "Synthesizing...", percent = 48)
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                val jobState = activeJobState.collectAsState()
                val playback = controller.playbackState.collectAsState()
                MozartGenerationPlayerCard(
                    job = jobState.value,
                    persistedTrack = null,
                    playbackState = playback.value,
                    onTogglePlayPause = { controller.togglePlayPause(it, "http://127.0.0.1:8080") },
                    onSeekTrack = { id, frac -> controller.seekToFraction(id, frac) },
                    onDownloadTrack = { downloaded.set(true) },
                    onRegenerate = { regenerated.set(true) },
                    onCancelJob = { cancelled.set(true) }
                )
            }
        }

        // Generating state: 82dp height, stage label, Cancel button
        composeTestRule.onNodeWithTag("mozart_horizontal_frame").assertIsDisplayed().assertHeightIsEqualTo(82.dp)
        composeTestRule.onNodeWithText("Synthesizing...", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("mozart_cancel_button").performClick()
        assertTrue(cancelled.get())

        // Morph to completed inline player inside same 82dp container
        composeTestRule.runOnUiThread {
            activeJobState.value = MozartJobState(
                jobId = "local_1",
                serverJobId = "job_ui_1",
                isRunning = false,
                track = track
            )
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("mozart_horizontal_frame").assertIsDisplayed().assertHeightIsEqualTo(82.dp)
        composeTestRule.onNodeWithTag("mozart_player_time_trk_ui_1").assertTextContains("00:18 / 01:00")
        composeTestRule.onNodeWithTag("mozart_player_play_pause_trk_ui_1").performClick()
        assertEquals("trk_ui_1", controller.lastToggledTrack?.id)
        assertTrue(controller.playbackState.value.isPlaying)

        composeTestRule.onNodeWithTag("mozart_player_download_trk_ui_1").performClick()
        assertTrue(downloaded.get())
        composeTestRule.onNodeWithTag("mozart_player_regenerate_trk_ui_1").performClick()
        assertTrue(regenerated.get())
    }

    @Test
    fun settingsScreen_and_studioAudioCategory_renderMozartStatusAndTracks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RonovaServerStore.getInstance(context)
        val track = MozartTrackItem(
            id = "trk_lib_1",
            jobId = "job_lib_1",
            prompt = "Emerald horizon ambient",
            model = "acestep-v1.5-xl-turbo",
            durationSeconds = 45,
            bpm = 72,
            instrumental = true
        )
        store.saveMozartEngineStatus(
            MozartEngineStatus(
                isReady = true,
                device = "cuda:0",
                modelsDir = "/data/ronova/models/mozart",
                activeModel = "acestep-v1.5-xl-turbo"
            )
        )
        store.saveMozartLibraryTracks(listOf(track))

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = store.state.value.copy(isConnected = true),
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_mozart_engine_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_mozart_ready_badge").assertIsDisplayed()
        composeTestRule.onNodeWithText("Ready").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_mozart_device_text").assertTextContains("cuda:0")
        composeTestRule.onNodeWithTag("settings_mozart_models_dir_text").assertTextContains("/data/ronova/models/mozart")
    }

    @Test
    fun studioScreen_audioFilterListsTracksAndTogglesPlayback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = RonovaServerStore.getInstance(context)
        val track = MozartTrackItem(
            id = "trk_studio_1",
            jobId = "job_studio_1",
            prompt = "Crimson rain symphony",
            model = "acestep-v1.5-xl-turbo",
            durationSeconds = 60,
            bpm = 64,
            instrumental = true
        )
        store.saveMozartLibraryTracks(listOf(track))
        val fakeAudio = FakeMozartAudioController()
        val collamManager = CollamExecutionManager()
        val imageLoader = ImageLoader.Builder(context).build()

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                StudioScreen(
                    ronovaServerStore = store,
                    collamExecutionManager = collamManager,
                    imageLoader = imageLoader,
                    returnToConversationId = "conv_1",
                    titleOverride = "Library",
                    initialCategory = StudioImageCategory.AUDIO,
                    mozartAudioController = fakeAudio,
                    onEditQueuedForChat = {},
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("studio_audio_list").assertIsDisplayed()
        composeTestRule.onNodeWithTag("studio_audio_tile_trk_studio_1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("mozart_player_play_pause_trk_studio_1").performClick()
        assertEquals("trk_studio_1", fakeAudio.lastToggledTrack?.id)
        assertTrue(fakeAudio.playbackState.value.isPlaying)
    }

    @Test
    fun mozartExecutePayload_hasSingleModelKey_and_parsesDurationSecAndInstrumentalMarkers(): Unit = runBlocking {
        // 1. Verify duration_sec + [Instrumental] / "instrumental" / null / empty lyrics parsing
        val pDurationSec = MozartJsonParser.parseProposal(
            """{"mozart_proposal":{"proposal_id":"p_dur","model":"acestep-v1.5-xl-turbo","prompt":"Midnight rain","duration_sec":25,"bpm":64,"lyrics":"[Instrumental]"}}"""
        )
        assertNotNull(pDurationSec)
        assertEquals(25, pDurationSec!!.durationSeconds)
        assertTrue(pDurationSec.isEffectivelyInstrumental())
        assertEquals("25s • 64 BPM • Instrumental", pDurationSec.metadataSummaryChip())

        val pLowercaseInstrumental = MozartJsonParser.parseProposal(
            """{"mozart_proposal":{"proposal_id":"p_low","model":"acestep-v1.5-xl-turbo","prompt":"Lo-fi sunset","duration":40,"lyrics":"instrumental","instrumental":false}}"""
        )
        assertNotNull(pLowercaseInstrumental)
        assertEquals(40, pLowercaseInstrumental!!.durationSeconds)
        assertEquals("40s • Instrumental", pLowercaseInstrumental.metadataSummaryChip())

        val pNullLyrics = MozartJsonParser.parseProposal(
            """{"mozart_proposal":{"proposal_id":"p_null","model":"acestep-v1.5-xl-turbo","prompt":"Strings","lyrics":null,"instrumental":false}}"""
        )
        assertNotNull(pNullLyrics)
        assertEquals(60, pNullLyrics!!.durationSeconds)
        assertEquals("60s • Instrumental", pNullLyrics.metadataSummaryChip())

        val pVocals = MozartJsonParser.parseProposal(
            """{"mozart_proposal":{"proposal_id":"p_voc","model":"acestep-v1.5-xl-turbo","prompt":"Pop ballad","duration_sec":30,"bpm":92,"lyrics":"[Verse]\nShadows fade at dawn","instrumental":false}}"""
        )
        assertNotNull(pVocals)
        assertEquals("30s • 92 BPM • Vocals", pVocals!!.metadataSummaryChip())

        // 2. Verify POST /api/mozart/execute JSON payload has unique keys and "model" appears exactly once
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"job_id":"j_single_model","status":"completed","track":{"id":"t_single","job_id":"j_single_model","audio_url":"/api/mozart/audio/j_single_model"}}""")
        )
        server.start()
        try {
            val client = MozartClient()
            val baseUrl = server.url("").toString().trimEnd('/')
            client.streamExecute(
                baseUrl = baseUrl,
                proposal = pDurationSec,
                chatId = "conv_unique_model",
                selectedModelOverride = "acestep-v1.5-xl-turbo"
            ).toList()

            val recorded = server.takeRequest()
            val rawJson = recorded.body.readUtf8()
            val modelOccurrences = Regex(""""model"\s*:""").findAll(rawJson).count()
            assertEquals("Expected single \"model\" key in execute payload: $rawJson", 1, modelOccurrences)
            val jsonObj = org.json.JSONObject(rawJson)
            assertEquals("acestep-v1.5-xl-turbo", jsonObj.getString("model"))
            assertEquals(25, jsonObj.getInt("duration_sec"))
            assertEquals(true, jsonObj.getBoolean("instrumental"))
            assertFalse(jsonObj.has("lyrics"))
        } finally {
            server.shutdown()
        }

        // 3. Verify UI chip displays "25s • 64 BPM • Instrumental"
        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                MozartApprovalCard(
                    proposal = pDurationSec,
                    onExecute = {},
                    onQuickTweak = { _, _ -> }
                )
            }
        }
        composeTestRule.onNodeWithText("25s • 64 BPM • Instrumental").assertIsDisplayed()
        Unit
    }

    @Test
    fun mozartAudioHelper_savesToMediaStoreAudioUri_withMusicRelativePathAndResolvedMimeTypes(): Unit = runBlocking {
        assertEquals("audio/mpeg", MozartAudioHelper.resolveAudioMimeType("track.mp3"))
        assertEquals("audio/wav", MozartAudioHelper.resolveAudioMimeType("track.wav"))
        assertEquals("audio/flac", MozartAudioHelper.resolveAudioMimeType("track.flac"))
        assertEquals("audio/mpeg", MozartAudioHelper.resolveAudioMimeType("track.mp3", fallbackMimeType = "audio/wav"))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempOutFile = java.io.File(context.cacheDir, "mediastore_capture_${System.nanoTime()}.bin")
        var insertedUri: Uri? = null
        var insertedValues: ContentValues? = null
        val updatedValues = mutableListOf<ContentValues>()

        val fakeMediaProvider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor? = null
            override fun getType(uri: Uri): String? = "audio/mpeg"
            override fun insert(uri: Uri, values: ContentValues?): Uri {
                insertedUri = uri
                insertedValues = values?.let { ContentValues(it) }
                return Uri.withAppendedPath(uri, "42")
            }
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 1
            override fun update(
                uri: Uri,
                values: ContentValues?,
                selection: String?,
                selectionArgs: Array<out String>?
            ): Int {
                values?.let { updatedValues.add(ContentValues(it)) }
                return 1
            }
            override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
                tempOutFile.createNewFile()
                return ParcelFileDescriptor.open(tempOutFile, ParcelFileDescriptor.MODE_READ_WRITE)
            }
        }
        val providerInfo = android.content.pm.ProviderInfo().apply {
            authority = MediaStore.AUTHORITY
        }
        fakeMediaProvider.attachInfo(context, providerInfo)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, fakeMediaProvider)

        val payload = byteArrayOf(0x49, 0x44, 0x33, 0x04, 0x11, 0x22)
        val result = MozartAudioHelper.saveAudioToDownloads(
            context = context,
            bytes = payload,
            fileName = "mozart_crimson_song.mp3",
            mimeType = "audio/wav"
        )
        assertTrue("Expected save success, got: $result", result.isSuccess)
        assertEquals(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, insertedUri)
        assertNotNull(insertedValues)
        assertEquals("mozart_crimson_song.mp3", insertedValues!!.getAsString(MediaStore.Audio.Media.DISPLAY_NAME))
        assertEquals("audio/mpeg", insertedValues!!.getAsString(MediaStore.Audio.Media.MIME_TYPE))
        assertEquals("${Environment.DIRECTORY_MUSIC}/Ronova Mozart", insertedValues!!.getAsString(MediaStore.Audio.Media.RELATIVE_PATH))
        assertEquals(1, insertedValues!!.getAsInteger(MediaStore.Audio.Media.IS_PENDING))
        assertTrue(updatedValues.any { it.getAsInteger(MediaStore.Audio.Media.IS_PENDING) == 0 })
        assertTrue(tempOutFile.readBytes().contentEquals(payload))
        tempOutFile.delete()
        Unit
    }
}
