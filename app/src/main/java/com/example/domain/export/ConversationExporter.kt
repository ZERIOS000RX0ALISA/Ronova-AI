package com.example.domain.export

import com.example.data.model.Attachment
import com.example.data.model.Conversation
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.domain.ronova.AssistantMessageSegment
import com.example.domain.ronova.AssistantSegmentAccumulator
import com.example.domain.ronova.RonovaTimelineEntry
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.SegmentStorageKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class ExportFormat(
    val extension: String,
    val mimeType: String,
    val title: String,
    val subtitle: String
) {
    MARKDOWN(
        extension = "md",
        mimeType = "text/markdown",
        title = "Markdown (.md)",
        subtitle = "Best for debugging & sharing raw traces"
    ),
    HTML(
        extension = "html",
        mimeType = "text/html",
        title = "HTML (.html)",
        subtitle = "Styled readable archive with collapsible thinking blocks"
    )
}

data class ExportedConversationFile(
    val fileName: String,
    val format: ExportFormat,
    val content: String
)

data class ExportTraceData(
    val conversation: Conversation,
    val messages: List<Message>,
    val modelName: String? = null,
    val workspaceName: String? = null,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val toolEventsByMessageId: Map<String, List<RonovaToolEvent>> = emptyMap(),
    val timelinesByMessageId: Map<String, List<RonovaTimelineEntry>> = emptyMap(),
    val segmentsByMessageId: Map<String, List<AssistantMessageSegment>> = emptyMap()
)

object ConversationExporter {

    private val INVALID_FILENAME_CHARS = Regex("[/\\\\:*?\"<>|\\x00-\\x1F]")
    private val WHITESPACE_RUN = Regex("\\s+")
    private val MULTI_UNDERSCORE = Regex("_+")

    private val TOOL_BLOCK_REGEX = Regex(
        pattern = "(?is)<tool_call>([\\s\\S]*?)</tool_call>|<tool_response>([\\s\\S]*?)</tool_response>|```(?:tool|tool_call|silverplace|miyo|json_tool)\\s*([\\s\\S]*?)```"
    )
    private val SILVERPLACE_LINE_REGEX = Regex(
        pattern = "(?im)^\\s*(?:[-*]\\s*)?(?:\\[?(?:silverplace(?:_search|_map|_read|\\s*memory|\\s*search|\\s*map)?|miyo_search|miyo\\s*memory|miyo\\s*search|tool\\s*call|tool\\s*result|retrieved\\s*sources?)\\]?|(?:silverplace_search|silverplace_map|silverplace_read|miyo_search)\\s*\\().+$"
    )
    private val SOURCES_SECTION_REGEX = Regex(
        pattern = "(?is)(?:^|\\n)(?:#{1,4}\\s*)?(?:Sources|Retrieved Sources|SilverPlace Sources|Miyo Sources)\\s*:\\s*\\n((?:\\s*[-*\\d.]+.+\\n?)+)"
    )

    fun sanitizeFileNameStem(rawTitle: String, maxChars: Int = 60): String {
        val cleaned = rawTitle
            .trim()
            .replace(INVALID_FILENAME_CHARS, "_")
            .replace(WHITESPACE_RUN, "_")
            .replace(MULTI_UNDERSCORE, "_")
            .trim('_', '-', '.')
        if (cleaned.isEmpty()) return "ronova_chat"
        return if (cleaned.length <= maxChars) {
            cleaned
        } else {
            cleaned.take(maxChars).trimEnd('_', '-', '.').ifEmpty { "ronova_chat" }
        }
    }

    fun buildExportFileName(
        chatTitle: String,
        format: ExportFormat,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String {
        val dateStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(exportedAtMs))
        val stem = sanitizeFileNameStem(chatTitle)
        return "${stem}_${dateStr}.${format.extension}"
    }

