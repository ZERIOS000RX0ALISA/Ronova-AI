package com.example.ui.renderer

import com.example.data.model.MessageBlock
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager

object MessageParser {

    private val IMAGE_REGEX = """^!\[(.*?)\]\((https?://[^\s)]+)\)$""".toRegex()
    private val LATEX_ENV_START_REGEX = """^\\begin\{(aligned|align\*?|equation\*?|cases|matrix|pmatrix|bmatrix|vmatrix)\}""".toRegex()

    /**
     * Parses raw assistant or user markdown content into a list of structured MessageBlock items.
     * Resilient to partial markdown streams (e.g. unclosed code fences or math delimiters during active token generation).
     */
    fun parse(rawContent: String): List<MessageBlock> {
        if (rawContent.isBlank()) return emptyList()

        val startTime = System.currentTimeMillis()
        val blocks = parseInternal(rawContent)
        val durationMs = System.currentTimeMillis() - startTime
        if (durationMs >= 16L) {
            RonovaLogManager.getInstance().log(
                level = LogLevel.WARN,
                category = LogCategory.STREAMING,
                eventName = "RENDER_PARSE_SLOW",
                message = "MessageParser.parse took ${durationMs}ms (chars: ${rawContent.length}, blocks: ${blocks.size}, thread: ${Thread.currentThread().name})",
                durationMs = durationMs,
                component = "MessageParser"
            )
        }
        return blocks
    }

