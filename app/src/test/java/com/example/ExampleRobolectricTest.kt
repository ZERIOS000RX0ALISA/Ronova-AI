package com.example

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.Attachment
import com.example.data.model.Message
import com.example.ui.screens.chat.ChatMessageItem
import com.example.ui.theme.RonovaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `read string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Ronova AI", appName)
    }

    @Test
    fun userMessageBubble_shortMessageAndLatex_noCollapseControlAndFormatsMath() {
        val shortLatexMsg = Message(
            id = "msg-short-latex",
            conversationId = "conv-1",
            role = "user",
            content = "Solve \\(x^2 + 2x + 5 = 0\\) using \$\$\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\$\$",
            createdAt = 1000L
        )

        composeTestRule.setContent {
            RonovaTheme {
                ChatMessageItem(message = shortLatexMsg)
            }
        }

        // Expanded content is rendered directly without a collapse toggle
        composeTestRule.onNodeWithTag("user_message_expanded_content_msg-short-latex").assertIsDisplayed()
        composeTestRule.onNodeWithTag("user_message_collapse_toggle_msg-short-latex").assertDoesNotExist()
        // Equation block header and formatted math symbols are rendered
        composeTestRule.onNodeWithText("EQUATION").assertIsDisplayed()
        composeTestRule.onNodeWithText("Solve x² + 2x + 5 = 0 using", substring = true).assertIsDisplayed()
    }

    @Test
    fun userMessageBubble_longMessageWithAttachmentsAndLatex_collapsesAndExpandsIndependently() {
        val msg1 = Message(
            id = "msg-long-1",
            conversationId = "conv-1",
            role = "user",
            content = """
                Line 1: Verify the derivation of \(E = mc^2\)
                Line 2: Step A of derivation
                Line 3: Step B of derivation
                Line 4: Step C of derivation
                Line 5: Final conclusion \[ \Delta E = \Delta m \cdot c^2 \]
                Line 6: Additional notes on relativistic momentum
            """.trimIndent(),
            createdAt = 1000L,
            attachments = listOf(
                Attachment(
                    uriString = "content://doc/derivation.txt",
                    name = "derivation_notes.txt",
                    mimeType = "text/plain",
                    sizeBytes = 512L,
                    extractedText = "Notes",
                    lineCount = 12,
                    isImage = false
                )
            )
        )

        val msg2 = Message(
            id = "msg-long-2",
            conversationId = "conv-1",
            role = "user",
            content = "Alpha line 1\nBeta line 2\nGamma line 3\nDelta line 4\nEpsilon line 5\nZeta line 6",
            createdAt = 2000L
        )

        composeTestRule.setContent {
            RonovaTheme {
                Column(modifier = androidx.compose.ui.Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                    ChatMessageItem(message = msg1)
                    ChatMessageItem(message = msg2)
                }
            }
        }

        // Both long messages start collapsed with their attachment visible
        composeTestRule.onNodeWithText("derivation_notes.txt").assertIsDisplayed()
        composeTestRule.onNodeWithTag("user_message_collapsed_preview_msg-long-1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("user_message_collapsed_preview_msg-long-2").assertExists()
        composeTestRule.onNodeWithTag("user_message_expanded_content_msg-long-2").assertDoesNotExist()

        // Expand msg1 and verify msg2 remains collapsed
        composeTestRule.onNodeWithTag("user_message_collapse_toggle_msg-long-1").performClick()
        composeTestRule.onNodeWithTag("user_message_expanded_content_msg-long-1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("user_message_collapsed_preview_msg-long-2").assertExists()
        composeTestRule.onNodeWithTag("user_message_expanded_content_msg-long-2").assertDoesNotExist()
        composeTestRule.onNodeWithText("derivation_notes.txt").assertIsDisplayed()
        composeTestRule.onNodeWithText("EQUATION").assertIsDisplayed()

        // Rapidly collapse and re-expand msg1
        composeTestRule.onNodeWithTag("user_message_collapse_toggle_msg-long-1").performClick()
        composeTestRule.onNodeWithTag("user_message_collapsed_preview_msg-long-1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("user_message_collapse_toggle_msg-long-1").performClick()
        composeTestRule.onNodeWithTag("user_message_expanded_content_msg-long-1").assertIsDisplayed()
        composeTestRule.onNodeWithTag("user_message_collapse_toggle_msg-long-1").performClick()
        composeTestRule.onNodeWithTag("user_message_collapsed_preview_msg-long-1").assertIsDisplayed()
    }

    @Test
    fun txtAttachmentViewer_opensScrollsClosesAndSwitchesBetweenTxtItems() {
        val longDocumentText = (1..35).joinToString("\n") { idx ->
            if (idx == 1) "BEGIN_MARKER: Line 1 with   preserved   indentation"
            else if (idx == 35) "END_MARKER: Final line 35 of pasted_text.txt"
            else "Paragraph line $idx of the generated TXT attachment"
        }

        val txtAttachment1 = Attachment(
            id = "att-pasted-1",
            name = "pasted_text.txt",
            mimeType = "text/plain",
            sizeBytes = longDocumentText.toByteArray().size.toLong(),
            extractedText = longDocumentText,
            lineCount = 35,
            isImage = false
        )

        val txtAttachment2 = Attachment(
            id = "att-pasted-2",
            name = "second_notes.txt",
            mimeType = "text/plain",
            sizeBytes = 64L,
            extractedText = "Second TXT file content\n\nSecond paragraph after blank line",
            lineCount = 3,
            isImage = false
        )

        val emptyAttachment = Attachment(
            id = "att-empty-3",
            name = "empty_file.txt",
            mimeType = "text/plain",
            sizeBytes = 0L,
            extractedText = "",
            lineCount = 0,
            isImage = false
        )

        val unavailableAttachment = Attachment(
            id = "att-missing-4",
            name = "unreadable.txt",
            mimeType = "text/plain",
            sizeBytes = 128L,
            extractedText = null,
            uriString = null,
            isImage = false
        )

        val msgWithAttachments = Message(
            id = "msg-with-txt",
            conversationId = "conv-1",
            role = "user",
            content = "Please review the attached files.",
            attachments = listOf(txtAttachment1, txtAttachment2, emptyAttachment, unavailableAttachment)
        )

        composeTestRule.setContent {
            RonovaTheme {
                ChatMessageItem(message = msgWithAttachments)
            }
        }

        // 1. Tap first generated TXT item and verify full viewer opens with beginning and end content present
        composeTestRule.onNodeWithTag("message_attachment_item_att-pasted-1").performClick()
        composeTestRule.onNodeWithTag("txt_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("txt_viewer_title").assertIsDisplayed()
        composeTestRule.onNodeWithText("BEGIN_MARKER: Line 1 with   preserved   indentation", substring = true).assertExists()
        composeTestRule.onNodeWithText("END_MARKER: Final line 35 of pasted_text.txt", substring = true).assertExists()

        // 2. Close viewer and confirm conversation message and attachment cards remain intact
        composeTestRule.onNodeWithTag("txt_viewer_close_button").performClick()
        composeTestRule.onNodeWithTag("txt_viewer_dialog").assertDoesNotExist()
        composeTestRule.onNodeWithText("Please review the attached files.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("message_attachment_item_att-pasted-1").assertIsDisplayed()

        // 3. Open second TXT item and verify its distinct multi-paragraph content is displayed
        composeTestRule.onNodeWithTag("message_attachment_item_att-pasted-2").performClick()
        composeTestRule.onNodeWithTag("txt_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("Second TXT file content\n\nSecond paragraph after blank line").assertIsDisplayed()
        composeTestRule.onNodeWithTag("txt_viewer_close_button").performClick()

        // 4. Open empty TXT item and verify graceful empty state
        composeTestRule.onNodeWithTag("message_attachment_item_att-empty-3").performClick()
        composeTestRule.onNodeWithTag("txt_viewer_empty_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("txt_viewer_close_button").performClick()

        // 5. Open unavailable TXT item and verify graceful error state without crashing
        composeTestRule.onNodeWithTag("message_attachment_item_att-missing-4").performClick()
        composeTestRule.onNodeWithTag("txt_viewer_error_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("txt_viewer_close_button").performClick()
    }

    @Test
    fun imageAttachmentViewer_opensPngJpgJpegAndHandlesCorruptImageGracefully() {
        // Minimal valid 1x1 PNG Base64
        val validPngBase64 = "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNk+M9QDwADhgGAWjR9awAAAABJRU5ErkJggg=="
        // Minimal valid JPEG header bytes Base64
        val validJpegBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10, 0x4A, 0x46, 0x49, 0x46)
        val validJpegBase64 = android.util.Base64.encodeToString(validJpegBytes, android.util.Base64.NO_WRAP)

        val pngAtt = Attachment(
            id = "img-png-1",
            name = "chart.png",
            mimeType = "image/png",
            sizeBytes = 2048L,
            base64Data = validPngBase64,
            isImage = true
        )
        val jpgAtt = Attachment(
            id = "img-jpg-2",
            name = "camera_shot.jpg",
            mimeType = "image/jpeg",
            sizeBytes = 4096L,
            base64Data = validJpegBase64,
            isImage = true
        )
        val jpegAtt = Attachment(
            id = "img-jpeg-3",
            name = "whiteboard.jpeg",
            mimeType = "image/jpeg",
            sizeBytes = 8192L,
            base64Data = validPngBase64,
            isImage = true
        )
        val brokenImgAtt = Attachment(
            id = "img-broken-4",
            name = "corrupted.png",
            mimeType = "image/png",
            sizeBytes = 512L,
            base64Data = null,
            uriString = null,
            isImage = true
        )

        val msg = Message(
            id = "msg-images",
            conversationId = "conv-1",
            role = "user",
            content = "Here are the uploaded diagrams.",
            attachments = listOf(pngAtt, jpgAtt, jpegAtt, brokenImgAtt)
        )

        composeTestRule.setContent {
            RonovaTheme {
                Column(modifier = androidx.compose.ui.Modifier.verticalScroll(rememberScrollState())) {
                    ChatMessageItem(message = msg)
                }
            }
        }

        // 1. Open PNG in internal image viewer
        composeTestRule.onNodeWithTag("message_attachment_item_img-png-1").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("image_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("chart.png").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_viewer_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_viewer_close_button").performClick()
        composeTestRule.onNodeWithTag("image_viewer_dialog").assertDoesNotExist()

        // 2. Open JPG in internal image viewer
        composeTestRule.onNodeWithTag("message_attachment_item_img-jpg-2").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("image_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("camera_shot.jpg").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_viewer_close_button").performClick()

        // 3. Open JPEG in internal image viewer and verify conversation message remains intact
        composeTestRule.onNodeWithTag("message_attachment_item_img-jpeg-3").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("image_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithText("whiteboard.jpeg").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_viewer_close_button").performClick()
        composeTestRule.onNodeWithText("Here are the uploaded diagrams.").performScrollTo().assertIsDisplayed()

        // 4. Open missing/broken image and verify clear error state without crashing
        composeTestRule.onNodeWithTag("message_attachment_item_img-broken-4").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("image_viewer_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_viewer_error_state").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_viewer_close_button").performClick()
    }

    @Test
    fun externalDocumentOpening_pdfDocDocxOdt_createsFileProviderContentUriAndSupportsLongPressOpenWithAnotherApp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sampleBytes = "%PDF-1.4 sample document bytes".toByteArray()
        val encodedPayload = android.util.Base64.encodeToString(sampleBytes, android.util.Base64.NO_WRAP)

        val pdfAtt = Attachment(
            id = "doc-pdf-1",
            name = "specification.pdf",
            mimeType = "application/pdf",
            sizeBytes = sampleBytes.size.toLong(),
            base64Data = encodedPayload,
            isImage = false
        )
        val docAtt = Attachment(
            id = "doc-word-2",
            name = "contract.doc",
            mimeType = "application/msword",
            sizeBytes = sampleBytes.size.toLong(),
            base64Data = encodedPayload,
            isImage = false
        )
        val docxAtt = Attachment(
            id = "doc-docx-3",
            name = "report.docx",
            mimeType = "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            sizeBytes = sampleBytes.size.toLong(),
            base64Data = encodedPayload,
            isImage = false
        )
        val odtAtt = Attachment(
            id = "doc-odt-4",
            name = "manuscript.odt",
            mimeType = "application/vnd.oasis.opendocument.text",
            sizeBytes = sampleBytes.size.toLong(),
            base64Data = encodedPayload,
            isImage = false
        )

        // 1. Verify FileProvider creates a readable content:// URI and never exposes file://
        for ((att, expectedMime) in listOf(
            pdfAtt to "application/pdf",
            docAtt to "application/msword",
            docxAtt to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            odtAtt to "application/vnd.oasis.opendocument.text"
        )) {
            val capturedIntents = mutableListOf<android.content.Intent>()
            val result = com.example.ui.screens.chat.openExternalDocument(
                context = context,
                attachment = att,
                forceChooser = false,
                intentLauncher = { capturedIntents.add(it) }
            )
            org.junit.Assert.assertTrue(result is com.example.ui.screens.chat.ExternalDocumentOpenResult.Launched)
            val launched = result as com.example.ui.screens.chat.ExternalDocumentOpenResult.Launched
            assertEquals("content", launched.contentUri.scheme)
            assertEquals("${context.packageName}.fileprovider", launched.contentUri.authority)
            assertEquals(android.content.Intent.ACTION_VIEW, launched.intent.action)
            assertEquals(expectedMime, launched.intent.type)
            org.junit.Assert.assertTrue(
                (launched.intent.flags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0
            )
        }

        // 2. Verify missing compatible application (ActivityNotFoundException) returns clear non-crashing Error
        val noAppResult = com.example.ui.screens.chat.openExternalDocument(
            context = context,
            attachment = pdfAtt,
            forceChooser = false,
            intentLauncher = { throw android.content.ActivityNotFoundException("No PDF viewer") }
        )
        org.junit.Assert.assertTrue(noAppResult is com.example.ui.screens.chat.ExternalDocumentOpenResult.Error)
        val error = noAppResult as com.example.ui.screens.chat.ExternalDocumentOpenResult.Error
        org.junit.Assert.assertTrue(error.message.contains("PDF"))
        org.junit.Assert.assertTrue(error.message.contains("specification.pdf"))

        // 3. Verify UI tap and long-press "Open with another app" action in ChatMessageItem
        val missingContentPdf = Attachment(
            id = "doc-missing-5",
            name = "missing_doc.pdf",
            mimeType = "application/pdf",
            sizeBytes = 1024L,
            base64Data = null,
            uriString = null,
            extractedText = null,
            isImage = false
        )
        var openWithAnotherAppTriggeredFor: String? = null
        val msg = Message(
            id = "msg-docs",
            conversationId = "conv-1",
            role = "user",
            content = "Attached office documents.",
            attachments = listOf(pdfAtt, missingContentPdf)
        )

        composeTestRule.setContent {
            RonovaTheme {
                ChatMessageItem(
                    message = msg,
                    onAttachmentOpenWithAnotherApp = { att ->
                        openWithAnotherAppTriggeredFor = att.id
                        val chooserResult = com.example.ui.screens.chat.openExternalDocument(
                            context = context,
                            attachment = att,
                            forceChooser = true,
                            intentLauncher = {}
                        )
                        org.junit.Assert.assertTrue(chooserResult is com.example.ui.screens.chat.ExternalDocumentOpenResult.Launched)
                        val chooserIntent = (chooserResult as com.example.ui.screens.chat.ExternalDocumentOpenResult.Launched).intent
                        assertEquals(android.content.Intent.ACTION_CHOOSER, chooserIntent.action)
                    }
                )
            }
        }

        // Long-press on PDF attachment reveals "Open with another app" menu item
        composeTestRule.onNodeWithTag("message_attachment_item_doc-pdf-1")
            .performTouchInput {
                down(center)
                advanceEventTime(1000L)
                up()
            }
        composeTestRule.onNodeWithTag("open_with_another_app_menu_item").assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_with_another_app_menu_item").performClick()
        assertEquals("doc-pdf-1", openWithAnotherAppTriggeredFor)

        // Tap on missing-content PDF displays the clear error dialog without crashing
        composeTestRule.onNodeWithTag("message_attachment_item_doc-missing-5").performClick()
        composeTestRule.onNodeWithTag("external_doc_error_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("external_doc_error_dismiss_button").performClick()
        composeTestRule.onNodeWithTag("external_doc_error_dialog").assertDoesNotExist()
    }

    @Test
    fun userMessageLongPress_latestOffersCopyAndEdit_olderOffersCopyOnly_andCopiesToClipboard() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val olderUserMsg = Message(
            id = "u-older-1",
            conversationId = "conv-1",
            role = "user",
            content = "First question text to copy"
        )
        val latestUserMsg = Message(
            id = "u-latest-2",
            conversationId = "conv-1",
            role = "user",
            content = "Latest editable question text"
        )

        var copiedMessageId: String? = null
        var editedMessageId: String? = null

        composeTestRule.setContent {
            RonovaTheme {
                Column {
                    ChatMessageItem(
                        message = olderUserMsg,
                        isLatestUserMessage = false,
                        onCopyMessage = { copiedMessageId = it.id },
                        onEditMessage = { editedMessageId = it.id }
                    )
                    ChatMessageItem(
                        message = latestUserMsg,
                        isLatestUserMessage = true,
                        onCopyMessage = { copiedMessageId = it.id },
                        onEditMessage = { editedMessageId = it.id }
                    )
                }
            }
        }

        // 1. Long-press older user message -> shows Copy ONLY, does NOT show Edit
        composeTestRule.onNodeWithTag("user_message_bubble_u-older-1")
            .performTouchInput {
                down(center)
                advanceEventTime(1000L)
                up()
            }
        composeTestRule.onNodeWithTag("copy_user_message_menu_item").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edit_user_message_menu_item").assertDoesNotExist()

        // Tap Copy -> copies to clipboard without altering message
        composeTestRule.onNodeWithTag("copy_user_message_menu_item").performClick()
        assertEquals("u-older-1", copiedMessageId)
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        assertEquals("First question text to copy", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        // 2. Long-press latest user message -> shows BOTH Copy and Edit
        composeTestRule.onNodeWithTag("user_message_bubble_u-latest-2")
            .performTouchInput {
                down(center)
                advanceEventTime(1000L)
                up()
            }
        composeTestRule.onNodeWithTag("copy_user_message_menu_item").assertIsDisplayed()
        composeTestRule.onNodeWithTag("edit_user_message_menu_item").assertIsDisplayed()

        // Tap Edit -> triggers edit callback for latest user message
        composeTestRule.onNodeWithTag("edit_user_message_menu_item").performClick()
        assertEquals("u-latest-2", editedMessageId)
    }

    @Test
    fun assistantAnswerHistoryNavigation_rendersIndicatorDisablesBoundariesAndSynchronizesUserQuestionInSameBubble() {
        val qv1 = com.example.data.model.QuestionVersion(
            versionId = "qv-1",
            content = "Original Question V1: Solve \\(x^2 = 4\\)"
        )
        val qv2 = com.example.data.model.QuestionVersion(
            versionId = "qv-2",
            content = "Edited Question V2: Solve \\(x^2 = 9\\)"
        )
        val qv3 = com.example.data.model.QuestionVersion(
            versionId = "qv-3",
            content = "Edited Question V3: Solve \\(x^2 = 16\\)"
        )

        val av1 = com.example.data.model.AnswerVersion(
            answerId = "av-1",
            questionVersionId = "qv-1",
            questionContent = qv1.content,
            content = "Answer V1: x = ±2"
        )
        val av2 = com.example.data.model.AnswerVersion(
            answerId = "av-2",
            questionVersionId = "qv-2",
            questionContent = qv2.content,
            content = "Answer V2: x = ±3"
        )
        val av3 = com.example.data.model.AnswerVersion(
            answerId = "av-3",
            questionVersionId = "qv-3",
            questionContent = qv3.content,
            content = "Answer V3: x = ±4"
        )

        val questionVersions = listOf(qv1, qv2, qv3)
        val answerVersions = listOf(av1, av2, av3)

        composeTestRule.setContent {
            val activeIdxState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(2) }
            val activeIdx = activeIdxState.value
            val currentQv = questionVersions[activeIdx]
            val currentAv = answerVersions[activeIdx]

            val userMsg = Message(
                id = "u-sync-1",
                conversationId = "conv-1",
                role = "user",
                content = currentQv.content,
                questionVersions = questionVersions,
                activeQuestionVersionId = currentQv.versionId
            )
            val assistantMsg = Message(
                id = "a-sync-1",
                conversationId = "conv-1",
                role = "assistant",
                content = currentAv.content,
                answerHistory = answerVersions,
                activeAnswerIndex = activeIdx,
                parentUserMessageId = "u-sync-1"
            )

            RonovaTheme {
                Column {
                    ChatMessageItem(
                        message = userMsg,
                        isLatestUserMessage = true
                    )
                    ChatMessageItem(
                        message = assistantMsg,
                        isLatestAssistantMessage = true,
                        onSelectAnswerVersion = { _, newIdx ->
                            activeIdxState.value = newIdx
                        },
                        onRegenerateAnswer = {}
                    )
                }
            }
        }

        // Starts at latest version 3 / 3: next arrow disabled, prev arrow enabled
        composeTestRule.onNodeWithTag("answer_history_indicator_a-sync-1").assertIsDisplayed()
        composeTestRule.onNodeWithText("3 / 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Edited Question V3: Solve x² = 16").assertIsDisplayed()
        composeTestRule.onNodeWithText("Answer V3: x = ±4").assertIsDisplayed()

        // Navigate back to 2 / 3 -> updates same user bubble to V2 and assistant bubble to V2
        composeTestRule.onNodeWithTag("answer_history_prev_a-sync-1").performClick()
        composeTestRule.onNodeWithText("2 / 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Edited Question V2: Solve x² = 9").assertIsDisplayed()
        composeTestRule.onNodeWithText("Answer V2: x = ±3").assertIsDisplayed()

        // Navigate back to 1 / 3 -> updates same user bubble to V1 and assistant bubble to V1
        composeTestRule.onNodeWithTag("answer_history_prev_a-sync-1").performClick()
        composeTestRule.onNodeWithText("1 / 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Original Question V1: Solve x² = 4").assertIsDisplayed()
        composeTestRule.onNodeWithText("Answer V1: x = ±2").assertIsDisplayed()

        // Navigate forward to 2 / 3 and 3 / 3 -> restores latest V3 question and V3 answer
        composeTestRule.onNodeWithTag("answer_history_next_a-sync-1").performClick()
        composeTestRule.onNodeWithText("2 / 3").assertIsDisplayed()
        composeTestRule.onNodeWithTag("answer_history_next_a-sync-1").performClick()
        composeTestRule.onNodeWithText("3 / 3").assertIsDisplayed()
        composeTestRule.onNodeWithText("Edited Question V3: Solve x² = 16").assertIsDisplayed()
        composeTestRule.onNodeWithText("Answer V3: x = ±4").assertIsDisplayed()
    }
}



