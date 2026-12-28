package com.example.domain.ronova

import com.example.data.model.Attachment
import com.example.data.model.Message
import com.example.data.model.UnifiedMessage

/**
 * Pure, testable helpers for:
 * 1) Building sliding context window payloads for LLM requests (system prompt, turn slicing,
 *    reasoning tag stripping, and compacting older attachments to `[attachment: <filename>]`).
 * 2) Extracting concise step headlines from live or completed reasoning streams.
 * 3) Deduplicating conversation titles (`Hi`, `Hi(1)`, `Hi(2)`) case-insensitively.
 */
object RonovaContextWindowBuilder {

    private val THINK_BLOCK_REGEX = Regex(
        pattern = "<(?:think|thinking|reasoning)>.*?</(?:think|thinking|reasoning)>",
        options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val UNCLOSED_THINK_BLOCK_REGEX = Regex(
        pattern = "<(?:think|thinking|reasoning)>.*$",
        options = setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )

    /**
     * Removes `<think>...</think>`, `<thinking>...</thinking>`, and `<reasoning>...</reasoning>`
     * blocks from prior assistant responses before sending them back as conversation history.
     */
    fun stripThinkingBlocks(text: String): String {
        if (text.isBlank()) return ""
        val withoutClosed = THINK_BLOCK_REGEX.replace(text, "")
        val withoutOpen = UNCLOSED_THINK_BLOCK_REGEX.replace(withoutClosed, "")
        return withoutOpen.trim()
    }

    /**
     * Builds the system prompt combining the user's selected AI Persona traits and optional
     * per-chat pinned context note. Returns null when neither is present.
     */
    fun buildSystemPrompt(
        personaTraits: Set<String>,
        pinnedNote: String? = null,
        workspaceSystemPrompt: String? = null
    ): String? {
        val cleanTraits = personaTraits.map { it.trim() }.filter { it.isNotEmpty() }
        val cleanWorkspacePrompt = workspaceSystemPrompt?.trim().orEmpty()
        val cleanNote = pinnedNote?.trim().orEmpty()
        if (cleanTraits.isEmpty() && cleanWorkspacePrompt.isEmpty() && cleanNote.isEmpty()) return null

        return buildString {
            if (cleanWorkspacePrompt.isNotEmpty()) {
                append(cleanWorkspacePrompt)
            }
            if (cleanTraits.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("AI Persona traits: ")
                append(cleanTraits.joinToString(", "))
                append(".")
            }
            if (cleanNote.isNotEmpty()) {
                if (isNotEmpty()) append("\n\n")
                append("Pinned chat context note:\n")
                append(cleanNote)
            }
        }
    }

    /**
     * Compacts attachment metadata on older turns inside the sliding window into
     * `[attachment: <filename>]` markers while dropping heavy inline payloads/base64.
     */
    fun formatOlderTurnWithCompactedAttachments(
        rawContent: String,
        attachments: List<Attachment>
    ): String {
        val cleanContent = rawContent.trim()
        if (attachments.isEmpty()) return cleanContent
        val markers = attachments
            .mapNotNull { att -> att.name.trim().takeIf { it.isNotEmpty() } }
            .joinToString("\n") { name -> "[attachment: $name]" }
        if (markers.isEmpty()) return cleanContent
        return if (cleanContent.isEmpty()) markers else "$cleanContent\n$markers"
    }

    /**
     * Constructs the outgoing [UnifiedMessage] list respecting:
     * - System prompt (`workspaceSystemPrompt` + `personaTraits` + optional `pinnedNote`)
     * - Sliding window of the last [contextWindowTurns] complete user/assistant turns
     *   (`2 * N` prior history messages) plus the current user turn (`0` = `All` history)
     * - Stripped thinking tags on assistant history messages
     * - Compacted `[attachment: <filename>]` markers on older turns vs full hydrated
     *   [currentTurnAttachments] on the active user turn.
     */
    fun buildOutgoingMessages(
        historyBeforeCurrent: List<Message>,
        currentUserPrompt: String,
        currentTurnAttachments: List<Attachment> = emptyList(),
        contextWindowTurns: Int = 5,
        personaTraits: Set<String> = emptySet(),
        pinnedNote: String? = null,
        workspaceSystemPrompt: String? = null
    ): List<UnifiedMessage> {
        val result = mutableListOf<UnifiedMessage>()

        buildSystemPrompt(
            personaTraits = personaTraits,
            pinnedNote = pinnedNote,
            workspaceSystemPrompt = workspaceSystemPrompt
        )?.let { sys ->
            result.add(UnifiedMessage(role = "system", content = sys))
        }

        // Normalize history: strip reasoning blocks from assistant turns & skip empty trailing artifacts
        val cleanedHistory = historyBeforeCurrent.mapNotNull { msg ->
            when (msg.role.lowercase()) {
                "assistant" -> {
                    val stripped = stripThinkingBlocks(msg.content)
                    if (stripped.isEmpty()) null
                    else UnifiedMessage(
                        role = "assistant",
                        content = stripped,
                        attachments = emptyList()
                    )
                }
                "user" -> {
                    val compacted = formatOlderTurnWithCompactedAttachments(
                        rawContent = msg.content,
                        attachments = msg.attachments
                    )
                    if (compacted.isEmpty()) null
                    else UnifiedMessage(
                        role = "user",
                        content = compacted,
                        attachments = emptyList()
                    )
                }
                "system" -> {
                    msg.content.trim().takeIf { it.isNotEmpty() }?.let {
                        UnifiedMessage(role = "system", content = it)
                    }
                }
                else -> null
            }
        }

        val windowedHistory = if (contextWindowTurns <= 0) {
            cleanedHistory
        } else {
            val maxHistoryMessages = contextWindowTurns * 2
            if (cleanedHistory.size > maxHistoryMessages) {
                cleanedHistory.takeLast(maxHistoryMessages)
            } else {
                cleanedHistory
            }
        }

        result.addAll(windowedHistory)

        result.add(
            UnifiedMessage(
                role = "user",
                content = currentUserPrompt,
                attachments = currentTurnAttachments
            )
        )

        return result
    }
}

object ReasoningHeadlineExtractor {

