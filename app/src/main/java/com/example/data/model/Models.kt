package com.example.data.model

import com.example.domain.collam.CollamProposal
import com.example.domain.mozart.MozartProposal
import com.example.domain.ronova.RonovaStepNote
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.WebImageResult
import com.example.domain.safety.SafetyEvent
import com.example.domain.uitools.ClientUiToolsConfig
import java.util.UUID

/**
 * Category tag for Endpoint Profiles:
 * Flash (⚡ fast/cheap), System (🧠 heavy/capable), Astra (☄️ local/self-hosted/custom)
 */
object ProfileCategory {
    const val FLASH = "flash"
    const val SYSTEM = "system"
    const val ASTRA = "astra"

    val ALL = listOf(FLASH, SYSTEM, ASTRA)

    fun getDisplayName(category: String): String = when (category.lowercase()) {
        FLASH -> "Flash"
        SYSTEM -> "System"
        ASTRA -> "Astra"
        else -> category.replaceFirstChar { it.uppercase() }
    }

    fun getIconEmoji(category: String): String = when (category.lowercase()) {
        FLASH -> "⚡"
        SYSTEM -> "🧠"
        ASTRA -> "☄️"
        else -> "✨"
    }

    fun getDescription(category: String): String = when (category.lowercase()) {
        FLASH -> "Fast & lightweight models"
        SYSTEM -> "Heavy & high-capability models"
        ASTRA -> "Local & self-hosted endpoints"
        else -> "Custom model endpoint"
    }
}

/**
 * Supported provider types
 */
object ProviderType {
    const val OPENAI_COMPATIBLE = "openai-compatible"
    const val GEMINI = "gemini"
    const val ANTHROPIC = "anthropic"

    val ALL = listOf(OPENAI_COMPATIBLE, GEMINI, ANTHROPIC)

    fun getDisplayName(type: String): String = when (type.lowercase()) {
        OPENAI_COMPATIBLE -> "OpenAI / Compatible"
        GEMINI -> "Google Gemini"
        ANTHROPIC -> "Anthropic Claude"
        else -> type
    }

    fun getDefaultBaseUrl(type: String): String = when (type.lowercase()) {
        GEMINI -> "https://generativelanguage.googleapis.com"
        ANTHROPIC -> "https://api.anthropic.com/v1"
        else -> "https://api.openai.com/v1"
    }
}

/**
 * Declared capabilities of the endpoint profile
 */
data class ProfileCapabilities(
    val chat: Boolean = true,
    val vision: Boolean = false,
    val tools: Boolean = false,
    val streaming: Boolean = true,
    val thinking: Boolean = false,
)

/**
 * Core Endpoint Profile representation across the application
 */
data class EndpointProfile(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val category: String = ProfileCategory.ASTRA,
    val providerType: String = ProviderType.OPENAI_COMPATIBLE,
    val baseUrl: String,
    val apiKey: String? = null, // In-memory decrypted or null. Masked in logs.
    val selectedModel: String,
    val capabilities: ProfileCapabilities = ProfileCapabilities(),
    val contextLength: Int? = null,
    val thinkingBudget: Int? = null,
    val createdAt: String = java.text.SimpleDateFormat(
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        java.util.Locale.US
    ).format(java.util.Date())
) {
    override fun toString(): String {
        val maskedKey = if (apiKey.isNullOrEmpty()) "none" else "present (masked)"
        return "EndpointProfile(id=$id, name='$name', category=$category, providerType=$providerType, baseUrl='$baseUrl', model='$selectedModel', apiKey=$maskedKey)"
    }
}

/**
 * Model info discovered from GET /models or provider catalog
 */
data class ModelInfo(
    val id: String,
    val name: String = id,
    val contextLength: Int? = null,
    val description: String? = null,
    val ownedBy: String? = null,
    val supportsVision: Boolean = false,
    val supportsThinking: Boolean = false,
    val supportsTools: Boolean = false
)

/**
 * Result of connection test
 */
data class ConnectionStatus(
    val isSuccessful: Boolean,
    val latencyMs: Long,
    val message: String,
    val modelCount: Int = 0,
    val models: List<ModelInfo> = emptyList()
)