    private fun parseInternal(rawContent: String): List<MessageBlock> {
        if (rawContent.isBlank()) return emptyList()

        val blocks = mutableListOf<MessageBlock>()
        val lines = rawContent.lines()
        var i = 0

        while (i < lines.size) {
            val line = lines[i]

            // 1. Code Fence (``` or ````)
            if (line.trimStart().startsWith("```")) {
                val fencePrefix = line.trimStart().takeWhile { it == '`' }
                val language = line.trimStart().removePrefix(fencePrefix).trim().takeIf { it.isNotEmpty() }
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    val cur = lines[i]
                    if (cur.trimStart().startsWith(fencePrefix)) {
                        i++
                        break
                    } else {
                        codeLines.add(cur)
                        i++
                    }
                }
                blocks.add(MessageBlock.Code(language = language, content = codeLines.joinToString("\n")))
                continue
            }

            // 2. Standalone Math Block ($$, \[, or \begin{aligned/cases/equation/matrix}) starting at line
            val trimmedLine = line.trim()
            val envMatch = LATEX_ENV_START_REGEX.find(trimmedLine)
            if (envMatch != null) {
                val envName = envMatch.groupValues[1]
                val closeTag = "\\end{$envName}"
                val mathLines = mutableListOf<String>()
                if (trimmedLine.contains(closeTag)) {
                    blocks.add(MessageBlock.LatexBlock(content = trimmedLine, displayMode = true))
                    i++
                    continue
                }
                mathLines.add(line)
                i++
                while (i < lines.size) {
                    val cur = lines[i]
                    mathLines.add(cur)
                    if (cur.contains(closeTag)) {
                        i++
                        break
                    }
                    i++
                }
                blocks.add(MessageBlock.LatexBlock(content = mathLines.joinToString("\n"), displayMode = true))
                continue
            }

            val isDollarMathStart = trimmedLine.startsWith("$$")
            val isBracketMathStart = trimmedLine.startsWith("\\[")
            if (isDollarMathStart || isBracketMathStart) {
                val mathLines = mutableListOf<String>()
                val closeDelimiter = if (isDollarMathStart) "$$" else "\\]"
                val startPrefix = if (isDollarMathStart) "$$" else "\\["
                val restOfFirstLine = trimmedLine.removePrefix(startPrefix).trim()

                if (restOfFirstLine.endsWith(closeDelimiter) && restOfFirstLine.length >= closeDelimiter.length) {
                    // Single line math block: $$ formula $$ or \[ formula \]
                    val formula = restOfFirstLine.removeSuffix(closeDelimiter).trim()
                    blocks.add(MessageBlock.LatexBlock(content = formula, displayMode = true))
                    i++
                    continue
                }

                if (restOfFirstLine.isNotEmpty()) {
                    mathLines.add(restOfFirstLine)
                }
                i++
                while (i < lines.size) {
                    val cur = lines[i]
                    if (cur.trim().endsWith(closeDelimiter)) {
                        val lastPart = cur.trim().removeSuffix(closeDelimiter).trim()
                        if (lastPart.isNotEmpty()) mathLines.add(lastPart)
                        i++
                        break
                    } else {
                        mathLines.add(cur)
                        i++
                    }
                }
                blocks.add(MessageBlock.LatexBlock(content = mathLines.joinToString("\n"), displayMode = true))
                continue
            }

            // 3. Embedded Display Math within line: text $$ formula $$ text or text \[ formula \] text
            val dollarIdx = line.indexOf("$$")
            val bracketIdx = line.indexOf("\\[")
            val hasEmbeddedDollar = dollarIdx != -1 && line.indexOf("$$", dollarIdx + 2) != -1
            val hasEmbeddedBracket = bracketIdx != -1 && line.indexOf("\\]", bracketIdx + 2) != -1

            if (hasEmbeddedDollar || hasEmbeddedBracket) {
                val isDollar = hasEmbeddedDollar && (!hasEmbeddedBracket || dollarIdx < bracketIdx)
                val startDelim = if (isDollar) "$$" else "\\["
                val endDelim = if (isDollar) "$$" else "\\]"
                val start = if (isDollar) dollarIdx else bracketIdx
                val end = line.indexOf(endDelim, start + startDelim.length)

                val before = line.substring(0, start).trim()
                val mathContent = line.substring(start + startDelim.length, end).trim()
                val after = line.substring(end + endDelim.length).trim()

                if (before.isNotEmpty()) {
                    blocks.add(MessageBlock.Markdown(before))
                }
                blocks.add(MessageBlock.LatexBlock(content = mathContent, displayMode = true))
                if (after.isNotEmpty()) {
                    blocks.addAll(parseInternal(after))
                }
                i++
                continue
            }

            // 3b. Multiline Display Math opening mid-line and closing on a subsequent line
            if (dollarIdx != -1 || bracketIdx != -1) {
                val isDollar = dollarIdx != -1 && (bracketIdx == -1 || dollarIdx < bracketIdx)
                val startDelim = if (isDollar) "$$" else "\\["
                val endDelim = if (isDollar) "$$" else "\\]"
                val start = if (isDollar) dollarIdx else bracketIdx

                var closingLineIdx = -1
                for (j in (i + 1) until lines.size) {
                    if (lines[j].contains(endDelim)) {
                        closingLineIdx = j
                        break
                    }
                }
                if (closingLineIdx != -1) {
                    val before = line.substring(0, start).trim()
                    if (before.isNotEmpty()) {
                        blocks.add(MessageBlock.Markdown(before))
                    }
                    val mathLines = mutableListOf<String>()
                    val firstMathPart = line.substring(start + startDelim.length).trim()
                    if (firstMathPart.isNotEmpty()) {
                        mathLines.add(firstMathPart)
                    }
                    for (j in (i + 1) until closingLineIdx) {
                        mathLines.add(lines[j])
                    }
                    val closingLine = lines[closingLineIdx]
                    val closePos = closingLine.indexOf(endDelim)
                    val lastMathPart = closingLine.substring(0, closePos).trim()
                    if (lastMathPart.isNotEmpty()) {
                        mathLines.add(lastMathPart)
                    }
                    blocks.add(MessageBlock.LatexBlock(content = mathLines.joinToString("\n"), displayMode = true))

                    val after = closingLine.substring(closePos + endDelim.length).trim()
                    if (after.isNotEmpty()) {
                        blocks.addAll(parseInternal(after))
                    }
                    i = closingLineIdx + 1
                    continue
                }
            }

            // 4. Markdown Table (must have header line with | and divider line with |---|)
            if (isTableRow(line) && i + 1 < lines.size && isTableDivider(lines[i + 1])) {
                val headerCols = parseTableRow(line)
                i += 2 // skip header and divider
                val rows = mutableListOf<List<String>>()
                while (i < lines.size && isTableRow(lines[i])) {
                    rows.add(parseTableRow(lines[i]))
                    i++
                }
                blocks.add(MessageBlock.Table(columns = headerCols, rows = rows))
                continue
            }

            // 5. Standalone Markdown Image (![alt](url))
            val imageMatch = IMAGE_REGEX.find(line.trim())
            if (imageMatch != null) {
                val caption = imageMatch.groupValues[1].takeIf { it.isNotEmpty() }
                val url = imageMatch.groupValues[2]
                blocks.add(MessageBlock.ImageBlock(url = url, caption = caption))
                i++
                continue
            }

            // 6. Regular Markdown text / paragraph
            // Always consume the current line first to guarantee forward progress, then group subsequent prose lines
            val textLines = mutableListOf<String>()
            textLines.add(line)
            i++
            while (i < lines.size) {
                val cur = lines[i]
                val curTrim = cur.trim()
                val curDollarIdx = cur.indexOf("$$")
                val curBracketIdx = cur.indexOf("\\[")
                val curHasEmbeddedDollar = curDollarIdx != -1 && cur.indexOf("$$", curDollarIdx + 2) != -1
                val curHasEmbeddedBracket = curBracketIdx != -1 && cur.indexOf("\\]", curBracketIdx + 2) != -1
                val curHasMultilineClose = (curDollarIdx != -1 && ((i + 1) until lines.size).any { lines[it].contains("$$") }) ||
                    (curBracketIdx != -1 && ((i + 1) until lines.size).any { lines[it].contains("\\]") })
                if (cur.trimStart().startsWith("```") ||
                    curTrim.startsWith("$$") ||
                    curTrim.startsWith("\\[") ||
                    LATEX_ENV_START_REGEX.containsMatchIn(curTrim) ||
                    curHasEmbeddedDollar ||
                    curHasEmbeddedBracket ||
                    curHasMultilineClose ||
                    (isTableRow(cur) && i + 1 < lines.size && isTableDivider(lines[i + 1])) ||
                    IMAGE_REGEX.matches(curTrim)
                ) {
                    break
                }
                textLines.add(cur)
                i++
            }
            if (textLines.isNotEmpty()) {
                val textContent = textLines.joinToString("\n")
                if (textContent.isNotBlank()) {
                    blocks.add(MessageBlock.Markdown(textContent))
                }
            }
        }

        return blocks
    }

    private fun isTableRow(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.startsWith("|") && trimmed.endsWith("|") && trimmed.count { it == '|' } >= 2
    }

    private fun isTableDivider(line: String): Boolean {
        val trimmed = line.trim()
        if (!trimmed.startsWith("|") || !trimmed.endsWith("|")) return false
        val parts = trimmed.split("|").filter { it.isNotBlank() }
        return parts.isNotEmpty() && parts.all { col -> col.trim().all { c -> c == '-' || c == ':' } }
    }

    private fun parseTableRow(line: String): List<String> {
        val trimmed = line.trim().removePrefix("|").removeSuffix("|")
        return trimmed.split("|").map { it.trim() }
    }
}
