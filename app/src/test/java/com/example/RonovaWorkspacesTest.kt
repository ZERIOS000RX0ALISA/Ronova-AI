package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.AppSettings
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.model.Workspace
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.workspaces.IndexingEngineInfo
import com.example.domain.workspaces.IndexingStatusResponse
import com.example.domain.workspaces.PendingDeleteType
import com.example.domain.workspaces.SourceIndexStatus
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.domain.workspaces.WorkspaceColorKey
import com.example.domain.workspaces.WorkspaceIconKey
import com.example.domain.workspaces.WorkspaceJsonParser
import com.example.domain.workspaces.WorkspaceMapEntry
import com.example.domain.workspaces.WorkspaceMapEntryType
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceSourceItem
import com.example.ui.screens.chat.RonovaNavigationDrawerSheet
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.settings.SettingsScreen
import com.example.ui.theme.RonovaTheme
import com.example.ui.workspaces.WorkspaceDetailScreen
import com.example.ui.workspaces.WorkspaceEditorDialog
import com.example.ui.workspaces.WorkspacesScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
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
import java.util.concurrent.atomic.AtomicInteger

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
                strictMemoryIsolation = true,
                id = "ws_local_engineering"
            ).getOrThrow()
            assertEquals("ws-42", created.id)

            val createReq = server.takeRequest()
            assertEquals("POST", createReq.method)
            assertEquals("/api/workspaces", createReq.path)
            val createBody = JSONObject(createReq.body.readUtf8())
            assertEquals("ws_local_engineering", createBody.getString("id"))
            assertEquals("Engineering", createBody.getString("name"))
            assertEquals("code", createBody.getString("icon"))
            assertEquals("cyan", createBody.getString("color"))
            assertTrue(createBody.getBoolean("strict_isolation"))
            assertTrue(createBody.getBoolean("strict_memory_isolation"))

            val uploaded = client.uploadWorkspaceSource(
                baseUrl = baseUrl,
                workspaceId = "ws-42",
                filename = "notes.md",
                mimeType = "text/markdown",
                bytes = "# Notes".toByteArray(),
                workspaceName = "Engineering"
            ).getOrThrow()
            assertEquals("src-99", uploaded.id)
            assertEquals(SourceIndexStatus.INDEXING, uploaded.status)
            assertEquals("Markdown", uploaded.fileType)

            val uploadReq = server.takeRequest()
            assertEquals("POST", uploadReq.method)
            assertEquals("/api/workspaces/ws-42/sources", uploadReq.path)
            val uploadRawBody = uploadReq.body.readUtf8()
            assertTrue(uploadRawBody.contains("notes.md"))
            assertTrue(uploadRawBody.contains("workspace_name"))
            assertTrue(uploadRawBody.contains("Engineering"))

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
        var agentOpened = false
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
                    onOpenAgent = { agentOpened = true },
                    isAgentRunning = true,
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

        composeTestRule.onNodeWithTag("drawer_agent_button_active_dot", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_agent_button").performClick()
        assertTrue(agentOpened)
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

    @Test
    fun homeViewModel_createWorkspaceFullSendsIdStrictIsolationAndSavesCanonicalId() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsName = "test_ws_create_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val store = RonovaServerStore(prefs)
        val server = MockWebServer()
        val capturedCreateBody = mutableListOf<JSONObject>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.method == "GET" && request.path == "/api/workspaces" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"workspaces":[]}""")
                    request.method == "POST" && request.path == "/api/workspaces" -> {
                        val body = JSONObject(request.body.readUtf8())
                        capturedCreateBody.add(body)
                        MockResponse()
                            .setResponseCode(200)
                            .setBody(
                                """{"id":"ws_canonical_99","name":"Quantum Lab","icon":"auto_awesome","color":"indigo","system_prompt":"Be exact","strict_isolation":true}"""
                            )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(baseUrl, isConnected = true, catalog = null)

            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository(db.conversationDao(), db.messageDao())
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            val viewModel = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store
            )
            pumpUntil { !viewModel.uiState.value.isSyncingWorkspaces && viewModel.uiState.value.currentWorkspace != null }

            var createdWs: Workspace? = null
            viewModel.createWorkspaceFull(
                name = "Quantum Lab",
                iconKey = WorkspaceIconKey.SPARKLES,
                colorKey = WorkspaceColorKey.INDIGO,
                systemPrompt = "Be exact"
            ) { createdWs = it }

            pumpUntil { createdWs != null }

            assertEquals(1, capturedCreateBody.size)
            val sent = capturedCreateBody.first()
            assertTrue(sent.getString("id").isNotBlank())
            assertEquals("Quantum Lab", sent.getString("name"))
            assertEquals("auto_awesome", sent.getString("icon"))
            assertEquals("indigo", sent.getString("color"))
            assertEquals("Be exact", sent.getString("system_prompt"))
            assertTrue(sent.getBoolean("strict_isolation"))

            assertEquals("ws_canonical_99", createdWs?.id)
            assertEquals("ws_canonical_99", viewModel.uiState.value.currentWorkspace?.id)
            assertNotNull(wsRepo.getWorkspace("ws_canonical_99"))
            val savedMeta = store.state.value.metadataForWorkspace("ws_canonical_99")
            assertEquals("ws_canonical_99", savedMeta?.serverWorkspaceId)
            assertEquals("ws_canonical_99", store.state.value.activeWorkspaceId)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun homeViewModel_syncWorkspacesFromServerMergesRemoteAndPushesUnsyncedLocal() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsName = "test_ws_sync_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val store = RonovaServerStore(prefs)
        val server = MockWebServer()
        val pushedPayloads = mutableListOf<JSONObject>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.method == "GET" && request.path == "/api/workspaces" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"workspaces":[{"id":"ws_remote_1","name":"Server Docs","icon":"menu_book","color":"cyan","strict_isolation":true}]}"""
                        )
                    request.method == "POST" && request.path == "/api/workspaces" -> {
                        val body = JSONObject(request.body.readUtf8())
                        pushedPayloads.add(body)
                        MockResponse()
                            .setResponseCode(200)
                            .setBody(
                                """{"id":"ws_server_canonical_2","name":"Local Notes","icon":"edit","color":"amber","strict_isolation":true}"""
                            )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository(db.conversationDao(), db.messageDao())
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            wsRepo.ensureDefaultWorkspace()
            wsRepo.upsertWorkspaceWithId(id = "ws_local_unsynced", name = "Local Notes", createdAt = 1_000L)
            convRepo.createConversation(
                workspaceId = "ws_local_unsynced",
                title = "Unsynced Chat",
                profileId = "p-1"
            )
            store.saveWorkspaceMetadata(
                WorkspaceMetadata(
                    localWorkspaceId = "ws_local_unsynced",
                    serverWorkspaceId = "",
                    name = "Local Notes",
                    iconKey = WorkspaceIconKey.PEN,
                    colorKey = WorkspaceColorKey.AMBER,
                    strictMemoryIsolation = true
                )
            )
            store.saveActiveWorkspaceId("ws_local_unsynced")

            val viewModel = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store
            )
            pumpUntil { viewModel.uiState.value.workspaces.any { it.id == "ws_local_unsynced" } }

            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(baseUrl, isConnected = true, catalog = null)

            pumpUntil {
                pushedPayloads.isNotEmpty() &&
                    !viewModel.uiState.value.isSyncingWorkspaces &&
                    viewModel.uiState.value.workspaces.any { it.id == "ws_server_canonical_2" }
            }

            assertEquals("ws_local_unsynced", pushedPayloads.first().getString("id"))
            assertTrue(pushedPayloads.first().getBoolean("strict_isolation"))
            assertNotNull(wsRepo.getWorkspace("ws_remote_1"))
            assertNotNull(wsRepo.getWorkspace("ws_server_canonical_2"))
            assertNull(wsRepo.getWorkspace("ws_local_unsynced"))

            val migratedConvs = convRepo.getConversations("ws_server_canonical_2").first()
            assertEquals(1, migratedConvs.size)
            assertEquals("Unsynced Chat", migratedConvs.first().title)
            assertEquals("ws_server_canonical_2", store.state.value.activeWorkspaceId)
            assertEquals(
                "ws_server_canonical_2",
                store.state.value.metadataForWorkspace("ws_server_canonical_2")?.serverWorkspaceId
            )
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun homeViewModel_uploadWorkspaceSourceAutoCreatesAndRetriesOn404WithWorkspaceName() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsName = "test_ws_upload_retry_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val store = RonovaServerStore(prefs)
        val server = MockWebServer()
        val uploadAttempts = AtomicInteger(0)
        val uploadBodies = mutableListOf<String>()
        val autoCreatedBodies = mutableListOf<JSONObject>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.method == "GET" && request.path == "/api/workspaces" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(
                            """{"workspaces":[{"id":"ws_test_123","name":"Study Lab","strict_isolation":true}]}"""
                        )
                    request.method == "POST" && request.path == "/api/workspaces/ws_test_123/sources" -> {
                        uploadBodies.add(request.body.readUtf8())
                        val attempt = uploadAttempts.incrementAndGet()
                        if (attempt == 1) {
                            MockResponse()
                                .setResponseCode(404)
                                .setBody("""{"detail":"Workspace ws_test_123 not found"}""")
                        } else {
                            MockResponse()
                                .setResponseCode(200)
                                .setBody(
                                    """{"source":{"id":"src_retry_ok","workspace_id":"ws_test_123","filename":"notes.txt","status":"indexed"}}"""
                                )
                        }
                    }
                    request.method == "POST" && request.path == "/api/workspaces" -> {
                        val body = JSONObject(request.body.readUtf8())
                        autoCreatedBodies.add(body)
                        MockResponse()
                            .setResponseCode(200)
                            .setBody("""{"id":"ws_test_123","name":"Study Lab","strict_isolation":true}""")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository(db.conversationDao(), db.messageDao())
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            wsRepo.ensureDefaultWorkspace()
            wsRepo.upsertWorkspaceWithId(id = "ws_test_123", name = "Study Lab", createdAt = 1_000L)
            store.saveWorkspaceMetadata(
                WorkspaceMetadata(
                    localWorkspaceId = "ws_test_123",
                    serverWorkspaceId = "ws_test_123",
                    name = "Study Lab",
                    strictMemoryIsolation = true
                )
            )
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(baseUrl, isConnected = true, catalog = null)

            val viewModel = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store
            )
            pumpUntil {
                !viewModel.uiState.value.isSyncingWorkspaces &&
                    viewModel.uiState.value.workspaces.any { it.id == "ws_test_123" }
            }

            viewModel.uploadWorkspaceSource(
                localWorkspaceId = "ws_test_123",
                filename = "notes.txt",
                mimeType = "text/plain",
                bytes = "hello world".toByteArray()
            )

            pumpUntil {
                !viewModel.uiState.value.isUploadingSource &&
                    uploadAttempts.get() >= 2 &&
                    store.state.value.sourcesForWorkspace("ws_test_123").isNotEmpty()
            }

            assertEquals(2, uploadAttempts.get())
            assertEquals(1, autoCreatedBodies.size)
            assertEquals("ws_test_123", autoCreatedBodies.first().getString("id"))
            assertEquals("Study Lab", autoCreatedBodies.first().getString("name"))
            assertTrue(autoCreatedBodies.first().getBoolean("strict_isolation"))

            assertTrue(uploadBodies.first().contains("workspace_name"))
            assertTrue(uploadBodies.first().contains("Study Lab"))
            assertTrue(uploadBodies.last().contains("notes.txt"))

            val savedSources = store.state.value.sourcesForWorkspace("ws_test_123")
            assertEquals(1, savedSources.size)
            assertEquals("src_retry_ok", savedSources.first().id)
            assertNull(viewModel.uiState.value.workspaceErrorMessage)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    private fun pumpUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not satisfied within ${timeoutMs}ms", condition())
    }

    @Test
    fun indexingStatusParserAndClient_parseEnginesAndTriggerQueue() = runTest {
        val rawStatus = """
            {
              "queued_count": 3,
              "is_indexing": false,
              "engines": {
                "text_embedding": { "model": "bge-m3", "path": "/opt/models/bge-m3", "ready": true },
                "reranker": { "model": "bge-reranker-v2-m3", "path": "/opt/models/bge-reranker-v2-m3", "ready": true },
                "vision_embedding": { "model": "siglip2", "path": "/opt/models/siglip2", "ready": false },
                "ocr_engine": { "model": "tesseract", "path": "/usr/bin/tesseract", "ready": true }
              }
            }
        """.trimIndent()

        val parsed = WorkspaceJsonParser.parseIndexingStatus(rawStatus)
        assertNotNull(parsed)
        assertEquals(3, parsed!!.queuedCount)
        assertFalse(parsed.isIndexing)
        assertEquals(4, parsed.engines.size)
        assertEquals("Text Embedding", parsed.engines[0].displayLabel)
        assertEquals("bge-m3", parsed.engines[0].modelName)
        assertTrue(parsed.engines[0].isReady)
        assertEquals("Vision Embedding", parsed.engines[2].displayLabel)
        assertFalse(parsed.engines[2].isReady)

        val queuedSources = WorkspaceJsonParser.parseSourcesList(
            """{"sources":[{"id":"src-q","filename":"paper.pdf","status":"queued"}]}""",
            "ws-1"
        )
        assertEquals(SourceIndexStatus.QUEUED, queuedSources.first().status)

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody(rawStatus))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"queued_count":2,"is_indexing":true}"""))

            val client = WorkspaceApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')

            val fetched = client.fetchSilverPlaceStatus(baseUrl).getOrThrow()
            assertEquals(3, fetched.queuedCount)
            val statusReq = server.takeRequest()
            assertEquals("GET", statusReq.method)
            assertEquals("/api/silverplace/status", statusReq.path)

            val triggered = client.triggerSilverPlace(baseUrl, workspaceId = "ws-42").getOrThrow()
            assertTrue(triggered!!.isIndexing)
            val trigReq = server.takeRequest()
            assertEquals("POST", trigReq.method)
            assertEquals("/api/silverplace/trigger", trigReq.path)
            assertEquals("ws-42", JSONObject(trigReq.body.readUtf8()).getString("workspace_id"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun workspaceDetailScreen_showsIndexNowButtonAlwaysAndCountWhenQueuedAndSpinnerWhenActive() {
        val ws = Workspace(id = "ws-q", name = "Research")
        val queued1 = WorkspaceSourceItem(
            id = "s-1",
            workspaceId = "ws-q",
            filename = "paper1.pdf",
            fileType = "PDF",
            status = SourceIndexStatus.QUEUED
        )
        val queued2 = WorkspaceSourceItem(
            id = "s-2",
            workspaceId = "ws-q",
            filename = "paper2.md",
            fileType = "Markdown",
            status = SourceIndexStatus.QUEUED
        )
        var triggerClicks = 0
        val isIndexingState = androidx.compose.runtime.mutableStateOf(false)
        val sourcesState = androidx.compose.runtime.mutableStateOf(emptyList<WorkspaceSourceItem>())
        val statusMsgState = androidx.compose.runtime.mutableStateOf<String?>(null)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WorkspaceDetailScreen(
                    workspace = ws,
                    metadata = WorkspaceMetadata("ws-q"),
                    conversations = emptyList(),
                    conversationPreviews = emptyMap(),
                    pinnedConversationIds = emptySet(),
                    sources = sourcesState.value,
                    isIndexingSources = isIndexingState.value,
                    indexingStatusMessage = statusMsgState.value,
                    onBack = {},
                    onSelectConversation = {},
                    onNewChatInWorkspace = {},
                    onTogglePinConversation = {},
                    onRenameConversation = {},
                    onDeleteConversation = {},
                    onSaveSystemPrompt = {},
                    onToggleStrictIsolation = {},
                    onEditWorkspace = {},
                    onDeleteWorkspace = {},
                    onUploadSource = { _, _, _ -> },
                    onDeleteSource = {},
                    onTriggerIndexing = {
                        triggerClicks += 1
                        isIndexingState.value = true
                        statusMsgState.value = "Indexing triggered."
                    }
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_tab_sources").performClick()
        // Always visible alongside Add sources even with 0 sources!
        composeTestRule.onNodeWithTag("workspace_add_sources_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_index_now_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Index Now").assertIsDisplayed()

        // Shows queued count when queued files exist
        sourcesState.value = listOf(queued1, queued2)
        composeTestRule.onNodeWithText("Index Now (2)").assertIsDisplayed()

        composeTestRule.onNodeWithTag("workspace_index_now_button").performClick()
        assertEquals(1, triggerClicks)

        composeTestRule.onNodeWithText("Indexing...").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_indexing_status_pill").assertIsDisplayed()
    }

    @Test
    fun homeViewModel_triggerWorkspaceIndexingCallsEndpointAndRefreshesSources() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsName = "test_ws_trigger_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val store = RonovaServerStore(prefs)
        val server = MockWebServer()
        val triggerBodies = mutableListOf<JSONObject>()
        val sourcesGetCount = AtomicInteger(0)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.method == "GET" && request.path == "/api/workspaces" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("""{"workspaces":[{"id":"ws_idx_1","name":"Docs","strict_isolation":true}]}""")
                    request.method == "POST" && request.path == "/api/silverplace/trigger" -> {
                        triggerBodies.add(JSONObject(request.body.readUtf8()))
                        MockResponse().setResponseCode(200).setBody("""{"queued_count":0,"is_indexing":true}""")
                    }
                    request.method == "GET" && request.path == "/api/workspaces/ws_idx_1/sources" -> {
                        sourcesGetCount.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(
                            """{"sources":[{"id":"src-1","workspace_id":"ws_idx_1","filename":"guide.pdf","status":"indexed"}]}"""
                        )
                    }
                    request.method == "GET" && request.path == "/api/workspaces/ws_idx_1/map" -> {
                        MockResponse().setResponseCode(200).setBody(
                            """{"entries":[{"id":"map-1","source_id":"src-1","path":"guide.pdf","filename":"guide.pdf","type":"ocr","chunks":6}]}"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()

        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository(db.conversationDao(), db.messageDao())
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            wsRepo.ensureDefaultWorkspace()
            wsRepo.upsertWorkspaceWithId(id = "ws_idx_1", name = "Docs", createdAt = 1_000L)
            store.saveWorkspaceMetadata(
                WorkspaceMetadata(localWorkspaceId = "ws_idx_1", serverWorkspaceId = "ws_idx_1", name = "Docs")
            )
            store.saveWorkspaceSources(
                "ws_idx_1",
                listOf(
                    WorkspaceSourceItem(
                        id = "src-1",
                        workspaceId = "ws_idx_1",
                        filename = "guide.pdf",
                        fileType = "PDF",
                        status = SourceIndexStatus.QUEUED
                    )
                )
            )
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(baseUrl, isConnected = true, catalog = null)

            val viewModel = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store
            )
            pumpUntil {
                !viewModel.uiState.value.isSyncingWorkspaces &&
                    viewModel.uiState.value.workspaces.any { it.id == "ws_idx_1" }
            }

            viewModel.triggerWorkspaceIndexing("ws_idx_1")

            pumpUntil {
                triggerBodies.isNotEmpty() &&
                    sourcesGetCount.get() >= 1 &&
                    "ws_idx_1" !in viewModel.uiState.value.indexingWorkspaceIds &&
                    store.state.value.sourcesForWorkspace("ws_idx_1").firstOrNull()?.status == SourceIndexStatus.INDEXED
            }

            assertEquals("ws_idx_1", triggerBodies.first().getString("workspace_id"))
            assertEquals(
                SourceIndexStatus.INDEXED,
                store.state.value.sourcesForWorkspace("ws_idx_1").first().status
            )
            assertEquals(1, store.state.value.mapEntriesForWorkspace("ws_idx_1").size)
            assertEquals(WorkspaceMapEntryType.OCR, store.state.value.mapEntriesForWorkspace("ws_idx_1").first().entryType)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun settingsScreen_displaysSilverPlaceEnginesAndGlobalQueueTriggerButton() {
        var globalTriggered = false
        val serverState = RonovaServerState(
            isConnected = true,
            serverBaseUrl = "http://127.0.0.1:1234",
            indexingStatus = IndexingStatusResponse(
                queuedCount = 4,
                isIndexing = false,
                engines = listOf(
                    IndexingEngineInfo("text_embedding", "Text Embedding", "bge-m3", "/models/bge-m3", isReady = true),
                    IndexingEngineInfo("reranker", "Reranker", "bge-reranker-v2-m3", "/models/rerank", isReady = true),
                    IndexingEngineInfo("vision_embedding", "Vision Embedding", "siglip2", "/models/siglip2", isReady = false),
                    IndexingEngineInfo("ocr_engine", "OCR Engine", "tesseract", "/usr/bin/tesseract", isReady = true)
                )
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = serverState,
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onTriggerGlobalIndexing = {
                        globalTriggered = true
                        Result.success(Unit)
                    },
                    onBack = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("settings_silverplace_section").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Text Embedding").assertIsDisplayed()
        composeTestRule.onNodeWithText("bge-m3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Reranker").assertIsDisplayed()
        composeTestRule.onNodeWithText("bge-reranker-v2-m3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Vision Embedding").assertIsDisplayed()
        composeTestRule.onNodeWithText("siglip2").assertIsDisplayed()
        composeTestRule.onNodeWithText("OCR Engine").assertIsDisplayed()
        composeTestRule.onNodeWithText("tesseract").assertIsDisplayed()
        composeTestRule.onNodeWithText("Not Found").assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_start_indexing_queue_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Start SilverPlace Queue Now").assertIsDisplayed()
        composeTestRule.onNodeWithText("4 files waiting across workspaces").assertIsDisplayed()

        composeTestRule.onNodeWithTag("settings_start_indexing_queue_button").performClick()
        assertTrue(globalTriggered)
    }

    @Test
    fun settingsScreen_indexingCardExpandsSelectsModelAndAddsFolderPath() {
        var updatedEngineId: String? = null
        var updatedModel: String? = null
        var updatedPaths: List<String>? = null
        val serverState = RonovaServerState(
            isConnected = true,
            serverBaseUrl = "http://127.0.0.1:1234",
            indexingStatus = IndexingStatusResponse(
                queuedCount = 0,
                isIndexing = false,
                engines = listOf(
                    IndexingEngineInfo(
                        id = "text_embedding",
                        displayLabel = "Text Embedding",
                        modelName = "bge-m3",
                        path = "/models/bge-m3",
                        paths = listOf("/models/bge-m3"),
                        availableModels = listOf("bge-m3", "nomic-embed-text"),
                        isReady = true
                    ),
                    IndexingEngineInfo("reranker", "Reranker", "bge-reranker-v2-m3", "/models/rerank", isReady = true),
                    IndexingEngineInfo("vision_embedding", "Vision Embedding", "siglip2", "/models/siglip2", isReady = false),
                    IndexingEngineInfo("ocr_engine", "OCR Engine", "tesseract", "/usr/bin/tesseract", isReady = true)
                )
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                SettingsScreen(
                    currentSettings = AppSettings(),
                    serverState = serverState,
                    onOpenLocalProfile = {},
                    onOpenUsageAndContext = {},
                    onOpenRonovaServer = {},
                    onSavePersonaTraits = {},
                    onSaveGenerationPreferences = { _, _ -> },
                    onSaveAppSettings = {},
                    onUpdateIndexingConfig = { engineId, activeModel, paths ->
                        updatedEngineId = engineId
                        updatedModel = activeModel
                        updatedPaths = paths
                        Result.success(Unit)
                    },
                    onBack = {}
                )
            }
        }

        // Global button stays visible even when queuedCount == 0
        composeTestRule.onNodeWithTag("settings_start_indexing_queue_button").performScrollTo().assertIsDisplayed()

        // Expand Text Embedding card
        composeTestRule.onNodeWithTag("settings_indexing_engine_text_embedding").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("indexing_model_selector_text_embedding").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("indexing_add_path_text_embedding").performScrollTo().assertIsDisplayed()

        // Select another discovered model from dropdown
        composeTestRule.onNodeWithTag("indexing_model_selector_text_embedding").performClick()
        composeTestRule.onNodeWithTag("indexing_model_option_text_embedding_nomic-embed-text").performClick()
        assertEquals("text_embedding", updatedEngineId)
        assertEquals("nomic-embed-text", updatedModel)
        assertNull(updatedPaths)

        // Open Add Path / Folder dialog and save new path
        composeTestRule.onNodeWithTag("indexing_add_path_text_embedding").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("indexing_add_path_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("indexing_add_path_input").performTextInput("/models/custom")
        composeTestRule.onNodeWithTag("indexing_add_path_save_button").performClick()
        assertEquals("text_embedding", updatedEngineId)
        assertEquals(listOf("/models/bge-m3", "/models/custom"), updatedPaths)
    }

    @Test
    fun workspaceApiClient_updateIndexingConfigAndDeleteChat_sendExpectedRequests() = runTest {
        val rawStatus = """
            {
              "queued_count": 1,
              "is_indexing": false,
              "engines": {
                "text_embedding": {
                  "active_model": "nomic-embed-text",
                  "paths": ["/opt/models/emb", "/mnt/extra-models"],
                  "available_models": ["bge-m3", "nomic-embed-text"],
                  "ready": true
                }
              }
            }
        """.trimIndent()
        val parsedStatus = WorkspaceJsonParser.parseIndexingStatus(rawStatus)!!
        assertEquals("nomic-embed-text", parsedStatus.engines[0].modelName)
        assertEquals(listOf("/opt/models/emb", "/mnt/extra-models"), parsedStatus.engines[0].resolvedPaths)
        assertEquals(listOf("bge-m3", "nomic-embed-text"), parsedStatus.engines[0].resolvedAvailableModels)

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody(rawStatus))
            server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))

            val client = WorkspaceApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')

            val patched = client.updateSilverPlaceConfig(
                baseUrl = baseUrl,
                engineId = "text_embedding",
                activeModel = "nomic-embed-text",
                paths = listOf("/opt/models/emb", "/mnt/extra-models")
            ).getOrThrow()
            assertEquals("nomic-embed-text", patched!!.engines[0].modelName)

            val patchReq = server.takeRequest()
            assertEquals("PATCH", patchReq.method)
            assertEquals("/api/silverplace/config", patchReq.path)
            val patchJson = JSONObject(patchReq.body.readUtf8())
            assertEquals("text_embedding", patchJson.getString("engine"))
            assertEquals("nomic-embed-text", patchJson.getString("active_model"))
            assertEquals(2, patchJson.getJSONArray("paths").length())

            client.deleteChat(baseUrl, chatId = "chat-xyz").getOrThrow()
            val delReq = server.takeRequest()
            assertEquals("DELETE", delReq.method)
            assertEquals("/api/chats/chat-xyz", delReq.path)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun homeViewModel_syncedAndOfflinePendingDeletes_flushBeforeSyncAndNeverReappear() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefsName = "test_pending_deletes_${System.nanoTime()}"
        val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).apply { edit().clear().commit() }
        val store = RonovaServerStore(prefs)
        val requestLog = java.util.Collections.synchronizedList(mutableListOf<String>())
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                requestLog.add("${request.method} ${request.path}")
                return when {
                    request.method == "DELETE" && request.path?.startsWith("/api/") == true ->
                        MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
                    request.method == "GET" && request.path == "/api/workspaces" ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"workspaces":[{"id":"ws_keep","name":"Keep Me","strict_isolation":true}]}"""
                        )
                    else -> MockResponse().setResponseCode(200).setBody("""{"ok":true}""")
                }
            }
        }
        server.start()

        try {
            val wsRepo = WorkspaceRepository(db.workspaceDao())
            val convRepo = ConversationRepository(db.conversationDao(), db.messageDao())
            val endpointRepo = EndpointRepository(db.endpointProfileDao())
            wsRepo.ensureDefaultWorkspace()
            val wsOffline = wsRepo.upsertWorkspaceWithId("ws_offline_del", "Delete Offline", 1_000L)
            wsRepo.upsertWorkspaceWithId("ws_src_host", "Source Host", 1_500L)
            store.saveWorkspaceMetadata(
                WorkspaceMetadata(localWorkspaceId = "ws_src_host", serverWorkspaceId = "ws_src_host", name = "Source Host")
            )
            store.saveWorkspaceSources(
                "ws_src_host",
                listOf(
                    WorkspaceSourceItem(
                        id = "src_offline_1",
                        workspaceId = "ws_src_host",
                        filename = "temp.pdf",
                        fileType = "PDF",
                        status = SourceIndexStatus.INDEXED
                    )
                )
            )
            val convOffline = convRepo.createConversation("ws_src_host", "Offline Chat", "p1")

            val viewModel = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store
            )
            pumpUntil { viewModel.uiState.value.workspaces.any { it.id == "ws_offline_del" } }

            // Delete chat, source, and workspace while OFFLINE
            viewModel.deleteConversation(convOffline.id)
            viewModel.deleteWorkspaceSource("ws_src_host", "src_offline_1")
            viewModel.deleteWorkspace(wsOffline)

            pumpUntil { store.state.value.pendingDeletes.size == 3 }
            assertTrue(store.state.value.pendingDeletes.any { it.type == PendingDeleteType.CHAT && it.targetId == convOffline.id })
            assertTrue(store.state.value.pendingDeletes.any { it.type == PendingDeleteType.SOURCE && it.targetId == "src_offline_1" })
            assertTrue(store.state.value.pendingDeletes.any { it.type == PendingDeleteType.WORKSPACE && it.targetId == "ws_offline_del" })

            // Verify pendingDeletes persists across store re-load
            val reloadedStore = RonovaServerStore(context.getSharedPreferences(prefsName, Context.MODE_PRIVATE))
            assertEquals(3, reloadedStore.state.value.pendingDeletes.size)

            // Connect to server -> must flush all 3 DELETEs BEFORE GET /api/workspaces
            val baseUrl = server.url("/").toString().trimEnd('/')
            store.saveConnection(baseUrl, isConnected = true, catalog = null)

            pumpUntil {
                store.state.value.pendingDeletes.isEmpty() &&
                    !viewModel.uiState.value.isSyncingWorkspaces &&
                    requestLog.contains("GET /api/workspaces")
            }

            val idxGetWorkspaces = requestLog.indexOf("GET /api/workspaces")
            val idxDelChat = requestLog.indexOf("DELETE /api/chats/${convOffline.id}")
            val idxDelSource = requestLog.indexOf("DELETE /api/workspaces/ws_src_host/sources/src_offline_1")
            val idxDelWorkspace = requestLog.indexOf("DELETE /api/workspaces/ws_offline_del")
            assertTrue(idxDelChat in 0 until idxGetWorkspaces)
            assertTrue(idxDelSource in 0 until idxGetWorkspaces)
            assertTrue(idxDelWorkspace in 0 until idxGetWorkspaces)
            assertNull(wsRepo.getWorkspace("ws_offline_del"))
            assertNotNull(wsRepo.getWorkspace("ws_keep"))

            // Now test online immediate delete of a chat
            val convOnline = convRepo.createConversation("ws_keep", "Online Chat", "p1")
            viewModel.deleteConversation(convOnline.id)
            pumpUntil { requestLog.contains("DELETE /api/chats/${convOnline.id}") }
            assertTrue(store.state.value.pendingDeletes.isEmpty())
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun silverPlaceWorkspaceMap_parsesEntriesFetchesFromServerAndRendersZipTree() = runTest {
        val rawMapJson = """
            {
              "entries": [
                {
                  "id": "entry-1",
                  "source_id": "src-zip-1",
                  "archive_name": "dataset_pack.zip",
                  "path": "docs/readme.md",
                  "filename": "readme.md",
                  "type": "text",
                  "chunks": 12
                },
                {
                  "id": "entry-2",
                  "source_id": "src-zip-1",
                  "archive_name": "dataset_pack.zip",
                  "path": "diagrams/flow.png",
                  "filename": "flow.png",
                  "type": "image",
                  "chunk_count": 1
                },
                {
                  "id": "entry-3",
                  "source_id": "src-zip-1",
                  "archive_name": "dataset_pack.zip",
                  "path": "scans/receipt_scan.pdf",
                  "filename": "receipt_scan.pdf",
                  "type": "ocr",
                  "chunks": 4
                }
              ]
            }
        """.trimIndent()

        val parsedEntries = WorkspaceJsonParser.parseWorkspaceMap(rawMapJson)
        assertEquals(3, parsedEntries.size)
        assertEquals("docs/readme.md", parsedEntries[0].path)
        assertEquals(WorkspaceMapEntryType.TEXT, parsedEntries[0].entryType)
        assertEquals(12, parsedEntries[0].chunkCount)
        assertEquals(WorkspaceMapEntryType.IMAGE, parsedEntries[1].entryType)
        assertEquals(WorkspaceMapEntryType.OCR, parsedEntries[2].entryType)
        assertEquals(4, parsedEntries[2].chunkCount)

        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(200).setBody(rawMapJson))
            val client = WorkspaceApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')
            val fetched = client.fetchWorkspaceMap(baseUrl, workspaceId = "ws-zip").getOrThrow()
            assertEquals(3, fetched.size)
            val req = server.takeRequest()
            assertEquals("GET", req.method)
            assertEquals("/api/workspaces/ws-zip/map", req.path)
        } finally {
            server.shutdown()
        }

        val zipSource = WorkspaceSourceItem(
            id = "src-zip-1",
            workspaceId = "ws-zip",
            filename = "dataset_pack.zip",
            fileType = "Archive",
            status = SourceIndexStatus.INDEXED
        )
        val mdSource = WorkspaceSourceItem(
            id = "src-md-1",
            workspaceId = "ws-zip",
            filename = "notes.md",
            fileType = "Markdown",
            status = SourceIndexStatus.INDEXED
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WorkspaceDetailScreen(
                    workspace = Workspace(id = "ws-zip", name = "Archive Lab"),
                    metadata = WorkspaceMetadata("ws-zip"),
                    conversations = emptyList(),
                    conversationPreviews = emptyMap(),
                    pinnedConversationIds = emptySet(),
                    sources = listOf(zipSource, mdSource),
                    mapEntries = parsedEntries,
                    onBack = {},
                    onSelectConversation = {},
                    onNewChatInWorkspace = {},
                    onTogglePinConversation = {},
                    onRenameConversation = {},
                    onDeleteConversation = {},
                    onSaveSystemPrompt = {},
                    onToggleStrictIsolation = {},
                    onEditWorkspace = {},
                    onDeleteWorkspace = {},
                    onUploadSource = { _, _, _ -> },
                    onDeleteSource = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("workspace_tab_sources").performClick()
        // Only .zip source card shows View Map toggle
        composeTestRule.onNodeWithTag("workspace_source_view_map_src-zip-1").assertIsDisplayed()
        assertTrue(
            composeTestRule.onAllNodesWithText("View Map").fetchSemanticsNodes().size == 1
        )

        composeTestRule.onNodeWithTag("workspace_source_view_map_src-zip-1").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_source_map_tree_src-zip-1").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_map_entry_src-zip-1_0").performScrollTo()
        composeTestRule.onNodeWithText("docs/readme.md").assertIsDisplayed()
        composeTestRule.onNodeWithText("Text").assertIsDisplayed()
        composeTestRule.onNodeWithText("12 chunks").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_map_entry_src-zip-1_1").performScrollTo()
        composeTestRule.onNodeWithText("diagrams/flow.png").assertIsDisplayed()
        composeTestRule.onNodeWithText("Image").assertIsDisplayed()
        composeTestRule.onNodeWithText("1 chunk").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_map_entry_src-zip-1_2").performScrollTo()
        composeTestRule.onNodeWithText("scans/receipt_scan.pdf").assertIsDisplayed()
        composeTestRule.onNodeWithText("OCR").assertIsDisplayed()
        composeTestRule.onNodeWithText("4 chunks").assertIsDisplayed()
    }
}