    fun export(data: ExportTraceData, format: ExportFormat): ExportedConversationFile {
        val fileName = buildExportFileName(
            chatTitle = data.conversation.title,
            format = format,
            exportedAtMs = data.exportedAtMs
        )
        val orderedMessages = data.messages
            .withIndex()
            .sortedWith(compareBy<IndexedValue<Message>> { it.value.createdAt }.thenBy { it.index })
            .map { it.value }

        val content = when (format) {
            ExportFormat.MARKDOWN -> buildMarkdown(data, orderedMessages)
            ExportFormat.HTML -> buildHtml(data, orderedMessages)
        }
        return ExportedConversationFile(
            fileName = fileName,
            format = format,
            content = content
        )
    }

    internal fun extractToolAndSilverPlaceSteps(
        reasoning: String?,
        content: String
    ): List<String> {
        val steps = linkedSetOf<String>()
        val sources = listOfNotNull(reasoning, content)
        for (source in sources) {
            if (source.isBlank()) continue
            TOOL_BLOCK_REGEX.findAll(source).forEach { match ->
                val raw = match.value.trim()
                if (raw.isNotEmpty()) steps.add(raw)
            }
            SILVERPLACE_LINE_REGEX.findAll(source).forEach { match ->
                val line = match.value.trim()
                if (line.isNotEmpty()) steps.add(line)
            }
            SOURCES_SECTION_REGEX.findAll(source).forEach { match ->
                val block = match.value.trim()
                if (block.isNotEmpty()) steps.add(block)
            }
        }
        return steps.toList()
    }

    private fun resolveMessageTraceParts(
        message: Message,
        recordedToolEvents: List<RonovaToolEvent> = emptyList(),
        recordedTimeline: List<RonovaTimelineEntry> = emptyList(),
        recordedSegmentsByKey: Map<String, List<AssistantMessageSegment>> = emptyMap()
    ): ResolvedMessageParts {
        val isUser = message.role.equals("user", ignoreCase = true)
        return if (isUser) {
            val activeQv = message.effectiveQuestionVersions.firstOrNull {
                it.versionId == message.activeQuestionVersionId
            }
            val attachments = if (message.attachments.isNotEmpty()) {
                message.attachments
            } else {
                activeQv?.attachments.orEmpty()
            }
            ResolvedMessageParts(
                roleLabel = "USER",
                markdownHeading = "User",
                timestamp = formatTimestamp(message.createdAt),
                statusNote = statusLabelOrNull(message.generationStatus),
                attachments = attachments,
                reasoning = null,
                thoughtDurationSeconds = null,
                toolEvents = emptyList(),
                timelineEntries = emptyList(),
                toolSteps = emptyList(),
                segments = emptyList(),
                bodyText = message.content
            )
        } else {
            val activeAnswer = message.effectiveAnswerHistory.getOrNull(message.clampedActiveAnswerIndex)
            val reasoning = (activeAnswer?.reasoningContent ?: message.reasoningContent)
                ?.takeIf { it.isNotBlank() && it != "null" }
            val duration = activeAnswer?.thoughtDurationSeconds ?: message.thoughtDurationSeconds
            val body = activeAnswer?.content?.takeIf { it.isNotEmpty() } ?: message.content
            val toolSteps = extractToolAndSilverPlaceSteps(reasoning, body)
            val resolvedSegments = SegmentStorageKey.resolveExplicitForAssistantMessage(
                segmentsByKey = recordedSegmentsByKey,
                message = message
            )
            ResolvedMessageParts(
                roleLabel = "ASSISTANT",
                markdownHeading = "Assistant",
                timestamp = formatTimestamp(message.createdAt),
                statusNote = statusLabelOrNull(message.generationStatus),
                attachments = message.attachments,
                reasoning = reasoning,
                thoughtDurationSeconds = duration,
                toolEvents = recordedToolEvents,
                timelineEntries = recordedTimeline,
                toolSteps = toolSteps,
                segments = resolvedSegments,
                bodyText = body
            )
        }
    }

