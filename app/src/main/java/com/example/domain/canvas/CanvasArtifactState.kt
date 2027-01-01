package com.example.domain.canvas

import com.example.data.model.MessageBlock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

enum class CanvasArtifactKind {
    CODE,
    MARKDOWN
}

enum class CanvasMode {
    PREVIEW,
    EDIT
}

data class CanvasArtifact(
    val artifactKey: String,
    val messageId: String,
    val answerIndex: Int,
    val kind: CanvasArtifactKind,
    val languageTag: String?,
    val title: String,
    val originalContent: String
) {
    val languageBadge: String
        get() = CanvasArtifactLanguageHelper.formatDisplayLanguage(languageTag, kind)
}

data class CanvasDraftState(
    val title: String,
    val content: String,
    val isDirty: Boolean
)

/**
 * In-memory session store preserving user Canvas edits per chat & artifact key
 * so closing and reopening an artifact keeps unsaved tweaks for the active session.
 */
class CanvasDraftStore {
    private val _drafts = MutableStateFlow<Map<String, CanvasDraftState>>(emptyMap())
    val drafts: StateFlow<Map<String, CanvasDraftState>> = _drafts.asStateFlow()

    fun resolveDraft(conversationId: String, artifact: CanvasArtifact): CanvasDraftState {
        val scopedKey = scopedKey(conversationId, artifact.artifactKey)
        return _drafts.value[scopedKey] ?: CanvasDraftState(
            title = artifact.title,
            content = artifact.originalContent,
            isDirty = false
        )
    }

    fun updateDraft(
        conversationId: String,
        artifact: CanvasArtifact,
        title: String,
        content: String
    ) {
        val scopedKey = scopedKey(conversationId, artifact.artifactKey)
        val isDirty = title != artifact.title || content != artifact.originalContent
        _drafts.update { current ->
            if (!isDirty) {
                current - scopedKey
            } else {
                current + (scopedKey to CanvasDraftState(
                    title = title,
                    content = content,
                    isDirty = true
                ))
            }
        }
    }

    fun resetDraft(conversationId: String, artifactKey: String) {
        val scopedKey = scopedKey(conversationId, artifactKey)
        _drafts.update { current -> current - scopedKey }
    }

    fun clearConversation(conversationId: String) {
        val prefix = "$conversationId::"
        _drafts.update { current ->
            current.filterKeys { !it.startsWith(prefix) }
        }
    }

    private fun scopedKey(conversationId: String, artifactKey: String): String {
        return "$conversationId::$artifactKey"
    }

    companion object {
        val shared = CanvasDraftStore()
    }
}

object CanvasArtifactLanguageHelper {