/**
 * File or image attachment for multimodal interaction
 */
data class Attachment(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val mimeType: String,
    val sizeBytes: Long = 0,
    val uriString: String? = null,
    val base64Data: String? = null,
    val extractedText: String? = null,
    val isImage: Boolean = mimeType.startsWith("image/"),
    val lineCount: Int? = null,
    val isEncoding: Boolean = false,
    val serverRefId: String? = null
)

/**
 * OpenAI-compatible client-side tool call descriptor
 */
data class ClientToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String = "{}"
)

/**
 * Unified Chat Message
 */
data class UnifiedMessage(
    val role: String, // "user", "assistant", "system", "tool"
    val content: String,
    val attachments: List<Attachment> = emptyList(),
    val name: String? = null,
    val toolCallId: String? = null,
    val toolCalls: List<ClientToolCall> = emptyList()
)

/**
 * Multi-level reasoning / thinking intensity modes.
 */
enum class ReasoningMode(
    val code: String,
    val chipLabel: String,
    val displayName: String,
    val effort: String?,
    val budgetTokens: Int?,
    val enableThinking: Boolean,
    val subtitle: String
) {
    AUTO(
        code = "auto",
        chipLabel = "Auto",
        displayName = "Auto",
        effort = null,
        budgetTokens = null,
        enableThinking = true,
        subtitle = "Flash: Off • Think: Med • Astra: High"
    ),
    OFF(
        code = "off",
        chipLabel = "Off",
        displayName = "Off",
        effort = "none",
        budgetTokens = 0,
        enableThinking = false,
        subtitle = "Direct response (no thinking)"
    ),
    LOW(
        code = "low",
        chipLabel = "Low",
        displayName = "Low",
        effort = "low",
        budgetTokens = 512,
        enableThinking = true,
        subtitle = "Light reasoning • 512 tokens"
    ),
    MEDIUM(
        code = "medium",
        chipLabel = "Med",
        displayName = "Medium",
        effort = "medium",
        budgetTokens = 2048,
        enableThinking = true,
        subtitle = "Balanced reasoning • 2048 tokens"
    ),
    HIGH(
        code = "high",
        chipLabel = "High",
        displayName = "High",
        effort = "high",
        budgetTokens = 8192,
        enableThinking = true,
        subtitle = "Deep reasoning • 8192 tokens"
    ),
    XHIGH(
        code = "xhigh",
        chipLabel = "XHigh",
        displayName = "XHigh",
        effort = "high",
        budgetTokens = -1,
        enableThinking = true,
        subtitle = "Maximum unconstrained thinking"
    );

    companion object {
        fun fromCode(code: String?): ReasoningMode {
            return entries.firstOrNull {
                it.code.equals(code, ignoreCase = true) || it.name.equals(code, ignoreCase = true)
            } ?: AUTO
        }

        fun resolveEffectiveForTier(mode: ReasoningMode, category: String): ReasoningMode {
            if (mode != AUTO) return mode
            return when (category.lowercase()) {
                ProfileCategory.FLASH -> OFF
                ProfileCategory.SYSTEM -> MEDIUM
                ProfileCategory.ASTRA -> HIGH
                else -> MEDIUM
            }
        }
    }
}

/**
 * Unified Chat Request
 */
data class UnifiedChatRequest(
    val messages: List<UnifiedMessage>,
    val model: String,
    val temperature: Double? = null,
    val maxTokens: Int? = null,
    val thinkingEnabled: Boolean = false,
    val thinkingBudget: Int? = null,
    val attachments: List<Attachment> = emptyList(),
    val isRonovaServer: Boolean = false,
    val reasoningMode: ReasoningMode? = null,
    val ronovaChatId: String? = null,
    val ronovaChatTitle: String? = null,
    val ronovaWorkspace: String? = null,
    val ronovaWorkspaceId: String? = null,
    val ronovaWorkspaceSystemPrompt: String? = null,
    val ronovaStrictMemoryIsolation: Boolean? = null,
    val ronovaMaxTurns: Int? = null,
    val ronovaMiyoEnabled: Boolean? = null,
    val ronovaExcludeMemory: Boolean? = null,
    val ronovaPinnedNote: String? = null,
    val ronovaCollamRefIds: List<String> = emptyList(),
    val ronovaEnabledTools: List<String>? = null,
    val ronovaScope: String = "chat",
    val clientUiToolsConfig: ClientUiToolsConfig? = null
)

