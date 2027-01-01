package com.example.domain.generation

import android.content.Context
import com.example.data.model.ClientToolCall
import com.example.data.model.EndpointProfile
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.QuestionVersion
import com.example.data.model.StreamUsageMetrics
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.ConversationRepository
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.adapter.ModelAdapter
import com.example.domain.collam.CollamProposal
import com.example.domain.collam.extractCollamProposal
import com.example.domain.mozart.MozartProposal
import com.example.domain.mozart.extractMozartProposal
import com.example.domain.notifications.CompletionTaskKind
import com.example.domain.notifications.GenerationCompletionNotifier
import com.example.domain.ronova.AssistantMessageSegment
import com.example.domain.ronova.AssistantSegmentAccumulator
import com.example.domain.ronova.MessagePerformanceMetrics
import com.example.domain.ronova.PerformanceMetricsCalculator
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaTimelineEntry
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.RonovaToolState
import com.example.domain.ronova.SegmentStorageKey
import com.example.domain.ronova.WebImageResult
import com.example.domain.safety.SafetyEvent
import com.example.domain.uitools.ClientUiToolsConfig
import com.example.domain.uitools.ClientUiToolsProtocol
import com.example.service.RonovaGenerationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class GenerationOutcomeStatus {
    SUCCESS,
    ERROR,
    CANCELLED
}

data class GenerationTerminalOutcome(
    val outcomeId: String = UUID.randomUUID().toString(),
    val conversationId: String,
    val userMessageId: String,
    val status: GenerationOutcomeStatus,
    val reason: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
)

data class RonovaGenerationState(
    val activeConversationId: String? = null,
    val generatingForUserMessageId: String? = null,
    val activeModelName: String? = null,
    val isGenerating: Boolean = false,
    val isWaitingForFirstToken: Boolean = false,
    val isReasoningActive: Boolean = false,
    val streamingReasoningContent: String = "",
    val streamingAnswerContent: String = "",
    val streamingThoughtDurationSeconds: Int? = null,
    val errorMessage: String? = null,
    val errorConversationId: String? = null,
    val canRetryConversationId: String? = null,
    val liveStatusMessage: String? = null,
    val activeToolEvent: RonovaToolEvent? = null,
    val toolEventHistory: List<RonovaToolEvent> = emptyList(),
    val timelineEntries: List<RonovaTimelineEntry> = emptyList(),
    val streamingSegments: List<AssistantMessageSegment> = emptyList(),
    val lastHeartbeatAtMs: Long? = null,
    val heartbeatCount: Int = 0,
    val streamingCollamProposal: CollamProposal? = null,
    val streamingMozartProposal: MozartProposal? = null,
    val streamingWebImages: List<WebImageResult> = emptyList(),
    val activeSafetyEvent: SafetyEvent? = null,
    val safetyConversationId: String? = null,
    val startedAtMs: Long? = null,
    val lastTerminalOutcome: GenerationTerminalOutcome? = null
)

interface GenerationServiceController {
    fun startForeground(modelName: String)
    fun stopForeground()
}