    private val MARKDOWN_HEADING_REGEX = Regex("^#{1,6}\\s+(.+)$")
    private val NUMBERED_OR_BULLETED_BOLD_REGEX = Regex(
        "^\\s*(?:\\d+[.)]\\s+|[-*]\\s+)?\\*\\*([^*\n]{3,60}?)[:：]?\\*\\*"
    )
    private val COLON_STEP_LINE_REGEX = Regex("^([^:*\n]{2,80})\\s*[:：]\\s*$")
    private val PREFIX_STEP_LINE_REGEX = Regex(
        "^(?:Step\\s+\\d+|Phase\\s+\\d+|الخطوة\\s+\\d+)\\s*[:\\-–—]\\s*(.{2,80})$",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_FILLER_HEADERS = setOf(
        "thinking process",
        "thinking",
        "reasoning",
        "chain of thought",
        "thought process"
    )

    /**
     * Scans the full reasoning text from start to end and extracts ordered step headlines
     * (English & Arabic), ignoring generic filler headers and nested single-asterisk items:
     * - Numbered/bulleted or standalone bold headings (`1.  **Analyze the Request:** ...`, `**Formulate the Response:**`)
     * - Markdown headings (`### Defining the requirements`)
     * - Colon-terminated step lines (`Formulating the answer:`, `تحليل الطلب:`)
     */
    fun extractAllHeadlines(reasoning: String): List<String> {
        if (reasoning.isBlank()) return emptyList()
        val headlines = mutableListOf<String>()
        var insideCodeFence = false

        for (rawLine in reasoning.lineSequence()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("```")) {
                insideCodeFence = !insideCodeFence
                continue
            }
            if (insideCodeFence || trimmed.isEmpty()) continue

            val candidate = parseLineHeadline(rawLine) ?: continue
            val clean = cleanHeadline(candidate)
            if (clean.length >= 2 &&
                !isGenericFillerHeader(clean) &&
                headlines.lastOrNull() != clean
            ) {
                headlines.add(clean)
            }
        }
        return headlines
    }

    /**
     * Scans the full reasoning text and returns the latest real step headline,
     * falling back to `"Thinking Process"` only when no real step headline has appeared yet.
     */
    fun extractLatestHeadline(reasoning: String): String? {
        if (reasoning.isBlank()) return null
        return extractAllHeadlines(reasoning).lastOrNull() ?: "Thinking Process"
    }

