package com.example

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Workspace
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.workspaces.SilverPlaceProgressEvent
import com.example.domain.workspaces.SourceIndexStatus
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.domain.workspaces.WorkspaceJsonParser
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceSourceItem
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.theme.RonovaTheme
import com.example.ui.workspaces.WorkspaceDetailScreen
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RonovaSilverPlaceProgressTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun workspaceJsonParser_parsesSilverPlaceProgressEventAndSourceFallback() {
        val ssePayload = """
            {
              "workspace_id": "ws-alpha",
              "source_id": "src-42",
              "filename": "archive.zip",
              "status": "indexing",
              "percent": 45,
              "processed": 9,
              "total": 20,
              "current_entry": "docs/architecture.md"
            }
        """.trimIndent()
        val parsedEvent = WorkspaceJsonParser.parseSilverPlaceProgressEvent(ssePayload)
        assertNotNull(parsedEvent)
        assertEquals("ws-alpha", parsedEvent!!.workspaceId)
        assertEquals("src-42", parsedEvent.sourceId)
        assertEquals(SourceIndexStatus.INDEXING, parsedEvent.status)
        assertEquals(45, parsedEvent.resolvedPercent)
        assertEquals(9, parsedEvent.processed)
        assertEquals(20, parsedEvent.total)
        assertEquals("docs/architecture.md", parsedEvent.currentEntry)
        assertEquals("45% (9/20) • docs/architecture.md", parsedEvent.formatCompactSubtitle())

        // Fractional progress ratio + nested progress payload + inferred percent
        val nestedPayload = """
            {
              "source_id": "src-99",
              "progress": {
                "processed": 3,
                "total": 10,
                "current_entry": "spec.pdf"
              }
            }
        """.trimIndent()
        val nestedEvent = WorkspaceJsonParser.parseSilverPlaceProgressEvent(nestedPayload)
        assertNotNull(nestedEvent)
        assertEquals(SourceIndexStatus.INDEXING, nestedEvent!!.status)
        assertEquals(30, nestedEvent.resolvedPercent)
        assertEquals("30% (3/10) • spec.pdf", nestedEvent.formatCompactSubtitle())

        // Fallback progress embedded directly inside source payload
        val sources = WorkspaceJsonParser.parseSourcesList(
            """
            {
              "sources": [
                {
                  "id": "src-fallback",
                  "filename": "notes.md",
                  "status": "indexing",
                  "progress": 0.65,
                  "processed_count": 13,
                  "total_count": 20,
                  "current_entry": "chunk_13.txt"
                }
              ]
            }
            """.trimIndent(),
            fallbackWorkspaceId = "ws-alpha"
        )
        assertEquals(1, sources.size)
        val fallback = sources.first().toFallbackProgressEvent()
        assertNotNull(fallback)
        assertEquals(65, fallback!!.resolvedPercent)
        assertEquals("65% (13/20) • chunk_13.txt", fallback.formatCompactSubtitle())
    }

    @Test
    fun workspaceApiClient_observeSilverPlaceProgressParsesSseAndFallsBackCleanly() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.path?.startsWith("/api/silverplace/events") == true -> {
                        val sseBody = buildString {
                            append(": heartbeat\n\n")
                            append("event: silverplace_progress\n")
                            append("""data: {"workspace_id":"ws-1","source_id":"src-1","status":"indexing","percent":25,"processed":5,"total":20,"current_entry":"part_a.md"}""")
                            append("\n\n")
                            append("event: other_event\n")
                            append("""data: {"ignored":true}""")
                            append("\n\n")
                            append("event: silverplace_progress\n")
                            append("""data: {"workspace_id":"ws-1","source_id":"src-1","status":"indexed","percent":100,"processed":20,"total":20}""")
                            append("\n\n")
                        }
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setBody(sseBody)
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        try {
            val client = WorkspaceApiClient()
            val baseUrl = server.url("/").toString().trimEnd('/')
            val events = client.observeSilverPlaceProgress(baseUrl, workspaceId = "ws-1").toList()
            assertEquals(2, events.size)
            assertEquals(SourceIndexStatus.INDEXING, events[0].status)
            assertEquals(25, events[0].resolvedPercent)
            assertEquals("part_a.md", events[0].currentEntry)
            assertEquals(SourceIndexStatus.INDEXED, events[1].status)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun homeViewModel_appliesSilverPlaceSseProgressAndTransitionsSourceStates() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val prefs = context.getSharedPreferences("test_sp_sse_${System.nanoTime()}", Context.MODE_PRIVATE)
            .apply { edit().clear().commit() }
        val store = RonovaServerStore(prefs)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when {
                    request.method == "GET" && request.path == "/api/workspaces" ->
                        MockResponse().setResponseCode(200)
                            .setBody("""{"workspaces":[{"id":"ws_sse","name":"Lab"}]}""")
                    request.method == "GET" && request.path?.startsWith("/api/silverplace/events") == true ->
                        MockResponse()
                            .setResponseCode(200)
                            .setHeader("Content-Type", "text/event-stream")
                            .setBody(
                                "event: silverplace_progress\n" +
                                    """data: {"workspace_id":"ws_sse","source_id":"src-1","status":"indexing","percent":55,"processed":11,"total":20,"current_entry":"chapter_11.md"}""" +
                                    "\n\n"
                            )
                    request.method == "POST" && request.path == "/api/silverplace/trigger" ->
                        MockResponse().setResponseCode(200)
                            .setBody("""{"queued_count":1,"is_indexing":true}""")
                    request.method == "GET" && request.path == "/api/workspaces/ws_sse/sources" ->
                        MockResponse().setResponseCode(200).setBody(
                            """{"sources":[{"id":"src-1","workspace_id":"ws_sse","filename":"book.zip","status":"indexing"}]}"""
                        )
                    request.method == "GET" && request.path == "/api/workspaces/ws_sse/map" ->
                        MockResponse().setResponseCode(200).setBody("""{"entries":[]}""")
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
            wsRepo.upsertWorkspaceWithId(id = "ws_sse", name = "Lab", createdAt = 1_000L)
            store.saveWorkspaceMetadata(
                WorkspaceMetadata(localWorkspaceId = "ws_sse", serverWorkspaceId = "ws_sse", name = "Lab")
            )
            store.saveWorkspaceSources(
                "ws_sse",
                listOf(
                    WorkspaceSourceItem(
                        id = "src-1",
                        workspaceId = "ws_sse",
                        filename = "book.zip",
                        fileType = "Archive",
                        status = SourceIndexStatus.INDEXING
                    )
                )
            )
            store.saveConnection(server.url("/").toString().trimEnd('/'), isConnected = true, catalog = null)

            val viewModel = HomeViewModel(
                workspaceRepository = wsRepo,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                ronovaServerStore = store
            )
            pumpUntil {
                viewModel.uiState.value.workspaces.any { it.id == "ws_sse" }
            }

            viewModel.refreshWorkspaceSources("ws_sse")
            pumpUntil {
                viewModel.uiState.value.sourceProgressById["src-1"]?.resolvedPercent == 55
            }

            val activeProgress = viewModel.uiState.value.sourceProgressById["src-1"]
            assertNotNull(activeProgress)
            assertEquals("55% (11/20) • chapter_11.md", activeProgress!!.formatCompactSubtitle())

            // Simulate completion event transitioning to FAILED with error
            viewModel.applySilverPlaceProgressEvent(
                "ws_sse",
                SilverPlaceProgressEvent(
                    workspaceId = "ws_sse",
                    sourceId = "src-1",
                    status = SourceIndexStatus.FAILED,
                    errorMessage = "Corrupt PDF stream at page 12"
                )
            )
            assertNull(viewModel.uiState.value.sourceProgressById["src-1"])
            val failedSource = store.state.value.sourcesForWorkspace("ws_sse").first()
            assertEquals(SourceIndexStatus.FAILED, failedSource.status)
            assertEquals("Corrupt PDF stream at page 12", failedSource.errorMessage)
        } finally {
            server.shutdown()
            db.close()
        }
    }

    @Test
    fun workspaceDetailScreen_rendersSlimProgressBarAndIndexedAndFailedStates() {
        val ws = Workspace(id = "ws-ui", name = "SilverPlace UI")
        val initialSources = listOf(
            WorkspaceSourceItem(
                id = "s-idx",
                workspaceId = "ws-ui",
                filename = "corpus.zip",
                fileType = "Archive",
                status = SourceIndexStatus.INDEXING
            ),
            WorkspaceSourceItem(
                id = "s-done",
                workspaceId = "ws-ui",
                filename = "readme.md",
                fileType = "Markdown",
                status = SourceIndexStatus.INDEXED
            ),
            WorkspaceSourceItem(
                id = "s-err",
                workspaceId = "ws-ui",
                filename = "broken.pdf",
                fileType = "PDF",
                status = SourceIndexStatus.FAILED,
                errorMessage = "OCR worker timed out"
            )
        )
        val sourcesState = mutableStateOf(initialSources)
        val progressMapState = mutableStateOf(
            mapOf(
                "s-idx" to SilverPlaceProgressEvent(
                    workspaceId = "ws-ui",
                    sourceId = "s-idx",
                    filename = "corpus.zip",
                    status = SourceIndexStatus.INDEXING,
                    percent = 45,
                    processed = 9,
                    total = 20,
                    currentEntry = "docs/architecture.md"
                )
            )
        )

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                WorkspaceDetailScreen(
                    workspace = ws,
                    metadata = WorkspaceMetadata("ws-ui"),
                    conversations = emptyList(),
                    conversationPreviews = emptyMap(),
                    pinnedConversationIds = emptySet(),
                    sources = sourcesState.value,
                    sourceProgressById = progressMapState.value,
                    isIndexingSources = true,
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
        composeTestRule.waitForIdle()

        // While indexing: Index Now button shows Indexing... 45% and card displays progress bar + compact subtitle
        composeTestRule.onNodeWithText("Indexing... 45%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_source_progress_bar_s-idx").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_source_progress_subtitle_s-idx").assertIsDisplayed()
        composeTestRule.onNodeWithText("45% (9/20) • docs/architecture.md").assertIsDisplayed()

        // Indexed card hides progress bar and shows Indexed badge
        composeTestRule.onNodeWithTag("workspace_sources_list").performScrollToKey("s-done")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_source_progress_bar_s-done").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspace_source_status_badge_s-done").assertIsDisplayed()
        composeTestRule.onNodeWithText("Indexed").assertIsDisplayed()

        // Failed card hides progress bar, shows Failed badge, and reveals error message on tap
        composeTestRule.onNodeWithTag("workspace_sources_list").performScrollToKey("s-err")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_source_progress_bar_s-err").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspace_source_failed_badge_s-err").assertIsDisplayed()
        composeTestRule.onNodeWithTag("workspace_source_error_detail_s-err").assertDoesNotExist()

        composeTestRule.onNodeWithTag("workspace_source_failed_badge_s-err").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_source_error_detail_s-err")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("OCR worker timed out").assertIsDisplayed()

        // When indexing finishes -> source becomes indexed and progress bar hides
        sourcesState.value = initialSources.map { src ->
            if (src.id == "s-idx") src.copy(status = SourceIndexStatus.INDEXED) else src
        }
        progressMapState.value = emptyMap()
        composeTestRule.onNodeWithTag("workspace_sources_list").performScrollToKey("s-idx")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("workspace_source_progress_bar_s-idx").assertDoesNotExist()
        composeTestRule.onNodeWithTag("workspace_source_status_badge_s-idx").assertIsDisplayed()
    }

    private fun pumpUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            if (condition()) return
            Thread.sleep(20L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertTrue("Condition was not met within ${timeoutMs}ms", condition())
    }
}
