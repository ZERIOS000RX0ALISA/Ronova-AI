package com.example

import com.example.data.model.Attachment
import com.example.data.model.EndpointProfile
import com.example.data.model.MessageBlock
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.error.NetworkErrorMapper
import com.example.ui.renderer.MessageParser
import com.example.ui.renderer.renderMathSymbols
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RonovaPhase1FixesTest {

    private lateinit var mockWebServer: MockWebServer

    @Before
    fun setUp() {
        mockWebServer = MockWebServer()
        mockWebServer.start()
    }

    @After
    fun tearDown() {
        mockWebServer.shutdown()
    }

    // --- Requirement 6: Actionable API Error Handling & Structured Provider Error Surfacing ---

    @Test
    fun testNetworkErrorMapper_extractsLlamaServerContextOverflowError() {
        val serverJson = """{"error":{"message":"request (64082 tokens) exceeds the available context size (20224 tokens)","type":"invalid_request_error"}}"""
        val extracted = NetworkErrorMapper.extractServerErrorMessage(serverJson)
        assertEquals("request (64082 tokens) exceeds the available context size (20224 tokens)", extracted)

        val mapped = NetworkErrorMapper.mapHttpError(400, "http://localhost:8080", "/v1/chat/completions", serverJson)
        assertTrue(mapped.contains("Invalid Request (400)"))
        assertTrue(mapped.contains("request (64082 tokens) exceeds the available context size (20224 tokens)"))
    }

    @Test
    fun testNetworkErrorMapper_extractsDirectErrorStringAndRootMessage() {
        val directError = """{"error":"Model qwen2.5-7b is not loaded"}"""
        val extracted1 = NetworkErrorMapper.extractServerErrorMessage(directError)
        assertEquals("Model qwen2.5-7b is not loaded", extracted1)

        val rootMessage = """{"message":"Rate limit exceeded: 20 requests per minute"}"""
        val extracted2 = NetworkErrorMapper.extractServerErrorMessage(rootMessage)
        assertEquals("Rate limit exceeded: 20 requests per minute", extracted2)

        val fastApiDetail = """{"detail":"Invalid authorization header format"}"""
        val extracted3 = NetworkErrorMapper.extractServerErrorMessage(fastApiDetail)
        assertEquals("Invalid authorization header format", extracted3)
    }

    @Test
    fun testNetworkErrorMapper_sanitizesApiKeysFromErrorBody() {
        val leakedKeyJson = """{"error":"API key sk-abcdef1234567890abcdef failed validation"}"""
        val extracted = NetworkErrorMapper.extractServerErrorMessage(leakedKeyJson)
        assertNotNull(extracted)
        assertFalse(extracted!!.contains("sk-abcdef1234567890abcdef"))
        assertTrue(extracted.contains("sk-***"))
    }

    @Test
    fun testNetworkErrorMapper_mapsSpecificStatusCodesActionably() {
        val error403 = NetworkErrorMapper.mapHttpError(403, "https://api.openai.com", "/v1/models")
        assertTrue(error403.contains("Access Denied (403)"))

        val error404 = NetworkErrorMapper.mapHttpError(404, "http://192.168.1.100:11434", "/api/chat")
        assertTrue(error404.contains("Endpoint or Model Not Found (404)"))

        val error413 = NetworkErrorMapper.mapHttpError(413, "http://localhost:8080", "/v1/chat/completions")
        assertTrue(error413.contains("Payload Too Large (413)"))
        assertTrue(error413.contains("Reduce attachment size or text length"))

        val error429 = NetworkErrorMapper.mapHttpError(429, "https://api.anthropic.com", "/v1/messages")
        assertTrue(error429.contains("Rate Limit / Quota Exceeded (429)"))

        val error503 = NetworkErrorMapper.mapHttpError(503, "http://localhost:8080", "/v1/chat/completions")
        assertTrue(error503.contains("Service Unavailable (503)"))
    }

    @Test
    fun testNetworkErrorMapper_mapsNetworkExceptionsWithActionableAdvice() {
        val dnsEx = NetworkErrorMapper.mapException(UnknownHostException("invalid.local"), "http://invalid.local:8080")
        assertTrue(dnsEx.message!!.contains("DNS / Host Resolution Failure"))

        val connEx = NetworkErrorMapper.mapException(ConnectException("Connection refused"), "http://192.168.1.50:8080")
        assertTrue(connEx.message!!.contains("Connection Refused"))
        assertTrue(connEx.message!!.contains("Ensure the local server"))

        val timeoutEx = NetworkErrorMapper.mapException(SocketTimeoutException("timeout"), "http://localhost:8080")
        assertTrue(timeoutEx.message!!.contains("Connection Timed Out"))
    }

    @Test
    fun testOpenAICompatibleAdapter_surfacesProviderErrorBodyOnHttp400() = runBlocking {
        val providerErrorJson = """
            {
              "error": {
                "message": "request (64082 tokens) exceeds the available context size (20224 tokens)",
                "type": "invalid_request_error"
              }
            }
        """.trimIndent()

        mockWebServer.enqueue(MockResponse().setResponseCode(400).setBody(providerErrorJson))

        val profile = EndpointProfile(
            name = "Local Gemma Test",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = mockWebServer.url("/v1").toString(),
            selectedModel = "gemma-2-9b"
        )

        val adapter = ModelAdapterFactory.create(profile)
        val result = adapter.sendMessage(
            UnifiedChatRequest(
                messages = listOf(UnifiedMessage(role = "user", content = "Heavy prompt with large file")),
                model = "gemma-2-9b"
            )
        )

        assertTrue(result.isFailure)
        val errorMsg = result.exceptionOrNull()?.message ?: ""
        assertTrue("Error message must contain real provider context message",
            errorMsg.contains("request (64082 tokens) exceeds the available context size (20224 tokens)"))
    }

    // --- Requirement 3: LaTeX Rendering Reliability & Delimiters ---

    @Test
    fun testMessageParser_parsesBracketDisplayMathDelimiters() {
        val raw = """
            The definition of the Fourier transform is:
            \[
            \hat{f}(\xi) = \int_{-\infty}^{\infty} f(x) e^{-2\pi i x \xi} dx
            \]
            This is in frequency domain.
        """.trimIndent()

        val blocks = MessageParser.parse(raw)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is MessageBlock.Markdown)
        assertTrue(blocks[1] is MessageBlock.LatexBlock)
        assertTrue(blocks[2] is MessageBlock.Markdown)

        val latexBlock = blocks[1] as MessageBlock.LatexBlock
        assertTrue(latexBlock.content.contains("\\hat{f}"))
        assertTrue(latexBlock.content.contains("\\int"))
    }

    @Test
    fun testMessageParser_parsesDollarDisplayMathDelimiters() {
        val raw = """
            $$
            E = mc^2
            $$
        """.trimIndent()

        val blocks = MessageParser.parse(raw)
        assertEquals(1, blocks.size)
        assertTrue(blocks[0] is MessageBlock.LatexBlock)
        assertEquals("E = mc^2", (blocks[0] as MessageBlock.LatexBlock).content)
    }

    @Test
    fun testRenderMathSymbols_transformsSymbolsAccurately() {
        val formula = "x \\leq 10 \\times \\alpha \\pm \\sqrt{b^2 - 4ac}"
        val rendered = renderMathSymbols(formula)

        assertTrue(rendered.contains("≤"))
        assertTrue(rendered.contains("×"))
        assertTrue(rendered.contains("α"))
        assertTrue(rendered.contains("±"))
        assertTrue(rendered.contains("√"))
        assertFalse(rendered.contains("\\leq"))
        assertFalse(rendered.contains("\\times"))
        assertFalse(rendered.contains("\\pm"))
    }

    // --- Requirement 5: Multiple Attachments Support ---

    @Test
    fun testMultipleAttachments_mixedListSerialization() {
        val attachments = listOf(
            Attachment(
                id = "att-1",
                name = "diagram.png",
                mimeType = "image/png",
                sizeBytes = 2048,
                base64Data = "iVBORw0KGgoAAAANSUhEUg==",
                isImage = true
            ),
            Attachment(
                id = "att-2",
                name = "data.csv",
                mimeType = "text/csv",
                sizeBytes = 512,
                extractedText = "a,b,c\n1,2,3",
                lineCount = 2,
                isImage = false
            ),
            Attachment(
                id = "att-3",
                name = "notes.txt",
                mimeType = "text/plain",
                sizeBytes = 128,
                extractedText = "Meeting notes",
                lineCount = 1,
                isImage = false
            )
        )

        val json = com.example.data.repository.ConversationRepository.serializeAttachments(attachments)
        assertNotNull(json)

        val restored = com.example.data.repository.ConversationRepository.deserializeAttachments(json)
        assertEquals(3, restored.size)
        assertEquals("diagram.png", restored[0].name)
        assertTrue(restored[0].isImage)
        assertEquals("data.csv", restored[1].name)
        assertFalse(restored[1].isImage)
        assertEquals("notes.txt", restored[2].name)
        assertEquals("Meeting notes", restored[2].extractedText)
    }

    // --- Fix B: Advanced LaTeX Rendering & Fraction / Exponent Support ---

    @Test
    fun testRenderMathSymbols_fractionAndQuadraticFormula() {
        val quadratic = """\frac{-b \pm \sqrt{b^2 - 4ac}}{2a}"""
        val rendered = renderMathSymbols(quadratic)

        assertTrue("Fractions must be formatted with division", rendered.contains(" / "))
        assertTrue("Numerator must contain ± symbol", rendered.contains("±"))
        assertTrue("Square root must be transformed", rendered.contains("√"))
        assertFalse("Raw \\frac must be replaced", rendered.contains("\\frac"))
        assertFalse("Raw \\pm must be replaced", rendered.contains("\\pm"))
        assertFalse("Raw \\sqrt must be replaced", rendered.contains("\\sqrt"))
    }

    @Test
    fun testRenderMathSymbols_exponentsAndSubscripts() {
        val expr = "x^2 + y^2 = z^2"
        val rendered = renderMathSymbols(expr)
        assertTrue("Exponents must be converted to superscripts", rendered.contains("x²"))
        assertTrue("Exponents must be converted to superscripts", rendered.contains("y²"))
        assertTrue("Exponents must be converted to superscripts", rendered.contains("z²"))

        val subExpr = "a_1 + a_2 = a_n"
        val renderedSub = renderMathSymbols(subExpr)
        assertTrue("Subscripts must be converted", renderedSub.contains("a₁"))
        assertTrue("Subscripts must be converted", renderedSub.contains("a₂"))
        assertTrue("Subscripts must be converted", renderedSub.contains("aₙ"))
    }

    @Test
    fun testRenderMathSymbols_calculusAndLimits() {
        val integral = """\int_{-\infty}^{\infty} e^{-x^2} dx = \sqrt{\pi}"""
        val rendered = renderMathSymbols(integral)
        assertTrue(rendered.contains("∫"))
        assertTrue(rendered.contains("∞"))
        assertTrue(rendered.contains("π"))
        assertTrue(rendered.contains("√"))
        assertFalse(rendered.contains("\\int"))
    }

    @Test
    fun testMessageParser_embeddedDisplayMathInLine() {
        val raw = "The solution is \$\$x = 42\$\$ which solves the equation."
        val blocks = MessageParser.parse(raw)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is MessageBlock.Markdown)
        assertTrue(blocks[1] is MessageBlock.LatexBlock)
        assertTrue(blocks[2] is MessageBlock.Markdown)

        val mathBlock = blocks[1] as MessageBlock.LatexBlock
        assertEquals("x = 42", mathBlock.content)
    }

    // --- Fix C: RTL and Mixed-Direction Text Detection ---

    @Test
    fun testIsRtlText_detectsArabicAndMixedScriptCorrectly() {
        // Pure Arabic
        assertTrue(com.example.ui.renderer.isRtlText("مرحبا بك في رونوفا"))

        // Arabic mixed with English technical terms
        assertTrue(com.example.ui.renderer.isRtlText("نموذج GPT-4 ممتاز جدا في التحليل"))

        // Numbered list item in Arabic
        assertTrue(com.example.ui.renderer.isRtlText("1. الخطوة الأولى في المعالجة"))

        // Pure English
        assertFalse(com.example.ui.renderer.isRtlText("Hello from Ronova AI"))

        // English with an embedded Arabic word (first strong character is English LTR)
        assertFalse(com.example.ui.renderer.isRtlText("The Arabic word سلام translates to peace"))

        // Empty / Blank
        assertFalse(com.example.ui.renderer.isRtlText(""))
    }

    @Test
    fun testAppLanguage_enumAndCodes() {
        assertEquals(com.example.data.model.AppLanguage.SYSTEM, com.example.data.model.AppLanguage.fromCode("system"))
        assertEquals(com.example.data.model.AppLanguage.ENGLISH, com.example.data.model.AppLanguage.fromCode("en"))
        assertEquals(com.example.data.model.AppLanguage.ARABIC, com.example.data.model.AppLanguage.fromCode("ar"))
        assertEquals(com.example.data.model.AppLanguage.SYSTEM, com.example.data.model.AppLanguage.fromCode("unknown"))

        val defaultSettings = com.example.data.model.AppSettings()
        assertEquals("system", defaultSettings.language)
    }

    // --- Fix D: Four-Line Composer Collapse Calculation ---

    @Test
    fun testComposerLineThreshold_calculatesFourLineLimit() {
        val draft1Line = "Short question"
        val lines1 = draft1Line.count { it == '\n' } + 1
        assertFalse("1 line must not exceed collapse threshold", lines1 > 4)

        val draft4Lines = "Line 1\nLine 2\nLine 3\nLine 4"
        val lines4 = draft4Lines.count { it == '\n' } + 1
        assertEquals(4, lines4)
        assertFalse("4 lines must not trigger collapse button", lines4 > 4)

        val draft5Lines = "Line 1\nLine 2\nLine 3\nLine 4\nLine 5"
        val lines5 = draft5Lines.count { it == '\n' } + 1
        assertEquals(5, lines5)
        assertTrue("5 lines must trigger collapse control", lines5 > 4)
    }

    @Test(timeout = 5000L)
    fun testStreamingQuadraticEquationWithHeadingsAndPartialMathDelimiters_neverFreezes() {
        val fullResponse = """
            ### Example of a Quadratic Equation with Imaginary Solutions

            Consider the quadratic equation:
            \[
            x^2 + 2x + 5 = 0
            \]

            #### 1. Identify the Coefficients
            Here, \(a = 1\), \(b = 2\), and \(c = 5\).

            #### 2. Apply the Quadratic Formula
            Using the quadratic formula \[ x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a} \] and substituting \[ \Delta = 2^2 - 4(1)(5) = -16 \]:
            $$
            x = \frac{-2 \pm \sqrt{-16}}{2(1)} = \frac{-2 \pm 4i}{2} = -1 \pm 2i
            $$
            Therefore, the solutions are \(x = -1 + 2i\) and \(x = -1 - 2i\).
        """.trimIndent()

        // Simulate token-by-token streaming across every prefix length (including partial ###, ####, \[, \], and $$)
        for (len in 1..fullResponse.length step 3) {
            val partialStream = fullResponse.substring(0, len)
            val blocks = MessageParser.parse(partialStream)
            assertTrue("Non-blank prefix must produce at least 1 block", blocks.isNotEmpty())
            for (block in blocks) {
                if (block is MessageBlock.LatexBlock) {
                    renderMathSymbols(block.content)
                }
            }
        }

        // Also test a line containing a closing \] before an unclosed \[ mid-stream
        val invertedBracketLine = "First solution is x = -1 + 2i \\] and second is \\["
        val invertedBlocks = MessageParser.parse(invertedBracketLine)
        assertEquals(1, invertedBlocks.size)
        assertTrue(invertedBlocks[0] is MessageBlock.Markdown)
    }

    // --- User Message Bubble Improvements: Collapse/Expand & LaTeX Formatting ---

    @Test
    fun testUserMessageCollapsible_shortVsLongPlainAndLatexMessages() {
        // Case 1: Short plain-text user message
        val shortPlain = "Can you explain the quadratic formula?"
        assertFalse(
            "Short plain-text message must not be collapsible",
            com.example.ui.renderer.isUserMessageCollapsible(shortPlain)
        )

        // Case 2: Long plain-text user message (> 4 lines)
        val longPlainLines = "Line 1\nLine 2\nLine 3\nLine 4\nLine 5\nLine 6"
        assertTrue(
            "Long multi-line user message must be collapsible",
            com.example.ui.renderer.isUserMessageCollapsible(longPlainLines)
        )

        // Case 2b: Long single-paragraph user message (> 160 chars)
        val longParagraph = "Please analyze the asymptotic time and space complexity of this dynamic programming recurrence relation when the input state space grows quadratically with respect to the number of constraints and transitions."
        assertTrue(
            "Long single-paragraph user message must be collapsible",
            com.example.ui.renderer.isUserMessageCollapsible(longParagraph)
        )

        // Case 3: Short user message with inline LaTeX
        val shortInlineMath = "Solve \\(x^2 + 2x + 5 = 0\\) and find \$x_1, x_2\$."
        assertFalse(
            "Short user message with inline LaTeX must not be collapsible",
            com.example.ui.renderer.isUserMessageCollapsible(shortInlineMath)
        )

        // Case 4: Short user message with a display equation
        val shortDisplayMath = "\$\$\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\$\$"
        assertFalse(
            "Short user message with single display equation must not be collapsible",
            com.example.ui.renderer.isUserMessageCollapsible(shortDisplayMath)
        )

        // Case 5: Short 2-line multiline mathematical expression wrapped in \[ ... \]
        val twoLineSystem = """
            \[
            \begin{aligned}
            x + y &= 10 \\
            x - y &= 4
            \end{aligned}
            \]
        """.trimIndent()
        assertFalse(
            "2-line multiline equation must stay fully visible without unnecessary collapse control",
            com.example.ui.renderer.isUserMessageCollapsible(twoLineSystem)
        )

        // Case 7: Long user message containing both ordinary text and LaTeX (> 4 effective lines)
        val longMixedLatex = """
            Please verify each step of my derivation below:
            Step 1: Start with the standard form \(ax^2 + bx + c = 0\)
            \[
            \begin{aligned}
            x^2 + \frac{b}{a}x &= -\frac{c}{a} \\
            \left(x + \frac{b}{2a}\right)^2 &= \frac{b^2 - 4ac}{4a^2} \\
            x &= \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}
            \end{aligned}
            \]
            Does this hold when \( \Delta < 0 \)?
        """.trimIndent()
        assertTrue(
            "Long user message with prose and multiline LaTeX must be collapsible",
            com.example.ui.renderer.isUserMessageCollapsible(longMixedLatex)
        )
    }

    @Test
    fun testUserMessageLatexFormatting_inlineDisplayMultilineAndMalformed() {
        // Inline LaTeX formatting via parseInlineMarkdown
        val inlineParsed = com.example.ui.renderer.parseInlineMarkdown(
            "Given \\(a = 1, b = 2, c = 5\\) and \$\\Delta = b^2 - 4ac \\neq 0\$:"
        ).text
        assertTrue(inlineParsed.contains("b²"))
        assertTrue(inlineParsed.contains("≠"))
        assertFalse(inlineParsed.contains("\\("))
        assertFalse(inlineParsed.contains("\\neq"))

        // Standalone \begin{aligned} multiline math environment without outer $$ or \[
        val standaloneAligned = """
            \begin{aligned}
            f(x) &= x^2 + 2x + 5 \\
            f'(x) &= 2x + 2
            \end{aligned}
        """.trimIndent()
        val alignedBlocks = MessageParser.parse(standaloneAligned)
        assertEquals(1, alignedBlocks.size)
        assertTrue(alignedBlocks[0] is MessageBlock.LatexBlock)
        val renderedAligned = renderMathSymbols((alignedBlocks[0] as MessageBlock.LatexBlock).content)
        assertTrue(renderedAligned.contains("x²"))
        assertTrue(renderedAligned.lines().filter { it.isNotBlank() }.size == 2)

        // Mixed Arabic, English, and LaTeX
        val mixedArabicLatex = "حل المعادلة التربيعية التالية باستخدام القانون العام \\(x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\\):\n\$\$x^2 + 4x + 13 = 0\$\$"
        val mixedBlocks = MessageParser.parse(mixedArabicLatex)
        assertEquals(2, mixedBlocks.size)
        assertTrue(mixedBlocks[0] is MessageBlock.Markdown)
        assertTrue(mixedBlocks[1] is MessageBlock.LatexBlock)
        assertTrue(com.example.ui.renderer.isRtlText((mixedBlocks[0] as MessageBlock.Markdown).content))

        // Collapsed preview formats both inline and display math symbols cleanly
        val previewText = com.example.ui.renderer.buildCollapsedUserMessagePreview(mixedBlocks).text
        assertTrue(previewText.contains("±"))
        assertTrue(previewText.contains("√"))
        assertTrue(previewText.contains("x² + 4x + 13 = 0"))

        // Case 12: Malformed / incomplete LaTeX inside a user message never crashes and preserves content
        val malformedLatex = """Here is an unclosed fraction \(\frac{x^2 + 1}{2a and unclosed display \[ a^2 + b^2"""
        val malformedBlocks = MessageParser.parse(malformedLatex)
        assertTrue(malformedBlocks.isNotEmpty())
        val malformedPreview = com.example.ui.renderer.buildCollapsedUserMessagePreview(malformedBlocks).text
        assertTrue(malformedPreview.contains("Here is an unclosed fraction"))
    }

    // --- Phase 2: Simple TXT File Viewer Content Resolution & Persistence ---

    @Test
    fun testResolveTxtAttachmentContent_loadedEmptyAndMissingStates() {
        // 1. Multi-paragraph and indented TXT attachment
        val multiParagraphText = "Paragraph 1 line 1\n    Indented line 2\n\nParagraph 2 after blank line"
        val loadedAttachment = Attachment(
            id = "att-txt-1",
            name = "pasted_text.txt",
            mimeType = "text/plain",
            sizeBytes = multiParagraphText.toByteArray().size.toLong(),
            extractedText = multiParagraphText,
            lineCount = 4
        )
        val loadedState = com.example.ui.screens.chat.resolveTxtAttachmentContent(null, loadedAttachment)
        assertTrue(loadedState is com.example.ui.screens.chat.TxtViewerContentState.Loaded)
        val loaded = loadedState as com.example.ui.screens.chat.TxtViewerContentState.Loaded
        assertEquals(multiParagraphText, loaded.text)
        assertEquals(4, loaded.lineCount)

        // 2. Empty TXT attachment (extractedText = "")
        val emptyAttachment = Attachment(
            id = "att-txt-empty",
            name = "empty.txt",
            mimeType = "text/plain",
            sizeBytes = 0L,
            extractedText = "",
            lineCount = 0
        )
        val roundTripEmpty = com.example.data.repository.ConversationRepository.deserializeAttachments(
            com.example.data.repository.ConversationRepository.serializeAttachments(listOf(emptyAttachment))
        ).first()
        val emptyState = com.example.ui.screens.chat.resolveTxtAttachmentContent(null, roundTripEmpty)
        assertTrue(emptyState is com.example.ui.screens.chat.TxtViewerContentState.Empty)

        // 3. Unavailable / missing content TXT attachment (extractedText = null, no valid URI/base64)
        val missingAttachment = Attachment(
            id = "att-txt-missing",
            name = "missing.txt",
            mimeType = "text/plain",
            sizeBytes = 1024L,
            extractedText = null,
            uriString = null
        )
        val roundTripMissing = com.example.data.repository.ConversationRepository.deserializeAttachments(
            com.example.data.repository.ConversationRepository.serializeAttachments(listOf(missingAttachment))
        ).first()
        val errorState = com.example.ui.screens.chat.resolveTxtAttachmentContent(null, roundTripMissing)
        assertTrue(errorState is com.example.ui.screens.chat.TxtViewerContentState.Error)
    }

    // --- Phase 3: Attachment Opening Classification, MIME Resolution & Image Validation ---

    @Test
    fun testClassifyAttachmentAndResolveMimeTypes_allSupportedFormats() {
        // 1. PNG, JPG, JPEG -> IMAGE with canonical MIME types
        val pngAtt = Attachment(name = "diagram.PNG", mimeType = "application/octet-stream", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.IMAGE, com.example.ui.screens.chat.classifyAttachment(pngAtt))
        assertEquals("image/png", com.example.ui.screens.chat.resolveAttachmentMimeType(pngAtt))

        val jpgAtt = Attachment(name = "photo.jpg", mimeType = "image/jpg", isImage = true)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.IMAGE, com.example.ui.screens.chat.classifyAttachment(jpgAtt))
        assertEquals("image/jpeg", com.example.ui.screens.chat.resolveAttachmentMimeType(jpgAtt))

        val jpegAtt = Attachment(name = "scan.jpeg", mimeType = "application/octet-stream", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.IMAGE, com.example.ui.screens.chat.classifyAttachment(jpegAtt))
        assertEquals("image/jpeg", com.example.ui.screens.chat.resolveAttachmentMimeType(jpegAtt))

        // 2. PDF, DOC, DOCX, ODT -> EXTERNAL_DOCUMENT with required standard MIME types
        val pdfAtt = Attachment(name = "paper.pdf", mimeType = "application/octet-stream", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.EXTERNAL_DOCUMENT, com.example.ui.screens.chat.classifyAttachment(pdfAtt))
        assertEquals("application/pdf", com.example.ui.screens.chat.resolveAttachmentMimeType(pdfAtt))

        val docAtt = Attachment(name = "legacy_report.doc", mimeType = "text/plain", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.EXTERNAL_DOCUMENT, com.example.ui.screens.chat.classifyAttachment(docAtt))
        assertEquals("application/msword", com.example.ui.screens.chat.resolveAttachmentMimeType(docAtt))

        val docxAtt = Attachment(name = "proposal.docx", mimeType = "application/octet-stream", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.EXTERNAL_DOCUMENT, com.example.ui.screens.chat.classifyAttachment(docxAtt))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            com.example.ui.screens.chat.resolveAttachmentMimeType(docxAtt)
        )

        val odtAtt = Attachment(name = "notes.odt", mimeType = "application/octet-stream", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.EXTERNAL_DOCUMENT, com.example.ui.screens.chat.classifyAttachment(odtAtt))
        assertEquals(
            "application/vnd.oasis.opendocument.text",
            com.example.ui.screens.chat.resolveAttachmentMimeType(odtAtt)
        )

        // 3. TXT and Markdown -> INTERNAL_TEXT (keeps existing internal TXT viewer untouched)
        val txtAtt = Attachment(name = "pasted_text.txt", mimeType = "text/plain", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.INTERNAL_TEXT, com.example.ui.screens.chat.classifyAttachment(txtAtt))

        val mdAtt = Attachment(name = "README.md", mimeType = "text/markdown", isImage = false)
        assertEquals(com.example.ui.screens.chat.AttachmentOpenKind.INTERNAL_TEXT, com.example.ui.screens.chat.classifyAttachment(mdAtt))
    }

    // --- Phase 4: User Message Editing, Persistent Answer History, Retry & Database Migration ---

    @Test
    fun testRoomMigration4To5_preservesLegacyMessagesAndNormalizesHistory() = runBlocking {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val dbFile = context.getDatabasePath("migration_test_4_to_5.db")
        dbFile.delete()

        // 1. Create a v4 SQLite schema manually and insert legacy conversation + user/assistant messages
        val rawDb = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        rawDb.execSQL(
            """
            CREATE TABLE conversations (
                id TEXT PRIMARY KEY NOT NULL,
                workspaceId TEXT NOT NULL,
                title TEXT NOT NULL,
                endpointProfileId TEXT NOT NULL,
                isThinkingEnabled INTEGER NOT NULL DEFAULT 1,
                createdAt INTEGER NOT NULL,
                updatedAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY NOT NULL,
                conversationId TEXT NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                reasoningContent TEXT DEFAULT NULL,
                thoughtDurationSeconds INTEGER DEFAULT NULL,
                attachmentsJson TEXT DEFAULT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        rawDb.execSQL(
            "INSERT INTO conversations (id, workspaceId, title, endpointProfileId, isThinkingEnabled, createdAt, updatedAt) VALUES ('conv-legacy', 'ws-1', 'Legacy Chat', 'prof-1', 1, 1000, 1000)"
        )
        rawDb.execSQL(
            "INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds, attachmentsJson, createdAt) VALUES ('u-legacy', 'conv-legacy', 'user', 'Original legacy question', NULL, NULL, NULL, 1010)"
        )
        rawDb.execSQL(
            "INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds, attachmentsJson, createdAt) VALUES ('a-legacy', 'conv-legacy', 'assistant', 'Original legacy answer', 'Thought step 1', 3, NULL, 1020)"
        )

        // 2. Apply MIGRATION_4_5 via SupportSQLiteDatabase wrapper
        val supportDb = androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(null)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE messages (id TEXT PRIMARY KEY NOT NULL, conversationId TEXT NOT NULL, role TEXT NOT NULL, content TEXT NOT NULL, reasoningContent TEXT DEFAULT NULL, thoughtDurationSeconds INTEGER DEFAULT NULL, attachmentsJson TEXT DEFAULT NULL, createdAt INTEGER NOT NULL)"
                        )
                        db.execSQL(
                            "INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds, attachmentsJson, createdAt) VALUES ('u-legacy', 'conv-legacy', 'user', 'Original legacy question', NULL, NULL, NULL, 1010)"
                        )
                        db.execSQL(
                            "INSERT INTO messages (id, conversationId, role, content, reasoningContent, thoughtDurationSeconds, attachmentsJson, createdAt) VALUES ('a-legacy', 'conv-legacy', 'assistant', 'Original legacy answer', 'Thought step 1', 3, NULL, 1020)"
                        )
                    }
                    override fun onUpgrade(db: androidx.sqlite.db.SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        ).writableDatabase

        com.example.data.local.AppDatabase.MIGRATION_4_5.migrate(supportDb)

        val cursor = supportDb.query("SELECT id, role, content, activeAnswerIndex, generationStatus FROM messages ORDER BY createdAt ASC")
        assertEquals(2, cursor.count)
        assertTrue(cursor.moveToFirst())
        assertEquals("u-legacy", cursor.getString(0))
        assertEquals("Original legacy question", cursor.getString(2))
        assertEquals(0, cursor.getInt(3))
        assertEquals("COMPLETED", cursor.getString(4))
        assertTrue(cursor.moveToNext())
        assertEquals("a-legacy", cursor.getString(0))
        assertEquals("Original legacy answer", cursor.getString(2))
        cursor.close()
        supportDb.close()
        rawDb.close()
        dbFile.delete()
        Unit
    }

    @Test
    fun testEditLatestUserMessage_multipleEditsAnswerHistoryNavigationAndPersistence() = runBlocking {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val db = androidx.room.Room.inMemoryDatabaseBuilder(
            context,
            com.example.data.local.AppDatabase::class.java
        ).allowMainThreadQueries().build()

        try {
            val convRepo = com.example.data.repository.ConversationRepository(db.conversationDao(), db.messageDao())
            val endpointRepo = com.example.data.repository.EndpointRepository(db.endpointProfileDao())

            val profile = EndpointProfile(
                id = "prof-edit-1",
                name = "Test Model",
                category = ProfileCategory.ASTRA,
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = "http://localhost:8080/v1",
                selectedModel = "test-model"
            )
            endpointRepo.saveProfile(profile)
            val conv = convRepo.createConversation("ws-1", "History Test", profile.id)

            val cannedAnswers = ArrayDeque(
                listOf(
                    "Answer 1 for Q1",
                    "Answer 2 for Q2",
                    "Answer 3 for Q3",
                    "Regenerated Answer 4 for Q3",
                    "Retried Answer 5 for Q3",
                    "Turn 2 Answer 1"
                )
            )
            var shouldFailNextRequest = false

            val fakeAdapter = object : com.example.domain.adapter.ModelAdapter {
                override val id: String = "fake-adapter"
                override val endpointProfile: EndpointProfile = profile
                override suspend fun listModels() = Result.success(emptyList<com.example.data.model.ModelInfo>())
                override suspend fun testConnection() = Result.success(com.example.data.model.ConnectionStatus(true, 10, "OK"))
                override suspend fun sendMessage(request: UnifiedChatRequest) = Result.failure<com.example.data.model.UnifiedChatResponse>(UnsupportedOperationException())
                override fun streamMessage(request: UnifiedChatRequest): kotlinx.coroutines.flow.Flow<com.example.data.model.StreamChunk> = kotlinx.coroutines.flow.flow {
                    if (shouldFailNextRequest) {
                        throw java.io.IOException("Simulated network timeout")
                    }
                    val nextAnswer = cannedAnswers.removeFirst()
                    emit(com.example.data.model.StreamChunk(text = nextAnswer, isFinished = true))
                }
                override fun supportsVision() = true
                override fun supportsTools() = false
                override fun supportsThinking() = true
                override fun supportsStreaming() = true
                override fun cancel() {}
            }

            suspend fun pumpMainLooper() {
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                kotlinx.coroutines.delay(15)
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }

            val vm = com.example.ui.screens.chat.ChatViewModel(
                conversationId = conv.id,
                conversationRepository = convRepo,
                endpointRepository = endpointRepo,
                adapterFactory = { fakeAdapter }
            )

            // Wait for profile initialization
            var attempts = 0
            while (vm.uiState.value.currentProfile == null && attempts < 100) {
                pumpMainLooper()
                attempts++
            }
            assertNotNull(vm.uiState.value.currentProfile)

            // 1. Send initial question Q1 -> generates A1
            vm.updateInputText("Q1: What is 2 + 2?")
            vm.sendMessage()
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id).size < 2) {
                pumpMainLooper()
            }

            var messages = convRepo.getMessagesList(conv.id)
            assertEquals("Must have exactly 1 user bubble and 1 assistant bubble", 2, messages.size)
            val originalUserMsgId = messages[0].id
            val originalAssistantMsgId = messages[1].id
            assertEquals("Q1: What is 2 + 2?", messages[0].content)
            assertEquals("Answer 1 for Q1", messages[1].content)
            assertEquals(1, messages[1].effectiveAnswerHistory.size)
            assertEquals(0, messages[1].clampedActiveAnswerIndex)

            // 2. Edit latest user message to Q2 -> updates same user bubble & generates A2
            vm.startEditingLatestUserMessage(originalUserMsgId)
            pumpMainLooper()
            assertEquals(originalUserMsgId, vm.uiState.value.editingMessageId)
            assertEquals("Q1: What is 2 + 2?", vm.uiState.value.inputText)

            // Empty / whitespace-only edit must be ignored safely
            vm.updateInputText("   ")
            vm.sendMessage()
            pumpMainLooper()
            assertEquals("Empty edit must not clear editing mode or submit", originalUserMsgId, vm.uiState.value.editingMessageId)

            // Valid edit Q2
            vm.updateInputText("Q2: What is 3 + 3?")
            vm.sendMessage()
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id)[1].effectiveAnswerHistory.size < 2) {
                pumpMainLooper()
            }

            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Must NOT create a second user bubble on edit", 2, messages.size)
            assertEquals("User message ID must remain stable", originalUserMsgId, messages[0].id)
            assertEquals("Q2: What is 3 + 3?", messages[0].content)
            assertEquals(2, messages[0].effectiveQuestionVersions.size)
            assertEquals("Answer 2 for Q2", messages[1].content)
            assertEquals(2, messages[1].effectiveAnswerHistory.size)
            assertEquals(1, messages[1].clampedActiveAnswerIndex)

            // 3. Edit latest user message a second time to Q3 -> preserves Q1/A1, Q2/A2, and adds Q3/A3
            vm.startEditingLatestUserMessage(originalUserMsgId)
            pumpMainLooper()
            vm.updateInputText("Q3: What is 4 + 4?")
            vm.sendMessage()
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id)[1].effectiveAnswerHistory.size < 3) {
                pumpMainLooper()
            }

            messages = convRepo.getMessagesList(conv.id)
            assertEquals(2, messages.size)
            assertEquals("Q3: What is 4 + 4?", messages[0].content)
            assertEquals(3, messages[0].effectiveQuestionVersions.size)
            assertEquals("Answer 3 for Q3", messages[1].content)
            assertEquals(3, messages[1].effectiveAnswerHistory.size)
            assertEquals(2, messages[1].clampedActiveAnswerIndex)

            // 4. Navigate back to 1 / 3 (Q1 -> A1) and 2 / 3 (Q2 -> A2), then forward to 3 / 3 (Q3 -> A3)
            convRepo.selectAnswerVersion(conv.id, originalAssistantMsgId, 0)
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Selecting answer 1/3 must display Q1 in the user bubble", "Q1: What is 2 + 2?", messages[0].content)
            assertEquals("Selecting answer 1/3 must display A1 in the assistant bubble", "Answer 1 for Q1", messages[1].content)
            assertEquals(0, messages[1].clampedActiveAnswerIndex)
            assertEquals("Selecting older version must NOT delete newer versions", 3, messages[1].effectiveAnswerHistory.size)

            convRepo.selectAnswerVersion(conv.id, originalAssistantMsgId, 1)
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Q2: What is 3 + 3?", messages[0].content)
            assertEquals("Answer 2 for Q2", messages[1].content)
            assertEquals(1, messages[1].clampedActiveAnswerIndex)

            convRepo.selectAnswerVersion(conv.id, originalAssistantMsgId, 2)
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Returning to 3/3 must restore latest question Q3", "Q3: What is 4 + 4?", messages[0].content)
            assertEquals("Returning to 3/3 must restore latest answer A3", "Answer 3 for Q3", messages[1].content)
            assertEquals(2, messages[1].clampedActiveAnswerIndex)

            // 5. Regenerate answer for Q3 -> adds 4th answer version linked to Q3 without adding a new question version
            vm.regenerateAnswer(originalAssistantMsgId)
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id)[1].effectiveAnswerHistory.size < 4) {
                pumpMainLooper()
            }
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Regenerate must not add a new question version", 3, messages[0].effectiveQuestionVersions.size)
            assertEquals(4, messages[1].effectiveAnswerHistory.size)
            assertEquals(3, messages[1].clampedActiveAnswerIndex)
            assertEquals("Regenerated Answer 4 for Q3", messages[1].content)

            // 6. Failed edit/regeneration attempt preserves existing history and retries cleanly without duplicate user messages
            shouldFailNextRequest = true
            vm.regenerateAnswer(originalAssistantMsgId)
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id)[0].generationStatus != com.example.data.model.MessageGenerationStatus.FAILED) {
                pumpMainLooper()
            }
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Failed attempt must not corrupt or add to completed answerHistory", 4, messages[1].effectiveAnswerHistory.size)
            assertEquals("Existing answer remains intact", "Regenerated Answer 4 for Q3", messages[1].content)
            assertEquals(2, messages.size)

            // Retry the failed attempt -> succeeds without creating duplicate user messages or question versions
            shouldFailNextRequest = false
            vm.retryLastMessage()
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id)[1].effectiveAnswerHistory.size < 5) {
                pumpMainLooper()
            }
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Retry must not create duplicate user messages", 2, messages.size)
            assertEquals("Retry must not add duplicate question versions", 3, messages[0].effectiveQuestionVersions.size)
            assertEquals(com.example.data.model.MessageGenerationStatus.COMPLETED, messages[0].generationStatus)
            assertEquals(5, messages[1].effectiveAnswerHistory.size)
            assertEquals("Retried Answer 5 for Q3", messages[1].content)

            // 7. Send a subsequent new user message (Turn 2) -> older user message is no longer editable, while its history remains navigable
            vm.updateInputText("Turn 2 Question")
            vm.sendMessage()
            while (vm.uiState.value.isGenerating || convRepo.getMessagesList(conv.id).size < 4) {
                pumpMainLooper()
            }

            messages = convRepo.getMessagesList(conv.id)
            assertEquals(4, messages.size)
            val secondUserMsgId = messages[2].id
            assertFalse(originalUserMsgId == secondUserMsgId)

            // Attempting to start editing the older user message must be rejected
            vm.startEditingLatestUserMessage(originalUserMsgId)
            pumpMainLooper()
            assertEquals("Older user message must not enter edit mode", null, vm.uiState.value.editingMessageId)

            // Starting edit on the new latest user message succeeds
            vm.startEditingLatestUserMessage(secondUserMsgId)
            pumpMainLooper()
            assertEquals(secondUserMsgId, vm.uiState.value.editingMessageId)
            vm.cancelEditingMessage()
            pumpMainLooper()

            // Navigating history on Turn 1 still works independently without affecting Turn 2
            convRepo.selectAnswerVersion(conv.id, originalAssistantMsgId, 0)
            messages = convRepo.getMessagesList(conv.id)
            assertEquals("Q1: What is 2 + 2?", messages[0].content)
            assertEquals("Answer 1 for Q1", messages[1].content)
            assertEquals("Turn 2 Question", messages[2].content)
            assertEquals("Turn 2 Answer 1", messages[3].content)
        } finally {
            db.close()
        }
    }
}