    fun formatDisplayLanguage(languageTag: String?, kind: CanvasArtifactKind): String {
        if (kind == CanvasArtifactKind.MARKDOWN && languageTag.isNullOrBlank()) {
            return "Markdown / Document"
        }
        val normalized = languageTag?.trim()?.lowercase(Locale.US).orEmpty()
        return when (normalized) {
            "", "txt", "text", "plaintext" -> {
                if (kind == CanvasArtifactKind.MARKDOWN) "Markdown / Document" else "Code"
            }
            "md", "markdown" -> "Markdown / Document"
            "rs", "rust" -> "Rust"
            "py", "python", "python3" -> "Python"
            "kt", "kotlin", "kts" -> "Kotlin"
            "java" -> "Java"
            "js", "javascript", "mjs", "cjs" -> "JavaScript"
            "ts", "typescript" -> "TypeScript"
            "tsx" -> "TSX"
            "jsx" -> "JSX"
            "c" -> "C"
            "cpp", "c++", "cc", "cxx", "hpp" -> "C++"
            "cs", "csharp", "c#" -> "C#"
            "go", "golang" -> "Go"
            "swift" -> "Swift"
            "rb", "ruby" -> "Ruby"
            "php" -> "PHP"
            "sql", "postgres", "sqlite", "mysql" -> "SQL"
            "json", "jsonc", "json5" -> "JSON"
            "yaml", "yml" -> "YAML"
            "toml" -> "TOML"
            "xml" -> "XML"
            "html", "htm" -> "HTML"
            "css", "scss", "sass" -> "CSS"
            "sh", "bash", "zsh", "shell" -> "Shell"
            "ps1", "powershell" -> "PowerShell"
            "dart" -> "Dart"
            "dockerfile", "docker" -> "Dockerfile"
            "gradle" -> "Gradle"
            else -> normalized.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
            }
        }
    }

    fun suggestFileNameAndMime(
        title: String,
        kind: CanvasArtifactKind,
        languageTag: String?
    ): Pair<String, String> {
        val extAndMime = resolveExtensionAndMime(kind, languageTag)
        val ext = extAndMime.first
        val mime = extAndMime.second
        val rawTitle = title.trim()
        val hasKnownExt = rawTitle.contains('.') &&
            rawTitle.substringAfterLast('.', "").let { it.length in 1..10 && it.all(Char::isLetterOrDigit) }

        val sanitizedBase = (if (hasKnownExt) rawTitle.substringBeforeLast('.') else rawTitle)
            .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
            .trim('_')
            .take(48)
            .ifBlank {
                if (kind == CanvasArtifactKind.CODE) "canvas_code" else "canvas_document"
            }

        val finalExt = if (hasKnownExt) {
            rawTitle.substringAfterLast('.').lowercase(Locale.US)
        } else {
            ext
        }
        return "$sanitizedBase.$finalExt" to mime
    }

    private fun resolveExtensionAndMime(
        kind: CanvasArtifactKind,
        languageTag: String?
    ): Pair<String, String> {
        if (kind == CanvasArtifactKind.MARKDOWN) {
            return "md" to "text/markdown"
        }
        return when (languageTag?.trim()?.lowercase(Locale.US).orEmpty()) {
            "rs", "rust" -> "rs" to "text/plain"
            "py", "python", "python3" -> "py" to "text/plain"
            "kt", "kotlin" -> "kt" to "text/plain"
            "kts" -> "kts" to "text/plain"
            "java" -> "java" to "text/plain"
            "js", "javascript", "mjs", "cjs" -> "js" to "text/javascript"
            "ts", "typescript" -> "ts" to "text/plain"
            "tsx" -> "tsx" to "text/plain"
            "jsx" -> "jsx" to "text/plain"
            "c" -> "c" to "text/plain"
            "cpp", "c++", "cc", "cxx" -> "cpp" to "text/plain"
            "cs", "csharp", "c#" -> "cs" to "text/plain"
            "go", "golang" -> "go" to "text/plain"
            "swift" -> "swift" to "text/plain"
            "rb", "ruby" -> "rb" to "text/plain"
            "php" -> "php" to "text/plain"
            "sql", "postgres", "sqlite", "mysql" -> "sql" to "application/sql"
            "json", "jsonc", "json5" -> "json" to "application/json"
            "yaml", "yml" -> "yaml" to "text/plain"
            "toml" -> "toml" to "text/plain"
            "xml" -> "xml" to "text/xml"
            "html", "htm" -> "html" to "text/html"
            "css" -> "css" to "text/css"
            "sh", "bash", "zsh", "shell" -> "sh" to "text/plain"
            "ps1", "powershell" -> "ps1" to "text/plain"
            "dart" -> "dart" to "text/plain"
            "md", "markdown" -> "md" to "text/markdown"
            else -> "txt" to "text/plain"
        }
    }
}

object CanvasArtifactDetector {
    const val MIN_CODE_LINES_FOR_CANVAS = 8
    const val MIN_LONG_RESPONSE_CHARS = 520
    const val MIN_LONG_RESPONSE_LINES = 14
    const val MIN_STRUCTURED_RESPONSE_CHARS = 260

    private val HEADING_LINE_REGEX = Regex("""^\s*#{1,6}\s+(.+)$""", RegexOption.MULTILINE)