class RonovaGenerationManager(
    private val serviceController: GenerationServiceController? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val appContext: Context? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow(RonovaGenerationState())
    val state: StateFlow<RonovaGenerationState> = _state.asStateFlow()

    private val _persistedToolEventsByMessageId = MutableStateFlow<Map<String, List<RonovaToolEvent>>>(emptyMap())
    val persistedToolEventsByMessageId: StateFlow<Map<String, List<RonovaToolEvent>>> =
        _persistedToolEventsByMessageId.asStateFlow()

    private val _persistedTimelineByMessageId = MutableStateFlow<Map<String, List<RonovaTimelineEntry>>>(emptyMap())
    val persistedTimelineByMessageId: StateFlow<Map<String, List<RonovaTimelineEntry>>> =
        _persistedTimelineByMessageId.asStateFlow()

    private val _persistedSegmentsByMessageId = MutableStateFlow<Map<String, List<AssistantMessageSegment>>>(emptyMap())
    val persistedSegmentsByMessageId: StateFlow<Map<String, List<AssistantMessageSegment>>> =
        _persistedSegmentsByMessageId.asStateFlow()

    private val _persistedCollamProposalsByMessageId = MutableStateFlow<Map<String, CollamProposal>>(emptyMap())
    val persistedCollamProposalsByMessageId: StateFlow<Map<String, CollamProposal>> =
        _persistedCollamProposalsByMessageId.asStateFlow()

    private val _persistedMozartProposalsByMessageId = MutableStateFlow<Map<String, MozartProposal>>(emptyMap())
    val persistedMozartProposalsByMessageId: StateFlow<Map<String, MozartProposal>> =
        _persistedMozartProposalsByMessageId.asStateFlow()

    private val _persistedWebImagesByMessageId = MutableStateFlow<Map<String, List<WebImageResult>>>(emptyMap())
    val persistedWebImagesByMessageId: StateFlow<Map<String, List<WebImageResult>>> =
        _persistedWebImagesByMessageId.asStateFlow()

    private val _persistedPerformanceMetricsByMessageId = MutableStateFlow<Map<String, MessagePerformanceMetrics>>(emptyMap())
    val persistedPerformanceMetricsByMessageId: StateFlow<Map<String, MessagePerformanceMetrics>> =
        _persistedPerformanceMetricsByMessageId.asStateFlow()

    @Volatile
    private var activeAdapter: ModelAdapter? = null

    @Volatile
    private var streamJob: Job? = null

    @Volatile
    private var activeConversationRepository: ConversationRepository? = null

    fun startGeneration(
        conversationId: String,
        userMessageId: String,
        questionVersion: QuestionVersion,
        profile: EndpointProfile,
        request: UnifiedChatRequest,
        adapter: ModelAdapter,
        conversationRepository: ConversationRepository,
        ronovaServerStore: RonovaServerStore?,
        acceptReasoningChunks: Boolean,
        uiToolSpecResolver: ((argumentsJson: String, config: ClientUiToolsConfig) -> Pair<Boolean, String>)? = null
    ) {
        // Cancel any previously active stream before starting the new generation
        cancelActiveStreamInternal(markCancelledInDb = true)

        activeAdapter = adapter
        activeConversationRepository = conversationRepository

        val streamCorrelationId = UUID.randomUUID().toString()
        val streamStartTime = System.currentTimeMillis()

        _state.value = RonovaGenerationState(
            activeConversationId = conversationId,
            generatingForUserMessageId = userMessageId,
            activeModelName = profile.selectedModel,
            isGenerating = true,
            isWaitingForFirstToken = true,
            isReasoningActive = false,
            streamingReasoningContent = "",
            streamingAnswerContent = "",
            streamingThoughtDurationSeconds = null,
            errorMessage = null,
            errorConversationId = null,
            canRetryConversationId = null,
            liveStatusMessage = null,
            activeToolEvent = null,
            toolEventHistory = emptyList(),
            timelineEntries = emptyList(),
            streamingSegments = emptyList(),
            lastHeartbeatAtMs = null,
            heartbeatCount = 0,
            streamingCollamProposal = null,
            streamingMozartProposal = null,
            startedAtMs = streamStartTime
        )

        serviceController?.startForeground(profile.selectedModel)

        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.STREAMING,
            eventName = "STREAM_STARTED",
            message = "Started stream for model '${profile.selectedModel}' (prompt chars: ${questionVersion.content.length}, attachments: ${questionVersion.attachments.size}, thread: ${Thread.currentThread().name})",
            correlationId = streamCorrelationId,
            component = "RonovaGenerationManager"
        )

        streamJob = scope.launch {
            val reasoningBuffer = StringBuilder()
            val contentBuffer = StringBuilder()
            val toolHistoryBuffer = mutableListOf<RonovaToolEvent>()
            val timelineBuffer = mutableListOf<RonovaTimelineEntry>()
            var segmentsBuffer: List<AssistantMessageSegment> = emptyList()
            var toolSeqCounter = 0
            var lastTextWasFromStepNote = false
            var didEmitNonTextAfterText = false
            val webImagesBuffer = mutableListOf<WebImageResult>()
            var latestCollamProposal: CollamProposal? = null
            var latestMozartProposal: MozartProposal? = null
            var reasoningStartTime: Long? = null
            var thoughtDurationSeconds: Int? = null
            var chunkCount = 0
            var heartbeatCounter = 0
            var firstChunkLogged = false
            var streamFailed = false
            var handledSafetyBlock = false
            var answerPersisted = false
            var completionAlertDispatched = false
            var latestUsageMetrics: StreamUsageMetrics? = null
            var usageRecorded = false
            var firstTokenTimeMs: Long? = null
            var persistedMetricsMessageKey: String? = null
            var persistedMetricsAnswerId: String? = null

            fun recordUsageOnce(metrics: StreamUsageMetrics) {
                if (usageRecorded) return
                usageRecorded = true
                val catalog = ronovaServerStore?.state?.value?.catalog
                val modelLimit = catalog?.contextSizeForModel(profile.selectedModel)
                ronovaServerStore?.recordTurnUsage(
                    metrics = metrics,
                    catalogContextSize = modelLimit,
                    modelName = profile.selectedModel
                )
            }

            suspend fun persistCompletedAnswer(): Boolean {
                if (answerPersisted) return true
                val completeAnswer = contentBuffer.toString()
                val completeReasoning = reasoningBuffer.toString().takeIf { it.isNotEmpty() }
                val proposalSnapshot = latestCollamProposal ?: extractCollamProposal(completeAnswer)
                val mozartSnapshot = latestMozartProposal ?: extractMozartProposal(completeAnswer)
                if (completeAnswer.isEmpty() && completeReasoning == null && proposalSnapshot == null && mozartSnapshot == null && webImagesBuffer.isEmpty()) {
                    return false
                }
                answerPersisted = true

                val rStart = reasoningStartTime
                if (rStart != null && thoughtDurationSeconds == null) {
                    thoughtDurationSeconds = ((System.currentTimeMillis() - rStart) / 1000).toInt().coerceAtLeast(1)
                }

                withContext(NonCancellable) {
                    val allMessages = conversationRepository.getMessagesList(conversationId)
                    val uIdx = allMessages.indexOfFirst { it.id == userMessageId }
                    val existingAssistant = allMessages.firstOrNull {
                        it.role == "assistant" && it.parentUserMessageId == userMessageId
                    } ?: if (uIdx != -1 && uIdx + 1 < allMessages.size && allMessages[uIdx + 1].role == "assistant") {
                        allMessages[uIdx + 1]
                    } else {
                        null
                    }

                    val validQvId = questionVersion.versionId.takeIf { it.isNotBlank() }
                    var createdAnswerId: String? = null
                    var singleAnswerMessageKey: String? = null
                    val targetMessageId = if (existingAssistant != null) {
                        val createdAnswer = conversationRepository.addAnswerVersion(
                            conversationId = conversationId,
                            assistantMessageId = existingAssistant.id,
                            content = completeAnswer,
                            questionVersionId = validQvId,
                            questionContentSnapshot = questionVersion.content,
                            reasoningContent = completeReasoning,
                            thoughtDurationSeconds = thoughtDurationSeconds,
                            providerType = profile.providerType,
                            modelName = profile.selectedModel,
                            generationStatus = MessageGenerationStatus.COMPLETED
                        )
                        createdAnswerId = createdAnswer?.answerId
                        existingAssistant.id
                    } else {
                        val createdMessage = conversationRepository.createAssistantMessage(
                            conversationId = conversationId,
                            parentUserMessageId = userMessageId,
                            content = completeAnswer,
                            reasoningContent = completeReasoning,
                            thoughtDurationSeconds = thoughtDurationSeconds,
                            questionVersionId = validQvId,
                            questionContentSnapshot = questionVersion.content,
                            providerType = profile.providerType,
                            modelName = profile.selectedModel,
                            generationStatus = MessageGenerationStatus.COMPLETED,
                            messageId = streamCorrelationId
                        )
                        createdAnswerId = createdMessage?.answerHistory?.firstOrNull()?.answerId
                            ?: "${streamCorrelationId}_av_0"
                        singleAnswerMessageKey = streamCorrelationId
                        streamCorrelationId
                    }

                    val endTimeMs = System.currentTimeMillis()
                    val totalDurationMs = (endTimeMs - streamStartTime).coerceAtLeast(1L)
                    val charCount = reasoningBuffer.length + contentBuffer.length
                    val computedTps = PerformanceMetricsCalculator.computeTokensPerSecond(
                        serverPredictedPerSecond = latestUsageMetrics?.predictedPerSecond,
                        charCount = charCount,
                        firstTokenTimeMs = firstTokenTimeMs,
                        endTimeMs = endTimeMs,
                        streamStartTimeMs = streamStartTime
                    )
                    val metricsSnapshot = MessagePerformanceMetrics(
                        totalDurationMs = totalDurationMs,
                        tokensPerSecond = computedTps,
                        modelName = profile.selectedModel.takeIf { it.isNotBlank() }
                    )
                    persistedMetricsMessageKey = singleAnswerMessageKey
                    persistedMetricsAnswerId = createdAnswerId
                    ronovaServerStore?.saveMessagePerformanceMetrics(
                        messageId = singleAnswerMessageKey,
                        answerId = createdAnswerId,
                        metrics = metricsSnapshot
                    )
                    _persistedPerformanceMetricsByMessageId.update { existing ->
                        buildMap {
                            putAll(existing)
                            createdAnswerId?.takeIf { it.isNotBlank() }?.let { ansId ->
                                put(PerformanceMetricsCalculator.answerStorageKey(ansId), metricsSnapshot)
                            }
                            singleAnswerMessageKey?.let { msgKey ->
                                put(msgKey, metricsSnapshot)
                            }
                        }
                    }

                    if (toolHistoryBuffer.isNotEmpty()) {
                        val toolSnapshot = toolHistoryBuffer.toList()
                        ronovaServerStore?.saveMessageToolEvents(targetMessageId, toolSnapshot)
                        _persistedToolEventsByMessageId.update { existing ->
                            existing + (targetMessageId to toolSnapshot)
                        }
                    }

                    if (timelineBuffer.isNotEmpty()) {
                        val timelineSnapshot = timelineBuffer.toList()
                        ronovaServerStore?.saveMessageTimeline(targetMessageId, timelineSnapshot)
                        _persistedTimelineByMessageId.update { existing ->
                            existing + (targetMessageId to timelineSnapshot)
                        }
                    }

                    val finalizedSegments = AssistantSegmentAccumulator.finalizeSegments(
                        segments = segmentsBuffer,
                        nowMs = endTimeMs
                    )
                    if (finalizedSegments.isNotEmpty()) {
                        ronovaServerStore?.saveMessageSegments(
                            messageId = singleAnswerMessageKey,
                            answerId = createdAnswerId,
                            segments = finalizedSegments
                        )
                        _persistedSegmentsByMessageId.update { existing ->
                            buildMap {
                                putAll(existing)
                                createdAnswerId?.takeIf { it.isNotBlank() }?.let { ansId ->
                                    put(SegmentStorageKey.answerKey(ansId), finalizedSegments)
                                }
                                singleAnswerMessageKey?.let { msgKey ->
                                    put(msgKey, finalizedSegments)
                                }
                            }
                        }
                    }

                    if (proposalSnapshot != null) {
                        ronovaServerStore?.saveMessageCollamProposal(targetMessageId, proposalSnapshot)
                        _persistedCollamProposalsByMessageId.update { existing ->
                            existing + (targetMessageId to proposalSnapshot)
                        }
                    }

                    if (mozartSnapshot != null) {
                        ronovaServerStore?.saveMessageMozartProposal(targetMessageId, mozartSnapshot)
                        _persistedMozartProposalsByMessageId.update { existing ->
                            existing + (targetMessageId to mozartSnapshot)
                        }
                    }

                    if (webImagesBuffer.isNotEmpty()) {
                        val imagesSnapshot = webImagesBuffer.distinctBy {
                            "${it.effectiveFullImageUrl}|${it.sourceUrl}"
                        }
                        ronovaServerStore?.saveMessageWebImages(targetMessageId, imagesSnapshot)
                        _persistedWebImagesByMessageId.update { existing ->
                            existing + (targetMessageId to imagesSnapshot)
                        }
                    }

                    conversationRepository.updateMessageGenerationStatus(
                        conversationId = conversationId,
                        messageId = userMessageId,
                        newStatus = MessageGenerationStatus.COMPLETED
                    )

                    latestUsageMetrics?.let { recordUsageOnce(it) }
                }
                return true
            }

            try {
                var activeRequest = request
                val maxClientToolRounds = 4
                var clientToolRound = 0

                while (clientToolRound <= maxClientToolRounds && !streamFailed && !handledSafetyBlock && !answerPersisted) {
                    var pendingClientToolCalls: List<ClientToolCall> = emptyList()

                    adapter.streamMessage(activeRequest)
                        .catch { e ->
                        streamFailed = true
                        val errorDuration = System.currentTimeMillis() - streamStartTime
                        RonovaLogManager.getInstance().log(
                            level = LogLevel.ERROR,
                            category = LogCategory.NETWORK,
                            eventName = "NETWORK_REQUEST_FAILED",
                            message = "Stream connection failed: ${e.message}",
                            durationMs = errorDuration,
                            correlationId = streamCorrelationId,
                            component = "RonovaGenerationManager"
                        )
                        withContext(NonCancellable) {
                            conversationRepository.updateMessageGenerationStatus(
                                conversationId = conversationId,
                                messageId = userMessageId,
                                newStatus = MessageGenerationStatus.FAILED
                            )
                        }
                        _state.update {
                            if (it.generatingForUserMessageId != userMessageId) it
                            else it.copy(
                                activeConversationId = null,
                                generatingForUserMessageId = null,
                                activeModelName = null,
                                isGenerating = false,
                                isWaitingForFirstToken = false,
                                isReasoningActive = false,
                                streamingReasoningContent = "",
                                streamingAnswerContent = "",
                                streamingThoughtDurationSeconds = null,
                                errorMessage = e.localizedMessage ?: "Stream connection error.",
                                errorConversationId = conversationId,
                                canRetryConversationId = conversationId,
                                liveStatusMessage = null,
                                activeToolEvent = null,
                                toolEventHistory = emptyList(),
                                timelineEntries = emptyList(),
                                streamingSegments = emptyList(),
                                lastHeartbeatAtMs = null,
                                heartbeatCount = 0,
                                streamingCollamProposal = null,
                                streamingMozartProposal = null,
                                streamingWebImages = emptyList(),
                                startedAtMs = null,
                                lastTerminalOutcome = GenerationTerminalOutcome(
                                    conversationId = conversationId,
                                    userMessageId = userMessageId,
                                    status = GenerationOutcomeStatus.ERROR,
                                    reason = e.localizedMessage ?: "Stream connection error."
                                )
                            )
                        }
                    }
                    .collect { chunk ->
                        chunkCount++
                        chunk.usageMetrics?.let { metrics ->
                            latestUsageMetrics = metrics
                            if (answerPersisted) {
                                recordUsageOnce(metrics)
                                val serverTps = metrics.predictedPerSecond?.takeIf {
                                    !it.isNaN() && !it.isInfinite() && it > 0.0
                                }
                                if (serverTps != null) {
                                    ronovaServerStore?.updateMessageTokensPerSecond(
                                        messageId = persistedMetricsMessageKey,
                                        answerId = persistedMetricsAnswerId,
                                        tokensPerSecond = serverTps
                                    )
                                    _persistedPerformanceMetricsByMessageId.update { existing ->
                                        val mutable = existing.toMutableMap()
                                        persistedMetricsAnswerId?.takeIf { it.isNotBlank() }?.let { ansId ->
                                            val key = PerformanceMetricsCalculator.answerStorageKey(ansId)
                                            mutable[key]?.let { prev ->
                                                mutable[key] = prev.copy(tokensPerSecond = serverTps)
                                            }
                                        }
                                        persistedMetricsMessageKey?.let { msgKey ->
                                            mutable[msgKey]?.let { prev ->
                                                mutable[msgKey] = prev.copy(tokensPerSecond = serverTps)
                                            }
                                        }
                                        mutable.toMap()
                                    }
                                }
                            }
                        }
                        val hasReasoningTokens = acceptReasoningChunks &&
                            !chunk.reasoningContent.isNullOrEmpty() &&
                            chunk.reasoningContent != "null"
                        val hasAnswerTokens = chunk.text.isNotEmpty() && chunk.text != "null"
                        if (firstTokenTimeMs == null && (hasReasoningTokens || hasAnswerTokens)) {
                            firstTokenTimeMs = System.currentTimeMillis()
                        }
                        if (!firstChunkLogged && (!chunk.reasoningContent.isNullOrEmpty() || chunk.text.isNotEmpty())) {
                            firstChunkLogged = true
                            val ttfb = System.currentTimeMillis() - streamStartTime
                            RonovaLogManager.getInstance().log(
                                level = LogLevel.INFO,
                                category = LogCategory.STREAMING,
                                eventName = "STREAM_FIRST_CHUNK_RECEIVED",
                                message = "First token received (type: ${if (!chunk.reasoningContent.isNullOrEmpty()) "reasoning" else "answer"}, thread: ${Thread.currentThread().name})",
                                durationMs = ttfb,
                                correlationId = streamCorrelationId,
                                component = "RonovaGenerationManager"
                            )
                        }

                        if (chunk.isHeartbeat) {
                            heartbeatCounter++
                            val now = System.currentTimeMillis()
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    lastHeartbeatAtMs = now,
                                    heartbeatCount = heartbeatCounter
                                )
                            }
                            return@collect
                        }

                        val safetyEvent = chunk.safetyEvent
                        if (safetyEvent != null && safetyEvent.isBlock) {
                            handledSafetyBlock = true
                            streamFailed = true
                            RonovaLogManager.getInstance().log(
                                level = LogLevel.WARN,
                                category = LogCategory.STREAMING,
                                eventName = "RONOVA_SAFETY_BLOCK",
                                message = "Chat safety block (${safetyEvent.reason.ifBlank { safetyEvent.actionRaw }})",
                                correlationId = streamCorrelationId,
                                component = "RonovaGenerationManager"
                            )
                            withContext(NonCancellable) {
                                conversationRepository.updateMessageGenerationStatus(
                                    conversationId = conversationId,
                                    messageId = userMessageId,
                                    newStatus = MessageGenerationStatus.COMPLETED
                                )
                            }
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    activeConversationId = null,
                                    generatingForUserMessageId = null,
                                    activeModelName = null,
                                    isGenerating = false,
                                    isWaitingForFirstToken = false,
                                    isReasoningActive = false,
                                    streamingReasoningContent = "",
                                    streamingAnswerContent = "",
                                    streamingThoughtDurationSeconds = null,
                                    errorMessage = null,
                                    errorConversationId = null,
                                    canRetryConversationId = if (safetyEvent.showSupportResources) null else conversationId,
                                    liveStatusMessage = null,
                                    activeToolEvent = null,
                                    toolEventHistory = emptyList(),
                                    timelineEntries = emptyList(),
                                    streamingSegments = emptyList(),
                                    lastHeartbeatAtMs = null,
                                    heartbeatCount = 0,
                                    streamingCollamProposal = null,
                                    streamingMozartProposal = null,
                                    streamingWebImages = emptyList(),
                                    activeSafetyEvent = safetyEvent,
                                    safetyConversationId = conversationId,
                                    startedAtMs = null,
                                    lastTerminalOutcome = GenerationTerminalOutcome(
                                        conversationId = conversationId,
                                        userMessageId = userMessageId,
                                        status = GenerationOutcomeStatus.ERROR,
                                        reason = safetyEvent.title.ifBlank { "Safety filter triggered" }
                                    )
                                )
                            }
                            serviceController?.stopForeground()
                            return@collect
                        }

                        val stepNoteChunk = chunk.stepNote
                        if (stepNoteChunk != null) {
                            val now = System.currentTimeMillis()
                            timelineBuffer.add(RonovaTimelineEntry.StepNote(stepNoteChunk))
                            val duplicateOfTailText = segmentsBuffer.lastOrNull().let { tail ->
                                tail is AssistantMessageSegment.Text &&
                                    tail.content.trim().equals(stepNoteChunk.text.trim(), ignoreCase = false)
                            }
                            if (!duplicateOfTailText) {
                                segmentsBuffer = AssistantSegmentAccumulator.appendText(
                                    segments = segmentsBuffer,
                                    delta = stepNoteChunk.text,
                                    forceNewSegment = true,
                                    nowMs = now
                                )
                                lastTextWasFromStepNote = true
                                if (contentBuffer.isNotEmpty()) didEmitNonTextAfterText = true
                            }
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    timelineEntries = timelineBuffer.toList(),
                                    streamingSegments = segmentsBuffer
                                )
                            }
                        }

                        val toolEvent = chunk.toolEvent
                        if (toolEvent != null) {
                            val now = System.currentTimeMillis()
                            toolHistoryBuffer.add(toolEvent)
                            timelineBuffer.add(RonovaTimelineEntry.ToolEvent(toolEvent))
                            segmentsBuffer = AssistantSegmentAccumulator.applyToolEvent(
                                segments = segmentsBuffer,
                                event = toolEvent,
                                fallbackId = "tool_${toolSeqCounter++}",
                                nowMs = now
                            )
                            lastTextWasFromStepNote = false
                            if (contentBuffer.isNotEmpty()) didEmitNonTextAfterText = true
                            RonovaLogManager.getInstance().log(
                                level = if (toolEvent.state == RonovaToolState.FROZEN || toolEvent.state == RonovaToolState.FAILED) {
                                    LogLevel.WARN
                                } else {
                                    LogLevel.INFO
                                },
                                category = LogCategory.STREAMING,
                                eventName = "RONOVA_TOOL_EVENT",
                                message = toolEvent.formatExportTraceLine(),
                                correlationId = streamCorrelationId,
                                component = "RonovaGenerationManager"
                            )
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    activeToolEvent = toolEvent,
                                    toolEventHistory = toolHistoryBuffer.toList(),
                                    timelineEntries = timelineBuffer.toList(),
                                    streamingSegments = segmentsBuffer
                                )
                            }
                        }

                        val proposalChunk = chunk.collamProposal
                        if (proposalChunk != null) {
                            latestCollamProposal = proposalChunk
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    streamingCollamProposal = proposalChunk
                                )
                            }
                        }

                        val mozartChunk = chunk.mozartProposal
                        if (mozartChunk != null) {
                            latestMozartProposal = mozartChunk
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    streamingMozartProposal = mozartChunk
                                )
                            }
                        }

                        if (chunk.webImages.isNotEmpty()) {
                            webImagesBuffer.addAll(chunk.webImages)
                            val mergedImages = webImagesBuffer.distinctBy {
                                "${it.effectiveFullImageUrl}|${it.sourceUrl}"
                            }
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    streamingWebImages = mergedImages
                                )
                            }
                        }

                        val statusChunk = chunk.statusMessage?.trim()?.takeIf { it.isNotEmpty() && it != "null" }
                        if (statusChunk != null) {
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(liveStatusMessage = statusChunk)
                            }
                        }

                        val reasoningChunk = chunk.reasoningContent
                        if (acceptReasoningChunks && !reasoningChunk.isNullOrEmpty() && reasoningChunk != "null") {
                            val now = System.currentTimeMillis()
                            if (reasoningStartTime == null) {
                                reasoningStartTime = now
                            }
                            reasoningBuffer.append(reasoningChunk)
                            segmentsBuffer = AssistantSegmentAccumulator.appendThinking(
                                segments = segmentsBuffer,
                                delta = reasoningChunk,
                                nowMs = now
                            )
                            lastTextWasFromStepNote = false
                            if (contentBuffer.isNotEmpty()) didEmitNonTextAfterText = true
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    isReasoningActive = true,
                                    streamingReasoningContent = reasoningBuffer.toString(),
                                    streamingSegments = segmentsBuffer,
                                    liveStatusMessage = null
                                )
                            }
                        }

                        val contentChunk = chunk.text
                        if (contentChunk.isNotEmpty() && contentChunk != "null") {
                            val now = System.currentTimeMillis()
                            if (reasoningStartTime != null && thoughtDurationSeconds == null) {
                                thoughtDurationSeconds = ((now - reasoningStartTime) / 1000).toInt().coerceAtLeast(1)
                            }
                            if (didEmitNonTextAfterText &&
                                contentBuffer.isNotEmpty() &&
                                !contentBuffer.last().isWhitespace() &&
                                !contentChunk.first().isWhitespace()
                            ) {
                                contentBuffer.append("\n\n")
                            }
                            contentBuffer.append(contentChunk)
                            segmentsBuffer = AssistantSegmentAccumulator.appendText(
                                segments = segmentsBuffer,
                                delta = contentChunk,
                                forceNewSegment = lastTextWasFromStepNote || didEmitNonTextAfterText,
                                nowMs = now
                            )
                            lastTextWasFromStepNote = false
                            didEmitNonTextAfterText = false
                            val updatedAnswer = contentBuffer.toString()
                            if (latestCollamProposal == null &&
                                (updatedAnswer.contains("collam_proposal", ignoreCase = true) ||
                                    updatedAnswer.contains("\"model_id\""))
                            ) {
                                extractCollamProposal(updatedAnswer)?.let { extracted ->
                                    latestCollamProposal = extracted
                                }
                            }
                            if (latestMozartProposal == null &&
                                (updatedAnswer.contains("mozart_proposal", ignoreCase = true) ||
                                    updatedAnswer.contains("mozart_prepare", ignoreCase = true) ||
                                    updatedAnswer.contains("\"bpm\""))
                            ) {
                                extractMozartProposal(updatedAnswer)?.let { extracted ->
                                    latestMozartProposal = extracted
                                }
                            }
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    isWaitingForFirstToken = false,
                                    isReasoningActive = false,
                                    streamingAnswerContent = updatedAnswer,
                                    streamingThoughtDurationSeconds = thoughtDurationSeconds,
                                    streamingSegments = segmentsBuffer,
                                    liveStatusMessage = null,
                                    streamingCollamProposal = it.streamingCollamProposal ?: latestCollamProposal,
                                    streamingMozartProposal = it.streamingMozartProposal ?: latestMozartProposal
                                )
                            }
                        }

                        if (chunkCount % 25 == 0) {
                            val elapsed = System.currentTimeMillis() - streamStartTime
                            RonovaLogManager.getInstance().log(
                                level = LogLevel.DEBUG,
                                category = LogCategory.STREAMING,
                                eventName = "STREAM_PROGRESS",
                                message = "Stream progress (chunks: $chunkCount, answerChars: ${contentBuffer.length}, reasoningChars: ${reasoningBuffer.length}, thread: ${Thread.currentThread().name})",
                                durationMs = elapsed,
                                correlationId = streamCorrelationId,
                                component = "RonovaGenerationManager"
                            )
                        }

                        if (chunk.toolCalls.isNotEmpty()) {
                            pendingClientToolCalls = chunk.toolCalls
                        }

                        val hasPendingNonTerminalTool = toolHistoryBuffer.lastOrNull()?.state?.isNonTerminal == true
                        val isClientToolTurn = chunk.isFinished && pendingClientToolCalls.isNotEmpty()
                        val shouldDeferFinish = hasPendingNonTerminalTool &&
                            chunk.finishReason != "stop" &&
                            chunk.finishReason != "completed"

                        if (isClientToolTurn) {
                            return@collect
                        }

                        if (chunk.isFinished && !shouldDeferFinish) {
                            val streamDuration = System.currentTimeMillis() - streamStartTime
                            RonovaLogManager.getInstance().log(
                                level = LogLevel.INFO,
                                category = LogCategory.STREAMING,
                                eventName = "STREAM_COMPLETED",
                                message = "Stream completed (chunks: $chunkCount, answer chars: ${contentBuffer.length}, reasoning chars: ${reasoningBuffer.length}, thread: ${Thread.currentThread().name})",
                                durationMs = streamDuration,
                                correlationId = streamCorrelationId,
                                component = "RonovaGenerationManager"
                            )
                            val persisted = persistCompletedAnswer()
                            if (persisted && !completionAlertDispatched && !streamFailed && !handledSafetyBlock) {
                                completionAlertDispatched = true
                                GenerationCompletionNotifier.notifyIfEligible(
                                    context = appContext,
                                    taskKind = CompletionTaskKind.CHAT_REPLY,
                                    elapsedMs = streamDuration
                                )
                            }
                            val terminalTool = toolHistoryBuffer.lastOrNull()
                            val emptyOutcomeError = if (!persisted && (terminalTool?.state == RonovaToolState.FAILED || terminalTool?.state == RonovaToolState.FROZEN)) {
                                terminalTool.formatSummaryLine()
                            } else {
                                null
                            }
                            if (!persisted) {
                                withContext(NonCancellable) {
                                    conversationRepository.updateMessageGenerationStatus(
                                        conversationId = conversationId,
                                        messageId = userMessageId,
                                        newStatus = MessageGenerationStatus.FAILED
                                    )
                                }
                            }
                            val finishOutcomeStatus = if (persisted && emptyOutcomeError == null) {
                                GenerationOutcomeStatus.SUCCESS
                            } else {
                                GenerationOutcomeStatus.ERROR
                            }
                            _state.update {
                                if (it.generatingForUserMessageId != userMessageId) it
                                else it.copy(
                                    activeConversationId = null,
                                    generatingForUserMessageId = null,
                                    activeModelName = null,
                                    isGenerating = false,
                                    isWaitingForFirstToken = false,
                                    isReasoningActive = false,
                                    streamingReasoningContent = "",
                                    streamingAnswerContent = "",
                                    streamingThoughtDurationSeconds = null,
                                    errorMessage = emptyOutcomeError ?: it.errorMessage,
                                    errorConversationId = if (emptyOutcomeError != null) conversationId else it.errorConversationId,
                                    canRetryConversationId = if (persisted) null else conversationId,
                                    liveStatusMessage = null,
                                    activeToolEvent = null,
                                    toolEventHistory = emptyList(),
                                    timelineEntries = emptyList(),
                                    streamingSegments = emptyList(),
                                    lastHeartbeatAtMs = null,
                                    heartbeatCount = 0,
                                    streamingCollamProposal = null,
                                    streamingMozartProposal = null,
                                    streamingWebImages = emptyList(),
                                    startedAtMs = null,
                                    lastTerminalOutcome = GenerationTerminalOutcome(
                                        conversationId = conversationId,
                                        userMessageId = userMessageId,
                                        status = finishOutcomeStatus,
                                        reason = emptyOutcomeError
                                    )
                                )
                            }
                        }
                    }

                    if (pendingClientToolCalls.isNotEmpty() &&
                        !streamFailed &&
                        !handledSafetyBlock &&
                        !answerPersisted &&
                        clientToolRound < maxClientToolRounds
                    ) {
                        clientToolRound++
                        val uiConfig = activeRequest.clientUiToolsConfig ?: ClientUiToolsConfig()
                        val resolver = uiToolSpecResolver ?: { argsJson, cfg ->
                            ClientUiToolsProtocol.resolveLocalToolResponse(appContext, argsJson, cfg)
                        }
                        val nextTurnMessages = mutableListOf<UnifiedMessage>()
                        nextTurnMessages.add(
                            UnifiedMessage(
                                role = "assistant",
                                content = "",
                                toolCalls = pendingClientToolCalls
                            )
                        )
                        for (tc in pendingClientToolCalls) {
                            if (tc.name.equals(ClientUiToolsProtocol.TOOL_GET_UI_SPEC, ignoreCase = true)) {
                                val component = ClientUiToolsProtocol.parseComponentArgument(tc.argumentsJson)
                                val (ok, responsePayload) = resolver(tc.argumentsJson, uiConfig)
                                val toolEvent = RonovaToolEvent(
                                    tool = ClientUiToolsProtocol.TOOL_GET_UI_SPEC,
                                    state = if (ok) RonovaToolState.SUCCESS else RonovaToolState.FAILED,
                                    backend = "local",
                                    query = component?.wireName ?: tc.argumentsJson.take(40),
                                    reason = if (!ok) "spec_unavailable" else null,
                                    id = tc.id.takeIf { it.isNotBlank() }
                                )
                                toolHistoryBuffer.add(toolEvent)
                                timelineBuffer.add(RonovaTimelineEntry.ToolEvent(toolEvent))
                                segmentsBuffer = AssistantSegmentAccumulator.applyToolEvent(
                                    segments = segmentsBuffer,
                                    event = toolEvent,
                                    fallbackId = tc.id.ifBlank { "tool_${toolSeqCounter++}" },
                                    nowMs = System.currentTimeMillis()
                                )
                                lastTextWasFromStepNote = false
                                if (contentBuffer.isNotEmpty()) didEmitNonTextAfterText = true
                                RonovaLogManager.getInstance().log(
                                    level = if (ok) LogLevel.INFO else LogLevel.WARN,
                                    category = LogCategory.STREAMING,
                                    eventName = "CLIENT_UI_TOOL_INTERCEPTED",
                                    message = "Intercepted ${tc.name}(${component?.wireName ?: tc.argumentsJson}) ok=$ok",
                                    correlationId = streamCorrelationId,
                                    component = "RonovaGenerationManager"
                                )
                                _state.update {
                                    if (it.generatingForUserMessageId != userMessageId) it
                                    else it.copy(
                                        activeToolEvent = toolEvent,
                                        toolEventHistory = toolHistoryBuffer.toList(),
                                        timelineEntries = timelineBuffer.toList(),
                                        streamingSegments = segmentsBuffer,
                                        liveStatusMessage = if (ok && component != null) {
                                            "Loaded ${component.displayName} spec"
                                        } else {
                                            null
                                        }
                                    )
                                }
                                nextTurnMessages.add(
                                    UnifiedMessage(
                                        role = "tool",
                                        name = tc.name,
                                        toolCallId = tc.id,
                                        content = responsePayload
                                    )
                                )
                            } else {
                                nextTurnMessages.add(
                                    UnifiedMessage(
                                        role = "tool",
                                        name = tc.name,
                                        toolCallId = tc.id,
                                        content = """{"status":"error","error":"Unsupported client tool: ${tc.name}"}"""
                                    )
                                )
                            }
                        }
                        activeRequest = activeRequest.copy(
                            messages = activeRequest.messages + nextTurnMessages
                        )
                        continue
                    }

                    break
                }

                if (!streamFailed && !handledSafetyBlock && !answerPersisted) {
                    val persisted = persistCompletedAnswer()
                    if (persisted && !completionAlertDispatched) {
                        completionAlertDispatched = true
                        GenerationCompletionNotifier.notifyIfEligible(
                            context = appContext,
                            taskKind = CompletionTaskKind.CHAT_REPLY,
                            elapsedMs = System.currentTimeMillis() - streamStartTime
                        )
                    }
                    val terminalTool = toolHistoryBuffer.lastOrNull()
                    val emptyOutcomeError = if (!persisted && (terminalTool?.state == RonovaToolState.FAILED || terminalTool?.state == RonovaToolState.FROZEN)) {
                        terminalTool.formatSummaryLine()
                    } else {
                        null
                    }
                    if (!persisted) {
                        withContext(NonCancellable) {
                            conversationRepository.updateMessageGenerationStatus(
                                conversationId = conversationId,
                                messageId = userMessageId,
                                newStatus = MessageGenerationStatus.FAILED
                            )
                        }
                    }
                    val fallbackOutcomeStatus = if (persisted && emptyOutcomeError == null) {
                        GenerationOutcomeStatus.SUCCESS
                    } else {
                        GenerationOutcomeStatus.ERROR
                    }
                    _state.update {
                        if (it.generatingForUserMessageId != userMessageId) it
                        else it.copy(
                            activeConversationId = null,
                            generatingForUserMessageId = null,
                            activeModelName = null,
                            isGenerating = false,
                            isWaitingForFirstToken = false,
                            isReasoningActive = false,
                            streamingReasoningContent = "",
                            streamingAnswerContent = "",
                            streamingThoughtDurationSeconds = null,
                            errorMessage = emptyOutcomeError ?: it.errorMessage,
                            errorConversationId = if (emptyOutcomeError != null) conversationId else it.errorConversationId,
                            canRetryConversationId = if (persisted) null else conversationId,
                            liveStatusMessage = null,
                            activeToolEvent = null,
                            toolEventHistory = emptyList(),
                            timelineEntries = emptyList(),
                            streamingSegments = emptyList(),
                            lastHeartbeatAtMs = null,
                            heartbeatCount = 0,
                            streamingCollamProposal = null,
                            streamingMozartProposal = null,
                            streamingWebImages = emptyList(),
                            startedAtMs = null,
                            lastTerminalOutcome = GenerationTerminalOutcome(
                                conversationId = conversationId,
                                userMessageId = userMessageId,
                                status = fallbackOutcomeStatus,
                                reason = emptyOutcomeError
                            )
                        )
                    }
                }
            } catch (e: CancellationException) {
                val cancelDuration = System.currentTimeMillis() - streamStartTime
                RonovaLogManager.getInstance().log(
                    level = LogLevel.WARN,
                    category = LogCategory.STREAMING,
                    eventName = "STREAM_CANCELLED",
                    message = "Stream cancelled by user after ${cancelDuration}ms",
                    durationMs = cancelDuration,
                    correlationId = streamCorrelationId,
                    component = "RonovaGenerationManager"
                )
                withContext(NonCancellable) {
                    conversationRepository.updateMessageGenerationStatus(
                        conversationId = conversationId,
                        messageId = userMessageId,
                        newStatus = MessageGenerationStatus.CANCELLED,
                        expectedCurrentStatus = MessageGenerationStatus.GENERATING
                    )
                }
                _state.update {
                    if (it.generatingForUserMessageId != userMessageId) it
                    else it.copy(
                        activeConversationId = null,
                        generatingForUserMessageId = null,
                        activeModelName = null,
                        isGenerating = false,
                        isWaitingForFirstToken = false,
                        isReasoningActive = false,
                        streamingReasoningContent = "",
                        streamingAnswerContent = "",
                        streamingThoughtDurationSeconds = null,
                        canRetryConversationId = conversationId,
                        liveStatusMessage = null,
                        activeToolEvent = null,
                        toolEventHistory = emptyList(),
                        timelineEntries = emptyList(),
                        streamingSegments = emptyList(),
                        lastHeartbeatAtMs = null,
                        heartbeatCount = 0,
                        streamingCollamProposal = null,
                        streamingMozartProposal = null,
                        streamingWebImages = emptyList(),
                        startedAtMs = null,
                        lastTerminalOutcome = GenerationTerminalOutcome(
                            conversationId = conversationId,
                            userMessageId = userMessageId,
                            status = GenerationOutcomeStatus.CANCELLED,
                            reason = "Cancelled"
                        )
                    )
                }
            } catch (e: Exception) {
                val errorDuration = System.currentTimeMillis() - streamStartTime
                RonovaLogManager.getInstance().log(
                    level = LogLevel.ERROR,
                    category = LogCategory.NETWORK,
                    eventName = "NETWORK_REQUEST_FAILED",
                    message = "Stream execution error: ${e.message}",
                    durationMs = errorDuration,
                    correlationId = streamCorrelationId,
                    component = "RonovaGenerationManager"
                )
                withContext(NonCancellable) {
                    conversationRepository.updateMessageGenerationStatus(
                        conversationId = conversationId,
                        messageId = userMessageId,
                        newStatus = MessageGenerationStatus.FAILED
                    )
                }
                _state.update {
                    if (it.generatingForUserMessageId != userMessageId) it
                    else it.copy(
                        activeConversationId = null,
                        generatingForUserMessageId = null,
                        activeModelName = null,
                        isGenerating = false,
                        isWaitingForFirstToken = false,
                        isReasoningActive = false,
                        streamingReasoningContent = "",
                        streamingAnswerContent = "",
                        streamingThoughtDurationSeconds = null,
                        errorMessage = e.localizedMessage ?: "Failed to generate response.",
                        errorConversationId = conversationId,
                        canRetryConversationId = conversationId,
                        liveStatusMessage = null,
                        activeToolEvent = null,
                        toolEventHistory = emptyList(),
                        timelineEntries = emptyList(),
                        streamingSegments = emptyList(),
                        lastHeartbeatAtMs = null,
                        heartbeatCount = 0,
                        streamingCollamProposal = null,
                        streamingMozartProposal = null,
                        streamingWebImages = emptyList(),
                        startedAtMs = null,
                        lastTerminalOutcome = GenerationTerminalOutcome(
                            conversationId = conversationId,
                            userMessageId = userMessageId,
                            status = GenerationOutcomeStatus.ERROR,
                            reason = e.localizedMessage ?: "Failed to generate response."
                        )
                    )
                }
            } finally {
                if (_state.value.generatingForUserMessageId == userMessageId || !_state.value.isGenerating) {
                    activeAdapter = null
                    streamJob = null
                    serviceController?.stopForeground()
                }
            }
        }
    }

    fun cancelGeneration() {
        cancelActiveStreamInternal(markCancelledInDb = true)
    }

    private fun cancelActiveStreamInternal(markCancelledInDb: Boolean) {
        val current = _state.value
        val convId = current.activeConversationId
        val targetUserId = current.generatingForUserMessageId
        val repo = activeConversationRepository

        activeAdapter?.cancel()
        streamJob?.cancel()
        activeAdapter = null
        streamJob = null
        serviceController?.stopForeground()

        if (markCancelledInDb && convId != null && targetUserId != null && repo != null) {
            scope.launch {
                withContext(NonCancellable) {
                    repo.updateMessageGenerationStatus(
                        conversationId = convId,
                        messageId = targetUserId,
                        newStatus = MessageGenerationStatus.CANCELLED,
                        expectedCurrentStatus = MessageGenerationStatus.GENERATING
                    )
                }
            }
        }

        _state.update {
            it.copy(
                activeConversationId = null,
                generatingForUserMessageId = null,
                activeModelName = null,
                isGenerating = false,
                isWaitingForFirstToken = false,
                isReasoningActive = false,
                streamingReasoningContent = "",
                streamingAnswerContent = "",
                streamingThoughtDurationSeconds = null,
                canRetryConversationId = convId ?: it.canRetryConversationId,
                liveStatusMessage = null,
                activeToolEvent = null,
                toolEventHistory = emptyList(),
                timelineEntries = emptyList(),
                streamingSegments = emptyList(),
                lastHeartbeatAtMs = null,
                heartbeatCount = 0,
                streamingCollamProposal = null,
                streamingMozartProposal = null,
                streamingWebImages = emptyList(),
                startedAtMs = null,
                lastTerminalOutcome = if (markCancelledInDb && convId != null && targetUserId != null) {
                    GenerationTerminalOutcome(
                        conversationId = convId,
                        userMessageId = targetUserId,
                        status = GenerationOutcomeStatus.CANCELLED,
                        reason = "Cancelled by user"
                    )
                } else {
                    it.lastTerminalOutcome
                }
            )
        }
    }

    fun clearError(conversationId: String? = null) {
        _state.update { state ->
            if (conversationId == null || state.errorConversationId == conversationId) {
                state.copy(errorMessage = null, errorConversationId = null)
            } else {
                state
            }
        }
    }

    fun clearSafetyEvent(conversationId: String? = null) {
        _state.update { state ->
            if (conversationId == null || state.safetyConversationId == conversationId) {
                state.copy(activeSafetyEvent = null, safetyConversationId = null)
            } else {
                state
            }
        }
    }

    companion object {
        @Volatile
        private var instance: RonovaGenerationManager? = null

        fun getInstance(context: Context): RonovaGenerationManager {
            return instance ?: synchronized(this) {
                val appContext = context.applicationContext
                instance ?: RonovaGenerationManager(
                    serviceController = object : GenerationServiceController {
                        override fun startForeground(modelName: String) {
                            RonovaGenerationService.start(appContext, modelName)
                        }

                        override fun stopForeground() {
                            RonovaGenerationService.stop(appContext)
                        }
                    },
                    appContext = appContext
                ).also { instance = it }
            }
        }

        fun getInstanceOrNull(): RonovaGenerationManager? = instance
    }
}