    /**
     * Returns a compact headline when the thinking box is collapsed after completion:
     * prefers the last meaningful step headline, falling back to the first non-filler line
     * or `"Thinking Process"` if none exist.
     */
    fun extractCollapsedSummaryHeadline(reasoning: String): String? {
        if (reasoning.isBlank()) return null
        val latest = extractAllHeadlines(reasoning).lastOrNull()
        if (!latest.isNullOrBlank()) return latest

        val firstMeaningful = reasoning.lineSequence()
            .map { it.trim() }
            .firstOrNull { line ->
                if (line.isEmpty() || line.startsWith("```")) {
                    false
                } else {
                    val cleanedLine = cleanHeadline(line)
                    cleanedLine.isNotEmpty() && !isGenericFillerHeader(cleanedLine)
                }
            } ?: return "Thinking Process"

        val cleaned = cleanHeadline(firstMeaningful)
        if (cleaned.length <= 72) return cleaned
        return cleaned.take(69).trimEnd() + "…"
    }

    private fun parseLineHeadline(rawLine: String): String? {
        val trimmed = rawLine.trim()
        // Ignore nested or standalone single-asterisk italic items like `*Option 1:*` or `*   *Option 1:*`
        val afterBullet = trimmed.replace(Regex("^(?:\\d+[.)]\\s+|[-*]\\s+)"), "")
        if (afterBullet.startsWith("*") && !afterBullet.startsWith("**")) {
            return null
        }

        MARKDOWN_HEADING_REGEX.matchEntire(trimmed)?.let { match ->
            return match.groupValues[1]
        }
        NUMBERED_OR_BULLETED_BOLD_REGEX.find(rawLine)?.let { match ->
            return match.groupValues[1]
        }
        PREFIX_STEP_LINE_REGEX.matchEntire(trimmed)?.let { match ->
            return match.groupValues[1]
        }
        COLON_STEP_LINE_REGEX.matchEntire(trimmed)?.let { match ->
            val left = match.groupValues[1].trim()
            // Avoid false positives on URLs, timestamps, bullet items, numbered prose, or JSON-like keys
            if (!left.startsWith("-") &&
                !left.contains("http", ignoreCase = true) &&
                !left.contains('{') &&
                !left.contains('"') &&
                !left.all { it.isDigit() } &&
                !Regex("^\\d+[.)]\\s+.*").matches(left)
            ) {
                return left
            }
        }
        return null
    }

    private fun isGenericFillerHeader(headline: String): Boolean {
        val normalized = headline
            .trim()
            .trimEnd(':', '：', '.', '-', '—', '–', '…')
            .replace(Regex("\\s+"), " ")
            .lowercase()
        return normalized in GENERIC_FILLER_HEADERS
    }

    private fun cleanHeadline(raw: String): String {
        var text = raw.trim()
        text = text.removePrefix("- ").removePrefix("* ").trim()
        while (text.startsWith("#")) {
            text = text.drop(1).trim()
        }
        text = text.replace("**", "").replace("__", "").trim()
        if (text.endsWith(":") || text.endsWith("：")) {
            text = text.dropLast(1).trim()
        }
        return text
    }
}

object ConversationTitleDeduplicator {

    private val EXISTING_SUFFIX_REGEX = Regex("^(.+?)\\((\\d+)\\)$")

    /**
     * Resolves a collision-free title within [existingTitles] (case-insensitive comparison):
     * `"Hi"` -> `"Hi(1)"` -> `"Hi(2)"`.
     */
    fun resolveUniqueTitle(
        desiredTitle: String,
        existingTitles: Collection<String>,
        fallbackTitle: String = "Chat"
    ): String {
        val normalizedDesired = desiredTitle
            .replace('\n', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifEmpty { fallbackTitle }

        val existingLower = existingTitles
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

        if (normalizedDesired.lowercase() !in existingLower) {
            return normalizedDesired
        }

        // Strip trailing (n) only if user/auto-title didn't intend a distinct literal base, or
        // try appending (1), (2), ... cleanly onto normalizedDesired first.
        var counter = 1
        while (true) {
            val candidate = "$normalizedDesired($counter)"
            if (candidate.lowercase() !in existingLower) {
                return candidate
            }
            counter++
        }
    }
}