    private fun buildMarkdown(
        data: ExportTraceData,
        orderedMessages: List<Message>
    ): String {
        val title = data.conversation.title.ifBlank { "Untitled Chat" }
        val exportedAt = formatTimestamp(data.exportedAtMs)
        val modelLabel = data.modelName?.takeIf { it.isNotBlank() }
        val workspaceLabel = data.workspaceName?.takeIf { it.isNotBlank() }

        return buildString {
            appendLine("# $title")
            appendLine()
            appendLine("- **Exported:** $exportedAt")
            appendLine("- **Messages:** ${orderedMessages.size}")
            if (workspaceLabel != null) {
                appendLine("- **Workspace:** $workspaceLabel")
            }
            if (modelLabel != null) {
                appendLine("- **Model:** `$modelLabel`")
            }
            appendLine()
            appendLine("---")
            appendLine()

            if (orderedMessages.isEmpty()) {
                appendLine("_No messages in this conversation._")
                return@buildString
            }

            orderedMessages.forEachIndexed { index, message ->
                val parts = resolveMessageTraceParts(
                    message = message,
                    recordedToolEvents = data.toolEventsByMessageId[message.id].orEmpty(),
                    recordedTimeline = data.timelinesByMessageId[message.id].orEmpty(),
                    recordedSegmentsByKey = data.segmentsByMessageId
                )
                append("## ${parts.markdownHeading}")
                val metaBits = buildList {
                    add(parts.timestamp)
                    if (!parts.roleLabel.equals("USER", ignoreCase = true) && modelLabel != null) {
                        add("Model: `$modelLabel`")
                    }
                    parts.statusNote?.let { add("Status: $it") }
                }
                appendLine("  \n_${metaBits.joinToString(" · ")}_")
                appendLine()

                if (parts.attachments.isNotEmpty()) {
                    appendLine("**Attachments:**")
                    parts.attachments.forEach { att ->
                        appendLine("- ${formatAttachmentSummary(att)}")
                    }
                    appendLine()
                }

                if (!parts.roleLabel.equals("USER", ignoreCase = true) && parts.segments.isNotEmpty()) {
                    parts.segments.forEachIndexed { segIdx, segment ->
                        when (segment) {
                            is AssistantMessageSegment.Thinking -> {
                                if (segment.content.isNotBlank()) {
                                    val summaryLabel = AssistantSegmentAccumulator.formatThinkingLabel(
                                        segment = segment,
                                        isActiveSegment = false,
                                        fallbackDurationSeconds = if (segIdx == 0) parts.thoughtDurationSeconds else null
                                    )
                                    appendLine("<details>")
                                    appendLine("<summary>$summaryLabel</summary>")
                                    appendLine()
                                    appendLine(segment.content.trimEnd())
                                    appendLine()
                                    appendLine("</details>")
                                    appendLine()
                                }
                            }
                            is AssistantMessageSegment.Text -> {
                                if (segment.content.isNotBlank()) {
                                    appendLine(segment.content.trimEnd())
                                    appendLine()
                                }
                            }
                            is AssistantMessageSegment.Tool -> {
                                val toolEvent = segment.toRonovaToolEvent()
                                appendLine("<details>")
                                appendLine("<summary>Tool: ${toolEvent.displayToolName()} (${segment.state.wireValue})</summary>")
                                appendLine()
                                appendLine("```text")
                                appendLine(toolEvent.formatExportTraceLine())
                                appendLine("```")
                                appendLine()
                                appendLine("</details>")
                                appendLine()
                            }
                        }
                    }
                } else {
                    if (!parts.reasoning.isNullOrBlank()) {
                        val summaryLabel = if (parts.thoughtDurationSeconds != null && parts.thoughtDurationSeconds > 0) {
                            "Thinking (${parts.thoughtDurationSeconds}s)"
                        } else {
                            "Thinking"
                        }
                        appendLine("<details>")
                        appendLine("<summary>$summaryLabel</summary>")
                        appendLine()
                        appendLine(parts.reasoning.trimEnd())
                        appendLine()
                        appendLine("</details>")
                        appendLine()
                    }

                    val combinedToolEntries = buildList {
                        if (parts.timelineEntries.isNotEmpty()) {
                            parts.timelineEntries.forEach { entry ->
                                when (entry) {
                                    is RonovaTimelineEntry.StepNote -> add(entry.note.formatExportTraceLine())
                                    is RonovaTimelineEntry.ToolEvent -> add(entry.event.formatExportTraceLine())
                                }
                            }
                            parts.toolEvents.forEach { event ->
                                val line = event.formatExportTraceLine()
                                if (line !in this) add(line)
                            }
                        } else {
                            parts.toolEvents.forEach { event ->
                                add(event.formatExportTraceLine())
                            }
                        }
                        parts.toolSteps.forEach { step ->
                            if (step !in this) add(step)
                        }
                    }
                    if (combinedToolEntries.isNotEmpty()) {
                        appendLine("<details>")
                        appendLine("<summary>Tool Calls / SilverPlace Steps (${combinedToolEntries.size})</summary>")
                        appendLine()
                        combinedToolEntries.forEach { step ->
                            appendLine("```text")
                            appendLine(step)
                            appendLine("```")
                            appendLine()
                        }
                        appendLine()
                        appendLine("</details>")
                        appendLine()
                    }

                    val responseHeading = if (parts.roleLabel == "USER") "### Prompt" else "### Response"
                    appendLine(responseHeading)
                    appendLine()
                    if (parts.bodyText.isNotEmpty()) {
                        appendLine(parts.bodyText)
                    } else {
                        appendLine("_(Empty)_")
                    }
                }

                if (index < orderedMessages.lastIndex) {
                    appendLine()
                    appendLine("---")
                    appendLine()
                }
            }
        }
    }

