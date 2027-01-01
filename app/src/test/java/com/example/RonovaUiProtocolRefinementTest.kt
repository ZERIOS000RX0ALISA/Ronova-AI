package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.ReasoningMode
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.ronova.CatalogToolItem
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaUserSelection
import com.example.domain.ronova.ToolsCatalogParser
import com.example.domain.ronova.VisionStatusResponse
import com.example.domain.ronova.WebImageResult
import com.example.ui.components.WebImageViewerDialog
import com.example.ui.components.WebImagesCarousel
import com.example.ui.screens.chat.ChatInputBar
import com.example.ui.screens.chat.ModelPickerBottomSheet
import com.example.ui.screens.chat.RonovaSessionModelState
import com.example.ui.screens.chat.UnifiedPlusBottomSheet
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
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
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaUiProtocolRefinementTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun sessionModelState_defaultsToFlashLowOnColdStartAndTracksInSessionChanges() {
        val session = RonovaSessionModelState()
        assertEquals(ProfileCategory.FLASH, session.current.activeCategory)
        assertEquals(ReasoningMode.LOW, session.current.selectedReasoningMode)
        assertTrue(session.current.enabledTools.isEmpty())

        session.updateSelection(
            activeCategory = ProfileCategory.ASTRA,
            selectedReasoningMode = ReasoningMode.HIGH
        )
        session.updateEnabledTools(setOf("web_and_images", "research"))
        assertEquals(ProfileCategory.ASTRA, session.current.activeCategory)
        assertEquals(ReasoningMode.HIGH, session.current.selectedReasoningMode)
        assertEquals(setOf("web_and_images", "research"), session.current.enabledTools)

        session.resetToColdStart()
        assertEquals(ProfileCategory.FLASH, session.current.activeCategory)
        assertEquals(ReasoningMode.LOW, session.current.selectedReasoningMode)
        assertTrue(session.current.enabledTools.isEmpty())
    }

    @Test
    fun modelPickerBottomSheet_rendersCompactTierSlotsAndEffortControl() {
        val serverState = RonovaServerState(
            isConnected = true,
            selection = RonovaUserSelection(
                flash = "qwen3-8b-flash",
                think = "qwen3-32b-think",
                astra = "qwen3-72b-astra"
            )
        )
        var selectedTier: String? = null
        var selectedEffort: ReasoningMode? = null
        var manageEndpointsClicked = false

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ModelPickerBottomSheet(
                    profiles = emptyList(),
                    selectedProfileId = null,
                    activeModelName = "qwen3-8b-flash",
                    activeCategory = ProfileCategory.FLASH,
                    selectedReasoningMode = ReasoningMode.LOW,
                    effectiveReasoningMode = ReasoningMode.LOW,
                    ronovaServerState = serverState,
                    isRonovaServerActive = true,
                    onSelectTier = { selectedTier = it },
                    onSelectReasoningMode = { selectedEffort = it },
                    onDismiss = {},
                    onAddNew = {},
                    onOpenRonovaServerPanel = { manageEndpointsClicked = true }
                )
            }
        }

        composeTestRule.onNodeWithTag("select_model_bottom_sheet").assertIsDisplayed()
        composeTestRule.onNodeWithTag("select_tier_item_FLASH").assertIsDisplayed()
        composeTestRule.onNodeWithText("Flash").assertIsDisplayed()
        composeTestRule.onNodeWithText("qwen3-8b-flash").assertIsDisplayed()

        composeTestRule.onNodeWithTag("select_tier_item_SYSTEM").assertIsDisplayed()
        composeTestRule.onNodeWithText("Think").assertIsDisplayed()
        composeTestRule.onNodeWithText("qwen3-32b-think").assertIsDisplayed()

        composeTestRule.onNodeWithTag("select_tier_item_ASTRA").assertIsDisplayed()
        composeTestRule.onNodeWithText("Astra").assertIsDisplayed()
        composeTestRule.onNodeWithText("qwen3-72b-astra").assertIsDisplayed()

        composeTestRule.onNodeWithTag("model_sheet_effort_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("effort_option_OFF").assertIsDisplayed()
        composeTestRule.onNodeWithTag("effort_option_LOW").assertIsDisplayed()
        composeTestRule.onNodeWithTag("effort_option_MEDIUM").assertIsDisplayed()
        composeTestRule.onNodeWithTag("effort_option_HIGH").assertIsDisplayed()

        composeTestRule.onNodeWithTag("select_tier_item_ASTRA").performClick()
        assertEquals(ProfileCategory.ASTRA, selectedTier)

        composeTestRule.onNodeWithTag("effort_option_HIGH").performClick()
        assertEquals(ReasoningMode.HIGH, selectedEffort)

        composeTestRule.onNodeWithTag("sheet_manage_endpoints_button").performClick()
        assertTrue(manageEndpointsClicked)
    }

    @Test
    fun ronovaServerClient_fetchesVisionStatusTogglesVisionAndFetchesToolsCatalog() = runBlocking {
        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"available":true,"enabled":false,"model":"qwen3-vl","mmproj":"mmproj-f16.gguf"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"available":true,"enabled":true,"model":"qwen3-vl","mmproj":"mmproj-f16.gguf"}""")
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody(
                    """
                    {
                      "tools": [
                        {"id":"silverplace","name":"SilverPlace Memory","description":"Core memory"},
                        {"id":"web_and_images","name":"Web & Images","description":"Live web & image results"},
                        {"id":"math","name":"Math Verify","description":"Symbolic math"},
                        {"id":"research","name":"Research","description":""},
                        {"id":"mcp","name":"MCP","description":"External servers","active_server_count":3}
                      ]
                    }
                    """.trimIndent()
                )
        )
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val client = RonovaServerClient()

            val visionStatus = client.fetchVisionStatus(baseUrl).getOrThrow()
            assertTrue(visionStatus.available)
            assertFalse(visionStatus.enabled)
            assertEquals("mmproj-f16.gguf", visionStatus.mmproj)
            val statusReq = server.takeRequest()
            assertEquals("GET", statusReq.method)
            assertEquals("/api/vision/status", statusReq.path)

            val toggled = client.toggleVision(baseUrl, enabled = true).getOrThrow()
            assertTrue(toggled.available)
            assertTrue(toggled.enabled)
            val toggleReq = server.takeRequest()
            assertEquals("POST", toggleReq.method)
            assertEquals("/api/vision/toggle", toggleReq.path)
            assertTrue(toggleReq.body.readUtf8().contains(""""enabled":true"""))

            val catalog = client.fetchToolsCatalog(baseUrl).getOrThrow()
            val catalogReq = server.takeRequest()
            assertEquals("GET", catalogReq.method)
            assertEquals("/api/tools/catalog", catalogReq.path)
            assertEquals(4, catalog.size)
            assertFalse(catalog.any { it.id.contains("silverplace", ignoreCase = true) })
            assertEquals("YouTube • arXiv • GitHub", catalog.first { it.id == "research" }.description)
            assertEquals(3, catalog.first { it.id == "mcp" }.activeServerCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun chatInputBar_rendersVisionEyeStatesAndPlusActiveDot() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ShadowToast.reset()

        var visionStatus by mutableStateOf(VisionStatusResponse(available = false, enabled = false))
        var isToggling by mutableStateOf(false)
        var enabledToolsCount by mutableStateOf(0)
        var toggleCalls = 0

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                ChatInputBar(
                    inputText = "",
                    attachments = emptyList(),
                    pasteNotice = null,
                    onInputChanged = {},
                    onSend = {},
                    onCancel = {},
                    onAttachClick = {},
                    onRemoveAttachment = {},
                    onDismissPasteNotice = {},
                    isGenerating = false,
                    activeCategory = ProfileCategory.FLASH,
                    selectedReasoningMode = ReasoningMode.LOW,
                    effectiveReasoningMode = ReasoningMode.LOW,
                    enabledToolsCount = enabledToolsCount,
                    visionStatus = visionStatus,
                    isTogglingVision = isToggling,
                    onToggleVision = {
                        toggleCalls++
                        if (!visionStatus.available) {
                            android.widget.Toast.makeText(
                                context,
                                "Vision (mmproj) not available for this model",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            visionStatus = visionStatus.copy(enabled = !visionStatus.enabled)
                        }
                    }
                )
            }
        }

        // Default tier pill has "Flash • Low" semantics and active dot is absent when 0 tools ON
        composeTestRule.onNodeWithContentDescription("Flash • Low").assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("plus_tools_active_dot").assertCountEquals(0)

        // Unavailable Eye: clickable, triggers Toast on tap
        composeTestRule.onNodeWithContentDescription("Vision (mmproj) not available for this model").assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_eye_toggle_button").performClick()
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, toggleCalls)
        assertEquals("Vision (mmproj) not available for this model", ShadowToast.getTextOfLatestToast())

        // Enable 1 tool -> crimson dot appears on + button
        enabledToolsCount = 1
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("plus_tools_active_dot", useUnmergedTree = true).assertIsDisplayed()

        // Available but disabled -> tap -> enabled
        visionStatus = VisionStatusResponse(available = true, enabled = false)
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Vision (mmproj) disabled").assertIsDisplayed()
        composeTestRule.onNodeWithTag("vision_eye_toggle_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithContentDescription("Vision (mmproj) enabled").assertIsDisplayed()

        // Reloading state -> indicator replaces icon
        isToggling = true
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithContentDescription("Vision (mmproj) enabled").assertCountEquals(0)
    }

    @Test
    fun unifiedPlusBottomSheet_rendersMediaAndFourToolsAndTogglesSelection() {
        val catalog = listOf(
            CatalogToolItem(ToolsCatalogParser.TOOL_WEB_AND_IMAGES, "Web & Images", "Live web & images"),
            CatalogToolItem(ToolsCatalogParser.TOOL_MATH, "Math Verify", "Symbolic math"),
            CatalogToolItem(ToolsCatalogParser.TOOL_RESEARCH, "Research", "YouTube • arXiv • GitHub"),
            CatalogToolItem(ToolsCatalogParser.TOOL_MCP, "MCP", "Connected servers", activeServerCount = 2)
        )
        var enabledTools by mutableStateOf(setOf(ToolsCatalogParser.TOOL_WEB_AND_IMAGES))

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                UnifiedPlusBottomSheet(
                    toolsCatalog = catalog,
                    enabledTools = enabledTools,
                    onToggleTool = { id ->
                        enabledTools = if (id in enabledTools) enabledTools - id else enabledTools + id
                    },
                    onPickImage = {},
                    onPickDocument = {},
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("plus_media_section_header").assertIsDisplayed()
        composeTestRule.onNodeWithTag("plus_media_images_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("plus_media_documents_row").assertIsDisplayed()
        composeTestRule.onNodeWithTag("plus_tools_section_header").assertIsDisplayed()

        composeTestRule.onNodeWithTag("plus_tool_row_web_and_images").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("plus_tool_row_math").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("plus_tool_row_research").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("YouTube • arXiv • GitHub").assertIsDisplayed()
        composeTestRule.onNodeWithTag("plus_tool_row_mcp").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("2 active").assertIsDisplayed()

        composeTestRule.onNodeWithTag("plus_tool_row_research").performScrollTo().performClick()
        assertEquals(setOf("web_and_images", "research"), enabledTools)
    }

    @Test
    fun openAiCompatibleAdapter_serializesEnabledToolsAndScopeAndParsesWebImages() = runBlocking {
        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "http://127.0.0.1:8080/v1",
            selectedModel = "qwen3-35b"
        )
        val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)

        val chatPayload = adapter.buildStreamingRequestPayload(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "Find aurora photos")),
                model = "qwen3-35b",
                isRonovaServer = true,
                ronovaEnabledTools = listOf("web_and_images", "research"),
                ronovaScope = "chat"
            )
        )
        assertEquals("chat", chatPayload.getString("scope"))
        val toolsArray = chatPayload.getJSONArray("enabled_tools")
        assertEquals(2, toolsArray.length())
        assertEquals("web_and_images", toolsArray.getString(0))
        assertEquals("research", toolsArray.getString(1))

        val studioPayload = adapter.buildStreamingRequestPayload(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage("user", "Compose an ambient track")),
                model = "qwen3-35b",
                isRonovaServer = true,
                ronovaEnabledTools = emptyList(),
                ronovaScope = "studio"
            )
        )
        assertEquals("studio", studioPayload.getString("scope"))
        assertEquals(0, studioPayload.getJSONArray("enabled_tools").length())

        val server = MockWebServer()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    Buffer().apply {
                        writeUtf8("event: web_images\n")
                        writeUtf8(
                            """data: {"web_images":[{"title":"Aurora Borealis","image_url":"https://example.com/aurora.jpg","thumbnail_url":"https://example.com/aurora_thumb.jpg","source_url":"https://example.com/article"}]}"""
                        )
                        writeUtf8("\n\n")
                        writeUtf8("""data: {"choices":[{"delta":{"content":"Here are aurora images."}}]}""")
                        writeUtf8("\n\n")
                        writeUtf8("data: [DONE]\n\n")
                    }
                )
        )
        server.start()
        try {
            val streamProfile = profile.copy(baseUrl = server.url("/v1").toString().trimEnd('/'))
            val streamAdapter = OpenAICompatibleAdapter(streamProfile, isRonovaServer = true)
            val chunks = streamAdapter.streamMessage(
                UnifiedChatRequest(
                    messages = listOf(UnifiedMessage("user", "Aurora")),
                    model = "qwen3-35b",
                    isRonovaServer = true,
                    ronovaEnabledTools = listOf("web_and_images"),
                    ronovaScope = "chat"
                )
            ).toList()

            val imageChunk = chunks.firstOrNull { it.webImages.isNotEmpty() }
            assertNotNull(imageChunk)
            assertEquals(1, imageChunk!!.webImages.size)
            assertEquals("Aurora Borealis", imageChunk.webImages[0].title)
            assertEquals("https://example.com/aurora.jpg", imageChunk.webImages[0].imageUrl)
            assertEquals("https://example.com/aurora_thumb.jpg", imageChunk.webImages[0].thumbnailUrl)
            assertEquals("https://example.com/article", imageChunk.webImages[0].sourceUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun webImagesCarousel_opensViewerDialogWithTitleAndSourceLink() {
        val sampleImages = listOf(
            WebImageResult(
                title = "Crimson Nebula",
                imageUrl = "https://example.com/nebula.png",
                thumbnailUrl = "https://example.com/nebula_thumb.png",
                sourceUrl = "https://example.com/nebula-article"
            ),
            WebImageResult(
                title = "Obsidian Horizon",
                imageUrl = "https://example.com/horizon.png",
                thumbnailUrl = "https://example.com/horizon_thumb.png",
                sourceUrl = "https://example.com/horizon-article"
            )
        )
        var selectedImage by mutableStateOf<WebImageResult?>(null)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WebImagesCarousel(
                    images = sampleImages,
                    onImageClick = { selectedImage = it }
                )
                selectedImage?.let { active ->
                    WebImageViewerDialog(
                        image = active,
                        onDismiss = { selectedImage = null }
                    )
                }
            }
        }

        composeTestRule.onNodeWithTag("web_images_carousel").assertIsDisplayed()
        composeTestRule.onNodeWithTag("web_image_card_0").assertIsDisplayed()
        composeTestRule.onNodeWithTag("web_image_card_1").assertIsDisplayed()

        composeTestRule.onNodeWithTag("web_image_card_0").performClick()
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("web_image_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("web_image_viewer_title").assertTextContains("Crimson Nebula")
        composeTestRule.onNodeWithTag("web_image_source_link").assertTextContains("https://example.com/nebula-article")

        composeTestRule.onNodeWithTag("web_image_viewer_close").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithTag("web_image_viewer_dialog").assertCountEquals(0)
    }
}