/**
 * Non-streamed response
 */
data class UnifiedChatResponse(
    val id: String,
    val text: String,
    val reasoningContent: String? = null,
    val finishReason: String? = null,
    val toolCalls: List<ClientToolCall> = emptyList()
)

/**
 * Token usage and speed telemetry parsed from streaming SSE responses
 */
data class StreamUsageMetrics(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = 0,
    val promptPerSecond: Double? = null,
    val predictedPerSecond: Double? = null
)

/**
 * Streaming token chunk
 */
data class StreamChunk(
    val text: String = "",
    val reasoningContent: String? = null,
    val isFinished: Boolean = false,
    val finishReason: String? = null,
    val rawData: String? = null,
    val usageMetrics: StreamUsageMetrics? = null,
    val statusMessage: String? = null,
    val stepNote: RonovaStepNote? = null,
    val toolEvent: RonovaToolEvent? = null,
    val isHeartbeat: Boolean = false,
    val collamProposal: CollamProposal? = null,
    val mozartProposal: MozartProposal? = null,
    val safetyEvent: SafetyEvent? = null,
    val webImages: List<WebImageResult> = emptyList(),
    val toolCalls: List<ClientToolCall> = emptyList()
) {
    val contentDelta: String? get() = text.takeIf { it.isNotEmpty() }
    val reasoningDelta: String? get() = reasoningContent
    val isFinal: Boolean get() = isFinished
}

/**
 * Workspace domain model
 */
data class Workspace(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val defaultEndpointProfileId: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val isPrivate: Boolean = false
)

/**
 * Conversation domain model
 */
