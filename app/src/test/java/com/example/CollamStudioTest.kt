package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import android.os.Looper
import coil.ImageLoader
import coil.request.CachePolicy
import coil.request.ErrorResult
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.data.model.Attachment
import com.example.data.model.EndpointProfile
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.collam.CollamClient
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.CollamImageHelper
import com.example.domain.collam.CollamJobState
import com.example.domain.collam.CollamJsonParser
import com.example.domain.collam.CollamMode
import com.example.domain.collam.CollamProgress
import com.example.domain.collam.CollamProposal
import com.example.domain.collam.CollamServerJobStatus
import com.example.domain.collam.CollamStreamEvent
import com.example.domain.collam.CollamUrlHelper
import com.example.domain.collam.StudioImageCategory
import com.example.domain.collam.StudioImageItem
import com.example.domain.collam.extractAndStripCollamProposal
import com.example.domain.collam.extractCollamProposal
import com.example.domain.collam.formatCollamProgressBadge
import com.example.domain.collam.mergeMonotonicProgress
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.collam.CollamApprovalCard
import com.example.ui.collam.CollamGenerationCard
import com.example.ui.collam.CollamLiveDottedGridCard
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CollamStudioTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun collamJsonParser_parsesProposalProgressUploadAndStudioItems() {
        val upload = CollamJsonParser.parseUploadResult(
            """{"ref_id":"img_01","url":"/api/collam/uploads/img_01","width":1024,"height":1024}"""
        )
        assertNotNull(upload)
        assertEquals("img_01", upload!!.refId)
        assertEquals(1024, upload.width)

        val proposal = CollamJsonParser.parseProposal(
            """
            {
              "proposal_id": "prop_42",
              "mode": "i2i",
              "model": "illustrious-xl",
              "loras": ["crimson_ink_v2", "cinematic_lighting"],
              "prompt": "cyberpunk ronin under rain, crimson rim light",
              "negative_prompt": "blurry, watermark",
              "strength": 0.72,
              "ref_id": "img_01",
              "steps": 28,
              "cfg_scale": 6.5,
              "seed": 991234
            }
            """.trimIndent()
        )
        assertNotNull(proposal)
        assertEquals("prop_42", proposal!!.proposalId)
        assertEquals(CollamMode.I2I, proposal.mode)
        assertEquals("illustrious-xl", proposal.model)
        assertEquals(listOf("crimson_ink_v2", "cinematic_lighting"), proposal.loras)
        assertEquals(0.72f, proposal.strength, 0.001f)
        assertEquals("img_01", proposal.refImageId)
        assertEquals(991234L, proposal.seed)

        val fractionalProgress = CollamJsonParser.parseProgress(
            """{"stage":"Loading model...","progress":0.45,"job_index":1,"job_total":2}"""
        )
        assertNotNull(fractionalProgress)
        assertEquals("Loading model...", fractionalProgress!!.stage)
        assertEquals(45, fractionalProgress.percent)
        assertEquals(1, fractionalProgress.jobIndex)
        assertEquals(2, fractionalProgress.jobTotal)

        val stepProgress = CollamJsonParser.parseProgress(
            """{"stage":"Generating...","step":14,"total_steps":28}"""
        )
        assertNotNull(stepProgress)
        assertEquals(50, stepProgress!!.percent)

        val studioList = CollamJsonParser.parseStudioImagesList(
            """
            {
              "images": [
                {
                  "id": "st_1",
                  "image_url": "/api/studio/images/st_1",
                  "type": "generated",
                  "mode": "I2I",
                  "prompt": "samurai neon",
                  "model": "illustrious-xl",
                  "ref_id": "img_01",
                  "width": 1024,
                  "height": 1024
                },
                {
                  "id": "st_2",
                  "image_url": "/api/studio/images/st_2",
                  "type": "upscaled",
                  "scale": "4x AnimeSharp",
                  "source_image_id": "st_1",
                  "width": 4096,
                  "height": 4096
                }
              ]
            }
            """.trimIndent()
        )
        assertEquals(2, studioList.size)
        assertTrue(studioList[0].isI2I)
        assertFalse(studioList[0].isUpscaled)
        assertTrue(studioList[1].isUpscaled)
        assertEquals("4096 × 4096", studioList[1].formattedDimensions())
        assertEquals(
            "http://192.168.1.10:1234/api/studio/images/st_1",
            CollamUrlHelper.resolveStudioImageUrl("http://192.168.1.10:1234/v1", studioList[0])
        )
    }

    @Test
    fun openAiCompatibleAdapter_parsesCollamProposalEventAndAttachesRefIdsOnlyForRonovaServer() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("data: {\"choices\":[{\"delta\":{\"content\":\"إليك مقترح التوليد جاهز للتنفيذ:\"}}]}\n\n")
                        writeUtf8("event: collam_proposal\n")
                        writeUtf8(
                            "data: {\"proposal_id\":\"p_9\",\"mode\":\"i2i\",\"model\":\"flux-dev\",\"prompt\":\"crimson knight portrait\",\"negative_prompt\":\"lowres\",\"strength\":0.55,\"ref_id\":\"img_01\"}\n\n"
                        )
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Cloud response\"}}]}\n\ndata: [DONE]\n\n")
        )
        server.start()

        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val ronovaProfile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                selectedModel = "qwen3-35b"
            )
            val ronovaAdapter = OpenAICompatibleAdapter(ronovaProfile, isRonovaServer = true)
            val imgAttachment = Attachment(
                name = "ref.png",
                mimeType = "image/png",
                base64Data = "AQID",
                isImage = true,
                serverRefId = "img_01"
            )

            val chunks = ronovaAdapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Edit this", listOf(imgAttachment))),
                    model = "qwen3-35b",
                    attachments = listOf(imgAttachment),
                    isRonovaServer = true,
                    ronovaCollamRefIds = listOf("img_01")
                )
            ).toList()

            val ronovaReqJson = JSONObject(server.takeRequest().body.readUtf8())
            assertTrue(ronovaReqJson.has("ronova_ref_ids"))
            assertEquals("img_01", ronovaReqJson.getJSONArray("ronova_ref_ids").getString(0))
            val msgContent = ronovaReqJson.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
            assertEquals("img_01", msgContent.getJSONObject(0).getString("ref_id"))

            val proposalChunk = chunks.firstOrNull { it.collamProposal != null }?.collamProposal
            assertNotNull(proposalChunk)
            assertEquals("p_9", proposalChunk!!.proposalId)
            assertEquals(CollamMode.I2I, proposalChunk.mode)
            assertEquals("flux-dev", proposalChunk.model)
            assertEquals("img_01", proposalChunk.refImageId)

            // Non-Ronova cloud endpoint must NEVER receive ronova_ref_ids or ref_id fields
            val cloudProfile = EndpointProfile(
                id = "cloud_openai",
                name = "OpenAI",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                apiKey = "sk-test",
                selectedModel = "gpt-4o"
            )
            val cloudAdapter = OpenAICompatibleAdapter(cloudProfile, isRonovaServer = false)
            cloudAdapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Describe", listOf(imgAttachment))),
                    model = "gpt-4o",
                    attachments = listOf(imgAttachment),
                    isRonovaServer = false,
                    ronovaCollamRefIds = listOf("img_01")
                )
            ).toList()

            val cloudReqBody = server.takeRequest().body.readUtf8()
            val cloudReqJson = JSONObject(cloudReqBody)
            assertFalse(cloudReqJson.has("ronova_ref_ids"))
            assertFalse(cloudBodyContainsRefId(cloudReqJson))
        } finally {
            server.shutdown()
        }
    }

    private fun cloudBodyContainsRefId(root: JSONObject): Boolean {
        val msgs = root.optJSONArray("messages") ?: return false
        for (i in 0 until msgs.length()) {
            val content = msgs.getJSONObject(i).optJSONArray("content") ?: continue
            for (j in 0 until content.length()) {
                if (content.getJSONObject(j).has("ref_id")) return true
            }
        }
        return false
    }

    @Test
    fun collamClient_handlesUploadExecuteUpscaleAndStudioEndpoints() = runBlocking {
        val server = MockWebServer()
        // 1. Upload
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"ref_id":"img_07","url":"/api/collam/uploads/img_07"}""")
        )
        // 2. Execute SSE
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"stage\":\"Freeing RAM...\",\"percent\":10}\n\n" +
                        ": keep-alive\n\n" +
                        "event: collam_progress\n" +
                        "data: {\"stage\":\"Generating...\",\"percent\":68}\n\n" +
                        "event: collam_result\n" +
                        "data: {\"id\":\"st_77\",\"image_url\":\"/api/studio/images/st_77\",\"type\":\"generated\",\"mode\":\"T2I\",\"model\":\"flux-dev\",\"prompt\":\"crimson moon\"}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        // 3. Upscale SSE
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"stage\":\"Upscaling 4x AnimeSharp...\",\"percent\":55}\n\n" +
                        "event: collam_result\n" +
                        "data: {\"id\":\"st_78\",\"image_url\":\"/api/studio/images/st_78\",\"type\":\"upscaled\",\"scale\":\"4x AnimeSharp\",\"source_image_id\":\"st_77\"}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        // 4. GET /api/studio/images?type=upscaled
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"images":[{"id":"st_78","image_url":"/api/studio/images/st_78","type":"upscaled","scale":"4x AnimeSharp"}]}""")
        )
        // 5. DELETE /api/studio/images/st_78
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"deleted":true}"""))
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val client = CollamClient()

            val upload = client.uploadImage(
                baseUrl = baseUrl,
                bytes = byteArrayOf(1, 2, 3),
                fileName = "ref.png",
                mimeType = "image/png",
                username = "Akira",
                pin = "4242"
            ).getOrThrow()
            assertEquals("img_07", upload.refId)
            val uploadReq = server.takeRequest()
            assertEquals("/api/collam/upload", uploadReq.path)
            assertEquals("Akira", uploadReq.getHeader("X-Ronova-User"))
            assertEquals("4242", uploadReq.getHeader("X-Ronova-Pin"))

            val execEvents = client.streamExecute(
                baseUrl = baseUrl,
                proposal = CollamProposal(
                    proposalId = "prop_1",
                    mode = CollamMode.T2I,
                    model = "flux-dev",
                    prompt = "crimson moon"
                ),
                username = "Akira",
                pin = "4242"
            ).toList()
            val execReq = server.takeRequest()
            assertEquals("/api/collam/execute", execReq.path)
            assertTrue(execEvents.any { it is CollamStreamEvent.Heartbeat })
            assertEquals(
                listOf(10, 68),
                execEvents.filterIsInstance<CollamStreamEvent.Progress>().map { it.progress.percent }
            )
            val execResult = execEvents.filterIsInstance<CollamStreamEvent.Result>().single().image
            assertEquals("st_77", execResult.id)
            assertEquals("$baseUrl/api/studio/images/st_77", execResult.imageUrl)

            val upscaleEvents = client.streamUpscale(
                baseUrl = baseUrl,
                imageId = "st_77",
                scale = "4x AnimeSharp",
                targetSize = 2048
            ).toList()
            val upscaleReq = server.takeRequest()
            assertEquals("/api/collam/upscale", upscaleReq.path)
            assertEquals(2048, JSONObject(upscaleReq.body.readUtf8()).getInt("target_size"))
            val upscaleResult = upscaleEvents.filterIsInstance<CollamStreamEvent.Result>().single().image
            assertEquals("st_78", upscaleResult.id)
            assertTrue(upscaleResult.isUpscaled)
            assertEquals("$baseUrl/api/studio/images/st_78", upscaleResult.imageUrl)

            val fetched = client.fetchStudioImages(baseUrl, StudioImageCategory.UPSCALED).getOrThrow()
            val fetchReq = server.takeRequest()
            assertEquals("/api/studio/images?type=upscaled", fetchReq.path)
            assertEquals(1, fetched.size)
            assertEquals("st_78", fetched[0].id)
            assertEquals("$baseUrl/api/studio/images/st_78", fetched[0].imageUrl)

            val deleteRes = client.deleteStudioImage(baseUrl, "st_78")
            val delReq = server.takeRequest()
            assertEquals("DELETE", delReq.method)
            assertEquals("/api/studio/images/st_78", delReq.path)
            assertTrue(deleteRes.isSuccess)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun ronovaServerStore_persistsProposalsAndResultsAcrossReload() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_store_test_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val store = RonovaServerStore(prefs)
        val proposal = CollamProposal(
            proposalId = "p_store",
            mode = CollamMode.I2I,
            model = "sdxl-lightning",
            loras = listOf("detailer"),
            prompt = "obsidian throne",
            strength = 0.61f,
            refImageId = "img_02"
        )
        val item = StudioImageItem(
            id = "st_keep",
            imageUrl = "/api/studio/images/st_keep",
            mode = "I2I",
            prompt = "obsidian throne",
            model = "sdxl-lightning",
            refImageId = "img_02"
        )
        store.saveMessageCollamProposal("msg-1", proposal)
        store.appendMessageCollamResults("msg-1", listOf(item))

        val reloaded = RonovaServerStore(prefs)
        val restoredProposal = reloaded.state.value.collamProposalForMessage("msg-1")
        assertNotNull(restoredProposal)
        assertEquals("sdxl-lightning", restoredProposal!!.model)
        assertEquals(0.61f, restoredProposal.strength, 0.001f)
        assertEquals(1, reloaded.state.value.collamResultsForMessage("msg-1").size)

        reloaded.removeCollamResultEverywhere("st_keep")
        assertTrue(reloaded.state.value.collamResultsForMessage("msg-1").isEmpty())
    }

    @Test
    fun collamApprovalCard_rendersI2ISliderAndTriggersExecuteAndSequentialCount() {
        var executedCount = 0
        var lastCountArg = 0
        var tweakedText = ""

        val proposal = CollamProposal(
            proposalId = "ui_prop_1",
            mode = CollamMode.I2I,
            model = "illustrious-xl",
            loras = listOf("ronova_crimson"),
            prompt = "crimson skyline at dusk",
            strength = 0.65f,
            refImageId = "img_01"
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                CollamApprovalCard(
                    proposal = proposal,
                    onExecute = { _, count ->
                        executedCount++
                        lastCountArg = count
                    },
                    onQuickTweak = { instruction, _ ->
                        tweakedText = instruction
                    }
                )
            }
        }

        composeTestRule.onNodeWithText("I2I").assertIsDisplayed()
        composeTestRule.onNodeWithText("illustrious-xl").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collam_proposal_strength_slider").assertIsDisplayed()
        composeTestRule.onNodeWithTag("collam_execute_button").performClick()
        assertEquals(1, executedCount)
        assertEquals(1, lastCountArg)

        composeTestRule.onNodeWithTag("collam_chip_generate_two").performClick()
        assertEquals(2, executedCount)
        assertEquals(2, lastCountArg)

        composeTestRule.onNodeWithTag("collam_chip_style_edit").performClick()
        assertTrue(tweakedText.isNotBlank())
    }

    @Test
    fun extractCollamProposal_parsesWrappedFencedBlockWithSafeDefaultsAndStripsRawJson() {
        val assistantMarkdown = """
            إليك مقترح التوليد جاهز للتنفيذ:

            ```json
            {
              "collam_proposal": {
                "mode": "t2i",
                "model_id": "model_1",
                "prompt": "crimson eclipse over obsidian citadel",
                "negative_prompt": "lowres, blurry",
                "cfg": 6.5,
                "unknown_extra_key": "ignored_safely"
              }
            }
            ```

            اضغط تنفيذ لبدء التوليد.
        """.trimIndent()

        val extracted = extractAndStripCollamProposal(assistantMarkdown)
        assertNotNull(extracted)
        val proposal = extracted!!.proposal
        assertEquals(CollamMode.T2I, proposal.mode)
        assertEquals("model_1", proposal.model)
        assertEquals("model_1", proposal.modelId)
        assertEquals("crimson eclipse over obsidian citadel", proposal.prompt)
        assertEquals("lowres, blurry", proposal.negativePrompt)
        assertEquals(6.5f, proposal.cfgScale!!, 0.001f)
        // Safe defaults
        assertTrue(proposal.loras.isEmpty())
        assertEquals(0.55f, proposal.strength, 0.001f)
        assertEquals(576, proposal.width)
        assertEquals(768, proposal.height)
        assertEquals(20, proposal.steps)
        assertEquals("euler_a", proposal.sampling)
        assertEquals("collam_output.png", proposal.filename)

        // Direct extractCollamProposal helper returns the same parsed proposal
        val direct = extractCollamProposal(assistantMarkdown)
        assertNotNull(direct)
        assertEquals("model_1", direct!!.modelId)

        // Raw JSON fence is cleanly stripped while surrounding Arabic prose remains intact
        assertFalse(extracted.cleanedDisplayText.contains("collam_proposal"))
        assertFalse(extracted.cleanedDisplayText.contains("model_1"))
        assertFalse(extracted.cleanedDisplayText.contains("```"))
        assertTrue(extracted.cleanedDisplayText.contains("إليك مقترح التوليد جاهز للتنفيذ:"))
        assertTrue(extracted.cleanedDisplayText.contains("اضغط تنفيذ لبدء التوليد."))

        // Also test standalone fenced block (results in empty display text) & raw inline JSON with init_img_id
        val standaloneFenced = """
            ```json
            {"collam_proposal":{"mode":"i2i","model_id":"model_2","init_img_id":"img_09","prompt":"neon cyber armor"}}
            ```
        """.trimIndent()
        val standalone = extractAndStripCollamProposal(standaloneFenced)
        assertNotNull(standalone)
        assertEquals(CollamMode.I2I, standalone!!.proposal.mode)
        assertEquals("img_09", standalone.proposal.refImageId)
        assertEquals("", standalone.cleanedDisplayText)
    }

    @Test
    fun sseParserAndExecutePayload_acceptWrappedProposalAndPostFullExecuteSchema() = runBlocking {
        val server = MockWebServer()
        // 1. Wrapped event: collam_proposal via OpenAICompatibleAdapter
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("event: collam_proposal\n")
                        writeUtf8(
                            "data: {\"collam_proposal\":{\"mode\":\"t2i\",\"model_id\":\"model_1\",\"prompt\":\"obsidian phoenix\",\"cfg\":7.5}}\n\n"
                        )
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )
        // 2. Execute SSE response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"stage\":\"Sampling...\",\"percent\":50}\n\n" +
                        "event: collam_result\n" +
                        "data: {\"id\":\"st_99\",\"image_url\":\"/api/studio/images/st_99\",\"type\":\"generated\",\"mode\":\"T2I\",\"model\":\"model_1\",\"prompt\":\"obsidian phoenix\"}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val baseUrl = server.url("/v1").toString().trimEnd('/')
            val ronovaProfile = EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = baseUrl,
                selectedModel = "qwen3-35b"
            )
            val adapter = OpenAICompatibleAdapter(ronovaProfile, isRonovaServer = true)
            val chunks = adapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Generate phoenix")),
                    model = "qwen3-35b",
                    isRonovaServer = true
                )
            ).toList()
            server.takeRequest()

            val parsedProposal = chunks.firstOrNull { it.collamProposal != null }?.collamProposal
            assertNotNull(parsedProposal)
            assertEquals("model_1", parsedProposal!!.modelId)
            assertEquals(576, parsedProposal.width)
            assertEquals(768, parsedProposal.height)
            assertEquals(20, parsedProposal.steps)
            assertEquals("euler_a", parsedProposal.sampling)

            val client = CollamClient()
            val execEvents = client.streamExecute(
                baseUrl = server.url("").toString().trimEnd('/'),
                proposal = parsedProposal.copy(refImageId = "img_09", mode = CollamMode.I2I)
            ).toList()

            val execReq = server.takeRequest()
            val execBody = JSONObject(execReq.body.readUtf8())
            assertEquals("i2i", execBody.getString("mode"))
            assertEquals("model_1", execBody.getString("model_id"))
            assertEquals("obsidian phoenix", execBody.getString("prompt"))
            assertEquals("img_09", execBody.getString("init_img_id"))
            assertEquals(576, execBody.getInt("width"))
            assertEquals(768, execBody.getInt("height"))
            assertEquals(20, execBody.getInt("steps"))
            assertEquals(7.5, execBody.getDouble("cfg"), 0.01)
            assertEquals("euler_a", execBody.getString("sampling"))
            assertEquals("collam_output.png", execBody.getString("filename"))
            assertTrue(execEvents.any { it is CollamStreamEvent.Progress && it.progress.percent == 50 })
            assertEquals("st_99", execEvents.filterIsInstance<CollamStreamEvent.Result>().single().image.id)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun collamUrlHelper_returnsEmptyWhenServerBaseUrlBlankForRelativePaths() {
        assertEquals("", CollamUrlHelper.resolveImageUrl("", "/api/studio/images/st_10"))
        assertEquals("", CollamUrlHelper.resolveImageUrl("   ", "st_10"))
        assertEquals(
            "http://192.168.1.50:1234/api/studio/images/st_10",
            CollamUrlHelper.resolveImageUrl("http://192.168.1.50:1234/v1/", "/api/studio/images/st_10")
        )
        assertEquals(
            "http://10.0.2.2:1234/api/studio/images/st_10",
            CollamUrlHelper.resolveImageUrl("10.0.2.2:1234", "/api/studio/images/st_10")
        )
    }

    @Test
    fun collamJsonParser_parsesExplicitStepAndStageFallbackCounters() {
        val explicit = CollamJsonParser.parseProgress(
            """{"stage":"Sampling...","step":5,"total_steps":20,"percent":25}"""
        )
        assertNotNull(explicit)
        assertEquals(5, explicit!!.step)
        assertEquals(20, explicit.totalSteps)
        assertEquals(25, explicit.percent)

        val fallbackFromStage = CollamJsonParser.parseProgress(
            """{"stage":"Sampling (12/20)...","percent":60}"""
        )
        assertNotNull(fallbackFromStage)
        assertEquals(12, fallbackFromStage!!.step)
        assertEquals(20, fallbackFromStage.totalSteps)
        assertEquals(60, fallbackFromStage.percent)

        val vaeStage = CollamJsonParser.parseProgress(
            """{"stage":"Decoding image (VAE)...","percent":0}"""
        )
        assertNotNull(vaeStage)
        assertNull(vaeStage!!.step)
        assertNull(vaeStage.totalSteps)
    }

    @Test
    fun mergeMonotonicProgress_neverDropsPercentAndClearsStepsOnNonSamplingOrNextJob() {
        val sampling = CollamProgress(
            stage = "Sampling...",
            percent = 60,
            step = 12,
            totalSteps = 20,
            jobIndex = 1,
            jobTotal = 2
        )
        val vaeZeroPercent = CollamProgress(
            stage = "Decoding image (VAE)...",
            percent = 0,
            jobIndex = 1,
            jobTotal = 2
        )
        val mergedSameJob = mergeMonotonicProgress(sampling, vaeZeroPercent)
        assertEquals(60, mergedSameJob.percent)
        assertEquals("Decoding image (VAE)...", mergedSameJob.stage)
        assertEquals(1, mergedSameJob.jobIndex)
        assertNull(mergedSameJob.step)
        assertNull(mergedSameJob.totalSteps)

        val nextJobStart = CollamProgress(stage = "Preparing...", percent = 5, jobIndex = 2, jobTotal = 2)
        val mergedNextJob = mergeMonotonicProgress(sampling, nextJobStart)
        assertEquals(5, mergedNextJob.percent)
        assertEquals(2, mergedNextJob.jobIndex)
        assertNull(mergedNextJob.step)
        assertNull(mergedNextJob.totalSteps)
    }

    @Test
    fun collamLiveGridAndResultCard_renderStepCounterCleanStageAndEnglishActionLabels() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loader = ImageLoader(context)
        val unresolvableI2IItem = StudioImageItem(
            id = "broken_1",
            imageUrl = "/api/studio/images/broken_1",
            mode = "I2I",
            refImageId = "img_01",
            prompt = "obsidian fortress"
        )
        var currentProgress by mutableStateOf(
            CollamProgress(
                stage = "Sampling (5/20)...",
                percent = 25,
                step = 5,
                totalSteps = 20,
                jobIndex = 1,
                jobTotal = 2
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                ) {
                    CollamLiveDottedGridCard(
                        stageLabel = currentProgress.stage,
                        percent = currentProgress.percent,
                        step = currentProgress.step,
                        totalSteps = currentProgress.totalSteps,
                        jobIndex = currentProgress.jobIndex,
                        jobTotal = currentProgress.jobTotal,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                    )
                    CollamGenerationCard(
                        job = null,
                        persistedResults = listOf(unresolvableI2IItem),
                        serverBaseUrl = "",
                        imageLoader = loader,
                        onOpenViewer = {},
                        onEditResult = {},
                        onCompareWithOriginal = {}
                    )
                }
            }
        }

        // Top-left stage pill shows clean stage without duplicate (5/20), bottom-right shows 5/20 instead of 25%
        composeTestRule.onNodeWithText("Sampling...").assertIsDisplayed()
        composeTestRule.onNodeWithText("5/20").assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("25%").fetchSemanticsNodes().isEmpty())

        // Non-sampling stage with 0% renders compact VAE status badge
        currentProgress = CollamProgress(
            stage = "Decoding image (VAE)...",
            percent = 0,
            step = null,
            totalSteps = null,
            jobIndex = 1,
            jobTotal = 2
        )
        composeTestRule.onNodeWithText("Decoding image (VAE)...").assertIsDisplayed()
        composeTestRule.onNodeWithText("VAE").assertIsDisplayed()

        // Non-sampling stage with percent renders percentage badge
        currentProgress = CollamProgress(
            stage = "Freeing RAM...",
            percent = 10,
            jobIndex = 1,
            jobTotal = 2
        )
        composeTestRule.onNodeWithText("Freeing RAM...").assertIsDisplayed()
        composeTestRule.onNodeWithText("10%").assertIsDisplayed()

        // English result action pills & Reload error button
        composeTestRule.onNodeWithText("Edit Result").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Compare with Original").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("collam_image_error_state", useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Failed to load image").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Reload").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("collam_image_retry_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
    }

    @Test
    fun collamExecutionManager_autoReattachesOnStreamDropWithoutResettingProgress() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_reattach_drop_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val server = MockWebServer()
        // 1. Initial POST /api/collam/execute emits job_id + 40% (8/20) then drops connection abruptly
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"job_id\":\"job_42\",\"stage\":\"Sampling...\",\"step\":8,\"total_steps\":20,\"percent\":40}\n\n"
                )
                .setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST)
        )
        // 2. GET /api/collam/active reports the job is still running at 45% (9/20)
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"status":"running","job_id":"job_42","stage":"Sampling...","step":9,"total_steps":20,"percent":45}"""
                )
        )
        // 3. Reattached GET /api/collam/jobs/job_42/stream finishes generation
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"job_id\":\"job_42\",\"stage\":\"Sampling...\",\"step\":20,\"total_steps\":20,\"percent\":100}\n\n" +
                        "event: collam_result\n" +
                        "data: {\"id\":\"st_reattached\",\"image_url\":\"/api/studio/images/st_reattached\",\"type\":\"generated\",\"mode\":\"T2I\",\"model\":\"flux-dev\",\"prompt\":\"obsidian storm\"}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = RonovaServerStore(prefs).apply {
                saveServerBaseUrl(baseUrl)
            }
            val observedPercents = mutableListOf<Int>()
            val manager = CollamExecutionManager(dispatcher = Dispatchers.IO)

            manager.executeProposal(
                conversationId = "chat_1",
                anchorMessageId = "msg_anchor_1",
                proposal = CollamProposal(
                    proposalId = "prop_drop",
                    mode = CollamMode.T2I,
                    model = "flux-dev",
                    prompt = "obsidian storm"
                ),
                serverStore = store
            )

            withTimeout(10_000L) {
                while (true) {
                    val job = manager.activeJobsByMessageId.value["msg_anchor_1"]
                    if (job != null && job.progress.percent > 0) {
                        observedPercents.add(job.progress.percent)
                    }
                    if (job != null && !job.isRunning && job.results.isNotEmpty()) {
                        break
                    }
                    delay(20L)
                }
            }

            val finalJob = manager.activeJobsByMessageId.value["msg_anchor_1"]
            assertNotNull(finalJob)
            assertFalse(finalJob!!.isRunning)
            assertNull(finalJob.errorMessage)
            assertEquals("job_42", finalJob.serverJobId)
            assertEquals("st_reattached", finalJob.results.single().id)
            // Once progress reached 40%, it must never drop back to 0% during reattach
            val firstHighIdx = observedPercents.indexOfFirst { it >= 40 }
            if (firstHighIdx >= 0) {
                assertTrue(observedPercents.drop(firstHighIdx).all { it >= 40 })
            }

            val req1 = server.takeRequest()
            val req2 = server.takeRequest()
            val req3 = server.takeRequest()
            assertEquals("/api/collam/execute", req1.path)
            assertEquals("GET", req2.method)
            assertEquals("/api/collam/active", req2.path)
            assertEquals("GET", req3.method)
            assertEquals("/api/collam/jobs/job_42/stream", req3.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun collamExecutionManager_reattachActiveJobsCompletesFinishedJobWithoutDuplicateExecute() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_bg_complete_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val server = MockWebServer()
        // 1. Initial execute emits job_id and stays open streaming keep-alives until checked on resume
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"job_id\":\"job_bg\",\"stage\":\"Sampling...\",\"step\":12,\"total_steps\":20,\"percent\":60}\n\n" +
                        ": " + ".".repeat(2048) + "\n\n"
                )
                .throttleBody(160, 200, TimeUnit.MILLISECONDS)
        )
        // 2. ON_RESUME calls GET /api/collam/active which returns completed result directly
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """
                    {
                      "status": "completed",
                      "job_id": "job_bg",
                      "result": {
                        "id": "st_bg_done",
                        "image_url": "/api/studio/images/st_bg_done",
                        "type": "generated",
                        "mode": "T2I",
                        "model": "flux-dev",
                        "prompt": "crimson eclipse"
                      }
                    }
                    """.trimIndent()
                )
        )
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = RonovaServerStore(prefs).apply {
                saveServerBaseUrl(baseUrl)
            }
            val manager = CollamExecutionManager(dispatcher = Dispatchers.IO)

            manager.executeProposal(
                conversationId = "chat_bg",
                anchorMessageId = "msg_bg",
                proposal = CollamProposal(
                    proposalId = "prop_bg",
                    mode = CollamMode.T2I,
                    model = "flux-dev",
                    prompt = "crimson eclipse"
                ),
                serverStore = store
            )

            withTimeout(5_000L) {
                while (manager.activeJobsByMessageId.value["msg_bg"]?.serverJobId != "job_bg") {
                    delay(20L)
                }
            }

            // Simulate ON_RESUME returning from background
            manager.reattachActiveJobsIfNeeded(store)

            withTimeout(5_000L) {
                while (true) {
                    val job = manager.activeJobsByMessageId.value["msg_bg"]
                    if (job != null && !job.isRunning && job.results.isNotEmpty()) break
                    delay(20L)
                }
            }

            val completed = manager.activeJobsByMessageId.value["msg_bg"]!!
            assertEquals("st_bg_done", completed.results.single().id)
            assertEquals(100, completed.progress.percent)

            val req1 = server.takeRequest()
            val req2 = server.takeRequest()
            assertEquals("/api/collam/execute", req1.path)
            assertEquals("/api/collam/active", req2.path)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun collamExecutionManager_smartRetryReattachesRunningJobWithoutCallingExecute() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_smart_retry_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val server = MockWebServer()
        // 1. Retry checks GET /api/collam/active first and discovers job_running is active
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody(
                    """{"status":"running","job_id":"job_running","stage":"Sampling...","step":11,"total_steps":20,"percent":55}"""
                )
        )
        // 2. Retry streams GET /api/collam/jobs/job_running/stream to finish
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_result\n" +
                        "data: {\"id\":\"st_retry_ok\",\"image_url\":\"/api/studio/images/st_retry_ok\",\"type\":\"generated\",\"mode\":\"T2I\",\"model\":\"flux-dev\",\"prompt\":\"azure comet\"}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = RonovaServerStore(prefs).apply {
                saveServerBaseUrl(baseUrl)
            }
            val manager = CollamExecutionManager(dispatcher = Dispatchers.IO)

            manager.retryOrExecuteProposal(
                conversationId = "chat_retry",
                anchorMessageId = "msg_retry",
                proposal = CollamProposal(
                    proposalId = "prop_retry",
                    mode = CollamMode.T2I,
                    model = "flux-dev",
                    prompt = "azure comet"
                ),
                serverStore = store
            )

            withTimeout(5_000L) {
                while (true) {
                    val job = manager.activeJobsByMessageId.value["msg_retry"]
                    if (job != null && !job.isRunning && job.results.isNotEmpty()) break
                    delay(20L)
                }
            }

            val req1 = server.takeRequest()
            val req2 = server.takeRequest()
            assertEquals("/api/collam/active", req1.path)
            assertEquals("/api/collam/jobs/job_running/stream", req2.path)
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun collamCancelButton_postsCancelEndpointWithJobIdAndRendersCancelledCard() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_cancel_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        val loader = ImageLoader(context)

        val server = MockWebServer()
        // 1. Initial execute sends job_id and keeps stream open via throttled keep-alive until cancelled
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"job_id\":\"job_cancel_1\",\"stage\":\"Sampling...\",\"step\":4,\"total_steps\":20,\"percent\":20}\n\n" +
                        ": " + ".".repeat(2048) + "\n\n"
                )
                .throttleBody(160, 200, TimeUnit.MILLISECONDS)
        )
        // 2. POST /api/collam/cancel acknowledges stop
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"cancelled":true}"""))
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = RonovaServerStore(prefs).apply {
                saveServerBaseUrl(baseUrl)
            }
            val manager = CollamExecutionManager(dispatcher = Dispatchers.IO)

            runBlocking {
                manager.executeProposal(
                    conversationId = "chat_cancel",
                    anchorMessageId = "msg_cancel",
                    proposal = CollamProposal(
                        proposalId = "prop_cancel",
                        mode = CollamMode.T2I,
                        model = "flux-dev",
                        prompt = "crimson moon"
                    ),
                    serverStore = store
                )
                withTimeout(5_000L) {
                    while (manager.activeJobsByMessageId.value["msg_cancel"]?.serverJobId != "job_cancel_1") {
                        delay(20L)
                    }
                }
            }

            composeTestRule.setContent {
                val jobs by manager.activeJobsByMessageId.collectAsState()
                val currentJob = jobs["msg_cancel"]
                RonovaTheme(darkTheme = true) {
                    CollamGenerationCard(
                        job = currentJob,
                        persistedResults = emptyList(),
                        serverBaseUrl = baseUrl,
                        imageLoader = loader,
                        onOpenViewer = {},
                        onEditResult = {},
                        onCompareWithOriginal = {},
                        onCancelJob = {
                            manager.cancelJob("msg_cancel", store)
                        },
                        onRetryJob = {}
                    )
                }
            }

            composeTestRule.onNodeWithTag("collam_cancel_job_button").assertIsDisplayed().performClick()
            composeTestRule.onNodeWithTag("collam_generation_cancelled_card").assertIsDisplayed()
            composeTestRule.onNodeWithText("Cancelled").assertIsDisplayed()
            composeTestRule.onNodeWithText("Image generation stopped.").assertIsDisplayed()

            runBlocking {
                val execReq = server.takeRequest()
                val cancelReq = server.takeRequest()
                assertEquals("/api/collam/execute", execReq.path)
                assertEquals("POST", cancelReq.method)
                assertEquals("/api/collam/cancel", cancelReq.path)
                val cancelJson = JSONObject(cancelReq.body.readUtf8())
                assertEquals("job_cancel_1", cancelJson.getString("job_id"))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun collamImageHelper_fetchesLocalHttpImageWithoutOnlyIfCachedAndBypassesCacheOnReload() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_coil_lan_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        // Valid 1x1 PNG bytes
        val pngBytes = android.util.Base64.decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==",
            android.util.Base64.DEFAULT
        )

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/png")
                .setBody(Buffer().write(pngBytes))
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/png")
                .setBody(Buffer().write(pngBytes))
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("ok")
        )
        server.start()

        var loader: ImageLoader? = null
        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = RonovaServerStore(prefs).apply {
                saveServerBaseUrl(baseUrl)
                saveUserCredentials("RonovaUser", "1234")
            }
            val createdLoader = CollamImageHelper.createAuthenticatedImageLoader(context, store)
            loader = createdLoader
            val imageUrl = "$baseUrl/api/studio/images/lan_test"

            fun executeAsyncWithRobolectricLooper(req: ImageRequest): Any {
                val resultRef = AtomicReference<Any?>(null)
                val built = req.newBuilder()
                    .listener(
                        onSuccess = { _, res -> resultRef.set(res) },
                        onError = { _, res -> resultRef.set(res) }
                    )
                    .build()
                createdLoader.enqueue(built)
                val deadline = System.currentTimeMillis() + 8_000L
                while (resultRef.get() == null && System.currentTimeMillis() < deadline) {
                    Shadows.shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(15L)
                }
                return resultRef.get() ?: throw AssertionError("Timed out waiting for Coil ImageRequest")
            }

            val normalReq = CollamImageHelper.buildImageRequest(context, imageUrl, retryNonce = 0)
            assertEquals(CachePolicy.ENABLED, normalReq.memoryCachePolicy)
            assertEquals(CachePolicy.ENABLED, normalReq.diskCachePolicy)
            assertEquals(CachePolicy.ENABLED, normalReq.networkCachePolicy)

            val firstResult = executeAsyncWithRobolectricLooper(normalReq)
            assertTrue("Expected SuccessResult, got $firstResult", firstResult is SuccessResult)
            val req1 = server.takeRequest()
            assertEquals("/api/studio/images/lan_test", req1.path)
            assertFalse(req1.getHeader("Cache-Control").orEmpty().contains("only-if-cached", ignoreCase = true))
            assertEquals("RonovaUser", req1.getHeader("X-Ronova-User"))
            assertEquals("1234", req1.getHeader("X-Ronova-Pin"))

            val reloadReq = CollamImageHelper.buildImageRequest(context, imageUrl, retryNonce = 1)
            assertEquals(CachePolicy.DISABLED, reloadReq.memoryCachePolicy)
            assertEquals(CachePolicy.DISABLED, reloadReq.diskCachePolicy)
            assertEquals(CachePolicy.ENABLED, reloadReq.networkCachePolicy)

            val secondResult = executeAsyncWithRobolectricLooper(reloadReq)
            assertTrue("Expected fresh SuccessResult on reload, got $secondResult", secondResult is SuccessResult)
            val req2 = server.takeRequest()
            assertEquals("/api/studio/images/lan_test", req2.path)
            assertFalse(req2.getHeader("Cache-Control").orEmpty().contains("only-if-cached", ignoreCase = true))

            // Verify OkHttp interceptor strips only-if-cached even if forced downstream
            val okHttp = CollamImageHelper.createAuthenticatedOkHttpClient(store)
            val forcedCacheReq = okhttp3.Request.Builder()
                .url("$baseUrl/api/studio/images/strip_test")
                .header("Cache-Control", "only-if-cached")
                .get()
                .build()
            okHttp.newCall(forcedCacheReq).execute().use { resp ->
                assertEquals(200, resp.code)
            }
            val req3 = server.takeRequest()
            assertFalse(req3.getHeader("Cache-Control").orEmpty().contains("only-if-cached", ignoreCase = true))
        } finally {
            loader?.shutdown()
            server.shutdown()
        }
    }

    @Test
    fun collamStepCounterAndNewJobReset_alwaysShowPositiveStepsAndResetToZero() = runBlocking {
        // Step counter badge shows step/total_steps whenever both are positive, regardless of stage label
        assertEquals("5/20", formatCollamProgressBadge("Generating with model_1...", 25, 5, 20))
        assertEquals("Init", formatCollamProgressBadge("Preparing generation...", 0, 0, 0))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = context.getSharedPreferences("collam_reset_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val server = MockWebServer()
        // Job 1 emits 75% (15/20) and fails with server error
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"job_id\":\"job_old\",\"stage\":\"Sampling...\",\"step\":15,\"total_steps\":20,\"percent\":75}\n\n" +
                        "event: collam_error\n" +
                        "data: {\"error\":\"VRAM limit\"}\n\n"
                )
        )
        // Smart Retry checks /api/collam/active -> server reports IDLE, so it starts a fresh execute job
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"status":"idle"}""")
        )
        // Job 2 streams a fresh progress & completes
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: collam_progress\n" +
                        "data: {\"job_id\":\"job_new\",\"stage\":\"Sampling...\",\"step\":1,\"total_steps\":20,\"percent\":5}\n\n" +
                        "event: collam_result\n" +
                        "data: {\"id\":\"st_fresh\",\"image_url\":\"/api/studio/images/st_fresh\",\"type\":\"generated\",\"mode\":\"T2I\",\"model\":\"flux-dev\",\"prompt\":\"fresh\"}\n\n" +
                        "data: [DONE]\n\n"
                )
                .setBodyDelay(150, TimeUnit.MILLISECONDS)
        )
        server.start()

        try {
            val baseUrl = server.url("").toString().trimEnd('/')
            val store = RonovaServerStore(prefs).apply {
                saveServerBaseUrl(baseUrl)
            }
            val manager = CollamExecutionManager(dispatcher = Dispatchers.IO)
            val proposal = CollamProposal(
                proposalId = "prop_reset",
                mode = CollamMode.T2I,
                model = "flux-dev",
                prompt = "fresh"
            )

            manager.executeProposal("chat_r", "msg_r", proposal, serverStore = store)
            withTimeout(5_000L) {
                while (manager.activeJobsByMessageId.value["msg_r"]?.errorMessage == null) {
                    delay(15L)
                }
            }
            assertEquals("VRAM limit", manager.activeJobsByMessageId.value["msg_r"]!!.errorMessage)
            assertEquals(75, manager.activeJobsByMessageId.value["msg_r"]!!.progress.percent)
            assertEquals(15, manager.activeJobsByMessageId.value["msg_r"]!!.progress.step)

            // Retry when server is IDLE starts a brand new job -> step/totalSteps/percent must reset to 0 before job 2 progresses
            val sawResetZero = java.util.concurrent.atomic.AtomicBoolean(false)
            manager.retryOrExecuteProposal("chat_r", "msg_r", proposal, serverStore = store)
            try {
                withTimeout(5_000L) {
                    while (true) {
                        val j = manager.activeJobsByMessageId.value["msg_r"]
                        if (j != null && j.isRunning && j.serverJobId == null && j.progress.percent == 0 && (j.progress.step ?: 0) == 0 && (j.progress.totalSteps ?: 0) == 0) {
                            sawResetZero.set(true)
                        }
                        if (j != null && !j.isRunning) {
                            if (j.errorMessage != null) {
                                throw AssertionError("Job 2 ended with error: ${j.errorMessage} (requests=${server.requestCount}, job=$j)")
                            }
                            if (j.results.isNotEmpty()) break
                        }
                        delay(10L)
                    }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                val j = manager.activeJobsByMessageId.value["msg_r"]
                val paths = buildList {
                    repeat(server.requestCount) {
                        val r = server.takeRequest(20, TimeUnit.MILLISECONDS) ?: return@repeat
                        add("${r.method} ${r.path}")
                    }
                }
                throw AssertionError(
                    "Timed out waiting for Job 2 completion. requests=${server.requestCount} $paths, " +
                        "sawResetZero=${sawResetZero.get()}, lastJob=$j",
                    e
                )
            }
            assertTrue("Expected step, totalSteps, and percent to reset cleanly to 0 for new job", sawResetZero.get())
            assertEquals("st_fresh", manager.activeJobsByMessageId.value["msg_r"]!!.results.single().id)
        } finally {
            server.shutdown()
        }
    }
}
