package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.model.Workspace
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.domain.ronova.RonovaServerState
import com.example.domain.workspaces.SourceIndexStatus
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.domain.workspaces.WorkspaceColorKey
import com.example.domain.workspaces.WorkspaceIconKey
import com.example.domain.workspaces.WorkspaceJsonParser
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceSourceItem
import com.example.ui.screens.chat.RonovaNavigationDrawerSheet
import com.example.ui.theme.RonovaTheme
import com.example.ui.workspaces.WorkspaceDetailScreen
import com.example.ui.workspaces.WorkspaceEditorDialog
import com.example.ui.workspaces.WorkspacesScreen
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaWorkspacesTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun workspaceJsonParser_parsesWorkspacesAndSourceStatuses() {
        val rawWorkspaces = """
            {
              "workspaces": [
                {
                  "id": "ws-remote-1",
                  "name": "مختبر الأبحاث",
                  "icon": "menu_book",
                  "color": "indigo",
                  "system_prompt": "Be concise and cite sources.",
                  "strict_memory_isolation": true,
                  "updated_at": 1735300000
                }
              ]
            }
        """.trimIndent()

        val parsedWorkspaces = WorkspaceJsonParser.parseWorkspaceList(rawWorkspaces)
        assertEquals(1, parsedWorkspaces.size)
        assertEquals("ws-remote-1", parsedWorkspaces[0].id)
        assertEquals("مختبر الأبحاث", parsedWorkspaces[0].name)
        assertEquals(WorkspaceIconKey.BOOK, parsedWorkspaces[0].iconKey)
        assertEquals(WorkspaceColorKey.INDIGO, parsedWorkspaces[0].colorKey)
        assertEquals("Be concise and cite sources.", parsedWorkspaces[0].systemPrompt)
        assertTrue(parsedWorkspaces[0].strictMemoryIsolation)

        val rawSources = """
            {
              "sources": [
                {"id": "src-1", "filename": "architecture.md", "status": "indexed"},
                {"id": "src-2", "filename": "spec.pdf", "status": "indexing"},
                {"id": "src-3", "filename": "bundle.zip", "status": "failed", "error_message": "Corrupt archive"}
              ]
            }
        """.trimIndent()

        val parsedSources = WorkspaceJsonParser.parseSourcesList(rawSources, "ws-remote-1")
        assertEquals(3, parsedSources.size)
        assertEquals("Markdown", parsedSources[0].fileType)
        assertEquals(SourceIndexStatus.INDEXED, parsedSources[0].status)
        assertEquals("PDF", parsedSources[1].fileType)
        assertEquals(SourceIndexStatus.INDEXING, parsedSources[1].status)
        assertEquals("Archive", parsedSources[2].fileType)
        assertEquals(SourceIndexStatus.FAILED, parsedSources[2].status)
    }

    @Test
    fun workspaceApiClient_performsCrudAndMultipartSourceUpload() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"id":"ws-42","name":"Engineering","icon":"code","color":"cyan","strict_memory_isolation":true}""")
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"source":{"id":"src-99","workspace_id":"ws-42","filename":"notes.md","status":"indexing"}}""")
            )
            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"id":"ws-42","name":"Engineering v2","strict_memory_isolation":false}""")
            )

            val client = WorkspaceApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')

            val created = client.createWorkspace(
                baseUrl = baseUrl,
                name = "Engineering",
                iconKey = WorkspaceIconKey.CODE,
                colorKey = WorkspaceColorKey.CYAN,
                systemPrompt = "Code strictly",
                strictMemoryIsolation = true
            ).getOrThrow()
            assertEquals("ws-42", created.id)

            val createReq = server.takeRequest()
            assertEquals("POST", createReq.method)
            assertEquals("/api/workspaces", createReq.path)
            val createBody = JSONObject(createReq.body.readUtf8())
            assertEquals("Engineering", createBody.getString("name"))
            assertEquals("code", createBody.getString("icon"))
            assertEquals("cyan", createBody.getString("color"))
            assertTrue(createBody.getBoolean("strict_memory_isolation"))

            val uploaded = client.uploadWorkspaceSource(
                baseUrl = baseUrl,
                workspaceId = "ws-42",
                filename = "notes.md",
                mimeType = "text/markdown",
                bytes = "# Notes".toByteArray()
            ).getOrThrow()
            assertEquals("src-99", uploaded.id)
            assertEquals(SourceIndexStatus.INDEXING, uploaded.status)
            assertEquals("Markdown", uploaded.fileType)

            val uploadReq = server.takeRequest()
            assertEquals("POST", uploadReq.method)
            assertEquals("/api/workspaces/ws-42/sources", uploadReq.path)
            assertTrue(uploadReq.body.readUtf8().contains("notes.md"))

            val patched = client.updateWorkspace(
                baseUrl = baseUrl,
                workspaceId = "ws-42",
                name = "Engineering v2",
                strictMemoryIsolation = false
            ).getOrThrow()
            assertFalse(patched.strictMemoryIsolation)
            val patchReq = server.takeRequest()
            assertEquals("PATCH", patchReq.method)
            assertEquals("/api/workspaces/ws-42", patchReq.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun openAICompatibleAdapter_emitsWorkspaceIsolationFieldsAndSystemPrompt() {
        val profile = EndpointProfile(
            id = "p-ronova",
            name = "Ronova Server",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            category = ProfileCategory.ASTRA,
            baseUrl = "http://127.0.0.1:1234/v1",
            selectedModel = "qwen3-30b"
        )
        val adapter = OpenAICompatibleAdapter(endpointProfile = profile, isRonovaServer = true)
        val systemPrompt = RonovaContextWindowBuilder.buildSystemPrompt(
            personaTraits = emptySet(),
            workspaceSystemPrompt = "Focus on tensor notation."
        ).orEmpty()
        assertTrue(systemPrompt.contains("Focus on tensor notation."))

        val request = UnifiedChatRequest(
            messages = listOf(
                UnifiedMessage(role = "system", content = systemPrompt),
                UnifiedMessage(role = "user", content = "Explain entanglement")
            ),
            model = "qwen3-30b",
            isRonovaServer = true,
            ronovaWorkspaceId = "ws-quantum",
            ronovaWorkspaceSystemPrompt = "Focus on tensor notation.",
            ronovaStrictMemoryIsolation = true
        )

        val payload = adapter.buildStreamingRequestPayload(request)
        assertEquals("ws-quantum", payload.getString("ronova_workspace_id"))
        assertEquals("Focus on tensor notation.", payload.getString("ronova_workspace_system_prompt"))
        assertTrue(payload.getBoolean("ronova_strict_memory_isolation"))
    }

    @Test
    fun workspacesScreen_displaysCleanListNoTabsAndLiveBottomSearch() {
        val ws1 = Workspace(id = "ws-1", name = "Research Papers", createdAt = 1_700_000_000_000L)
        val ws2 = Workspace(id = "ws-2", name = "مشروع الكيمياء", createdAt = 1_700_000_500_000L)
        var openedDetailId: String? = null
        var createClicked = false

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WorkspacesScreen(
                    workspaces = listOf(ws1, ws2),
                    currentWorkspaceId = "ws-1",
                    workspaceMetadataById = mapOf(
                        "ws-1" to WorkspaceMetadata("ws-1", iconKey = WorkspaceIconKey.BOOK, colorKey = WorkspaceColorKey.INDIGO),
                        "ws-2" to WorkspaceMetadata("ws-2", iconKey = WorkspaceIconKey.GRADUATION_CAP, colorKey = WorkspaceColorKey.EMERALD)
                    ),
                    onBack = {},
                    onOpenCreateWorkspace = { createClicked = true },
                    onSelectWorkspaceDetail = { openedDetailId = it.id },
                    onEditWorkspace = {},
                    onDeleteWorkspace = {}
                )
            }
        }

        // Verify NO extra filter tabs exist
        assertTrue(composeTestRule.onAllNodesWithText("Created by you").fetchSemanticsNodes().isEmpty())
        assertTrue(composeTestRule.onAllNodesWithText("Shared with you").fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithText("Workspaces").assertIsDisplayed()
        composeTestRule.onNodeWithText("Research Papers").assertIsDisplayed()
        composeTestRule.onNodeWithText("مشروع الكيمياء").assertIsDisplayed()

        composeTestRule.onNodeWithTag("workspaces_search_input").performTextInput("Research")
        composeTestRule.onNodeWithText("Research Papers").assertIsDisplayed()
        assertTrue(composeTestRule.onAllNodesWithText("مشروع الكيمياء").fetchSemanticsNodes().isEmpty())

        composeTestRule.onNodeWithTag("workspace_row_ws-1").performClick()
        assertEquals("ws-1", openedDetailId)

        composeTestRule.onNodeWithTag("workspaces_add_button").performClick()
        assertTrue(createClicked)
    }

    @Test
    fun workspaceEditorDialog_allowsPickingIconColorAndPrompt() {
        var saved = false
        var nameState = "Study"
        var selectedIcon = WorkspaceIconKey.FOLDER
        var selectedColor = WorkspaceColorKey.CHARCOAL

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WorkspaceEditorDialog(
                    isEditing = false,
                    name = nameState,
                    iconKey = selectedIcon,
                    colorKey = selectedColor,
                    systemPrompt = "",
                    onNameChange = { nameState = it },
                    onIconSelected = { selectedIcon = it },
                    onColorSelected = { selectedColor = it },
                    onSystemPromptChange = {},
                    onSave = { saved = true },
                    onDismiss = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_editor_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_icon_school").performClick()
        composeTestRule.onNodeWithTag("workspace_color_amber").performClick()
        composeTestRule.onNodeWithTag("workspace_save_button").performClick()

        assertEquals(WorkspaceIconKey.GRADUATION_CAP, selectedIcon)
        assertEquals(WorkspaceColorKey.AMBER, selectedColor)
        assertTrue(saved)
    }

    @Test
    fun workspaceDetailScreen_switchesChatsAndSourcesTabsAndTogglesIsolation() {
        val ws = Workspace(id = "ws-bio", name = "Biology")
        val convPinned = Conversation(id = "c-pin", workspaceId = "ws-bio", title = "Cell Mitosis", endpointProfileId = "p-1", updatedAt = 200L)
        val convRecent = Conversation(id = "c-rec", workspaceId = "ws-bio", title = "DNA Replication", endpointProfileId = "p-1", updatedAt = 300L)
        val source = WorkspaceSourceItem(
            id = "src-1",
            workspaceId = "ws-bio",
            filename = "biology_notes.md",
            fileType = "Markdown",
            status = SourceIndexStatus.INDEXED
        )

        var strictIsolationToggleValue: Boolean? = null
        var newChatClicked = false
        var deletedSourceId: String? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WorkspaceDetailScreen(
                    workspace = ws,
                    metadata = WorkspaceMetadata(localWorkspaceId = "ws-bio", strictMemoryIsolation = true),
                    conversations = listOf(convPinned, convRecent),
                    conversationPreviews = mapOf(
                        "c-pin" to "Prophase starts with chromatin condensation.",
                        "c-rec" to "Helicase unwinds the double helix."
                    ),
                    pinnedConversationIds = setOf("c-pin"),
                    sources = listOf(source),
                    onBack = {},
                    onSelectConversation = {},
                    onNewChatInWorkspace = { newChatClicked = true },
                    onTogglePinConversation = {},
                    onRenameConversation = {},
                    onDeleteConversation = {},
                    onSaveSystemPrompt = {},
                    onToggleStrictIsolation = { strictIsolationToggleValue = it },
                    onEditWorkspace = {},
                    onDeleteWorkspace = {},
                    onUploadSource = { _, _, _ -> },
                    onDeleteSource = { deletedSourceId = it }
                )
            }
        }

        // Chats tab shows Pinned (1) dropdown + previews
        composeTestRule.onNodeWithText("Biology").assertIsDisplayed()
        composeTestRule.onNodeWithText("Pinned (1)").assertIsDisplayed()
        composeTestRule.onNodeWithText("Cell Mitosis").assertIsDisplayed()
        composeTestRule.onNodeWithText("Prophase starts with chromatin condensation.").assertIsDisplayed()
        composeTestRule.onNodeWithText("DNA Replication").assertIsDisplayed()

        // Collapse pinned dropdown
        composeTestRule.onNodeWithTag("workspace_pinned_dropdown_toggle").performClick()
        assertTrue(composeTestRule.onAllNodesWithText("Cell Mitosis").fetchSemanticsNodes().isEmpty())

        // Bottom New chat button
        composeTestRule.onNodeWithTag("workspace_new_chat_button").performClick()
        assertTrue(newChatClicked)

        // Menu -> Strict Memory Isolation toggle
        composeTestRule.onNodeWithTag("workspace_detail_menu_button").performClick()
        composeTestRule.onNodeWithTag("workspace_strict_isolation_toggle").performClick()
        assertEquals(false, strictIsolationToggleValue)

        // Switch to Sources tab
        composeTestRule.onNodeWithTag("workspace_tab_sources").performClick()
        composeTestRule.onNodeWithTag("workspace_add_sources_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("biology_notes.md").assertIsDisplayed()
        composeTestRule.onNodeWithText("Markdown").assertIsDisplayed()
        composeTestRule.onNodeWithText("Indexed").assertIsDisplayed()

        composeTestRule.onNodeWithTag("workspace_source_menu_src-1").performClick()
        composeTestRule.onNodeWithTag("workspace_source_delete_src-1").performClick()
        assertEquals("src-1", deletedSourceId)
    }

    @Test
    fun redesignedDrawer_supportsRtlArabicTitlesAndLongPressContextActions() {
        val ws = Workspace(id = "ws-1", name = "Default Workspace")
        val convAr = Conversation(
            id = "c-ar",
            workspaceId = "ws-1",
            title = "خطة الدراسة الأسبوعية",
            endpointProfileId = "p-1",
            updatedAt = 2000L
        )
        val convEn = Conversation(
            id = "c-en",
            workspaceId = "ws-1",
            title = "Kotlin Coroutines Guide",
            endpointProfileId = "p-1",
            updatedAt = 1000L
        )
        var workspacesOpened = false
        var libraryOpened = false
        var studioOpened = false
        var renamedId: String? = null

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaNavigationDrawerSheet(
                    currentConversationId = "c-ar",
                    currentProfile = null,
                    totalEndpointsCount = 1,
                    workspaces = listOf(ws),
                    currentWorkspace = ws,
                    conversations = listOf(convEn, convAr),
                    pinnedConversationIds = setOf("c-ar"),
                    ronovaServerState = RonovaServerState(username = ""),
                    onCloseDrawer = {},
                    onNewChat = {},
                    onOpenStudio = { studioOpened = true },
                    onOpenWorkspaces = { workspacesOpened = true },
                    onOpenLibrary = { libraryOpened = true },
                    onSelectConversation = {},
                    onRenameConversation = { renamedId = it.id },
                    onDeleteConversation = {},
                    onSelectWorkspace = {},
                    onOpenCreateWorkspace = {},
                    onNavigateToAddModel = {},
                    onOpenSettings = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("drawer_studio_button").performClick()
        assertTrue(studioOpened)
        composeTestRule.onNodeWithTag("drawer_workspaces_button").performClick()
        assertTrue(workspacesOpened)
        composeTestRule.onNodeWithTag("drawer_library_button").performClick()
        assertTrue(libraryOpened)

        // Default username fallback is Alexander
        composeTestRule.onNodeWithText("Alexander").assertIsDisplayed()

        // Pinned (1) shows Arabic title and collapses cleanly
        composeTestRule.onNodeWithText("Pinned (1)").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_lazy_list").performScrollToKey("pinned_c-ar")
        composeTestRule.onNodeWithText("خطة الدراسة الأسبوعية").assertIsDisplayed()

        // Long press opens Rename action without an always-visible 3-dot icon
        composeTestRule.onNodeWithTag("drawer_conversation_c-ar").performTouchInput { longClick() }
        composeTestRule.onNodeWithTag("drawer_rename_conversation_c-ar").performClick()
        assertEquals("c-ar", renamedId)
    }
}
