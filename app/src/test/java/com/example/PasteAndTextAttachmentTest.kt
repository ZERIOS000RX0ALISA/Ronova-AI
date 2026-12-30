package com.example

import android.content.Context
import android.net.Uri
import android.os.Looper
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.Attachment
import com.example.data.model.EndpointProfile
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.domain.adapter.OpenAICompatibleAdapter
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.ui.screens.chat.ChatViewModel
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PasteAndTextAttachmentTest {

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var convRepo: ConversationRepository
    private lateinit var endpointRepo: EndpointRepository
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        convRepo = ConversationRepository.create(db)
        endpointRepo = EndpointRepository(db.endpointProfileDao())
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        db.close()
    }

    private suspend fun pumpMainLooper() {
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        delay(20)
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun pasteUpTo16Lines_staysDirectlyInInputText_withoutConvertingToAttachment() = runBlocking {
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Paste 16 Lines Test",
            profileId = "default-profile"
        )
        val vm = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            appContext = context
        )

        val sixteenLines = (1..16).joinToString("\n") { idx -> "Line $idx" }
        vm.updateInputText(sixteenLines)

        assertEquals(sixteenLines, vm.uiState.value.inputText)
        assertTrue(vm.uiState.value.attachments.isEmpty())
        assertNull(vm.uiState.value.pasteNotice)
    }

    @Test
    fun pasteExceeding16Lines_convertsToPastedTextTxtAndSendsUtf8ContentToChatCompletions() = runBlocking {
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val profile = EndpointProfile(
            id = "ronova-paste-test",
            name = "Ronova",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = baseUrl,
            selectedModel = "qwen3"
        )
        endpointRepo.saveProfile(profile)
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Paste 17 Lines Test",
            profileId = profile.id
        )

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"Got pasted text.\"}}]}\n\n" +
                        "data: [DONE]\n\n"
                )
        )

        val vm = ChatViewModel(
            conversationId = conv.id,
            conversationRepository = convRepo,
            endpointRepository = endpointRepo,
            adapterFactory = { p -> OpenAICompatibleAdapter(p, isRonovaServer = true) },
            appContext = context
        )
        var tries = 0
        while (vm.uiState.value.currentProfile == null && tries < 100) {
            pumpMainLooper()
            tries++
        }

        val seventeenLines = (1..17).joinToString("\n") { idx ->
            "Line $idx: fun class notes item"
        }
        vm.updateInputText(seventeenLines)

        assertEquals("", vm.uiState.value.inputText)
        assertEquals(1, vm.uiState.value.attachments.size)
        val pastedAtt = vm.uiState.value.attachments.first()
        assertEquals("pasted_text.txt", pastedAtt.name)
        assertEquals(seventeenLines, pastedAtt.extractedText)
        assertNotNull(vm.uiState.value.pasteNotice)

        vm.sendMessage()
        tries = 0
        while ((vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id).size < 2) && tries < 150) {
            pumpMainLooper()
            tries++
        }

        val recorded = server.takeRequest()
        assertTrue(recorded.path!!.endsWith("/v1/chat/completions"))
        val bodyJson = JSONObject(recorded.body.readUtf8())
        val messages = bodyJson.getJSONArray("messages")
        val lastMsg = messages.getJSONObject(messages.length() - 1)
        val rawContent = lastMsg.get("content")
        assertTrue(rawContent is String)
        val contentStr = rawContent as String
        assertTrue(contentStr.contains("[Attached File: pasted_text.txt]\n$seventeenLines\n[/Attached File]"))

        val savedUser = convRepo.getMessagesList(conv.id).first { it.role == "user" }
        assertEquals("Please analyze the attached file.", savedUser.content)
        assertEquals(listOf("pasted_text.txt"), savedUser.attachments.map { it.name })
    }

    @Test
    fun attachedPlainTextAndCodeFilesUpTo32Kb_inlineUtf8InChatCompletionsStringContent_whileUiRemainsClean() = runBlocking {
        val baseUrl = server.url("/v1").toString().trimEnd('/')
        val profile = EndpointProfile(
            id = "ronova-local",
            name = "Ronova",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = baseUrl,
            selectedModel = "qwen3"
        )
        endpointRepo.saveProfile(profile)
        val conv = convRepo.createConversation(
            workspaceId = AppDatabase.DEFAULT_WORKSPACE_ID,
            title = "Code File Chat",
            profileId = profile.id
        )

        val tempDir = File(context.cacheDir, "attach_test_${System.nanoTime()}").apply { mkdirs() }
        try {
            val filesToContent = linkedMapOf(
                "notes.txt" to "Plain text line 1\nPlain text line 2 — UTF-8 ✓",
                "README.md" to "# Project\n\n- Item A\n- Item B",
                "config.json" to "{\n  \"mode\": \"fast\",\n  \"retries\": 3\n}",
                "metrics.csv" to "name,score\nalpha,98\nbeta,92",
                "main.rs" to "fn main() {\n    println!(\"Hello from Rust\");\n}",
                "script.py" to "def greet(name: str) -> str:\n    return f\"Hi {name}\""
            )

            val uris = filesToContent.map { (name, body) ->
                val f = File(tempDir, name)
                f.writeText(body, Charsets.UTF_8)
                Uri.fromFile(f)
            }

            server.enqueue(
                MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "text/event-stream")
                    .setBody(
                        "data: {\"choices\":[{\"delta\":{\"content\":\"Analyzed all files.\"}}]}\n\n" +
                            "data: [DONE]\n\n"
                    )
            )

            val vm = ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { p -> OpenAICompatibleAdapter(p, isRonovaServer = true) },
                appContext = context
            )
            var tries = 0
            while (vm.uiState.value.currentProfile == null && tries < 100) {
                pumpMainLooper()
                tries++
            }

            vm.handleDocumentsPicked(context, uris)
            tries = 0
            while (vm.uiState.value.attachments.size < filesToContent.size && tries < 100) {
                pumpMainLooper()
                tries++
            }
            assertEquals(filesToContent.size, vm.uiState.value.attachments.size)

            // Send with empty text box -> UI saves clean prompt, API receives actual file contents
            vm.sendMessage()
            tries = 0
            while ((vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id).size < 2) && tries < 150) {
                pumpMainLooper()
                tries++
            }

            val recorded = server.takeRequest()
            assertTrue(recorded.path!!.endsWith("/v1/chat/completions"))
            val bodyJson = JSONObject(recorded.body.readUtf8())
            val messages = bodyJson.getJSONArray("messages")
            val lastMsg = messages.getJSONObject(messages.length() - 1)
            assertEquals("user", lastMsg.getString("role"))

            // Must be a plain JSON String, NOT a JSONArray
            val rawContent = lastMsg.get("content")
            assertTrue("Expected content to be a String but was ${rawContent::class.java}", rawContent is String)
            val contentStr = rawContent as String
            assertFalse(contentStr == "Please analyze the attached files.")

            filesToContent.forEach { (fileName, fileBody) ->
                val expectedBlock = "[Attached File: $fileName]\n$fileBody\n[/Attached File]"
                assertTrue("Missing block for $fileName in content:\n$contentStr", contentStr.contains(expectedBlock))
            }

            // Room/UI message stays clean: chip metadata only, no raw file dump inside visible bubble
            val savedMsgs = convRepo.getMessagesList(conv.id)
            val savedUser = savedMsgs.first { it.role == "user" }
            assertEquals("Please analyze the attached files.", savedUser.content)
            assertFalse(savedUser.content.contains("[Attached File:"))
            assertEquals(filesToContent.size, savedUser.attachments.size)
            assertEquals(
                filesToContent.keys.toList(),
                savedUser.attachments.map { it.name }
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun mixedImageAndTextFile_usesContentArrayWithImageUrlAndWrappedTextBlock() {
        val profile = EndpointProfile(
            id = "openai-test",
            name = "Test",
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = "https://api.example.com/v1",
            selectedModel = "gpt-4o"
        )
        val adapter = OpenAICompatibleAdapter(profile, isRonovaServer = true)
        val imgAtt = Attachment(
            name = "photo.png",
            mimeType = "image/png",
            sizeBytes = 128,
            base64Data = "iVBORw0KGgo=",
            isImage = true
        )
        val rsAtt = Attachment(
            name = "lib.rs",
            mimeType = "text/plain",
            sizeBytes = 32,
            extractedText = "pub fn add(a: i32, b: i32) -> i32 { a + b }",
            isImage = false
        )

        val payload = adapter.buildStreamingRequestPayload(
            UnifiedChatRequest(
                messages = listOf(
                    UnifiedMessage(
                        role = "user",
                        content = "Compare image and code",
                        attachments = listOf(imgAtt, rsAtt)
                    )
                ),
                model = "gpt-4o",
                isRonovaServer = true
            )
        )

        val msgObj = payload.getJSONArray("messages").getJSONObject(0)
        val contentArr = msgObj.get("content")
        assertTrue(contentArr is JSONArray)
        val arr = contentArr as JSONArray
        assertEquals(2, arr.length())
        assertEquals("image_url", arr.getJSONObject(0).getString("type"))
        val textPart = arr.getJSONObject(1).getString("text")
        assertTrue(
            textPart.contains("[Attached File: lib.rs]\npub fn add(a: i32, b: i32) -> i32 { a + b }\n[/Attached File]")
        )
    }

    @Test
    fun fileBoundary32Kb_exact32KbIsInlined_andOver32KbIsExcluded() {
        val exact32Kb = "a".repeat(32 * 1024)
        val exactAtt = Attachment(
            name = "exact.txt",
            mimeType = "text/plain",
            sizeBytes = exact32Kb.toByteArray(Charsets.UTF_8).size.toLong(),
            extractedText = exact32Kb,
            isImage = false
        )
        assertTrue(RonovaContextWindowBuilder.shouldInlineTextAttachment(exactAtt))

        val oversized = "a".repeat(32 * 1024 + 1)
        val oversizedAtt = Attachment(
            name = "big.txt",
            mimeType = "text/plain",
            sizeBytes = oversized.toByteArray(Charsets.UTF_8).size.toLong(),
            extractedText = oversized,
            isImage = false
        )
        assertFalse(RonovaContextWindowBuilder.shouldInlineTextAttachment(oversizedAtt))
    }
}