    fun isCodeBlockEligible(block: MessageBlock.Code): Boolean {
        return block.content.lines().size >= MIN_CODE_LINES_FOR_CANVAS
    }

    fun shouldOfferCanvas(content: String, blocks: List<MessageBlock>): Boolean {
        if (content.isBlank()) return false

        val hasQualifyingCode = blocks.any { it is MessageBlock.Code && isCodeBlockEligible(it) }
        if (hasQualifyingCode) return true

        val trimmed = content.trim()
        val lineCount = trimmed.lines().size
        if (trimmed.length >= MIN_LONG_RESPONSE_CHARS || lineCount >= MIN_LONG_RESPONSE_LINES) {
            return true
        }

        val headingCount = HEADING_LINE_REGEX.findAll(trimmed).count()
        val hasRichBlock = blocks.any {
            it is MessageBlock.Table || it is MessageBlock.Checklist || it is MessageBlock.LatexBlock
        }
        val codeBlockCount = blocks.count { it is MessageBlock.Code }
        val isStructured = headingCount >= 2 || hasRichBlock || codeBlockCount >= 2
        return isStructured && trimmed.length >= MIN_STRUCTURED_RESPONSE_CHARS
    }

    fun extractPrimaryArtifact(
        messageId: String,
        answerIndex: Int,
        content: String,
        blocks: List<MessageBlock>
    ): CanvasArtifact? {
        if (!shouldOfferCanvas(content, blocks)) return null

        val indexedCodeBlocks = blocks.filterIsInstance<MessageBlock.Code>()
        val qualifyingCodeBlocks = indexedCodeBlocks.withIndex()
            .filter { isCodeBlockEligible(it.value) }

        val nonCodeProseChars = blocks.sumOf { block ->
            when (block) {
                is MessageBlock.Markdown -> block.content.trim().length
                is MessageBlock.Text -> block.content.trim().length
                else -> 0
            }
        }
        val hasTablesOrChecklists = blocks.any { it is MessageBlock.Table || it is MessageBlock.Checklist }
        val headingCount = HEADING_LINE_REGEX.findAll(content).count()

        if (qualifyingCodeBlocks.size == 1 &&
            indexedCodeBlocks.size == 1 &&
            nonCodeProseChars < 320 &&
            !hasTablesOrChecklists &&
            headingCount <= 1
        ) {
            val codeEntry = qualifyingCodeBlocks.first()
            return createArtifactForCodeBlock(
                messageId = messageId,
                answerIndex = answerIndex,
                codeIndex = codeEntry.index,
                block = codeEntry.value
            )
        }

        val docTitle = extractDocumentTitle(content) ?: "Markdown / Document"
        return CanvasArtifact(
            artifactKey = "msg:$messageId:ans:$answerIndex:doc",
            messageId = messageId,
            answerIndex = answerIndex,
            kind = CanvasArtifactKind.MARKDOWN,
            languageTag = "markdown",
            title = docTitle,
            originalContent = content
        )
    }

    fun createArtifactForCodeBlock(
        messageId: String,
        answerIndex: Int,
        codeIndex: Int,
        block: MessageBlock.Code
    ): CanvasArtifact {
        val displayLang = CanvasArtifactLanguageHelper.formatDisplayLanguage(
            languageTag = block.language,
            kind = CanvasArtifactKind.CODE
        )
        return CanvasArtifact(
            artifactKey = "msg:$messageId:ans:$answerIndex:code:$codeIndex",
            messageId = messageId,
            answerIndex = answerIndex,
            kind = CanvasArtifactKind.CODE,
            languageTag = block.language,
            title = displayLang,
            originalContent = block.content
        )
    }

    private fun extractDocumentTitle(content: String): String? {
        val firstHeading = HEADING_LINE_REGEX.find(content)?.groupValues?.getOrNull(1)
            ?.replace(Regex("[*_`~]"), "")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        return firstHeading?.take(64)
    }
}
