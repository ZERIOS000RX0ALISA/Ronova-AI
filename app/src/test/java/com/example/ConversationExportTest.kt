package com.example

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Attachment
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.ProfileCategory
import com.example.data.model.Workspace
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.export.ConversationExporter
import com.example.domain.export.ExportFormat
import com.example.domain.export.ExportTraceData
import com.example.domain.generation.RonovaGenerationManager
import com.example.ui.dialog.ExportChatDialog
import com.example.ui.screens.chat.ChatViewModel
import com.example.ui.screens.chat.RonovaNavigationDrawerSheet
import com.example.ui.screens.chat.prepareShareExportIntent
import com.example.ui.screens.chat.writeExportedConversationToUri
import com.example.ui.theme.RonovaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ConversationExportTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        clearFileProviderCache()
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        clearFileProviderCache()
    }

    private fun clearFileProviderCache() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            field.isAccessible = true
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun buildExportFileName_sanitizesReservedCharsAndPreservesArabicUnicode() {
        val fixedCal = java.util.Calendar.getInstance().apply {
            set(2026, java.util.Calendar.DECEMBER, 26, 10, 15, 0)
        }.timeInMillis

        assertEquals(
            "BS-04_2026-12-26.md",
            ConversationExporter.buildExportFileName("BS-04", ExportFormat.MARKDOWN, fixedCal)
        )
        assertEquals(
            "BS-04_2026-12-26.html",
            ConversationExporter.buildExportFileName("BS-04", ExportFormat.HTML, fixedCal)
        )
        assertEquals(
            "مناقشة_مشروع_الذكاء_2026-12-26.md",
            ConversationExporter.buildExportFileName("مناقشة: مشروع / الذكاء*", ExportFormat.MARKDOWN, fixedCal)
        )
        assertEquals(
            "ronova_chat_2026-12-26.html",
            ConversationExporter.buildExportFileName("///:::***", ExportFormat.HTML, fixedCal)
        )
    }

    @Test
    fun exportMarkdown_includesHeaderAttachmentsCollapsibleThinkingToolMiyoStepsAndRawSyntax() {
        val conv = Conversation(
            id = "conv-1",
            workspaceId = "ws-1",
            title = "BS-04 Architecture",
            endpointProfileId = "p-1"
        )
        val userMsg = Message(
            id = "m-1",
            conversationId = conv.id,
            role = "user",
            content = "Analyze shader.glsl and recall Miyo notes.\n```glsl\nvoid main() {}\n```",
            attachments = listOf(
                Attachment(
                    id = "att-1",
                    name = "shader.glsl",
                    mimeType = "text/plain",
                    sizeBytes = 2048,
                    base64Data = "U0hBREVSX0JJTkFSWV9CTE9CX0RBUkE="
                )
            ),
            createdAt = 1_700_000_000_000L
        )
        val assistantMsg = Message(
            id = "m-2",
            conversationId = conv.id,
            role = "assistant",
            content = "Here is the summary.\n\nSources:\n- [Miyo Note #4] Shader pipeline spec\n\n```kotlin\nval x = 42\n```",
            reasoningContent = "1. **Inspect Shader:** checking uniforms\nmiyo_search(query=\"shader pipeline\", scope=\"workspace\", status=\"hit:1\")\n<tool_call>{\"name\":\"inspect_ast\",\"args\":{\"file\":\"shader.glsl\"}}</tool_call>",
            thoughtDurationSeconds = 8,
            createdAt = 1_700_000_005_000L
        )

        val exported = ConversationExporter.export(
            data = ExportTraceData(
                conversation = conv,
                messages = listOf(assistantMsg, userMsg), // intentionally unsorted to test chronological sort
                modelName = "Qwen3.5-35B-A3B",
                workspaceName = "Graphics Lab",
                exportedAtMs = 1_700_000_010_000L
            ),
            format = ExportFormat.MARKDOWN
        )

        val md = exported.content
        assertTrue(md.contains("# BS-04 Architecture"))
        assertTrue(md.contains("**Workspace:** Graphics Lab"))
        assertTrue(md.contains("**Model:** `Qwen3.5-35B-A3B`"))
        assertTrue(md.contains("**Messages:** 2"))

        // Chronological order: User precedes Assistant
        assertTrue(md.indexOf("## User") in 0 until md.indexOf("## Assistant"))

        // Attachment listed compactly without leaking base64 binary blob
        assertTrue(md.contains("shader.glsl (text/plain, 2 KB)"))
        assertFalse(md.contains("U0hBREVSX0JJTkFSWV9CTE9CX0RBUkE="))

        // Thinking collapsible block + raw markdown syntax preserved
        assertTrue(md.contains("<details>"))
        assertTrue(md.contains("<summary>Thinking (8s)</summary>"))
        assertTrue(md.contains("1. **Inspect Shader:** checking uniforms"))
        assertTrue(md.contains("```glsl\nvoid main() {}\n```"))
        assertTrue(md.contains("```kotlin\nval x = 42\n```"))

        // Tool Calls / SilverPlace Steps section extracted cleanly
        assertTrue(md.contains("<summary>Tool Calls / SilverPlace Steps"))
        assertTrue(md.contains("miyo_search(query=\"shader pipeline\", scope=\"workspace\", status=\"hit:1\")"))
        assertTrue(md.contains("<tool_call>{\"name\":\"inspect_ast\",\"args\":{\"file\":\"shader.glsl\"}}</tool_call>"))
    }

    @Test
    fun exportHtml_producesSelfContainedObsidianCrimsonRtlReadyArchiveWithEscaping() {
        val conv = Conversation(
            id = "conv-ar",
            workspaceId = "ws-1",
            title = "اختبار <script>alert(1)</script>",
            endpointProfileId = "p-1"
        )
        val userMsg = Message(
            id = "m-1",
            conversationId = conv.id,
            role = "user",
            content = "مرحبا Ronova، اشرح لي `miyo_search` مع <tag>.",
            createdAt = 1_700_000_000_000L
        )
        val assistantMsg = Message(
            id = "m-2",
            conversationId = conv.id,
            role = "assistant",
            content = "إليك المثال:\n```kotlin\nprintln(\"أهلا <world>\")\n```",
            reasoningContent = "تحليل الطلب...\nmiyo_search(query=\"test\", scope=\"global\")",
            thoughtDurationSeconds = 4,
            createdAt = 1_700_000_001_000L
        )

        val exported = ConversationExporter.export(
            data = ExportTraceData(
                conversation = conv,
                messages = listOf(userMsg, assistantMsg),
                modelName = "Ronova-Astra",
                workspaceName = "Default Workspace"
            ),
            format = ExportFormat.HTML
        )

        val html = exported.content
        assertTrue(html.startsWith("<!DOCTYPE html>"))
        // No external CDN dependencies
        assertFalse(html.contains("http://"))
        assertFalse(html.contains("https://"))

        // Ronova Obsidian & Crimson palette present
        assertTrue(html.contains("#070609"))
        assertTrue(html.contains("#120E14"))
        assertTrue(html.contains("#C81D35"))

        // RTL/LTR auto direction & collapsible blocks & styled pre/code
        assertTrue(html.contains("dir=\"auto\""))
        assertTrue(html.contains("<details class=\"thinking-block\">"))
        assertTrue(html.contains("Thinking (4s)"))
        assertTrue(html.contains("<details class=\"tool-block\">"))
        assertTrue(html.contains("<pre><span class=\"code-lang\">kotlin</span><code>"))

        // Script injection & raw tags escaped cleanly
        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(html.contains("&lt;tag&gt;"))
    }

    @Test
    fun chatViewModel_buildExportFileLoadsAnyConversationAndShareHelperCreatesFileProviderIntent() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val endpointRepo = EndpointRepository(db.endpointProfileDao())
        val workspaceRepo = WorkspaceRepository(db.workspaceDao())
        val convRepo = ConversationRepository.create(db)

        val ws = workspaceRepo.createWorkspace("Research")
        val profile = EndpointProfile(
            id = "p-exp",
            name = "Astra Local",
            category = ProfileCategory.ASTRA,
            baseUrl = "http://localhost:1234/v1",
            selectedModel = "qwen3-coder-30b"
        )
        endpointRepo.saveProfile(profile)

        val activeConv = convRepo.createConversation(ws.id, "Active Chat", profile.id)
        val otherConv = convRepo.createConversation(ws.id, "Archive Chat", profile.id)
        convRepo.addMessage(
            conversationId = otherConv.id,
            role = "user",
            content = "How does Miyo work?"
        )
        convRepo.addMessage(
            conversationId = otherConv.id,
            role = "assistant",
            content = "Miyo indexes long-term facts.",
            reasoningContent = "Recalling Miyo architecture",
            thoughtDurationSeconds = 3
        )

        val vm = ChatViewModel(
            conversationId = activeConv.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            generationManager = RonovaGenerationManager(dispatcher = testDispatcher),
            workspaceRepository = workspaceRepo
        )
        advanceUntilIdle()

        val exportedHtml = runBlocking { vm.buildExportFile(otherConv, ExportFormat.HTML) }
        assertTrue(exportedHtml.fileName.startsWith("Archive_Chat_"))
        assertTrue(exportedHtml.fileName.endsWith(".html"))
        assertTrue(exportedHtml.content.contains("How does Miyo work?"))
        assertTrue(exportedHtml.content.contains("Recalling Miyo architecture"))
        assertTrue(exportedHtml.content.contains("Miyo indexes long-term facts."))
        assertTrue(exportedHtml.content.contains("qwen3-coder-30b"))
        assertTrue(exportedHtml.content.contains("Research"))

        // Share helper writes under cacheDir/exported_chats and produces FileProvider chooser Intent
        val shareIntent = runBlocking { prepareShareExportIntent(context, exportedHtml).getOrThrow() }
        assertEquals(Intent.ACTION_CHOOSER, shareIntent.action)
        val innerSend = shareIntent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(innerSend)
        assertEquals(Intent.ACTION_SEND, innerSend!!.action)
        assertEquals("text/html", innerSend.type)
        val streamUri = innerSend.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        assertNotNull(streamUri)
        assertEquals("content", streamUri!!.scheme)
        assertTrue(File(File(context.cacheDir, "exported_chats"), exportedHtml.fileName).exists())

        // Write-to-URI helper writes full UTF-8 content
        val destFile = File(context.cacheDir, "exported_chats/direct_save_test.html")
        val saveResult = runBlocking {
            writeExportedConversationToUri(context, Uri.fromFile(destFile), exportedHtml)
        }
        assertTrue(saveResult.isSuccess)
        assertEquals(exportedHtml.content, destFile.readText(Charsets.UTF_8))

        db.close()
    }

    @Test
    fun navigationDrawerMenu_includesExportAlongsidePinRenameDelete_andDialogTriggersActions() {
        val conv = Conversation(
            id = "c-exp",
            workspaceId = "ws-1",
            title = "BS-04",
            endpointProfileId = "p-1"
        )
        var exportedConv: Conversation? = null
        var savedFormat: ExportFormat? = null
        var sharedFormat: ExportFormat? = null
        var showDialog by androidx.compose.runtime.mutableStateOf(false)

        composeTestRule.setContent {
            RonovaTheme(darkTheme = true) {
                RonovaNavigationDrawerSheet(
                    currentConversationId = conv.id,
                    currentProfile = null,
                    totalEndpointsCount = 0,
                    workspaces = listOf(Workspace("ws-1", "Default Workspace")),
                    currentWorkspace = Workspace("ws-1", "Default Workspace"),
                    conversations = listOf(conv),
                    onCloseDrawer = {},
                    onNewChat = {},
                    onSelectConversation = {},
                    onRenameConversation = {},
                    onDeleteConversation = {},
                    onExportConversation = {
                        exportedConv = it
                        showDialog = true
                    },
                    onSelectWorkspace = {},
                    onOpenCreateWorkspace = {},
                    onNavigateToAddModel = {},
                    onOpenSettings = {}
                )

                if (showDialog && exportedConv != null) {
                    ExportChatDialog(
                        conversation = exportedConv!!,
                        onSaveToDevice = { savedFormat = it },
                        onShare = { sharedFormat = it },
                        onDismiss = { showDialog = false }
                    )
                }
            }
        }

        // Long-press chat row and verify Pin, Rename, Export, Delete exist
        composeTestRule.onNodeWithTag("drawer_conversation_c-exp").assertIsDisplayed().performTouchInput { longClick() }
        composeTestRule.onNodeWithText("Pin").assertIsDisplayed()
        composeTestRule.onNodeWithText("Rename").assertIsDisplayed()
        composeTestRule.onNodeWithText("Delete").assertIsDisplayed()
        composeTestRule.onNodeWithTag("drawer_export_conversation_c-exp").assertIsDisplayed().performClick()

        assertEquals("c-exp", exportedConv?.id)

        // Export dialog opens with Markdown & HTML choices and preview filename
        val dateSuffix = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        composeTestRule.onNodeWithTag("export_chat_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("BS-04_${dateSuffix}.md").assertIsDisplayed()

        // Share Markdown
        composeTestRule.onNodeWithTag("export_share_button").performClick()
        assertEquals(ExportFormat.MARKDOWN, sharedFormat)

        // Switch to HTML & Save to Device
        composeTestRule.onNodeWithTag("export_format_HTML").performClick()
        composeTestRule.onNodeWithText("BS-04_${dateSuffix}.html").assertIsDisplayed()
        composeTestRule.onNodeWithTag("export_save_to_device_button").performClick()
        assertEquals(ExportFormat.HTML, savedFormat)
    }
}