    private fun buildHtml(
        data: ExportTraceData,
        orderedMessages: List<Message>
    ): String {
        val title = data.conversation.title.ifBlank { "Untitled Chat" }
        val exportedAt = formatTimestamp(data.exportedAtMs)
        val modelLabel = data.modelName?.takeIf { it.isNotBlank() }
        val workspaceLabel = data.workspaceName?.takeIf { it.isNotBlank() }

        return buildString {
            appendLine("<!DOCTYPE html>")
            appendLine("<html lang=\"en\">")
            appendLine("<head>")
            appendLine("<meta charset=\"UTF-8\">")
            appendLine("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">")
            appendLine("<title>${escapeHtml(title)} — Ronova AI Export</title>")
            appendLine("<style>")
            appendLine(
                """
                :root {
                    --bg: #070609;
                    --surface: #120E14;
                    --elevated: #1A141C;
                    --crimson-surface: #2D161D;
                    --crimson: #C81D35;
                    --flare: #FF4D63;
                    --gold: #E6B85C;
                    --text: #F1E9EA;
                    --muted: #9C8F96;
                    --border: rgba(200, 29, 53, 0.28);
                }
                * { box-sizing: border-box; }
                body {
                    margin: 0;
                    padding: 24px 16px 48px;
                    background: var(--bg);
                    color: var(--text);
                    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Noto Sans Arabic", sans-serif;
                    line-height: 1.6;
                }
                .container {
                    max-width: 860px;
                    margin: 0 auto;
                }
                .header-card {
                    background: linear-gradient(145deg, var(--surface), var(--crimson-surface));
                    border: 1px solid var(--border);
                    border-radius: 16px;
                    padding: 20px 22px;
                    margin-bottom: 22px;
                }
                .brand {
                    font-size: 11px;
                    letter-spacing: 0.14em;
                    text-transform: uppercase;
                    color: var(--crimson);
                    font-weight: 700;
                    margin-bottom: 6px;
                }
                h1 {
                    margin: 0 0 12px;
                    font-size: 22px;
                    color: var(--text);
                }
                .meta-grid {
                    display: flex;
                    flex-wrap: wrap;
                    gap: 8px 16px;
                    font-size: 13px;
                    color: var(--muted);
                }
                .meta-pill {
                    background: rgba(7, 6, 9, 0.55);
                    border: 1px solid var(--border);
                    border-radius: 999px;
                    padding: 3px 10px;
                    color: var(--text);
                }
                .message-card {
                    background: var(--surface);
                    border: 1px solid var(--border);
                    border-radius: 14px;
                    padding: 16px 18px;
                    margin-bottom: 14px;
                }
                .message-card.user {
                    background: var(--elevated);
                    border-color: rgba(255, 77, 99, 0.35);
                }
                .msg-header {
                    display: flex;
                    flex-wrap: wrap;
                    justify-content: space-between;
                    align-items: center;
                    gap: 8px;
                    margin-bottom: 10px;
                    font-size: 12px;
                    color: var(--muted);
                }
                .role-badge {
                    display: inline-block;
                    font-weight: 700;
                    font-size: 11px;
                    letter-spacing: 0.08em;
                    padding: 2px 9px;
                    border-radius: 999px;
                    border: 1px solid var(--border);
                    background: var(--crimson-surface);
                    color: var(--flare);
                }
                .message-card.user .role-badge {
                    background: var(--crimson);
                    color: #FFFFFF;
                    border-color: var(--crimson);
                }
                .attachments {
                    margin: 0 0 12px;
                    padding: 8px 12px;
                    background: rgba(255, 255, 255, 0.03);
                    border: 1px solid rgba(255, 255, 255, 0.08);
                    border-radius: 10px;
                    font-size: 12.5px;
                    color: var(--muted);
                }
                details {
                    margin: 0 0 12px;
                    background: rgba(7, 6, 9, 0.55);
                    border: 1px solid var(--border);
                    border-radius: 10px;
                    overflow: hidden;
                }
                details.thinking-block summary {
                    color: var(--gold);
                }
                details.tool-block summary {
                    color: var(--flare);
                }
                .tool-event-row {
                    display: flex;
                    flex-wrap: wrap;
                    align-items: center;
                    gap: 8px;
                    padding: 8px 10px;
                    margin-top: 8px;
                    border-radius: 8px;
                    background: rgba(255, 255, 255, 0.03);
                    border: 1px solid rgba(255, 255, 255, 0.08);
                    font-size: 13px;
                }
                .tool-pill {
                    font-size: 10.5px;
                    font-weight: 700;
                    letter-spacing: 0.06em;
                    text-transform: uppercase;
                    padding: 2px 7px;
                    border-radius: 999px;
                }
                .tool-pill.running, .tool-pill.escalated { background: rgba(230, 184, 92, 0.16); color: var(--gold); }
                .tool-pill.success { background: rgba(46, 204, 113, 0.16); color: #2ECC71; }
                .tool-pill.failed, .tool-pill.frozen { background: rgba(245, 158, 11, 0.18); color: #F59E0B; }
                summary {
                    cursor: pointer;
                    padding: 9px 12px;
                    font-size: 13px;
                    font-weight: 600;
                    user-select: none;
                }
                .details-body {
                    padding: 0 12px 12px;
                    border-top: 1px solid rgba(255, 255, 255, 0.06);
                    font-size: 13.5px;
                    color: #D7CED2;
                }
                .msg-body {
                    font-size: 15px;
                    color: var(--text);
                    word-wrap: break-word;
                }
                .msg-body p { margin: 0 0 10px; }
                .msg-body p:last-child { margin-bottom: 0; }
                pre {
                    background: #070609;
                    border: 1px solid rgba(200, 29, 53, 0.3);
                    border-radius: 10px;
                    padding: 12px;
                    overflow-x: auto;
                    margin: 10px 0;
                    direction: ltr;
                    text-align: left;
                }
                code {
                    font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
                    font-size: 13px;
                    background: rgba(255, 255, 255, 0.07);
                    padding: 1px 5px;
                    border-radius: 5px;
                }
                pre code {
                    background: transparent;
                    padding: 0;
                    border-radius: 0;
                }
                .code-lang {
                    font-size: 10.5px;
                    color: var(--gold);
                    text-transform: uppercase;
                    letter-spacing: 0.08em;
                    margin-bottom: 6px;
                    display: block;
                }
                """.trimIndent()
            )
            appendLine("</style>")
            appendLine("</head>")
            appendLine("<body>")
            appendLine("<div class=\"container\">")

            appendLine("<header class=\"header-card\">")
            appendLine("<div class=\"brand\">RONOVA AI &bull; CONVERSATION TRACE</div>")
            appendLine("<h1 dir=\"auto\">${escapeHtml(title)}</h1>")
            appendLine("<div class=\"meta-grid\">")
            appendLine("<span class=\"meta-pill\">Exported: ${escapeHtml(exportedAt)}</span>")
            appendLine("<span class=\"meta-pill\">Messages: ${orderedMessages.size}</span>")
            if (workspaceLabel != null) {
                appendLine("<span class=\"meta-pill\">Workspace: ${escapeHtml(workspaceLabel)}</span>")
            }
            if (modelLabel != null) {
                appendLine("<span class=\"meta-pill\">Model: ${escapeHtml(modelLabel)}</span>")
            }
            appendLine("</div>")
            appendLine("</header>")

            if (orderedMessages.isEmpty()) {
                appendLine("<div class=\"message-card\"><p style=\"color: var(--muted);\">No messages in this conversation.</p></div>")
            } else {
                orderedMessages.forEach { message ->
                    val parts = resolveMessageTraceParts(
                        message = message,
                        recordedToolEvents = data.toolEventsByMessageId[message.id].orEmpty(),
                        recordedTimeline = data.timelinesByMessageId[message.id].orEmpty(),
                        recordedSegmentsByKey = data.segmentsByMessageId
                    )
                    val roleClass = if (parts.roleLabel == "USER") "user" else "assistant"
                    appendLine("<article class=\"message-card $roleClass\" dir=\"auto\">")
                    appendLine("<div class=\"msg-header\" dir=\"ltr\">")
                    append("<div><span class=\"role-badge\">${parts.roleLabel}</span>")
                    if (parts.roleLabel == "ASSISTANT" && modelLabel != null) {
                        append(" <span style=\"margin-left:8px;\">${escapeHtml(modelLabel)}</span>")
                    }
                    if (parts.statusNote != null) {
                        append(" <span style=\"margin-left:8px;color:var(--flare);\">(${escapeHtml(parts.statusNote)})</span>")
                    }
                    appendLine("</div>")
                    appendLine("<span>${escapeHtml(parts.timestamp)}</span>")
                    appendLine("</div>")

                    if (parts.attachments.isNotEmpty()) {
                        appendLine("<div class=\"attachments\"><strong>Attachments:</strong><ul>")
                        parts.attachments.forEach { att ->
                            appendLine("<li>${escapeHtml(formatAttachmentSummary(att))}</li>")
                        }
                        appendLine("</ul></div>")
                    }

                    if (!parts.roleLabel.equals("USER", ignoreCase = true) && parts.segments.isNotEmpty()) {
                        parts.segments.forEachIndexed { segIdx, segment ->
                            when (segment) {
                                is AssistantMessageSegment.Thinking -> {
                                    if (segment.content.isNotBlank()) {
                                        val summaryLabel = AssistantSegmentAccumulator.formatThinkingLabel(
                                            segment = segment,
                                            isActiveSegment = false,
                                            fallbackDurationSeconds = if (segIdx == 0) parts.thoughtDurationSeconds else null
                                        )
                                        appendLine("<details class=\"thinking-block\">")
                                        appendLine("<summary>${escapeHtml(summaryLabel)}</summary>")
                                        appendLine("<div class=\"details-body\" dir=\"auto\">${renderRichTextAsHtml(segment.content)}</div>")
                                        appendLine("</details>")
                                    }
                                }
                                is AssistantMessageSegment.Text -> {
                                    if (segment.content.isNotBlank()) {
                                        appendLine("<div class=\"msg-body\" dir=\"auto\">")
                                        appendLine(renderRichTextAsHtml(segment.content))
                                        appendLine("</div>")
                                    }
                                }
                                is AssistantMessageSegment.Tool -> {
                                    val event = segment.toRonovaToolEvent()
                                    val stateClass = event.state.code
                                    val detail = event.formatDetailMeta()?.let { " · $it" }.orEmpty()
                                    appendLine("<details class=\"tool-block\">")
                                    appendLine("<summary>${escapeHtml("Tool: ${event.displayToolName()} (${segment.state.wireValue})")}</summary>")
                                    appendLine("<div class=\"details-body\" dir=\"ltr\">")
                                    append("<div class=\"tool-event-row\">")
                                    append("<span class=\"tool-pill $stateClass\">${escapeHtml(segment.state.wireValue)}</span>")
                                    append("<span dir=\"auto\">${escapeHtml(event.formatSummaryLine())}</span>")
                                    if (detail.isNotEmpty()) {
                                        append("<span style=\"color:var(--muted);font-size:12px;\">${escapeHtml(detail)}</span>")
                                    }
                                    appendLine("</div>")
                                    appendLine("<pre><code>${escapeHtml(event.formatExportTraceLine())}</code></pre>")
                                    appendLine("</div>")
                                    appendLine("</details>")
                                }
                            }
                        }
                    } else {
                        if (!parts.reasoning.isNullOrBlank()) {
                            val summaryLabel = if (parts.thoughtDurationSeconds != null && parts.thoughtDurationSeconds > 0) {
                                "Thinking (${parts.thoughtDurationSeconds}s)"
                            } else {
                                "Thinking"
                            }
                            appendLine("<details class=\"thinking-block\">")
                            appendLine("<summary>${escapeHtml(summaryLabel)}</summary>")
                            appendLine("<div class=\"details-body\" dir=\"auto\">${renderRichTextAsHtml(parts.reasoning)}</div>")
                            appendLine("</details>")
                        }

                        val timelineOrToolsCount = if (parts.timelineEntries.isNotEmpty()) {
                            parts.timelineEntries.size
                        } else {
                            parts.toolEvents.size
                        }
                        val totalToolCount = timelineOrToolsCount + parts.toolSteps.size
                        if (totalToolCount > 0) {
                            appendLine("<details class=\"tool-block\">")
                            appendLine("<summary>Tool Calls / SilverPlace Steps ($totalToolCount)</summary>")
                            appendLine("<div class=\"details-body\" dir=\"ltr\">")
                            if (parts.timelineEntries.isNotEmpty()) {
                                parts.timelineEntries.forEach { entry ->
                                    when (entry) {
                                        is RonovaTimelineEntry.StepNote -> {
                                            append("<div class=\"tool-event-row\" dir=\"auto\">")
                                            append("<span class=\"tool-pill running\">step note</span>")
                                            append("<span>${escapeHtml(entry.note.text)}</span>")
                                            appendLine("</div>")
                                        }
                                        is RonovaTimelineEntry.ToolEvent -> {
                                            val event = entry.event
                                            val stateClass = event.state.code
                                            val detail = event.formatDetailMeta()?.let { " · $it" }.orEmpty()
                                            append("<div class=\"tool-event-row\">")
                                            append("<span class=\"tool-pill $stateClass\">${escapeHtml(event.state.code)}</span>")
                                            append("<span dir=\"auto\">${escapeHtml(event.formatSummaryLine())}</span>")
                                            if (detail.isNotEmpty()) {
                                                append("<span style=\"color:var(--muted);font-size:12px;\">${escapeHtml(detail)}</span>")
                                            }
                                            appendLine("</div>")
                                            appendLine("<pre><code>${escapeHtml(event.formatExportTraceLine())}</code></pre>")
                                        }
                                    }
                                }
                            } else {
                                parts.toolEvents.forEach { event ->
                                    val stateClass = event.state.code
                                    val detail = event.formatDetailMeta()?.let { " · $it" }.orEmpty()
                                    append("<div class=\"tool-event-row\">")
                                    append("<span class=\"tool-pill $stateClass\">${escapeHtml(event.state.code)}</span>")
                                    append("<span dir=\"auto\">${escapeHtml(event.formatSummaryLine())}</span>")
                                    if (detail.isNotEmpty()) {
                                        append("<span style=\"color:var(--muted);font-size:12px;\">${escapeHtml(detail)}</span>")
                                    }
                                    appendLine("</div>")
                                    appendLine("<pre><code>${escapeHtml(event.formatExportTraceLine())}</code></pre>")
                                }
                            }
                            parts.toolSteps.forEach { step ->
                                appendLine("<pre><code>${escapeHtml(step)}</code></pre>")
                            }
                            appendLine("</div>")
                            appendLine("</details>")
                        }

                        appendLine("<div class=\"msg-body\" dir=\"auto\">")
                        if (parts.bodyText.isNotEmpty()) {
                            appendLine(renderRichTextAsHtml(parts.bodyText))
                        } else {
                            appendLine("<p style=\"color: var(--muted);\"><em>(Empty)</em></p>")
                        }
                        appendLine("</div>")
                    }
                    appendLine("</article>")
                }
            }

            appendLine("</div>")
            appendLine("</body>")
            appendLine("</html>")
        }
    }

    private fun renderRichTextAsHtml(raw: String): String {
        val normalized = raw.replace("\r\n", "\n")
        val fenceRegex = Regex("```([a-zA-Z0-9_+.-]*)\\n([\\s\\S]*?)```")
        val out = StringBuilder()
        var cursor = 0

        for (match in fenceRegex.findAll(normalized)) {
            if (match.range.first > cursor) {
                val plainSegment = normalized.substring(cursor, match.range.first)
                out.append(renderPlainParagraphsAsHtml(plainSegment))
            }
            val lang = match.groupValues[1].trim()
            val code = match.groupValues[2].trimEnd('\n')
            out.append("<pre>")
            if (lang.isNotEmpty()) {
                out.append("<span class=\"code-lang\">${escapeHtml(lang)}</span>")
            }
            out.append("<code>${escapeHtml(code)}</code></pre>")
            cursor = match.range.last + 1
        }
        if (cursor < normalized.length) {
            out.append(renderPlainParagraphsAsHtml(normalized.substring(cursor)))
        }
        return out.toString()
    }

    private fun renderPlainParagraphsAsHtml(segment: String): String {
        if (segment.isBlank()) return ""
        val blocks = segment.trim('\n').split(Regex("\\n{2,}"))
        return buildString {
            blocks.forEach { block ->
                val trimmed = block.trim()
                if (trimmed.isNotEmpty()) {
                    val inlineHtml = renderInlineCodeAndBreaks(trimmed)
                    append("<p dir=\"auto\">").append(inlineHtml).append("</p>\n")
                }
            }
        }
    }

    private fun renderInlineCodeAndBreaks(text: String): String {
        val inlineCodeRegex = Regex("`([^`\\n]+)`")
        val out = StringBuilder()
        var cursor = 0
        for (match in inlineCodeRegex.findAll(text)) {
            if (match.range.first > cursor) {
                out.append(escapeHtml(text.substring(cursor, match.range.first)).replace("\n", "<br/>"))
            }
            out.append("<code>").append(escapeHtml(match.groupValues[1])).append("</code>")
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            out.append(escapeHtml(text.substring(cursor)).replace("\n", "<br/>"))
        }
        return out.toString()
    }

    internal fun escapeHtml(input: String): String {
        val out = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(ch)
            }
        }
        return out.toString()
    }

    private fun formatAttachmentSummary(att: Attachment): String {
        val typeLabel = att.mimeType.ifBlank { if (att.isImage) "image/*" else "application/octet-stream" }
        val sizeLabel = if (att.sizeBytes > 0L) ", ${formatByteSize(att.sizeBytes)}" else ""
        return "${att.name} ($typeLabel$sizeLabel)"
    }

    private fun formatByteSize(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> "${(bytes / 1024.0).toInt().coerceAtLeast(1)} KB"
            else -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
        }
    }

    private fun formatTimestamp(timestampMs: Long): String {
        return SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(timestampMs))
    }

    private fun statusLabelOrNull(status: String): String? {
        return when (status) {
            MessageGenerationStatus.FAILED -> "Failed"
            MessageGenerationStatus.CANCELLED -> "Cancelled"
            MessageGenerationStatus.GENERATING -> "Generating"
            else -> null
        }
    }

    private data class ResolvedMessageParts(
        val roleLabel: String,
        val markdownHeading: String,
        val timestamp: String,
        val statusNote: String?,
        val attachments: List<Attachment>,
        val reasoning: String?,
        val thoughtDurationSeconds: Int?,
        val toolEvents: List<RonovaToolEvent>,
        val timelineEntries: List<RonovaTimelineEntry>,
        val toolSteps: List<String>,
        val segments: List<AssistantMessageSegment>,
        val bodyText: String
    )
}