data class Conversation(
    val id: String = UUID.randomUUID().toString(),
    val workspaceId: String,
    val title: String,
    val endpointProfileId: String,
    val isThinkingEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/**
 * Generation status for a message or latest generation attempt
 */
object MessageGenerationStatus {
    const val COMPLETED = "COMPLETED"
    const val GENERATING = "GENERATING"
    const val FAILED = "FAILED"
    const val CANCELLED = "CANCELLED"
}

/**
 * Represents a distinct version of a user's question within the same logical user message bubble
 */
data class QuestionVersion(
    val versionId: String = UUID.randomUUID().toString(),
    val content: String,
    val attachments: List<Attachment> = emptyList(),
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Represents a distinct assistant answer version linked to a specific QuestionVersion
 */
data class AnswerVersion(
    val answerId: String = UUID.randomUUID().toString(),
    val questionVersionId: String,
    val questionContent: String = "",
    val content: String,
    val reasoningContent: String? = null,
    val thoughtDurationSeconds: Int? = null,
    val modelName: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val segments: List<com.example.domain.ronova.AssistantMessageSegment> = emptyList()
)

/**
 * Message domain model
 */
data class Message(
    val id: String = UUID.randomUUID().toString(),
    val conversationId: String,
    val role: String, // "user" or "assistant"
    val content: String, // the currently active question or answer content, never includes reasoning
    val reasoningContent: String? = null, // null when absent, NOT the string "null"
    val thoughtDurationSeconds: Int? = null,
    val isReasoningInProgress: Boolean = false,
    val attachments: List<Attachment> = emptyList(),
    val createdAt: Long = System.currentTimeMillis(),
    val questionVersions: List<QuestionVersion> = emptyList(),
    val activeQuestionVersionId: String? = null,
    val answerHistory: List<AnswerVersion> = emptyList(),
    val activeAnswerIndex: Int = 0,
    val parentUserMessageId: String? = null,
    val generationStatus: String = MessageGenerationStatus.COMPLETED,
    val modelName: String? = null,
    val segments: List<com.example.domain.ronova.AssistantMessageSegment> = emptyList()
) {
    /**
     * Returns non-empty question versions, synthesizing a default entry for legacy messages if needed.
     */
    val effectiveQuestionVersions: List<QuestionVersion>
        get() = if (questionVersions.isNotEmpty()) {
            questionVersions
        } else if (role == "user") {
            listOf(
                QuestionVersion(
                    versionId = activeQuestionVersionId ?: "${id}_qv_0",
                    content = content,
                    attachments = attachments,
                    createdAt = createdAt
                )
            )
        } else {
            emptyList()
        }

    /**
     * Returns non-empty answer history for assistant messages, synthesizing a default entry for legacy messages if needed.
     */
    val effectiveAnswerHistory: List<AnswerVersion>
        get() = if (answerHistory.isNotEmpty()) {
            answerHistory
        } else if (role == "assistant" && (content.isNotEmpty() || !reasoningContent.isNullOrEmpty() || segments.isNotEmpty())) {
            listOf(
                AnswerVersion(
                    answerId = "${id}_av_0",
                    questionVersionId = parentUserMessageId?.let { "${it}_qv_0" } ?: "${id}_qv_0",
                    questionContent = "",
                    content = content,
                    reasoningContent = reasoningContent,
                    thoughtDurationSeconds = thoughtDurationSeconds,
                    createdAt = createdAt,
                    segments = segments
                )
            )
        } else {
            emptyList()
        }

    val clampedActiveAnswerIndex: Int
        get() {
            val history = effectiveAnswerHistory
            if (history.isEmpty()) return 0
            return activeAnswerIndex.coerceIn(0, history.lastIndex)
        }
}

enum class DiagramKind(val badgeLabel: String) {
    MERMAID("MERMAID"),
    CHART("CHART"),
    SVG("SVG")
}

/**
 * Message content parsed block hierarchy
 */
sealed class MessageBlock {
    data class Text(val content: String) : MessageBlock()
    data class Markdown(val content: String) : MessageBlock()
    data class Code(val language: String?, val content: String) : MessageBlock()
    data class LatexBlock(val content: String, val displayMode: Boolean) : MessageBlock()
    data class Table(val columns: List<String>, val rows: List<List<String>>) : MessageBlock()
    data class Chart(val chartType: String, val x: List<String>, val series: List<ChartSeries>) : MessageBlock()
    data class Diagram(val kind: DiagramKind, val rawCode: String, val languageTag: String) : MessageBlock()
    data class ImageBlock(val url: String, val caption: String? = null) : MessageBlock()
    data class ImageGallery(val items: List<ImageItem>) : MessageBlock()
    data class Checklist(
        val items: List<ChecklistItem>,
        val title: String? = null
    ) : MessageBlock()
}

data class ChecklistItem(
    val id: String,
    val text: String,
    val checked: Boolean
)

data class ChartSeries(
    val name: String,
    val values: List<Float>
)

data class ImageItem(
    val url: String,
    val caption: String? = null
)

/**
 * Supported UI languages and layout directions (System Default + 8 global languages)
 */
enum class AppLanguage(
    val code: String,
    val displayName: String,
    val isRtl: Boolean = false
) {
    SYSTEM("system", "System Default", isRtl = false),
    ARABIC("ar", "العربية (Arabic)", isRtl = true),
    ENGLISH("en", "English", isRtl = false),
    FRENCH("fr", "Français (French)", isRtl = false),
    GERMAN("de", "Deutsch (German)", isRtl = false),
    SPANISH("es", "Español (Spanish)", isRtl = false),
    JAPANESE("ja", "日本語 (Japanese)", isRtl = false),
    CHINESE("zh", "中文 (Chinese)", isRtl = false),
    RUSSIAN("ru", "Русский (Russian)", isRtl = false);

    companion object {
        fun fromCode(code: String?): AppLanguage {
            val clean = code?.trim()?.lowercase()?.substringBefore('-')?.substringBefore('_')
            return entries.firstOrNull {
                it.code.equals(code?.trim(), ignoreCase = true) ||
                    (clean != null && it.code.equals(clean, ignoreCase = true))
            } ?: SYSTEM
        }
    }
}

/**
 * App Settings
 */
data class AppSettings(
    val pasteToFileThreshold: Int = 15,
    val defaultThinkingEnabled: Boolean = true,
    val defaultThinkingBudget: Int = 2048,
    val language: String = AppLanguage.SYSTEM.code
)
