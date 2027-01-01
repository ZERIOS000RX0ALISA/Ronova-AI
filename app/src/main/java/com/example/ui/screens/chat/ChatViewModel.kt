package com.example.ui.screens.chat

import android.content.Context
import android.net.Uri
import android.util.Base64
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AttachmentMediaCategory
import com.example.data.model.AnswerVersion
import com.example.data.model.Attachment
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProfileCategory
import com.example.data.model.QuestionVersion
import com.example.data.model.ReasoningMode
import com.example.data.model.StreamChunk
import com.example.data.model.StreamUsageMetrics
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.AttachmentRepositoryResult
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.data.storage.AttachmentImportRequest
import com.example.domain.adapter.ModelAdapter
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.audio.AudioApiClient
import com.example.domain.audio.AudioPlaybackState
import com.example.domain.audio.TtsAudioPlaybackController
import com.example.domain.audio.VoiceRecorderController
import com.example.domain.collam.CollamClient
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.CollamJobState
import com.example.domain.collam.CollamProposal
import com.example.domain.collam.CollamUploadResult
import com.example.domain.collam.CollamUrlHelper
import com.example.domain.collam.StudioImageItem
import com.example.domain.canvas.CanvasArtifact
import com.example.domain.canvas.CanvasArtifactKind
import com.example.domain.canvas.CanvasArtifactLanguageHelper
import com.example.domain.canvas.CanvasDraftState
import com.example.domain.canvas.CanvasDraftStore
import com.example.domain.export.ConversationExporter
import com.example.domain.export.ExportFormat
import com.example.domain.export.ExportTraceData
import com.example.domain.export.ExportedConversationFile
import com.example.domain.generation.GenerationOutcomeStatus
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.mozart.MozartAudioController
import com.example.domain.mozart.MozartClient
import com.example.domain.mozart.MozartExecutionManager
import com.example.domain.mozart.MozartJobState
import com.example.domain.mozart.MozartPlaybackState
import com.example.domain.mozart.MozartProposal
import com.example.domain.mozart.MozartTrackItem
import com.example.domain.mozart.MozartUrlHelper
import com.example.domain.queue.PromptQueueStore
import com.example.domain.queue.QueuedPromptItem
import com.example.domain.ronova.AssistantMessageSegment
import com.example.domain.ronova.CatalogToolItem
import com.example.domain.ronova.MessagePerformanceMetrics
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaTimelineEntry
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.ronova.ToolsCatalogParser
import com.example.domain.ronova.VisionStatusResponse
import com.example.domain.ronova.WebImageResult
import com.example.domain.safety.SafetyEvent
import com.example.domain.safety.SafetyMode
import com.example.domain.uitools.ClientUiToolsConfig
import com.example.domain.uitools.ClientUiToolsPreferencesStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.UUID
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager

enum class ConnectionHealthStatus {
    CONNECTED_STRONG,
    WEAK_OR_CONNECTING,
    DISCONNECTED
}

/**
 * Process-scoped in-memory session state for active model tier and reasoning effort.
 * Initializes to Flash + Low on every cold start (fresh app process launch) and keeps
 * user tier/effort switches across conversations during the active session without
 * persisting heavy defaults across restarts.
 */
class RonovaSessionModelState(
    initialCategory: String = ProfileCategory.FLASH,
    initialReasoningMode: ReasoningMode = ReasoningMode.LOW
) {
    data class SessionSelection(
        val activeCategory: String = ProfileCategory.FLASH,
        val selectedReasoningMode: ReasoningMode = ReasoningMode.LOW,
        val selectedProfileId: String? = null,
        val selectedRonovaModelOverride: String? = null,
        val enabledTools: Set<String> = emptySet()
    )

    private val _state = MutableStateFlow(
        SessionSelection(
            activeCategory = initialCategory,
            selectedReasoningMode = initialReasoningMode
        )
    )
    val state: StateFlow<SessionSelection> = _state.asStateFlow()

    val current: SessionSelection
        get() = _state.value

    fun updateSelection(
        activeCategory: String = _state.value.activeCategory,
        selectedReasoningMode: ReasoningMode = _state.value.selectedReasoningMode,
        selectedProfileId: String? = _state.value.selectedProfileId,
        selectedRonovaModelOverride: String? = _state.value.selectedRonovaModelOverride
    ) {
        _state.value = _state.value.copy(
            activeCategory = activeCategory,
            selectedReasoningMode = selectedReasoningMode,
            selectedProfileId = selectedProfileId,
            selectedRonovaModelOverride = selectedRonovaModelOverride
        )
    }

    fun updateEnabledTools(tools: Set<String>) {
        _state.value = _state.value.copy(enabledTools = tools)
    }

    fun resetToColdStart() {
        _state.value = SessionSelection(
            activeCategory = ProfileCategory.FLASH,
            selectedReasoningMode = ReasoningMode.LOW,
            enabledTools = emptySet()
        )
    }

    companion object {
        val shared = RonovaSessionModelState()
    }
}

data class ChatUiState(
    val conversation: Conversation? = null,
    val currentProfile: EndpointProfile? = null,
    val allProfiles: List<EndpointProfile> = emptyList(),
    val activeCategoryProfiles: Map<String, String> = emptyMap(),
    val messages: List<Message> = emptyList(),
    val inputText: String = "",
    val attachments: List<Attachment> = emptyList(),
    val editingMessageId: String? = null,
    val generatingForUserMessageId: String? = null,
    val canRetryLastMessage: Boolean = false,
    val isGenerating: Boolean = false,
    val isWaitingForFirstToken: Boolean = false,
    val isReasoningEnabled: Boolean = true,
    val selectedReasoningMode: ReasoningMode = ReasoningMode.LOW,
    val effectiveReasoningMode: ReasoningMode = ReasoningMode.LOW,
    val isReasoningActive: Boolean = false,
    val streamingReasoningContent: String = "",
    val streamingAnswerContent: String = "",
    val streamingThoughtDurationSeconds: Int? = null,
    val streamingStartedAtMs: Long? = null,
    val activeCategory: String = ProfileCategory.FLASH,
    val errorMessage: String? = null,
    val pasteNotice: String? = null,
    val isModelPickerOpen: Boolean = false,
    val isAttachmentMenuOpen: Boolean = false,
    val ronovaServerState: RonovaServerState = RonovaServerState(),
    val isRonovaServerActive: Boolean = false,
    val isAutoReconnecting: Boolean = false,
    val connectionHealth: ConnectionHealthStatus = ConnectionHealthStatus.DISCONNECTED,
    val liveStatusMessage: String? = null,
    val activeToolEvent: RonovaToolEvent? = null,
    val streamingToolEventHistory: List<RonovaToolEvent> = emptyList(),
    val streamingTimelineEntries: List<RonovaTimelineEntry> = emptyList(),
    val streamingSegments: List<AssistantMessageSegment> = emptyList(),
    val messageToolEvents: Map<String, List<RonovaToolEvent>> = emptyMap(),
    val messageTimelines: Map<String, List<RonovaTimelineEntry>> = emptyMap(),
    val messageSegments: Map<String, List<AssistantMessageSegment>> = emptyMap(),
    val messagePerformanceMetrics: Map<String, MessagePerformanceMetrics> = emptyMap(),
    val workspaceName: String = "Default Workspace",
    val excludeFromMemory: Boolean = false,
    val pinnedChatNote: String = "",
    val streamingCollamProposal: CollamProposal? = null,
    val messageCollamProposals: Map<String, CollamProposal> = emptyMap(),
    val collamJobsByMessageId: Map<String, CollamJobState> = emptyMap(),
    val activeCollamJobIdsByMessageId: Map<String, String> = emptyMap(),
    val messageCollamResults: Map<String, List<StudioImageItem>> = emptyMap(),
    val streamingMozartProposal: MozartProposal? = null,
    val messageMozartProposals: Map<String, MozartProposal> = emptyMap(),
    val mozartJobsByMessageId: Map<String, MozartJobState> = emptyMap(),
    val messageMozartTracks: Map<String, MozartTrackItem> = emptyMap(),
    val mozartPlaybackState: MozartPlaybackState = MozartPlaybackState(),
    val uploadedRefIdsByAttachmentId: Map<String, String> = emptyMap(),
    val isRefreshingServerStatus: Boolean = false,
    val serverStatusCheckMessage: String? = null,
    val activeSafetyEvent: SafetyEvent? = null,
    val isSafetyUnlocking: Boolean = false,
    val safetyUnlockError: String? = null,
    val ttsPlaybackState: AudioPlaybackState = AudioPlaybackState(),
    val isSttRecording: Boolean = false,
    val isSttTranscribing: Boolean = false,
    val sttRecordingElapsedSeconds: Float = 0f,
    val sttRecordingAmplitude: Float = 0f,
    val visionStatus: VisionStatusResponse = VisionStatusResponse(),
    val isTogglingVision: Boolean = false,
    val toolsCatalog: List<CatalogToolItem> = ToolsCatalogParser.defaultFallbackTools(),
    val enabledTools: Set<String> = emptySet(),
    val streamingWebImages: List<WebImageResult> = emptyList(),
    val messageWebImages: Map<String, List<WebImageResult>> = emptyMap(),
    val isStudioScope: Boolean = false,
    val isCurrentWorkspacePrivate: Boolean = false,
    val queuedPrompts: List<QueuedPromptItem> = emptyList(),
    val isQueuePaused: Boolean = false,
    val queuePauseReason: String? = null,
    val isMediaGenerating: Boolean = false,
    val activeCanvasArtifact: CanvasArtifact? = null,
    val canvasDraftsByArtifactKey: Map<String, CanvasDraftState> = emptyMap()
)

class ChatViewModel(
    private val conversationId: String,
    private val conversationRepository: ConversationRepository,
    private val endpointRepository: EndpointRepository,
    private val adapterFactory: ((EndpointProfile) -> ModelAdapter)? = null,
    private val attachmentRepository: AttachmentRepository? = null,
    private val ronovaServerStore: RonovaServerStore? = null,
    private val generationManager: RonovaGenerationManager = RonovaGenerationManager(),
    private val workspaceRepository: WorkspaceRepository? = null,
    private val ronovaServerClient: RonovaServerClient = RonovaServerClient(),
    private val collamClient: CollamClient = CollamClient(),
    private val collamExecutionManager: CollamExecutionManager? = null,
    private val mozartClient: MozartClient = MozartClient(),
    private val mozartExecutionManager: MozartExecutionManager? = null,
    private val mozartAudioController: MozartAudioController? = null,
    private val audioApiClient: AudioApiClient = AudioApiClient(),
    private val ttsPlaybackController: TtsAudioPlaybackController? = null,
    private val sttRecorderController: VoiceRecorderController? = null,
    private val sessionModelState: RonovaSessionModelState = RonovaSessionModelState(),
    private val initialStudioScope: Boolean = false,
    private val reconnectBackoffDelaysMs: LongArray = DEFAULT_RECONNECT_BACKOFF_MS,
    private val clientUiToolsStore: ClientUiToolsPreferencesStore? = null,
    private val appContext: Context? = null,
    private val promptQueueStore: PromptQueueStore = PromptQueueStore.shared,
    private val queueAutoDispatchDelayMs: Long = 300L,
    private val canvasDraftStore: CanvasDraftStore = CanvasDraftStore.shared
) : ViewModel() {

    private val initialSession = sessionModelState.current
    private val initialEffectiveReasoning = ReasoningMode.resolveEffectiveForTier(
        initialSession.selectedReasoningMode,
        initialSession.activeCategory
    )

    private val _uiState = MutableStateFlow(
        ChatUiState(
            activeCategory = initialSession.activeCategory,
            selectedReasoningMode = initialSession.selectedReasoningMode,
            effectiveReasoningMode = initialEffectiveReasoning,
            isReasoningEnabled = initialEffectiveReasoning.enableThinking,
            enabledTools = initialSession.enabledTools,
            isStudioScope = initialStudioScope
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var hasManualReasoningOverride: Boolean = true
    private var initialTierReasoningApplied: Boolean = true
    private var selectedRonovaModelOverride: String? = initialSession.selectedRonovaModelOverride
    private var waitingFirstTokenStartedAtMs: Long? = null
    private var lastResponseLatencyMs: Long? = null
    private var lastSyncedVisionAndToolsKey: String? = null
    private var appliedCatalogDefaultTools: Boolean = false
    private var autoReconnectJob: Job? = null
    private var lastTriggeredTransientError: String? = null
    private var isScreenActive: Boolean = true
    private var autoDispatchJob: Job? = null
    private var lastHandledOutcomeId: String? = generationManager.state.value.lastTerminalOutcome?.outcomeId
    private val activeCollamRunningMsgIds = mutableSetOf<String>()
    private val activeMozartRunningMsgIds = mutableSetOf<String>()

    companion object {
        private const val HIGH_LATENCY_THRESHOLD_MS = 4_000L
        val DEFAULT_RECONNECT_BACKOFF_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)

        fun defaultReasoningForCategory(category: String): Boolean {
            return !category.equals(ProfileCategory.FLASH, ignoreCase = true)
        }
    }

    private fun computeConnectionHealth(
        currentProfile: EndpointProfile?,
        isRonovaServerActive: Boolean,
        ronovaServerState: RonovaServerState,
        isWaitingForFirstToken: Boolean,
        errorMessage: String?,
        isAutoReconnecting: Boolean = _uiState.value.isAutoReconnecting
    ): ConnectionHealthStatus {
        if (isAutoReconnecting) return ConnectionHealthStatus.WEAK_OR_CONNECTING
        if (currentProfile == null) return ConnectionHealthStatus.DISCONNECTED
        if (isRonovaServerActive && !ronovaServerState.isConnected) {
            return ConnectionHealthStatus.DISCONNECTED
        }
        if (errorMessage != null) return ConnectionHealthStatus.DISCONNECTED
        if (isWaitingForFirstToken) return ConnectionHealthStatus.WEAK_OR_CONNECTING
        val latency = lastResponseLatencyMs
        if (latency != null && latency > HIGH_LATENCY_THRESHOLD_MS) {
            return ConnectionHealthStatus.WEAK_OR_CONNECTING
        }
        return ConnectionHealthStatus.CONNECTED_STRONG
    }

    /**
     * Tracks attachment IDs currently persisted in `draft_attachments` for [conversationId]
     * during this composer/edit session so removal and cancellation clean up only draft links.
     */
    private val persistedDraftImageIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * In-memory only payloads for active-session non-image documents / pasted text (and fallback
     * images when [attachmentRepository] is null in isolated unit tests). Never persisted to Room
     * and never copied into permanent document storage.
     */
    private val transientSessionAttachments = ConcurrentHashMap<String, Attachment>()
    private val uploadedRefIdsByAttachment = ConcurrentHashMap<String, String>()

    init {
        observePromptQueueState()
        observeCanvasDrafts()
        observeGenerationState()
        observePersistedToolEvents()
        observeCollamState()
        observeMozartState()
        observeRonovaServerState()
        observeVoiceAudioState()
        loadConversationAndProfiles()
        observeMessages()
    }

    private fun observeCanvasDrafts() {
        val prefix = "$conversationId::"
        viewModelScope.launch {
            canvasDraftStore.drafts.collect { allDrafts ->
                val scopedDrafts = allDrafts.entries
                    .asSequence()
                    .filter { it.key.startsWith(prefix) }
                    .associate { (k, v) -> k.removePrefix(prefix) to v }
                _uiState.update { state ->
                    state.copy(canvasDraftsByArtifactKey = scopedDrafts)
                }
            }
        }
    }

    private fun observePromptQueueState() {
        viewModelScope.launch {
            promptQueueStore.queuesByConversation.collect { queuesMap ->
                val queueState = queuesMap[conversationId]
                _uiState.update { state ->
                    state.copy(
                        queuedPrompts = queueState?.items.orEmpty(),
                        isQueuePaused = queueState?.isPaused ?: false,
                        queuePauseReason = queueState?.pauseReason
                    )
                }
            }
        }
    }

    private fun observeVoiceAudioState() {
        ttsPlaybackController?.let { controller ->
            viewModelScope.launch {
                controller.state.collect { playback ->
                    _uiState.update { it.copy(ttsPlaybackState = playback) }
                }
            }
        }
        sttRecorderController?.let { recorder ->
            viewModelScope.launch {
                recorder.state.collect { capture ->
                    _uiState.update { current ->
                        current.copy(
                            isSttRecording = capture.isRecording,
                            sttRecordingElapsedSeconds = capture.elapsedSeconds,
                            sttRecordingAmplitude = capture.amplitude,
                            errorMessage = capture.errorMessage ?: current.errorMessage
                        )
                    }
                }
            }
        }
    }

    private fun mergeToolEventsMap(
        storeEvents: Map<String, List<RonovaToolEvent>>,
        managerEvents: Map<String, List<RonovaToolEvent>>
    ): Map<String, List<RonovaToolEvent>> {
        if (storeEvents.isEmpty()) return managerEvents
        if (managerEvents.isEmpty()) return storeEvents
        return storeEvents + managerEvents
    }

    private fun mergeTimelinesMap(
        storeTimelines: Map<String, List<RonovaTimelineEntry>>,
        managerTimelines: Map<String, List<RonovaTimelineEntry>>
    ): Map<String, List<RonovaTimelineEntry>> {
        if (storeTimelines.isEmpty()) return managerTimelines
        if (managerTimelines.isEmpty()) return storeTimelines
        return storeTimelines + managerTimelines
    }

    private fun mergeSegmentsMap(
        storeSegments: Map<String, List<AssistantMessageSegment>>,
        managerSegments: Map<String, List<AssistantMessageSegment>>
    ): Map<String, List<AssistantMessageSegment>> {
        if (storeSegments.isEmpty()) return managerSegments
        if (managerSegments.isEmpty()) return storeSegments
        return storeSegments + managerSegments
    }

    private fun mergeCollamProposalsMap(
        storeProposals: Map<String, CollamProposal>,
        managerProposals: Map<String, CollamProposal>
    ): Map<String, CollamProposal> {
        if (storeProposals.isEmpty()) return managerProposals
        if (managerProposals.isEmpty()) return storeProposals
        return storeProposals + managerProposals
    }

    private fun mergeCollamResultsMap(
        storeResults: Map<String, List<StudioImageItem>>,
        managerResults: Map<String, List<StudioImageItem>>
    ): Map<String, List<StudioImageItem>> {
        if (storeResults.isEmpty()) return managerResults
        if (managerResults.isEmpty()) return storeResults
        val keys = storeResults.keys + managerResults.keys
        return keys.associateWith { key ->
            (storeResults[key].orEmpty() + managerResults[key].orEmpty()).distinctBy { it.id }
        }
    }

    private fun mergeMozartProposalsMap(
        storeProposals: Map<String, MozartProposal>,
        managerProposals: Map<String, MozartProposal>
    ): Map<String, MozartProposal> {
        if (storeProposals.isEmpty()) return managerProposals
        if (managerProposals.isEmpty()) return storeProposals
        return storeProposals + managerProposals
    }

    private fun mergeMozartTracksMap(
        storeTracks: Map<String, MozartTrackItem>,
        managerTracks: Map<String, MozartTrackItem>
    ): Map<String, MozartTrackItem> {
        if (storeTracks.isEmpty()) return managerTracks
        if (managerTracks.isEmpty()) return storeTracks
        return storeTracks + managerTracks
    }

    private fun mergePerformanceMetricsMap(
        storeMetrics: Map<String, MessagePerformanceMetrics>,
        managerMetrics: Map<String, MessagePerformanceMetrics>
    ): Map<String, MessagePerformanceMetrics> {
        if (storeMetrics.isEmpty()) return managerMetrics
        if (managerMetrics.isEmpty()) return storeMetrics
        return storeMetrics + managerMetrics
    }

    private fun mergeWebImagesMap(
        storeImages: Map<String, List<WebImageResult>>,
        managerImages: Map<String, List<WebImageResult>>
    ): Map<String, List<WebImageResult>> {
        if (storeImages.isEmpty()) return managerImages
        if (managerImages.isEmpty()) return storeImages
        val keys = storeImages.keys + managerImages.keys
        return keys.associateWith { key ->
            (storeImages[key].orEmpty() + managerImages[key].orEmpty()).distinctBy {
                "${it.effectiveFullImageUrl}|${it.sourceUrl}"
            }
        }
    }

    private fun observePersistedToolEvents() {
        viewModelScope.launch {
            generationManager.persistedToolEventsByMessageId.collect { managerMap ->
                _uiState.update { state ->
                    state.copy(
                        messageToolEvents = mergeToolEventsMap(
                            storeEvents = state.ronovaServerState.messageToolEvents,
                            managerEvents = managerMap
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            generationManager.persistedTimelineByMessageId.collect { managerTimelines ->
                _uiState.update { state ->
                    state.copy(
                        messageTimelines = mergeTimelinesMap(
                            storeTimelines = state.ronovaServerState.messageTimelines,
                            managerTimelines = managerTimelines
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            generationManager.persistedWebImagesByMessageId.collect { managerImages ->
                _uiState.update { state ->
                    state.copy(
                        messageWebImages = mergeWebImagesMap(
                            storeImages = state.ronovaServerState.messageWebImages,
                            managerImages = managerImages
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            generationManager.persistedPerformanceMetricsByMessageId.collect { managerMetrics ->
                _uiState.update { state ->
                    state.copy(
                        messagePerformanceMetrics = mergePerformanceMetricsMap(
                            storeMetrics = state.ronovaServerState.messagePerformanceMetrics,
                            managerMetrics = managerMetrics
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            generationManager.persistedSegmentsByMessageId.collect { managerSegments ->
                _uiState.update { state ->
                    state.copy(
                        messageSegments = mergeSegmentsMap(
                            storeSegments = state.ronovaServerState.messageSegments,
                            managerSegments = managerSegments
                        )
                    )
                }
            }
        }
    }

    private fun observeCollamState() {
        viewModelScope.launch {
            generationManager.persistedCollamProposalsByMessageId.collect { managerProposals ->
                _uiState.update { state ->
                    state.copy(
                        messageCollamProposals = mergeCollamProposalsMap(
                            storeProposals = state.ronovaServerState.messageCollamProposals,
                            managerProposals = managerProposals
                        )
                    )
                }
            }
        }
        val execManager = collamExecutionManager ?: return
        viewModelScope.launch {
            execManager.activeJobsByMessageId.collect { jobsMap ->
                val knownMsgIds = _uiState.value.messages.map { it.id }.toSet()
                val chatJobs = jobsMap.filter { (msgId, job) ->
                    job.conversationId == conversationId || (job.conversationId == null && msgId in knownMsgIds)
                }
                var anyCollamCompleted = false
                var collamFailureReason: String? = null
                for ((msgId, job) in chatJobs) {
                    if (job.isRunning) {
                        activeCollamRunningMsgIds.add(msgId)
                    } else if (activeCollamRunningMsgIds.remove(msgId)) {
                        if (job.isCancelled || job.errorMessage != null || job.safetyEvent != null) {
                            collamFailureReason = job.errorMessage
                                ?: job.safetyEvent?.title?.takeIf { it.isNotBlank() }
                                ?: "Cancelled"
                        } else if (job.results.isNotEmpty()) {
                            anyCollamCompleted = true
                        }
                    }
                }
                val mediaStillRunning = activeCollamRunningMsgIds.isNotEmpty() || activeMozartRunningMsgIds.isNotEmpty()
                _uiState.update { state ->
                    state.copy(
                        collamJobsByMessageId = jobsMap,
                        activeCollamJobIdsByMessageId = jobsMap.mapNotNull { (messageId, jobState) ->
                            val serverJobId = jobState.serverJobId?.takeIf { it.isNotBlank() }
                            if (serverJobId != null && !jobState.isCancelled && jobState.results.isEmpty()) {
                                messageId to serverJobId
                            } else {
                                null
                            }
                        }.toMap(),
                        isMediaGenerating = mediaStillRunning
                    )
                }
                if (mediaStillRunning) {
                    autoDispatchJob?.cancel()
                } else if (collamFailureReason != null) {
                    pauseQueueOnFailure(collamFailureReason)
                } else if (anyCollamCompleted) {
                    scheduleAutoDispatchIfEligible()
                }
            }
        }
        viewModelScope.launch {
            execManager.persistedResultsByMessageId.collect { managerResults ->
                _uiState.update { state ->
                    state.copy(
                        messageCollamResults = mergeCollamResultsMap(
                            storeResults = state.ronovaServerState.messageCollamResults,
                            managerResults = managerResults
                        )
                    )
                }
            }
        }
    }

    private fun observeMozartState() {
        viewModelScope.launch {
            generationManager.persistedMozartProposalsByMessageId.collect { managerProposals ->
                _uiState.update { state ->
                    state.copy(
                        messageMozartProposals = mergeMozartProposalsMap(
                            storeProposals = state.ronovaServerState.messageMozartProposals,
                            managerProposals = managerProposals
                        )
                    )
                }
            }
        }
        mozartAudioController?.let { audio ->
            viewModelScope.launch {
                audio.playbackState.collect { playback ->
                    _uiState.update { state ->
                        state.copy(mozartPlaybackState = playback)
                    }
                }
            }
        }
        val execManager = mozartExecutionManager ?: return
        viewModelScope.launch {
            execManager.activeJobsByMessageId.collect { jobsMap ->
                val knownMsgIds = _uiState.value.messages.map { it.id }.toSet()
                val chatJobs = jobsMap.filter { (msgId, job) ->
                    job.conversationId == conversationId || (job.conversationId == null && msgId in knownMsgIds)
                }
                var anyMozartCompleted = false
                var mozartFailureReason: String? = null
                for ((msgId, job) in chatJobs) {
                    if (job.isRunning) {
                        activeMozartRunningMsgIds.add(msgId)
                    } else if (activeMozartRunningMsgIds.remove(msgId)) {
                        if (job.isCancelled || job.errorMessage != null || job.safetyEvent != null) {
                            mozartFailureReason = job.errorMessage
                                ?: job.safetyEvent?.title?.takeIf { it.isNotBlank() }
                                ?: "Cancelled"
                        } else if (job.track != null) {
                            anyMozartCompleted = true
                        }
                    }
                }
                val mediaStillRunning = activeCollamRunningMsgIds.isNotEmpty() || activeMozartRunningMsgIds.isNotEmpty()
                _uiState.update { state ->
                    state.copy(
                        mozartJobsByMessageId = jobsMap,
                        isMediaGenerating = mediaStillRunning
                    )
                }
                if (mediaStillRunning) {
                    autoDispatchJob?.cancel()
                } else if (mozartFailureReason != null) {
                    pauseQueueOnFailure(mozartFailureReason)
                } else if (anyMozartCompleted) {
                    scheduleAutoDispatchIfEligible()
                }
            }
        }
        viewModelScope.launch {
            execManager.persistedTracksByMessageId.collect { managerTracks ->
                _uiState.update { state ->
                    state.copy(
                        messageMozartTracks = mergeMozartTracksMap(
                            storeTracks = state.ronovaServerState.messageMozartTracks,
                            managerTracks = managerTracks
                        )
                    )
                }
            }
        }
    }

    private fun observeGenerationState() {
        viewModelScope.launch {
            generationManager.state.collect { genState ->
                val isForThisConv = genState.activeConversationId == conversationId && genState.isGenerating
                if (isForThisConv) {
                    autoDispatchJob?.cancel()
                }
                val convError = if (genState.errorConversationId == conversationId) {
                    genState.errorMessage
                } else {
                    null
                }
                _uiState.update { state ->
                    val latestUser = state.messages.lastOrNull { it.role == "user" }
                    val canRetryFromMessages = latestUser != null && (
                        latestUser.generationStatus == MessageGenerationStatus.FAILED ||
                            latestUser.generationStatus == MessageGenerationStatus.CANCELLED
                        )
                    val isWaiting = if (isForThisConv) genState.isWaitingForFirstToken else false
                    if (isWaiting && waitingFirstTokenStartedAtMs == null) {
                        waitingFirstTokenStartedAtMs = System.currentTimeMillis()
                    } else if (!isWaiting && waitingFirstTokenStartedAtMs != null) {
                        if (isForThisConv) {
                            lastResponseLatencyMs = System.currentTimeMillis() - waitingFirstTokenStartedAtMs!!
                        }
                        waitingFirstTokenStartedAtMs = null
                    }
                    val nextError = convError ?: state.errorMessage
                    val convSafetyEvent = if (genState.safetyConversationId == conversationId) {
                        genState.activeSafetyEvent
                    } else {
                        null
                    }
                    state.copy(
                        generatingForUserMessageId = if (isForThisConv) genState.generatingForUserMessageId else null,
                        isGenerating = isForThisConv,
                        isWaitingForFirstToken = isWaiting,
                        isReasoningActive = if (isForThisConv) genState.isReasoningActive else false,
                        streamingReasoningContent = if (isForThisConv) genState.streamingReasoningContent else "",
                        streamingAnswerContent = if (isForThisConv) genState.streamingAnswerContent else "",
                        streamingThoughtDurationSeconds = if (isForThisConv) genState.streamingThoughtDurationSeconds else null,
                        streamingStartedAtMs = if (isForThisConv) genState.startedAtMs else null,
                        liveStatusMessage = if (isForThisConv) genState.liveStatusMessage else null,
                        activeToolEvent = if (isForThisConv) genState.activeToolEvent else null,
                        streamingToolEventHistory = if (isForThisConv) genState.toolEventHistory else emptyList(),
                        streamingTimelineEntries = if (isForThisConv) genState.timelineEntries else emptyList(),
                        streamingSegments = if (isForThisConv) genState.streamingSegments else emptyList(),
                        streamingCollamProposal = if (isForThisConv) genState.streamingCollamProposal else null,
                        streamingMozartProposal = if (isForThisConv) genState.streamingMozartProposal else null,
                        streamingWebImages = if (isForThisConv) genState.streamingWebImages else emptyList(),
                        canRetryLastMessage = if (isForThisConv) false else canRetryFromMessages,
                        errorMessage = nextError,
                        activeSafetyEvent = convSafetyEvent,
                        connectionHealth = computeConnectionHealth(
                            currentProfile = state.currentProfile,
                            isRonovaServerActive = state.isRonovaServerActive,
                            ronovaServerState = state.ronovaServerState,
                            isWaitingForFirstToken = isWaiting,
                            errorMessage = nextError,
                            isAutoReconnecting = state.isAutoReconnecting
                        )
                    )
                }
                if (convError != null &&
                    convError != lastTriggeredTransientError &&
                    RonovaServerClient.isTransientNetworkMessage(convError)
                ) {
                    lastTriggeredTransientError = convError
                    scheduleSilentAutoReconnect("stream_transient_error")
                } else if (convError == null) {
                    lastTriggeredTransientError = null
                }

                val outcome = genState.lastTerminalOutcome
                if (outcome != null &&
                    outcome.conversationId == conversationId &&
                    outcome.outcomeId != lastHandledOutcomeId
                ) {
                    lastHandledOutcomeId = outcome.outcomeId
                    when (outcome.status) {
                        GenerationOutcomeStatus.SUCCESS -> scheduleAutoDispatchIfEligible()
                        GenerationOutcomeStatus.ERROR,
                        GenerationOutcomeStatus.CANCELLED -> pauseQueueOnFailure(outcome.reason)
                    }
                }
            }
        }
    }

    private fun observeRonovaServerState() {
        val store = ronovaServerStore ?: return
        viewModelScope.launch {
            store.state.collect { serverState ->
                _uiState.update { state ->
                    val current = state.currentProfile
                    val isRonova = current != null && store.isRonovaServerProfile(current)
                    val refreshedProfile = if (isRonova && serverState.serverBaseUrl.isNotBlank()) {
                        val resolvedModel = selectedRonovaModelOverride
                            ?.takeIf { it.isNotBlank() }
                            ?: RonovaServerClient.resolveModelForCategory(
                                category = state.activeCategory,
                                selection = serverState.selection,
                                catalog = serverState.catalog
                            )
                        current!!.copy(
                            category = state.activeCategory,
                            baseUrl = RonovaServerClient.buildOpenAiBaseUrl(serverState.serverBaseUrl),
                            selectedModel = resolvedModel
                        )
                    } else {
                        current
                    }
                    val nextSelectedMode = state.selectedReasoningMode
                    val nextEffectiveMode = ReasoningMode.resolveEffectiveForTier(
                        nextSelectedMode,
                        state.activeCategory
                    )
                    val memSettings = serverState.memorySettingsForChat(conversationId)
                    state.copy(
                        ronovaServerState = serverState,
                        currentProfile = refreshedProfile,
                        isRonovaServerActive = isRonova,
                        selectedReasoningMode = nextSelectedMode,
                        effectiveReasoningMode = nextEffectiveMode,
                        isReasoningEnabled = nextEffectiveMode.enableThinking,
                        excludeFromMemory = memSettings.excludeFromMemory,
                        pinnedChatNote = memSettings.pinnedNote,
                        messageToolEvents = mergeToolEventsMap(
                            storeEvents = serverState.messageToolEvents,
                            managerEvents = generationManager.persistedToolEventsByMessageId.value
                        ),
                        messageTimelines = mergeTimelinesMap(
                            storeTimelines = serverState.messageTimelines,
                            managerTimelines = generationManager.persistedTimelineByMessageId.value
                        ),
                        messageSegments = mergeSegmentsMap(
                            storeSegments = serverState.messageSegments,
                            managerSegments = generationManager.persistedSegmentsByMessageId.value
                        ),
                        messagePerformanceMetrics = mergePerformanceMetricsMap(
                            storeMetrics = serverState.messagePerformanceMetrics,
                            managerMetrics = generationManager.persistedPerformanceMetricsByMessageId.value
                        ),
                        messageCollamProposals = mergeCollamProposalsMap(
                            storeProposals = serverState.messageCollamProposals,
                            managerProposals = generationManager.persistedCollamProposalsByMessageId.value
                        ),
                        messageCollamResults = mergeCollamResultsMap(
                            storeResults = serverState.messageCollamResults,
                            managerResults = collamExecutionManager?.persistedResultsByMessageId?.value.orEmpty()
                        ),
                        messageMozartProposals = mergeMozartProposalsMap(
                            storeProposals = serverState.messageMozartProposals,
                            managerProposals = generationManager.persistedMozartProposalsByMessageId.value
                        ),
                        messageMozartTracks = mergeMozartTracksMap(
                            storeTracks = serverState.messageMozartTracks,
                            managerTracks = mozartExecutionManager?.persistedTracksByMessageId?.value.orEmpty()
                        ),
                        messageWebImages = mergeWebImagesMap(
                            storeImages = serverState.messageWebImages,
                            managerImages = generationManager.persistedWebImagesByMessageId.value
                        ),
                        connectionHealth = computeConnectionHealth(
                            currentProfile = refreshedProfile,
                            isRonovaServerActive = isRonova,
                            ronovaServerState = serverState,
                            isWaitingForFirstToken = state.isWaitingForFirstToken,
                            errorMessage = state.errorMessage
                        )
                    )
                }
                if (serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                    val syncKey = "${serverState.serverBaseUrl}|${serverState.selection.flash}|${serverState.selection.think}|${serverState.selection.astra}"
                    if (lastSyncedVisionAndToolsKey != syncKey) {
                        lastSyncedVisionAndToolsKey = syncKey
                        refreshVisionStatus()
                        refreshToolsCatalog()
                    }
                } else {
                    lastSyncedVisionAndToolsKey = null
                }
            }
        }
    }

    private fun resolveEffectiveProfile(
        profile: EndpointProfile,
        state: ChatUiState = _uiState.value
    ): EndpointProfile {
        val isRonova = ronovaServerStore?.isRonovaServerProfile(profile) == true
        val serverRoot = state.ronovaServerState.serverBaseUrl
        if (!isRonova || serverRoot.isBlank()) return profile
        val resolvedModel = selectedRonovaModelOverride
            ?.takeIf { it.isNotBlank() }
            ?: RonovaServerClient.resolveModelForCategory(
                category = state.activeCategory,
                selection = state.ronovaServerState.selection,
                catalog = state.ronovaServerState.catalog
            )
        return profile.copy(
            category = state.activeCategory,
            baseUrl = RonovaServerClient.buildOpenAiBaseUrl(serverRoot),
            selectedModel = resolvedModel
        )
    }

    /**
     * Loads persisted image bytes on demand from Phase 1 physical storage on [Dispatchers.IO]
     * for thumbnails and [ImageAttachmentViewerDialog] after reload/process recreation.
     */
    suspend fun loadImageAttachmentBytes(attachmentId: String): ByteArray? {
        return attachmentRepository?.readImageBytes(attachmentId)
    }

    private fun loadConversationAndProfiles() {
        val startTime = System.currentTimeMillis()
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.CONVERSATION,
            eventName = "CONVERSATION_OPEN_STARTED",
            message = "Opening conversation $conversationId",
            correlationId = conversationId,
            component = "ChatViewModel"
        )
        viewModelScope.launch {
            // Recover any messages left stuck in GENERATING only if this chat is NOT actively streaming in RonovaGenerationManager
            val activeGen = generationManager.state.value
            val isActivelyStreamingHere = activeGen.isGenerating && activeGen.activeConversationId == conversationId
            if (!isActivelyStreamingHere) {
                runCatching {
                    conversationRepository.recoverInterruptedGeneratingMessages(
                        conversationId = conversationId,
                        targetStatus = MessageGenerationStatus.FAILED
                    )
                }
            }

            val conv = conversationRepository.getConversation(conversationId)
            val loadDuration = System.currentTimeMillis() - startTime
            RonovaLogManager.getInstance().log(
                level = LogLevel.INFO,
                category = LogCategory.CONVERSATION,
                eventName = "CONVERSATION_LOAD_COMPLETED",
                message = "Conversation $conversationId loaded (title: '${conv?.title ?: "Untitled"}')",
                durationMs = loadDuration,
                correlationId = conversationId,
                component = "ChatViewModel"
            )
            RonovaLogManager.getInstance().log(
                level = LogLevel.INFO,
                category = LogCategory.CONVERSATION,
                eventName = "CHAT_INITIALIZATION_COMPLETED",
                message = "Chat $conversationId initialization completed",
                durationMs = loadDuration,
                correlationId = conversationId,
                component = "ChatViewModel"
            )
            val ws = conv?.workspaceId?.let { wsId ->
                workspaceRepository?.getWorkspace(wsId)
            }
            val wsName = ws?.name ?: _uiState.value.workspaceName
            val isPrivateWs = ws?.isPrivate == true ||
                conv?.workspaceId == com.example.data.local.AppDatabase.DEFAULT_VAULT_WORKSPACE_ID
            val resolvedStudioScope = initialStudioScope ||
                conv?.workspaceId.equals("studio", ignoreCase = true) ||
                wsName.equals("Studio", ignoreCase = true)
            val initialMem = ronovaServerStore?.memorySettingsForChat(conversationId)
            _uiState.update {
                it.copy(
                    conversation = conv,
                    workspaceName = wsName,
                    isStudioScope = resolvedStudioScope,
                    isCurrentWorkspacePrivate = isPrivateWs,
                    excludeFromMemory = if (isPrivateWs) true else (initialMem?.excludeFromMemory ?: it.excludeFromMemory),
                    pinnedChatNote = initialMem?.pinnedNote ?: it.pinnedChatNote
                )
            }

            // Restore any persisted draft image attachments for this conversation
            if (attachmentRepository != null && _uiState.value.editingMessageId == null) {
                val restoredDrafts = runCatching {
                    attachmentRepository.getDraftAttachments(conversationId)
                }.getOrDefault(emptyList())
                    .filter {
                        it.metadata.attachmentType == AttachmentMediaCategory.IMAGE ||
                            it.metadata.mimeType.startsWith("image/", ignoreCase = true)
                    }
                if (restoredDrafts.isNotEmpty()) {
                    val restoredUiAttachments = restoredDrafts.map { item ->
                        persistedDraftImageIds.add(item.metadata.attachmentId)
                        Attachment(
                            id = item.metadata.attachmentId,
                            name = item.metadata.originalFileName,
                            mimeType = item.metadata.mimeType,
                            sizeBytes = item.metadata.fileSizeBytes,
                            uriString = null,
                            base64Data = null,
                            extractedText = null,
                            isImage = true,
                            lineCount = item.metadata.lineCount
                        )
                    }
                    _uiState.update { state ->
                        val existingIds = state.attachments.map { it.id }.toSet()
                        val toAppend = restoredUiAttachments.filterNot { it.id in existingIds }
                        if (toAppend.isEmpty()) state else state.copy(attachments = state.attachments + toAppend)
                    }
                }
            }

            // Observe active category profile mappings and all saved profiles
            launch {
                endpointRepository.activeCategoryProfiles.collect { categoryMap ->
                    _uiState.update { state ->
                        val session = sessionModelState.current
                        val targetCategory = session.activeCategory.ifBlank { state.activeCategory }
                        val updatedProfile = resolveProfileForTier(
                            category = targetCategory,
                            profiles = state.allProfiles,
                            activeCategoryProfiles = categoryMap,
                            ronovaState = state.ronovaServerState,
                            conversationProfileId = state.conversation?.endpointProfileId,
                            preferredProfileId = session.selectedProfileId
                        )
                        val isRonova = ronovaServerStore?.isRonovaServerProfile(updatedProfile) == true
                        val resolvedProfile = if (updatedProfile != null && isRonova && state.ronovaServerState.serverBaseUrl.isNotBlank()) {
                            updatedProfile.copy(
                                category = targetCategory,
                                baseUrl = RonovaServerClient.buildOpenAiBaseUrl(state.ronovaServerState.serverBaseUrl),
                                selectedModel = selectedRonovaModelOverride
                                    ?.takeIf { it.isNotBlank() }
                                    ?: RonovaServerClient.resolveModelForCategory(
                                        category = targetCategory,
                                        selection = state.ronovaServerState.selection,
                                        catalog = state.ronovaServerState.catalog
                                    )
                            )
                        } else {
                            updatedProfile
                        }
                        state.copy(
                            activeCategoryProfiles = categoryMap,
                            currentProfile = resolvedProfile ?: state.currentProfile,
                            isRonovaServerActive = if (resolvedProfile != null) isRonova else state.isRonovaServerActive
                        )
                    }
                }
            }

            endpointRepository.allProfiles.collect { profiles ->
                _uiState.update { state ->
                    val session = sessionModelState.current
                    val targetCategory = session.activeCategory.ifBlank { state.activeCategory }
                    val rawProfile = resolveProfileForTier(
                        category = targetCategory,
                        profiles = profiles,
                        activeCategoryProfiles = state.activeCategoryProfiles,
                        ronovaState = state.ronovaServerState,
                        conversationProfileId = state.conversation?.endpointProfileId,
                        preferredProfileId = session.selectedProfileId
                    )
                    val isRonova = ronovaServerStore?.isRonovaServerProfile(rawProfile) == true
                    val resolvedProfile = if (rawProfile != null && isRonova && state.ronovaServerState.serverBaseUrl.isNotBlank()) {
                        rawProfile.copy(
                            category = targetCategory,
                            baseUrl = RonovaServerClient.buildOpenAiBaseUrl(state.ronovaServerState.serverBaseUrl),
                            selectedModel = selectedRonovaModelOverride
                                ?.takeIf { it.isNotBlank() }
                                ?: RonovaServerClient.resolveModelForCategory(
                                    category = targetCategory,
                                    selection = state.ronovaServerState.selection,
                                    catalog = state.ronovaServerState.catalog
                                )
                        )
                    } else {
                        rawProfile
                    }
                    val nextSelectedMode = state.selectedReasoningMode
                    val nextEffectiveMode = ReasoningMode.resolveEffectiveForTier(nextSelectedMode, targetCategory)
                    state.copy(
                        allProfiles = profiles,
                        currentProfile = resolvedProfile,
                        activeCategory = targetCategory,
                        selectedReasoningMode = nextSelectedMode,
                        effectiveReasoningMode = nextEffectiveMode,
                        isReasoningEnabled = nextEffectiveMode.enableThinking,
                        isRonovaServerActive = isRonova,
                        connectionHealth = computeConnectionHealth(
                            currentProfile = resolvedProfile,
                            isRonovaServerActive = isRonova,
                            ronovaServerState = state.ronovaServerState,
                            isWaitingForFirstToken = state.isWaitingForFirstToken,
                            errorMessage = state.errorMessage
                        )
                    )
                }
            }
        }
    }

    private fun resolveProfileForTier(
        category: String,
        profiles: List<EndpointProfile>,
        activeCategoryProfiles: Map<String, String>,
        ronovaState: RonovaServerState,
        conversationProfileId: String?,
        preferredProfileId: String?
    ): EndpointProfile? {
        if (profiles.isEmpty()) return null
        preferredProfileId?.let { id ->
            profiles.firstOrNull { it.id == id }?.let { return it }
        }
        val mappedId = activeCategoryProfiles[category]
        val mappedProfile = profiles.firstOrNull { it.id == mappedId }
            ?: profiles.firstOrNull { it.category.equals(category, ignoreCase = true) }
        val isMappedNonRonova = mappedProfile != null && ronovaServerStore?.isRonovaServerProfile(mappedProfile) != true
        val ronovaProfile = profiles.firstOrNull { ronovaServerStore?.isRonovaServerProfile(it) == true }
        val ronovaTierExplicit = when (category.lowercase()) {
            ProfileCategory.FLASH -> ronovaState.selection.flash
            ProfileCategory.SYSTEM -> ronovaState.selection.think
            else -> ronovaState.selection.astra
        }.let { it.isNotBlank() && !it.equals(com.example.domain.ronova.RonovaUserSelection.AUTO, ignoreCase = true) }

        if (isMappedNonRonova && !(ronovaState.isConnected && ronovaTierExplicit)) {
            return mappedProfile
        }
        if (ronovaProfile != null && (ronovaState.isConnected || ronovaTierExplicit || mappedProfile == null)) {
            return ronovaProfile
        }
        return mappedProfile
            ?: profiles.firstOrNull { it.id == conversationProfileId }
            ?: profiles.firstOrNull()
    }

    private fun observeMessages() {
        viewModelScope.launch {
            conversationRepository.getMessages(conversationId).collect { msgs ->
                val latestUser = msgs.lastOrNull { it.role == "user" }
                val genState = generationManager.state.value
                val isStreamingHere = genState.isGenerating && genState.activeConversationId == conversationId
                val canRetry = !isStreamingHere && latestUser != null && (
                    latestUser.generationStatus == MessageGenerationStatus.FAILED ||
                        latestUser.generationStatus == MessageGenerationStatus.CANCELLED
                    )
                _uiState.update {
                    it.copy(
                        messages = msgs,
                        canRetryLastMessage = canRetry
                    )
                }
            }
        }
    }

    fun updateInputText(text: String) {
        val previousText = _uiState.value.inputText
        val addedLength = text.length - previousText.length
        val totalUtf8Bytes = text.toByteArray(Charsets.UTF_8).size
        val lineCount = text.lines().size

        // Auto-Paste-to-File rule (only when not editing an existing message text in-place):
        // Automatically convert pasted text exceeding 16 lines (or > 800 pasted chars) into a
        // pasted_text.txt attachment chip to keep the chat input clean.
        if (_uiState.value.editingMessageId == null &&
            addedLength > 1 &&
            (lineCount > 16 || addedLength > 800) &&
            text.trim().isNotEmpty()
        ) {
            val attachment = Attachment(
                name = "pasted_text.txt",
                mimeType = "text/plain",
                sizeBytes = totalUtf8Bytes.toLong(),
                extractedText = text,
                lineCount = lineCount,
                isImage = false
            )
            transientSessionAttachments[attachment.id] = attachment
            _uiState.update {
                it.copy(
                    inputText = "",
                    attachments = it.attachments + attachment,
                    pasteNotice = "Converted large pasted text ($lineCount lines) to pasted_text.txt"
                )
            }
            return
        }

        _uiState.update { it.copy(inputText = text) }
    }

    fun addAttachment(attachment: Attachment) {
        if (!attachment.base64Data.isNullOrEmpty() || attachment.extractedText != null || !attachment.uriString.isNullOrEmpty()) {
            transientSessionAttachments[attachment.id] = attachment
        }
        _uiState.update { it.copy(attachments = it.attachments + attachment, isAttachmentMenuOpen = false) }
    }

    fun removeAttachment(attachmentId: String) {
        _uiState.update { it.copy(attachments = it.attachments.filterNot { a -> a.id == attachmentId }) }
        transientSessionAttachments.remove(attachmentId)
        if (persistedDraftImageIds.remove(attachmentId) && attachmentRepository != null) {
            viewModelScope.launch {
                runCatching {
                    attachmentRepository.detachFromDraft(conversationId, attachmentId)
                }
            }
        }
    }

    fun clearPasteNotice() {
        _uiState.update { it.copy(pasteNotice = null) }
    }

    fun toggleAttachmentMenu(isOpen: Boolean) {
        _uiState.update { it.copy(isAttachmentMenuOpen = isOpen) }
        if (isOpen) {
            refreshToolsCatalog()
        }
    }

    fun toggleTool(toolId: String) {
        val cleanId = toolId.trim()
        if (cleanId.isEmpty()) return
        val current = _uiState.value.enabledTools
        val next = if (cleanId in current) current - cleanId else current + cleanId
        sessionModelState.updateEnabledTools(next)
        _uiState.update { it.copy(enabledTools = next) }
    }

    fun refreshToolsCatalog() {
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        viewModelScope.launch {
            ronovaServerClient.fetchToolsCatalog(
                baseUrl = serverState.serverBaseUrl,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { catalog ->
                if (catalog.isNotEmpty()) {
                    _uiState.update { state ->
                        val nextEnabled = if (!appliedCatalogDefaultTools && sessionModelState.current.enabledTools.isEmpty()) {
                            appliedCatalogDefaultTools = true
                            val defaults = catalog.filter { it.enabledByDefault }.map { it.id }.toSet()
                            if (defaults.isNotEmpty()) {
                                sessionModelState.updateEnabledTools(defaults)
                                defaults
                            } else {
                                state.enabledTools
                            }
                        } else {
                            state.enabledTools
                        }
                        state.copy(
                            toolsCatalog = catalog,
                            enabledTools = nextEnabled
                        )
                    }
                }
            }
        }
    }

    fun refreshVisionStatus() {
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            _uiState.update { it.copy(visionStatus = VisionStatusResponse()) }
            return
        }
        viewModelScope.launch {
            ronovaServerClient.fetchVisionStatus(
                baseUrl = serverState.serverBaseUrl,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { status ->
                _uiState.update { it.copy(visionStatus = status) }
            }
        }
    }

    fun toggleVision(onUnavailable: () -> Unit = {}) {
        val snapshot = _uiState.value
        if (snapshot.isTogglingVision) return
        if (!snapshot.visionStatus.available) {
            onUnavailable()
            return
        }
        val serverState = ronovaServerStore?.state?.value ?: snapshot.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            onUnavailable()
            return
        }
        val targetEnabled = !snapshot.visionStatus.enabled
        viewModelScope.launch {
            _uiState.update { it.copy(isTogglingVision = true) }
            ronovaServerClient.toggleVision(
                baseUrl = serverState.serverBaseUrl,
                enabled = targetEnabled,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { updated ->
                _uiState.update {
                    it.copy(
                        visionStatus = updated,
                        isTogglingVision = false
                    )
                }
                // llama-server may briefly restart to swap mmproj; silently confirm health
                scheduleSilentAutoReconnect("vision_reload", verifyImmediatelyFirst = true)
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Failed to toggle Vision (mmproj)."
                if (RonovaServerClient.isTransientNetworkMessage(msg)) {
                    _uiState.update { it.copy(isTogglingVision = false) }
                    scheduleSilentAutoReconnect("vision_reload_retry")
                } else {
                    _uiState.update {
                        it.copy(
                            isTogglingVision = false,
                            errorMessage = msg
                        )
                    }
                }
            }
        }
    }

    fun scheduleSilentAutoReconnect(
        reason: String = "transient_drop",
        verifyImmediatelyFirst: Boolean = false
    ) {
        val snapshot = _uiState.value
        val serverState = ronovaServerStore?.state?.value ?: snapshot.ronovaServerState
        val rawUrl = serverState.serverBaseUrl.ifBlank {
            snapshot.currentProfile?.baseUrl?.removeSuffix("/v1").orEmpty()
        }
        val normalizedUrl = RonovaServerClient.normalizeServerBaseUrl(rawUrl)
        if (normalizedUrl.isBlank()) return
        if (autoReconnectJob?.isActive == true) return

        autoReconnectJob = viewModelScope.launch {
            _uiState.update { state ->
                state.copy(
                    isAutoReconnecting = true,
                    connectionHealth = ConnectionHealthStatus.WEAK_OR_CONNECTING
                )
            }
            val delays = if (verifyImmediatelyFirst) {
                longArrayOf(0L) + reconnectBackoffDelaysMs
            } else {
                reconnectBackoffDelaysMs
            }
            var reconnected = false
            for (waitMs in delays) {
                if (!isActive) break
                if (waitMs > 0L) delay(waitMs)
                val probe = ronovaServerClient.probeServerHealth(
                    baseUrl = normalizedUrl,
                    username = serverState.username,
                    pin = serverState.pin
                )
                if (probe.isSuccess) {
                    lastResponseLatencyMs = probe.getOrNull()
                    ronovaServerClient.fetchSettingTxt(
                        baseUrl = normalizedUrl,
                        username = serverState.username,
                        pin = serverState.pin
                    ).onSuccess { catalog ->
                        ronovaServerStore?.saveConnection(
                            serverBaseUrl = normalizedUrl,
                            isConnected = true,
                            catalog = catalog
                        )
                    }
                    reconnected = true
                    break
                }
            }

            if (reconnected) {
                generationManager.clearError(conversationId)
                _uiState.update { state ->
                    val clearedError = if (RonovaServerClient.isTransientNetworkMessage(state.errorMessage)) {
                        null
                    } else {
                        state.errorMessage
                    }
                    val updatedServer = ronovaServerStore?.state?.value ?: state.ronovaServerState
                    state.copy(
                        isAutoReconnecting = false,
                        ronovaServerState = updatedServer,
                        errorMessage = clearedError,
                        serverStatusCheckMessage = "Reconnected silently",
                        connectionHealth = computeConnectionHealth(
                            currentProfile = state.currentProfile,
                            isRonovaServerActive = state.isRonovaServerActive,
                            ronovaServerState = updatedServer,
                            isWaitingForFirstToken = state.isWaitingForFirstToken,
                            errorMessage = clearedError,
                            isAutoReconnecting = false
                        )
                    )
                }
                refreshVisionStatus()
                refreshToolsCatalog()
            } else {
                _uiState.update { state ->
                    state.copy(
                        isAutoReconnecting = false,
                        connectionHealth = computeConnectionHealth(
                            currentProfile = state.currentProfile,
                            isRonovaServerActive = state.isRonovaServerActive,
                            ronovaServerState = state.ronovaServerState,
                            isWaitingForFirstToken = state.isWaitingForFirstToken,
                            errorMessage = state.errorMessage,
                            isAutoReconnecting = false
                        )
                    )
                }
            }
        }
    }

    fun handleImagePicked(context: Context, uri: Uri) {
        handleImagesPicked(context, listOf(uri))
    }

    fun handleImagesPicked(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val newAttachments = mutableListOf<Attachment>()
            val currentUris = _uiState.value.attachments.mapNotNull { it.uriString }.toSet()

            for (uri in uris) {
                if (currentUris.contains(uri.toString())) continue
                try {
                    val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
                    val name = queryFileName(context, uri)
                        ?: "image_${System.currentTimeMillis().toString().takeLast(6)}.${if (mime.contains("png")) "png" else "jpg"}"
                    val resolvedMime = resolveAttachmentMimeType(name, mime, isImageFlag = true)

                    if (attachmentRepository != null) {
                        val stream = context.contentResolver.openInputStream(uri) ?: continue
                        val importResult = attachmentRepository.importDraftAttachment(
                            conversationId = conversationId,
                            inputStream = stream,
                            request = AttachmentImportRequest(
                                originalFileName = name,
                                mimeType = resolvedMime
                            )
                        )
                        when (importResult) {
                            is AttachmentRepositoryResult.Success -> {
                                val meta = importResult.value.metadata
                                persistedDraftImageIds.add(meta.attachmentId)
                                newAttachments.add(
                                    Attachment(
                                        id = meta.attachmentId,
                                        name = meta.originalFileName,
                                        mimeType = meta.mimeType,
                                        sizeBytes = meta.fileSizeBytes,
                                        uriString = uri.toString(),
                                        base64Data = null,
                                        extractedText = null,
                                        isImage = true
                                    )
                                )
                            }
                            is AttachmentRepositoryResult.Failure -> {
                                _uiState.update {
                                    it.copy(errorMessage = "Failed to save image attachment: ${importResult.error.message}")
                                }
                            }
                        }
                    } else {
                        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                        val base64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        val fallbackAtt = Attachment(
                            name = name,
                            mimeType = resolvedMime,
                            sizeBytes = bytes.size.toLong(),
                            uriString = uri.toString(),
                            base64Data = base64,
                            isImage = true
                        )
                        transientSessionAttachments[fallbackAtt.id] = fallbackAtt
                        newAttachments.add(fallbackAtt)
                    }
                } catch (e: Exception) {
                    _uiState.update { it.copy(errorMessage = "Failed to load image: ${e.localizedMessage}") }
                }
            }
            if (newAttachments.isNotEmpty()) {
                _uiState.update { it.copy(attachments = it.attachments + newAttachments, isAttachmentMenuOpen = false) }
                newAttachments.forEach { att ->
                    launch {
                        uploadAttachmentIfConnected(att)
                    }
                }
            } else {
                _uiState.update { it.copy(isAttachmentMenuOpen = false) }
            }
        }
    }

    fun handleDocumentPicked(context: Context, uri: Uri) {
        handleDocumentsPicked(context, listOf(uri))
    }

    fun handleDocumentsPicked(context: Context, uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val newAttachments = mutableListOf<Attachment>()
            val currentUris = _uiState.value.attachments.mapNotNull { it.uriString }.toSet()

            for (uri in uris) {
                if (currentUris.contains(uri.toString())) continue
                try {
                    val name = queryFileName(context, uri) ?: "file_${System.currentTimeMillis().toString().takeLast(4)}.txt"
                    val rawMime = context.contentResolver.getType(uri) ?: "text/plain"
                    val resolvedMime = resolveAttachmentMimeType(name, rawMime)
                    val openKind = classifyAttachmentByMeta(name, resolvedMime)

                    // Image picked via document picker uses the same image persistence continuity path.
                    if (openKind == AttachmentOpenKind.IMAGE && attachmentRepository != null) {
                        val stream = context.contentResolver.openInputStream(uri) ?: continue
                        val importResult = attachmentRepository.importDraftAttachment(
                            conversationId = conversationId,
                            inputStream = stream,
                            request = AttachmentImportRequest(
                                originalFileName = name,
                                mimeType = resolvedMime
                            )
                        )
                        when (importResult) {
                            is AttachmentRepositoryResult.Success -> {
                                val meta = importResult.value.metadata
                                persistedDraftImageIds.add(meta.attachmentId)
                                newAttachments.add(
                                    Attachment(
                                        id = meta.attachmentId,
                                        name = meta.originalFileName,
                                        mimeType = meta.mimeType,
                                        sizeBytes = meta.fileSizeBytes,
                                        uriString = uri.toString(),
                                        base64Data = null,
                                        extractedText = null,
                                        isImage = true
                                    )
                                )
                            }
                            is AttachmentRepositoryResult.Failure -> {
                                _uiState.update {
                                    it.copy(errorMessage = "Failed to save image attachment: ${importResult.error.message}")
                                }
                            }
                        }
                        continue
                    }

                    // Ordinary non-image documents are NOT copied into permanent storage in Stage 1.
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: continue
                    val isPlainText = RonovaContextWindowBuilder.isPlainTextOrCodeAttachment(
                        fileName = name,
                        mimeType = resolvedMime,
                        isImage = false
                    )
                    val isBinaryDocOrImage = openKind == AttachmentOpenKind.EXTERNAL_DOCUMENT || openKind == AttachmentOpenKind.IMAGE
                    val textContent = when {
                        isPlainText && bytes.size <= RonovaContextWindowBuilder.INLINE_TEXT_ATTACHMENT_MAX_BYTES -> {
                            String(bytes, Charsets.UTF_8)
                        }
                        !isBinaryDocOrImage && bytes.size <= 512 * 1024 -> {
                            runCatching { String(bytes, Charsets.UTF_8) }.getOrNull()
                        }
                        else -> null
                    }
                    val encodedBase64 = if (isBinaryDocOrImage) {
                        Base64.encodeToString(bytes, Base64.NO_WRAP)
                    } else {
                        null
                    }
                    val docAtt = Attachment(
                        name = name,
                        mimeType = resolvedMime,
                        sizeBytes = bytes.size.toLong(),
                        uriString = uri.toString(),
                        base64Data = encodedBase64,
                        extractedText = textContent,
                        lineCount = textContent?.lines()?.size,
                        isImage = openKind == AttachmentOpenKind.IMAGE
                    )
                    transientSessionAttachments[docAtt.id] = docAtt
                    newAttachments.add(docAtt)
                } catch (e: Exception) {
                    _uiState.update { it.copy(errorMessage = "Failed to load document: ${e.localizedMessage}") }
                }
            }
            if (newAttachments.isNotEmpty()) {
                _uiState.update { it.copy(attachments = it.attachments + newAttachments, isAttachmentMenuOpen = false) }
                newAttachments.filter { it.isImage }.forEach { att ->
                    launch {
                        uploadAttachmentIfConnected(att)
                    }
                }
            } else {
                _uiState.update { it.copy(isAttachmentMenuOpen = false) }
            }
        }
    }

    private fun queryFileName(context: Context, uri: Uri): String? {
        var name: String? = null
        try {
            val cursor = context.contentResolver.query(uri, null, null, null, null)
            cursor?.use {
                if (it.moveToFirst()) {
                    val index = it.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                    if (index != -1) {
                        name = it.getString(index)
                    }
                }
            }
        } catch (_: Exception) {}
        return name ?: uri.lastPathSegment
    }

    fun setReasoningMode(mode: ReasoningMode) {
        hasManualReasoningOverride = mode != ReasoningMode.AUTO
        sessionModelState.updateSelection(selectedReasoningMode = mode)
        _uiState.update { state ->
            val effective = ReasoningMode.resolveEffectiveForTier(mode, state.activeCategory)
            state.copy(
                selectedReasoningMode = mode,
                effectiveReasoningMode = effective,
                isReasoningEnabled = effective.enableThinking
            )
        }
    }

    fun toggleReasoningEnabled() {
        val currentlyEnabled = _uiState.value.isReasoningEnabled
        setReasoningMode(if (currentlyEnabled) ReasoningMode.OFF else ReasoningMode.MEDIUM)
    }

    fun toggleModelPicker(isOpen: Boolean) {
        _uiState.update { it.copy(isModelPickerOpen = isOpen) }
    }

    fun selectProfile(profile: EndpointProfile) {
        viewModelScope.launch {
            conversationRepository.updateProfile(conversationId, profile.id)
            endpointRepository.setActiveProfileForCategory(profile.category, profile.id)
            val isRonova = ronovaServerStore?.isRonovaServerProfile(profile) == true
            val state = _uiState.value
            val nextCategory = if (isRonova) state.activeCategory else profile.category
            selectedRonovaModelOverride = null
            sessionModelState.updateSelection(
                activeCategory = nextCategory,
                selectedReasoningMode = state.selectedReasoningMode,
                selectedProfileId = profile.id,
                selectedRonovaModelOverride = null
            )
            val nextSelected = state.selectedReasoningMode
            val nextEffective = ReasoningMode.resolveEffectiveForTier(nextSelected, nextCategory)
            val effective = if (isRonova && state.ronovaServerState.serverBaseUrl.isNotBlank()) {
                profile.copy(
                    category = nextCategory,
                    baseUrl = RonovaServerClient.buildOpenAiBaseUrl(state.ronovaServerState.serverBaseUrl),
                    selectedModel = RonovaServerClient.resolveModelForCategory(
                        category = nextCategory,
                        selection = state.ronovaServerState.selection,
                        catalog = state.ronovaServerState.catalog
                    )
                )
            } else {
                profile
            }
            lastResponseLatencyMs = null
            _uiState.update {
                it.copy(
                    currentProfile = effective,
                    activeCategory = nextCategory,
                    selectedReasoningMode = nextSelected,
                    effectiveReasoningMode = nextEffective,
                    isReasoningEnabled = nextEffective.enableThinking,
                    isRonovaServerActive = isRonova,
                    isModelPickerOpen = false,
                    connectionHealth = computeConnectionHealth(
                        currentProfile = effective,
                        isRonovaServerActive = isRonova,
                        ronovaServerState = it.ronovaServerState,
                        isWaitingForFirstToken = it.isWaitingForFirstToken,
                        errorMessage = it.errorMessage
                    )
                )
            }
            refreshVisionStatus()
        }
    }

    fun selectRonovaModel(modelName: String) {
        val cleanModel = modelName.trim()
        if (cleanModel.isEmpty()) return
        val state = _uiState.value
        val store = ronovaServerStore
        val ronovaProfile = state.allProfiles.firstOrNull { store?.isRonovaServerProfile(it) == true }
            ?: state.currentProfile?.takeIf { store?.isRonovaServerProfile(it) == true }
            ?: EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                category = state.activeCategory,
                baseUrl = RonovaServerClient.buildOpenAiBaseUrl(state.ronovaServerState.serverBaseUrl),
                selectedModel = cleanModel
            )
        selectedRonovaModelOverride = cleanModel
        sessionModelState.updateSelection(
            activeCategory = state.activeCategory,
            selectedReasoningMode = state.selectedReasoningMode,
            selectedProfileId = ronovaProfile.id,
            selectedRonovaModelOverride = cleanModel
        )
        val resolvedBaseUrl = if (state.ronovaServerState.serverBaseUrl.isNotBlank()) {
            RonovaServerClient.buildOpenAiBaseUrl(state.ronovaServerState.serverBaseUrl)
        } else {
            ronovaProfile.baseUrl
        }
        val effective = ronovaProfile.copy(
            category = state.activeCategory,
            baseUrl = resolvedBaseUrl,
            selectedModel = cleanModel
        )
        lastResponseLatencyMs = null
        _uiState.update {
            it.copy(
                currentProfile = effective,
                isRonovaServerActive = true,
                isModelPickerOpen = false,
                connectionHealth = computeConnectionHealth(
                    currentProfile = effective,
                    isRonovaServerActive = true,
                    ronovaServerState = it.ronovaServerState,
                    isWaitingForFirstToken = it.isWaitingForFirstToken,
                    errorMessage = it.errorMessage
                )
            )
        }
        if (state.allProfiles.any { it.id == ronovaProfile.id }) {
            viewModelScope.launch {
                conversationRepository.updateProfile(conversationId, ronovaProfile.id)
            }
        }
        refreshVisionStatus()
    }

    fun switchCategory(category: String) {
        val state = _uiState.value
        val store = ronovaServerStore
        val ronovaState = state.ronovaServerState
        selectedRonovaModelOverride = null
        val nextSelected = state.selectedReasoningMode
        val nextEffective = ReasoningMode.resolveEffectiveForTier(nextSelected, category)

        val activeId = state.activeCategoryProfiles[category]
        val mappedProfile = state.allProfiles.firstOrNull { it.id == activeId }
            ?: state.allProfiles.firstOrNull { it.category.equals(category, ignoreCase = true) }
        val isMappedNonRonova = mappedProfile != null && store?.isRonovaServerProfile(mappedProfile) != true
        val ronovaProfile = state.allProfiles.firstOrNull { store?.isRonovaServerProfile(it) == true }
            ?: state.currentProfile?.takeIf { state.isRonovaServerActive }
        val ronovaTierExplicit = when (category.lowercase()) {
            ProfileCategory.FLASH -> ronovaState.selection.flash
            ProfileCategory.SYSTEM -> ronovaState.selection.think
            else -> ronovaState.selection.astra
        }.let { it.isNotBlank() && !it.equals(com.example.domain.ronova.RonovaUserSelection.AUTO, ignoreCase = true) }

        val targetProfile: EndpointProfile?
        val targetIsRonova: Boolean
        if (isMappedNonRonova && !(ronovaState.isConnected && ronovaTierExplicit)) {
            targetProfile = mappedProfile
            targetIsRonova = false
        } else if ((state.isRonovaServerActive || ronovaState.isConnected) && ronovaProfile != null) {
            val resolvedModel = RonovaServerClient.resolveModelForCategory(
                category = category,
                selection = ronovaState.selection,
                catalog = ronovaState.catalog
            )
            val resolvedBaseUrl = if (ronovaState.serverBaseUrl.isNotBlank()) {
                RonovaServerClient.buildOpenAiBaseUrl(ronovaState.serverBaseUrl)
            } else {
                ronovaProfile.baseUrl
            }
            targetProfile = ronovaProfile.copy(
                category = category,
                baseUrl = resolvedBaseUrl,
                selectedModel = resolvedModel
            )
            targetIsRonova = true
        } else {
            targetProfile = mappedProfile ?: state.currentProfile
            targetIsRonova = targetProfile != null && store?.isRonovaServerProfile(targetProfile) == true
        }

        sessionModelState.updateSelection(
            activeCategory = category,
            selectedReasoningMode = nextSelected,
            selectedProfileId = targetProfile?.id,
            selectedRonovaModelOverride = null
        )
        lastResponseLatencyMs = null
        _uiState.update {
            it.copy(
                activeCategory = category,
                selectedReasoningMode = nextSelected,
                effectiveReasoningMode = nextEffective,
                isReasoningEnabled = nextEffective.enableThinking,
                currentProfile = targetProfile,
                isRonovaServerActive = targetIsRonova,
                isModelPickerOpen = false,
                connectionHealth = computeConnectionHealth(
                    currentProfile = targetProfile,
                    isRonovaServerActive = targetIsRonova,
                    ronovaServerState = it.ronovaServerState,
                    isWaitingForFirstToken = it.isWaitingForFirstToken,
                    errorMessage = it.errorMessage
                )
            )
        }

        val profileIdToPersist = targetProfile?.id
        if (!profileIdToPersist.isNullOrBlank() && state.allProfiles.any { it.id == profileIdToPersist }) {
            viewModelScope.launch {
                conversationRepository.updateProfile(conversationId, profileIdToPersist)
            }
        }
        refreshVisionStatus()
    }

    fun setWorkspaceName(name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty() && _uiState.value.workspaceName != clean) {
            _uiState.update {
                it.copy(
                    workspaceName = clean,
                    isStudioScope = initialStudioScope ||
                        it.conversation?.workspaceId.equals("studio", ignoreCase = true) ||
                        clean.equals("Studio", ignoreCase = true)
                )
            }
        }
    }

    fun updateTitle(newTitle: String) {
        viewModelScope.launch {
            val resolvedTitle = conversationRepository.updateTitle(conversationId, newTitle)
            _uiState.update { state ->
                state.copy(conversation = state.conversation?.copy(title = resolvedTitle))
            }
            syncChatMetaNonBlocking(titleOverride = resolvedTitle)
        }
    }

    fun updateChatMemorySettings(excludeFromMemory: Boolean, pinnedNote: String) {
        val cleanNote = pinnedNote.trim()
        ronovaServerStore?.saveChatMemorySettings(
            conversationId = conversationId,
            excludeFromMemory = excludeFromMemory,
            pinnedNote = cleanNote
        )
        _uiState.update {
            it.copy(
                excludeFromMemory = excludeFromMemory,
                pinnedChatNote = cleanNote
            )
        }
        syncChatMetaNonBlocking(
            excludeOverride = excludeFromMemory,
            pinnedNoteOverride = cleanNote
        )
    }

    private suspend fun resolveIsPrivateWorkspace(conversationOverride: Conversation? = null): Boolean {
        if (_uiState.value.isCurrentWorkspacePrivate) return true
        val wsId = conversationOverride?.workspaceId
            ?: _uiState.value.conversation?.workspaceId
            ?: conversationRepository.getConversation(conversationId)?.workspaceId
            ?: return false
        if (wsId == com.example.data.local.AppDatabase.DEFAULT_VAULT_WORKSPACE_ID) return true
        return workspaceRepository?.isWorkspacePrivate(wsId) == true
    }

    private fun syncChatMetaNonBlocking(
        titleOverride: String? = null,
        excludeOverride: Boolean? = null,
        pinnedNoteOverride: String? = null
    ) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val memSettings = serverState.memorySettingsForChat(conversationId)
        val title = titleOverride ?: _uiState.value.conversation?.title ?: "Chat"
        val workspace = _uiState.value.workspaceName.ifBlank { "Default Workspace" }
        val exclude = excludeOverride ?: memSettings.excludeFromMemory
        val pinned = pinnedNoteOverride ?: memSettings.pinnedNote
        viewModelScope.launch {
            if (resolveIsPrivateWorkspace()) return@launch
            runCatching {
                ronovaServerClient.postChatMeta(
                    baseUrl = serverState.serverBaseUrl,
                    chatId = conversationId,
                    title = title,
                    workspace = workspace,
                    excludeFromMemory = exclude,
                    pinnedNote = pinned,
                    username = serverState.username,
                    pin = serverState.pin
                )
            }
        }
    }

    /**
     * Initiates editing ONLY if [messageId] is the latest user message in the conversation.
     * Older user messages cannot be edited.
     */
    fun startEditingLatestUserMessage(messageId: String) {
        val currentMessages = _uiState.value.messages
        val latestUserMessage = currentMessages.lastOrNull { it.role == "user" } ?: return
        if (latestUserMessage.id != messageId) {
            return
        }

        if (_uiState.value.isGenerating) {
            cancelGeneration()
        }

        _uiState.update {
            it.copy(
                editingMessageId = latestUserMessage.id,
                inputText = latestUserMessage.content,
                attachments = latestUserMessage.attachments,
                pasteNotice = null,
                errorMessage = null
            )
        }
    }

    /**
     * Cancels editing the latest user message without modifying message history.
     * Cleans up any newly staged draft images picked during the cancelled edit session.
     */
    fun cancelEditingMessage() {
        val draftIdsToClean = persistedDraftImageIds.toList()
        persistedDraftImageIds.clear()
        if (draftIdsToClean.isNotEmpty() && attachmentRepository != null) {
            viewModelScope.launch {
                runCatching {
                    attachmentRepository.clearDraftAttachments(conversationId)
                }
            }
        }
        _uiState.update {
            it.copy(
                editingMessageId = null,
                inputText = "",
                attachments = emptyList(),
                pasteNotice = null
            )
        }
    }

    /**
     * Navigates between saved assistant answer versions for [assistantMessageId]
     * and synchronizes the corresponding user message bubble to the question version that produced it.
     */
    fun selectAnswerVersion(assistantMessageId: String, targetIndex: Int) {
        if (_uiState.value.isGenerating) return
        viewModelScope.launch {
            conversationRepository.selectAnswerVersion(
                conversationId = conversationId,
                assistantMessageId = assistantMessageId,
                targetIndex = targetIndex
            )
        }
    }

    fun navigateAnswerHistory(assistantMessageId: String, delta: Int) {
        if (_uiState.value.isGenerating) return
        val assistantMsg = _uiState.value.messages.firstOrNull {
            it.id == assistantMessageId && it.role == "assistant"
        } ?: return
        val targetIndex = assistantMsg.clampedActiveAnswerIndex + delta
        if (targetIndex in assistantMsg.effectiveAnswerHistory.indices) {
            selectAnswerVersion(assistantMessageId, targetIndex)
        }
    }

    /**
     * Regenerates a new assistant answer version for the active question version of the target
     * assistant message (or latest user message), preserving all existing answers and question versions.
     */
    fun regenerateAnswer(assistantMessageId: String? = null) {
        val state = _uiState.value
        if (state.isGenerating) return
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        generationManager.clearSafetyEvent(conversationId)

        viewModelScope.launch {
            val currentMessages = conversationRepository.getMessagesList(conversationId)
            val targetUserMsg = if (assistantMessageId != null) {
                val assistantIdx = currentMessages.indexOfFirst { it.id == assistantMessageId && it.role == "assistant" }
                if (assistantIdx != -1) {
                    val assistantMsg = currentMessages[assistantIdx]
                    currentMessages.firstOrNull { it.role == "user" && it.id == assistantMsg.parentUserMessageId }
                        ?: currentMessages.subList(0, assistantIdx).lastOrNull { it.role == "user" }
                } else {
                    currentMessages.lastOrNull { it.role == "user" }
                }
            } else {
                currentMessages.lastOrNull { it.role == "user" }
            } ?: return@launch

            val effectiveVersions = targetUserMsg.effectiveQuestionVersions
            val activeQv = effectiveVersions.firstOrNull { it.versionId == targetUserMsg.activeQuestionVersionId }
                ?: effectiveVersions.last()

            conversationRepository.updateMessageGenerationStatus(
                conversationId = conversationId,
                messageId = targetUserMsg.id,
                newStatus = MessageGenerationStatus.GENERATING
            )
            val updatedUser = targetUserMsg.copy(
                questionVersions = effectiveVersions,
                activeQuestionVersionId = activeQv.versionId,
                generationStatus = MessageGenerationStatus.GENERATING
            )

            executeStreamForUserMessage(
                userMessage = updatedUser,
                questionVersion = activeQv,
                profile = profile
            )
        }
    }

    /**
     * Retries the latest user message after a network failure or interrupted generation,
     * without creating a duplicate user message or a new question edit version.
     */
    fun retryLastMessage() {
        val state = _uiState.value
        if (state.isGenerating) return
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        generationManager.clearSafetyEvent(conversationId)

        viewModelScope.launch {
            val currentMessages = conversationRepository.getMessagesList(conversationId)
            val latestUser = currentMessages.lastOrNull { it.role == "user" } ?: return@launch
            val effectiveVersions = latestUser.effectiveQuestionVersions
            val activeQv = effectiveVersions.firstOrNull { it.versionId == latestUser.activeQuestionVersionId }
                ?: effectiveVersions.last()

            conversationRepository.updateMessageGenerationStatus(
                conversationId = conversationId,
                messageId = latestUser.id,
                newStatus = MessageGenerationStatus.GENERATING
            )
            val updatedUser = latestUser.copy(
                questionVersions = effectiveVersions,
                activeQuestionVersionId = activeQv.versionId,
                generationStatus = MessageGenerationStatus.GENERATING
            )

            executeStreamForUserMessage(
                userMessage = updatedUser,
                questionVersion = activeQv,
                profile = profile
            )
        }
    }

    /**
     * Ensures any programmatically-added in-memory image attachments (e.g., via [addAttachment]
     * with [Attachment.base64Data]) are persisted into Phase 1 physical storage via
     * [attachmentRepository] before message commit, keeping Room free of Base64/binary data.
     * Ordinary non-image documents are NEVER copied into permanent storage.
     */
    private suspend fun prepareComposerAttachmentsForCommit(
        composerAttachments: List<Attachment>
    ): Triple<List<String>, Boolean, List<Attachment>> {
        val repo = attachmentRepository
        val explicitPersistedIds = mutableListOf<String>()
        val metadataOnlyDocs = mutableListOf<Attachment>()
        var hasDraftsToPromote = persistedDraftImageIds.isNotEmpty()

        for (att in composerAttachments) {
            if (att.id in persistedDraftImageIds) {
                hasDraftsToPromote = true
                continue
            }
            if (repo != null) {
                val existingMeta = repo.getAttachmentMetadata(att.id)
                if (existingMeta != null) {
                    explicitPersistedIds.add(att.id)
                    continue
                }
                if (att.isImage && !att.base64Data.isNullOrBlank()) {
                    val decodedBytes = runCatching {
                        val rawPayload = att.base64Data.substringAfter("base64,", att.base64Data)
                        Base64.decode(rawPayload, Base64.DEFAULT)
                    }.getOrNull()
                    if (decodedBytes != null && decodedBytes.isNotEmpty()) {
                        val importRes = repo.importDraftAttachment(
                            conversationId = conversationId,
                            inputStream = ByteArrayInputStream(decodedBytes),
                            request = AttachmentImportRequest(
                                originalFileName = att.name,
                                mimeType = resolveAttachmentMimeType(att)
                            )
                        )
                        if (importRes is AttachmentRepositoryResult.Success) {
                            val newAttId = importRes.value.metadata.attachmentId
                            persistedDraftImageIds.add(newAttId)
                            val existingRef = att.serverRefId ?: uploadedRefIdsByAttachment[att.id]
                            if (!existingRef.isNullOrBlank()) {
                                uploadedRefIdsByAttachment[newAttId] = existingRef
                            }
                            hasDraftsToPromote = true
                            continue
                        }
                    }
                }
            }
            // Non-image documents or fallback metadata-only records (no binary/Base64 stored in Room)
            metadataOnlyDocs.add(att)
        }

        return Triple(explicitPersistedIds.distinct(), hasDraftsToPromote, metadataOnlyDocs)
    }

    fun sendMessage() {
        val state = _uiState.value
        val prompt = state.inputText.trim()
        val currentAttachments = state.attachments
        if (prompt.isEmpty() && currentAttachments.isEmpty()) return

        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }

        val editingId = state.editingMessageId
        val isBusy = state.isGenerating || state.isMediaGenerating
        if (isBusy && editingId == null) {
            currentAttachments.forEach { att ->
                persistedDraftImageIds.remove(att.id)
                if (!transientSessionAttachments.containsKey(att.id)) {
                    transientSessionAttachments[att.id] = att
                }
            }
            promptQueueStore.enqueue(
                conversationId = conversationId,
                text = prompt,
                attachments = currentAttachments
            )
            _uiState.update {
                it.copy(
                    inputText = "",
                    attachments = emptyList(),
                    pasteNotice = null,
                    errorMessage = null
                )
            }
            return
        }

        if (editingId != null) {
            generationManager.clearSafetyEvent(conversationId)
            val finalPrompt = if (prompt.isEmpty() && currentAttachments.isNotEmpty()) {
                "Please analyze the attached ${if (currentAttachments.size == 1) "file" else "files"}."
            } else {
                prompt
            }
            viewModelScope.launch {
                // Editing the latest user message in-place via atomic QuestionVersion creation
                val currentMessages = conversationRepository.getMessagesList(conversationId)
                val latestUser = currentMessages.lastOrNull { it.role == "user" }
                if (latestUser == null || latestUser.id != editingId) {
                    _uiState.update { it.copy(editingMessageId = null) }
                    return@launch
                }

                val (retainedIds, promoteDrafts, metadataOnlyDocs) = prepareComposerAttachmentsForCommit(currentAttachments)

                val createdQv = conversationRepository.editQuestionCreateVersion(
                    conversationId = conversationId,
                    messageId = editingId,
                    newContent = finalPrompt,
                    retainedAttachmentIds = retainedIds,
                    promoteDraftAttachments = promoteDrafts,
                    generationStatus = MessageGenerationStatus.GENERATING,
                    metadataOnlyAttachments = metadataOnlyDocs
                )
                if (createdQv == null) {
                    _uiState.update { it.copy(errorMessage = "Failed to save edited question.") }
                    return@launch
                }
                persistedDraftImageIds.clear()

                val updatedUserMsg = conversationRepository.getMessageById(editingId) ?: return@launch

                _uiState.update {
                    it.copy(
                        editingMessageId = null,
                        inputText = "",
                        attachments = emptyList(),
                        pasteNotice = null,
                        errorMessage = null
                    )
                }

                executeStreamForUserMessage(
                    userMessage = updatedUserMsg,
                    questionVersion = createdQv,
                    profile = profile
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    inputText = "",
                    attachments = emptyList(),
                    pasteNotice = null,
                    errorMessage = null
                )
            }
            dispatchPromptInternal(
                rawPrompt = prompt,
                attachmentsToSend = currentAttachments,
                profile = profile
            )
        }
    }

    private fun dispatchPromptInternal(
        rawPrompt: String,
        attachmentsToSend: List<Attachment>,
        profile: EndpointProfile
    ) {
        generationManager.clearSafetyEvent(conversationId)
        val trimmed = rawPrompt.trim()
        val finalPrompt = if (trimmed.isEmpty() && attachmentsToSend.isNotEmpty()) {
            "Please analyze the attached ${if (attachmentsToSend.size == 1) "file" else "files"}."
        } else {
            trimmed
        }
        viewModelScope.launch {
            attachmentsToSend.forEach { att ->
                if (!transientSessionAttachments.containsKey(att.id)) {
                    transientSessionAttachments[att.id] = att
                }
            }
            val (explicitIds, promoteDrafts, metadataOnlyDocs) = prepareComposerAttachmentsForCommit(attachmentsToSend)
            val userMsg = conversationRepository.createUserMessageWithAttachments(
                conversationId = conversationId,
                content = finalPrompt,
                explicitAttachmentIds = explicitIds,
                promoteDraftAttachments = promoteDrafts,
                generationStatus = MessageGenerationStatus.GENERATING,
                metadataOnlyAttachments = metadataOnlyDocs
            )
            persistedDraftImageIds.clear()
            val initialQv = userMsg.effectiveQuestionVersions.last()

            executeStreamForUserMessage(
                userMessage = userMsg,
                questionVersion = initialQv,
                profile = profile
            )
        }
    }

    private fun pauseQueueOnFailure(reason: String?) {
        autoDispatchJob?.cancel()
        autoDispatchJob = null
        if (promptQueueStore.queueFor(conversationId).items.isNotEmpty()) {
            promptQueueStore.pause(conversationId, reason)
        }
    }

    private fun scheduleAutoDispatchIfEligible() {
        val queue = promptQueueStore.queueFor(conversationId)
        if (!isScreenActive || queue.items.isEmpty() || queue.isPaused) return
        val genState = generationManager.state.value
        if (genState.isGenerating || _uiState.value.isMediaGenerating) return
        if (autoDispatchJob?.isActive == true) return

        autoDispatchJob = viewModelScope.launch {
            if (queueAutoDispatchDelayMs > 0L) {
                delay(queueAutoDispatchDelayMs)
            }
            if (!isActive) return@launch
            dispatchNextQueuedItemIfEligible()
        }
    }

    private fun dispatchNextQueuedItemIfEligible() {
        if (!isScreenActive) return
        val genState = generationManager.state.value
        if (genState.isGenerating || _uiState.value.isMediaGenerating) return
        val queue = promptQueueStore.queueFor(conversationId)
        if (queue.items.isEmpty() || queue.isPaused) return
        val profile = _uiState.value.currentProfile
        if (profile == null) {
            promptQueueStore.pause(conversationId, "No model endpoint configured.")
            return
        }
        val nextItem = promptQueueStore.dequeueNextIfReady(conversationId) ?: return
        dispatchPromptInternal(
            rawPrompt = nextItem.text,
            attachmentsToSend = nextItem.attachments,
            profile = profile
        )
    }

    fun setScreenActive(active: Boolean) {
        isScreenActive = active
        if (!active) {
            autoDispatchJob?.cancel()
            autoDispatchJob = null
        }
    }

    fun removeQueuedPrompt(itemId: String) {
        promptQueueStore.remove(conversationId, itemId)
    }

    fun editQueuedPrompt(itemId: String) {
        val item = promptQueueStore.popForEdit(conversationId, itemId) ?: return
        item.attachments.forEach { att ->
            if (!transientSessionAttachments.containsKey(att.id)) {
                transientSessionAttachments[att.id] = att
            }
        }
        _uiState.update {
            it.copy(
                editingMessageId = null,
                inputText = item.text,
                attachments = item.attachments,
                pasteNotice = null
            )
        }
    }

    fun moveQueuedPromptUp(itemId: String) {
        promptQueueStore.moveUp(conversationId, itemId)
    }

    fun clearPromptQueue() {
        autoDispatchJob?.cancel()
        autoDispatchJob = null
        promptQueueStore.clear(conversationId)
    }

    fun resumePromptQueue() {
        clearError()
        generationManager.clearSafetyEvent(conversationId)
        promptQueueStore.resume(conversationId)
        val genState = generationManager.state.value
        val isBusy = genState.isGenerating || _uiState.value.isMediaGenerating
        if (!isBusy && isScreenActive) {
            autoDispatchJob?.cancel()
            autoDispatchJob = viewModelScope.launch {
                dispatchNextQueuedItemIfEligible()
            }
        }
    }

    fun openCanvasArtifact(artifact: CanvasArtifact) {
        _uiState.update { it.copy(activeCanvasArtifact = artifact) }
    }

    fun closeCanvasArtifact() {
        _uiState.update { it.copy(activeCanvasArtifact = null) }
    }

    fun updateActiveCanvasDraft(title: String, content: String) {
        val artifact = _uiState.value.activeCanvasArtifact ?: return
        canvasDraftStore.updateDraft(
            conversationId = conversationId,
            artifact = artifact,
            title = title,
            content = content
        )
    }

    fun resetActiveCanvasDraft() {
        val artifact = _uiState.value.activeCanvasArtifact ?: return
        canvasDraftStore.resetDraft(conversationId = conversationId, artifactKey = artifact.artifactKey)
    }

    fun submitCanvasRefinement(
        instruction: String,
        currentTitle: String,
        currentContent: String
    ) {
        val cleanInstruction = instruction.trim()
        if (cleanInstruction.isEmpty()) return

        val state = _uiState.value
        val artifact = state.activeCanvasArtifact
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update {
                it.copy(
                    activeCanvasArtifact = null,
                    errorMessage = "No model endpoint configured. Please add or select a model first."
                )
            }
            return
        }

        val kind = artifact?.kind ?: CanvasArtifactKind.MARKDOWN
        val languageTag = artifact?.languageTag
        val (fileName, mimeType) = CanvasArtifactLanguageHelper.suggestFileNameAndMime(
            title = currentTitle,
            kind = kind,
            languageTag = languageTag
        )
        val utf8Bytes = currentContent.toByteArray(Charsets.UTF_8).size
        val (promptText, contextAttachments) = if (currentContent.isBlank()) {
            cleanInstruction to emptyList()
        } else if (utf8Bytes <= RonovaContextWindowBuilder.INLINE_TEXT_ATTACHMENT_MAX_BYTES) {
            val contextAtt = Attachment(
                name = fileName,
                mimeType = mimeType,
                sizeBytes = utf8Bytes.toLong(),
                extractedText = currentContent,
                lineCount = currentContent.lines().size,
                isImage = false
            )
            cleanInstruction to listOf(contextAtt)
        } else {
            val inlineBlock = RonovaContextWindowBuilder.formatAttachedFileBlock(
                fileName = fileName,
                utf8Content = currentContent
            )
            "$cleanInstruction\n\n$inlineBlock" to emptyList()
        }

        _uiState.update {
            it.copy(
                activeCanvasArtifact = null,
                errorMessage = null
            )
        }

        val isBusy = state.isGenerating || state.isMediaGenerating
        if (isBusy) {
            contextAttachments.forEach { att ->
                persistedDraftImageIds.remove(att.id)
                if (!transientSessionAttachments.containsKey(att.id)) {
                    transientSessionAttachments[att.id] = att
                }
            }
            promptQueueStore.enqueue(
                conversationId = conversationId,
                text = promptText,
                attachments = contextAttachments
            )
            return
        }

        dispatchPromptInternal(
            rawPrompt = promptText,
            attachmentsToSend = contextAttachments,
            profile = profile
        )
    }

    /**
     * Hydrates attachments on [Dispatchers.IO] immediately before building [UnifiedChatRequest]:
     * - Persisted images are read on-demand from Phase 1 physical storage (never stored as Base64
     *   in Room) so the existing multimodal send pipeline works seamlessly across reloads/retries.
     * - Active-session non-image documents look up transient in-memory text without being copied
     *   to permanent storage.
     */
    private suspend fun hydrateAttachmentsForSend(
        attachments: List<Attachment>,
        shouldUploadToRonova: Boolean = false
    ): List<Attachment> {
        if (attachments.isEmpty()) return attachments
        return withContext(Dispatchers.IO) {
            attachments.map { att ->
                val transient = transientSessionAttachments[att.id]
                val cachedRefId = att.serverRefId
                    ?: transient?.serverRefId
                    ?: uploadedRefIdsByAttachment[att.id]
                val hydrated = when {
                    att.isImage && att.base64Data.isNullOrBlank() -> {
                        val hydratedBase64 = attachmentRepository?.readImageBase64ForSend(att.id)
                            ?: transient?.base64Data
                        if (!hydratedBase64.isNullOrBlank()) {
                            att.copy(base64Data = hydratedBase64, serverRefId = cachedRefId)
                        } else {
                            att.copy(serverRefId = cachedRefId)
                        }
                    }
                    !att.isImage && att.extractedText == null && att.base64Data == null && transient != null -> {
                        att.copy(
                            uriString = transient.uriString ?: att.uriString,
                            base64Data = transient.base64Data,
                            extractedText = transient.extractedText,
                            serverRefId = cachedRefId
                        )
                    }
                    else -> att.copy(serverRefId = cachedRefId)
                }
                val withTextHydrated = if (!hydrated.isImage &&
                    hydrated.extractedText == null &&
                    RonovaContextWindowBuilder.isPlainTextOrCodeAttachment(hydrated.name, hydrated.mimeType, hydrated.isImage)
                ) {
                    val uriStr = hydrated.uriString ?: transient?.uriString
                    val decodedFromUri = if (!uriStr.isNullOrBlank() && appContext != null) {
                        runCatching {
                            appContext.contentResolver.openInputStream(Uri.parse(uriStr))?.use { it.readBytes() }
                        }.getOrNull()?.takeIf { it.size <= RonovaContextWindowBuilder.INLINE_TEXT_ATTACHMENT_MAX_BYTES }
                            ?.let { bytes -> String(bytes, Charsets.UTF_8) to bytes.size.toLong() }
                    } else {
                        null
                    }
                    val decodedFromBase64 = if (decodedFromUri == null && !hydrated.base64Data.isNullOrBlank()) {
                        runCatching { Base64.decode(hydrated.base64Data, Base64.DEFAULT) }
                            .getOrNull()
                            ?.takeIf { it.size <= RonovaContextWindowBuilder.INLINE_TEXT_ATTACHMENT_MAX_BYTES }
                            ?.let { bytes -> String(bytes, Charsets.UTF_8) to bytes.size.toLong() }
                    } else {
                        null
                    }
                    val resolved = decodedFromUri ?: decodedFromBase64
                    if (resolved != null) {
                        hydrated.copy(
                            extractedText = resolved.first,
                            sizeBytes = if (hydrated.sizeBytes > 0) hydrated.sizeBytes else resolved.second
                        )
                    } else {
                        hydrated
                    }
                } else {
                    hydrated
                }
                if (shouldUploadToRonova && withTextHydrated.isImage && withTextHydrated.serverRefId.isNullOrBlank()) {
                    val uploadedRef = uploadAttachmentIfConnected(withTextHydrated)
                    if (!uploadedRef.isNullOrBlank()) {
                        withTextHydrated.copy(serverRefId = uploadedRef)
                    } else {
                        withTextHydrated
                    }
                } else {
                    withTextHydrated
                }
            }
        }
    }

    private fun executeStreamForUserMessage(
        userMessage: Message,
        questionVersion: QuestionVersion,
        profile: EndpointProfile,
        extraRefIds: List<String> = emptyList()
    ) {
        viewModelScope.launch {
            val currentMsgs = conversationRepository.getMessagesList(conversationId)
            val userMsgIndex = currentMsgs.indexOfFirst { it.id == userMessage.id }
            val priorHistory = if (userMsgIndex > 0) {
                currentMsgs.subList(0, userMsgIndex)
            } else if (userMsgIndex == -1) {
                currentMsgs
            } else {
                emptyList()
            }

            val uiSnapshot = _uiState.value
            val ronovaState = uiSnapshot.ronovaServerState
            val memSettings = ronovaState.memorySettingsForChat(conversationId)
            val effectiveProfile = resolveEffectiveProfile(profile)
            val isRonovaTarget = ronovaServerStore?.isRonovaServerProfile(effectiveProfile) == true ||
                uiSnapshot.isRonovaServerActive
            val activeConversation = uiSnapshot.conversation ?: conversationRepository.getConversation(conversationId)
            val isPrivateWs = resolveIsPrivateWorkspace(activeConversation)

            val hydratedActiveAttachments = hydrateAttachmentsForSend(
                attachments = questionVersion.attachments,
                shouldUploadToRonova = isRonovaTarget && ronovaState.isConnected && !isPrivateWs
            )

            val convWorkspaceId = activeConversation?.workspaceId
            val wsMetadata = convWorkspaceId?.let { ronovaState.metadataForWorkspace(it) }
            val resolvedWorkspaceIdForServer = if (isPrivateWs) {
                null
            } else {
                wsMetadata?.serverWorkspaceId?.takeIf { it.isNotBlank() }
                    ?: convWorkspaceId?.takeIf { it.isNotBlank() && it != com.example.data.local.AppDatabase.DEFAULT_WORKSPACE_ID }
            }
            val workspaceSystemPrompt = wsMetadata?.systemPrompt?.takeIf { it.isNotBlank() }
            val strictIsolation = if (isPrivateWs) true else (wsMetadata?.strictMemoryIsolation ?: true)

            val unifiedMsgs = RonovaContextWindowBuilder.buildOutgoingMessages(
                historyBeforeCurrent = priorHistory,
                currentUserPrompt = questionVersion.content,
                currentTurnAttachments = hydratedActiveAttachments,
                contextWindowTurns = ronovaState.contextWindowTurns,
                personaTraits = ronovaState.personaTraits,
                pinnedNote = if (isPrivateWs) "" else memSettings.pinnedNote,
                workspaceSystemPrompt = workspaceSystemPrompt
            )

            val resolvedReasoning = ReasoningMode.resolveEffectiveForTier(
                uiSnapshot.selectedReasoningMode,
                uiSnapshot.activeCategory
            )
            val refIds = if (isPrivateWs) {
                emptyList()
            } else {
                (hydratedActiveAttachments.mapNotNull { it.serverRefId?.takeIf { ref -> ref.isNotBlank() } } + extraRefIds)
                    .distinct()
            }

            val resolvedScope = if (
                uiSnapshot.isStudioScope ||
                initialStudioScope ||
                convWorkspaceId.equals("studio", ignoreCase = true) ||
                uiSnapshot.workspaceName.equals("Studio", ignoreCase = true)
            ) {
                "studio"
            } else {
                "chat"
            }

            val request = UnifiedChatRequest(
                messages = unifiedMsgs,
                model = effectiveProfile.selectedModel,
                temperature = ronovaState.generationTemperature.toDouble(),
                thinkingEnabled = resolvedReasoning.enableThinking,
                thinkingBudget = resolvedReasoning.budgetTokens ?: effectiveProfile.thinkingBudget ?: 2048,
                attachments = hydratedActiveAttachments,
                isRonovaServer = isRonovaTarget,
                reasoningMode = resolvedReasoning,
                ronovaChatId = if (isRonovaTarget && !isPrivateWs) conversationId else null,
                ronovaChatTitle = if (isRonovaTarget && !isPrivateWs) (activeConversation?.title ?: "Chat") else null,
                ronovaWorkspace = if (isRonovaTarget && !isPrivateWs) uiSnapshot.workspaceName.ifBlank { "Default Workspace" } else null,
                ronovaWorkspaceId = if (isRonovaTarget && !isPrivateWs) resolvedWorkspaceIdForServer else null,
                ronovaWorkspaceSystemPrompt = if (isRonovaTarget && !isPrivateWs) workspaceSystemPrompt else null,
                ronovaStrictMemoryIsolation = if (isRonovaTarget) strictIsolation else null,
                ronovaMaxTurns = if (isRonovaTarget) ronovaState.contextWindowTurns else null,
                ronovaMiyoEnabled = if (isRonovaTarget) (if (isPrivateWs) false else ronovaState.miyoEnabled) else null,
                ronovaExcludeMemory = if (isRonovaTarget) (if (isPrivateWs) true else memSettings.excludeFromMemory) else null,
                ronovaPinnedNote = if (isRonovaTarget && !isPrivateWs) memSettings.pinnedNote.takeIf { it.isNotBlank() } else null,
                ronovaCollamRefIds = if (isRonovaTarget && !isPrivateWs) refIds else emptyList(),
                ronovaEnabledTools = if (isRonovaTarget) uiSnapshot.enabledTools.toList() else null,
                ronovaScope = resolvedScope,
                clientUiToolsConfig = clientUiToolsStore?.config?.value ?: ClientUiToolsConfig()
            )

            val adapter = adapterFactory?.invoke(effectiveProfile)
                ?: ModelAdapterFactory.create(effectiveProfile, ronovaServerStore)

            generationManager.startGeneration(
                conversationId = conversationId,
                userMessageId = userMessage.id,
                questionVersion = questionVersion,
                profile = effectiveProfile,
                request = request,
                adapter = adapter,
                conversationRepository = conversationRepository,
                ronovaServerStore = ronovaServerStore,
                acceptReasoningChunks = resolvedReasoning.enableThinking
            )
        }
    }

    fun cancelGeneration() {
        autoDispatchJob?.cancel()
        autoDispatchJob = null
        val genState = generationManager.state.value
        if (genState.activeConversationId == conversationId || genState.activeConversationId == null) {
            generationManager.cancelGeneration()
        }
        pauseQueueOnFailure("Cancelled")
    }

    fun clearError() {
        generationManager.clearError(conversationId)
        _uiState.update { state ->
            state.copy(
                errorMessage = null,
                connectionHealth = computeConnectionHealth(
                    currentProfile = state.currentProfile,
                    isRonovaServerActive = state.isRonovaServerActive,
                    ronovaServerState = state.ronovaServerState,
                    isWaitingForFirstToken = state.isWaitingForFirstToken,
                    errorMessage = null
                )
            )
        }
    }

    fun refreshRonovaServerConnection() {
        val snapshot = _uiState.value
        if (snapshot.isRefreshingServerStatus) return
        val profile = snapshot.currentProfile
        val serverState = ronovaServerStore?.state?.value ?: snapshot.ronovaServerState
        val isRonova = snapshot.isRonovaServerActive ||
            (profile != null && ronovaServerStore?.isRonovaServerProfile(profile) == true)

        _uiState.update {
            it.copy(
                isRefreshingServerStatus = true,
                serverStatusCheckMessage = "Checking connection..."
            )
        }

        viewModelScope.launch {
            if (isRonova || serverState.serverBaseUrl.isNotBlank()) {
                val rawUrl = serverState.serverBaseUrl.ifBlank {
                    profile?.baseUrl?.removeSuffix("/v1").orEmpty()
                }
                val normalizedUrl = RonovaServerClient.normalizeServerBaseUrl(rawUrl)
                if (normalizedUrl.isBlank()) {
                    _uiState.update {
                        it.copy(
                            isRefreshingServerStatus = false,
                            connectionHealth = ConnectionHealthStatus.DISCONNECTED,
                            serverStatusCheckMessage = "No Ronova Server URL configured."
                        )
                    }
                    return@launch
                }

                val result = ronovaServerClient.fetchSettingTxt(
                    baseUrl = normalizedUrl,
                    username = serverState.username,
                    pin = serverState.pin
                )
                result.fold(
                    onSuccess = { catalog ->
                        ronovaServerStore?.saveConnection(
                            serverBaseUrl = normalizedUrl,
                            isConnected = true,
                            catalog = catalog
                        )
                        ronovaServerClient.fetchSafetyStatus(
                            baseUrl = normalizedUrl,
                            username = serverState.username,
                            pin = serverState.pin
                        ).onSuccess { safetyStatus ->
                            ronovaServerStore?.saveSafetyStatus(safetyStatus)
                        }
                        val updatedServerState = ronovaServerStore?.state?.value
                            ?: serverState.copy(
                                serverBaseUrl = normalizedUrl,
                                isConnected = true,
                                catalog = catalog
                            )
                        _uiState.update { state ->
                            state.copy(
                                ronovaServerState = updatedServerState,
                                isRefreshingServerStatus = false,
                                serverStatusCheckMessage = "Connected • ${catalog.llmModels.size} models synced",
                                connectionHealth = computeConnectionHealth(
                                    currentProfile = state.currentProfile,
                                    isRonovaServerActive = state.isRonovaServerActive,
                                    ronovaServerState = updatedServerState,
                                    isWaitingForFirstToken = state.isWaitingForFirstToken,
                                    errorMessage = state.errorMessage
                                )
                            )
                        }
                        refreshVisionStatus()
                        refreshToolsCatalog()
                    },
                    onFailure = { error ->
                        ronovaServerStore?.markDisconnected(normalizedUrl)
                        val updatedServerState = ronovaServerStore?.state?.value
                            ?: serverState.copy(serverBaseUrl = normalizedUrl, isConnected = false)
                        _uiState.update { state ->
                            state.copy(
                                ronovaServerState = updatedServerState,
                                isRefreshingServerStatus = false,
                                serverStatusCheckMessage = error.localizedMessage ?: "Unable to reach Ronova Server.",
                                connectionHealth = ConnectionHealthStatus.DISCONNECTED
                            )
                        }
                    }
                )
            } else if (profile != null) {
                val adapter = adapterFactory?.invoke(profile)
                    ?: ModelAdapterFactory.create(profile, ronovaServerStore)
                val res = runCatching { adapter.testConnection() }.getOrElse { Result.failure(it) }
                res.fold(
                    onSuccess = { status ->
                        _uiState.update { state ->
                            state.copy(
                                isRefreshingServerStatus = false,
                                serverStatusCheckMessage = status.message.ifBlank { "Endpoint reachable (${status.latencyMs}ms)" },
                                connectionHealth = ConnectionHealthStatus.CONNECTED_STRONG
                            )
                        }
                    },
                    onFailure = { err ->
                        _uiState.update { state ->
                            state.copy(
                                isRefreshingServerStatus = false,
                                serverStatusCheckMessage = err.localizedMessage ?: "Endpoint connection failed.",
                                connectionHealth = ConnectionHealthStatus.DISCONNECTED
                            )
                        }
                    }
                )
            } else {
                _uiState.update {
                    it.copy(
                        isRefreshingServerStatus = false,
                        serverStatusCheckMessage = "No endpoint configured.",
                        connectionHealth = ConnectionHealthStatus.DISCONNECTED
                    )
                }
            }
        }
    }

    suspend fun buildExportFile(
        conversation: Conversation,
        format: ExportFormat
    ): ExportedConversationFile {
        val state = _uiState.value
        val persistedMessages = conversationRepository.getMessagesList(conversation.id)
        val messages = if (persistedMessages.isNotEmpty()) {
            persistedMessages
        } else if (conversation.id == conversationId) {
            state.messages
        } else {
            emptyList()
        }

        val targetProfile = if (conversation.id == conversationId && state.currentProfile != null) {
            state.currentProfile
        } else {
            state.allProfiles.firstOrNull { it.id == conversation.endpointProfileId }
                ?: endpointRepository.getProfile(conversation.endpointProfileId)
        }
        val modelLabel = if (targetProfile != null) {
            if (ronovaServerStore?.isRonovaServerProfile(targetProfile) == true) {
                if (conversation.id == conversationId && !selectedRonovaModelOverride.isNullOrBlank()) {
                    selectedRonovaModelOverride
                } else {
                    RonovaServerClient.resolveModelForCategory(
                        category = targetProfile.category,
                        selection = state.ronovaServerState.selection,
                        catalog = state.ronovaServerState.catalog
                    ).ifBlank { targetProfile.selectedModel }
                }
            } else {
                targetProfile.selectedModel.ifBlank { targetProfile.name }
            }
        } else {
            null
        }
        val wsName = workspaceRepository?.getWorkspace(conversation.workspaceId)?.name
            ?: if (conversation.id == conversationId) state.workspaceName else null

        val combinedToolEvents = mergeToolEventsMap(
            storeEvents = ronovaServerStore?.state?.value?.messageToolEvents ?: state.ronovaServerState.messageToolEvents,
            managerEvents = generationManager.persistedToolEventsByMessageId.value
        )
        val combinedTimelines = mergeTimelinesMap(
            storeTimelines = ronovaServerStore?.state?.value?.messageTimelines ?: state.ronovaServerState.messageTimelines,
            managerTimelines = generationManager.persistedTimelineByMessageId.value
        )
        val combinedSegments = mergeSegmentsMap(
            storeSegments = ronovaServerStore?.state?.value?.messageSegments ?: state.ronovaServerState.messageSegments,
            managerSegments = generationManager.persistedSegmentsByMessageId.value
        )

        return ConversationExporter.export(
            data = ExportTraceData(
                conversation = conversation,
                messages = messages,
                modelName = modelLabel,
                workspaceName = wsName,
                toolEventsByMessageId = combinedToolEvents,
                timelinesByMessageId = combinedTimelines,
                segmentsByMessageId = combinedSegments
            ),
            format = format
        )
    }

    private suspend fun uploadAttachmentIfConnected(attachment: Attachment): String? {
        if (!attachment.isImage) return null
        if (resolveIsPrivateWorkspace()) return null
        val serverState = ronovaServerStore?.state?.value ?: return null
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return null

        val bytes = withContext(Dispatchers.IO) {
            attachmentRepository?.readImageBytes(attachment.id)
                ?: attachment.base64Data?.takeIf { it.isNotBlank() }?.let { raw ->
                    runCatching {
                        Base64.decode(raw.substringAfter("base64,", raw), Base64.DEFAULT)
                    }.getOrNull()
                }
        } ?: return null

        val uploadRes = collamClient.uploadImage(
            baseUrl = serverState.serverBaseUrl,
            bytes = bytes,
            fileName = attachment.name,
            mimeType = resolveAttachmentMimeType(attachment),
            username = serverState.username,
            pin = serverState.pin
        )
        val refId = uploadRes.getOrNull()?.refId?.takeIf { it.isNotBlank() } ?: return null
        uploadedRefIdsByAttachment[attachment.id] = refId
        transientSessionAttachments[attachment.id]?.let { existing ->
            transientSessionAttachments[attachment.id] = existing.copy(serverRefId = refId)
        }
        _uiState.update { state ->
            state.copy(
                uploadedRefIdsByAttachmentId = uploadedRefIdsByAttachment.toMap(),
                attachments = state.attachments.map { att ->
                    if (att.id == attachment.id) att.copy(serverRefId = refId) else att
                }
            )
        }
        return refId
    }

    fun executeCollamProposal(
        anchorMessageId: String,
        proposal: CollamProposal,
        count: Int = 1
    ) {
        val manager = collamExecutionManager ?: return
        ronovaServerStore?.saveMessageCollamProposal(anchorMessageId, proposal)
        manager.executeProposal(
            conversationId = conversationId,
            anchorMessageId = anchorMessageId,
            proposal = proposal,
            count = count,
            serverStore = ronovaServerStore
        )
    }

    fun retryCollamJob(
        anchorMessageId: String,
        proposal: CollamProposal,
        count: Int = 1
    ) {
        val manager = collamExecutionManager ?: return
        ronovaServerStore?.saveMessageCollamProposal(anchorMessageId, proposal)
        manager.retryOrExecuteProposal(
            conversationId = conversationId,
            anchorMessageId = anchorMessageId,
            proposal = proposal,
            count = count,
            serverStore = ronovaServerStore
        )
    }

    fun cancelCollamJob(anchorMessageId: String) {
        collamExecutionManager?.cancelJob(
            anchorMessageId = anchorMessageId,
            serverStore = ronovaServerStore
        )
    }

    fun executeMozartProposal(
        anchorMessageId: String,
        proposal: MozartProposal
    ) {
        val manager = mozartExecutionManager ?: return
        ronovaServerStore?.saveMessageMozartProposal(anchorMessageId, proposal)
        manager.executeProposal(
            conversationId = conversationId,
            anchorMessageId = anchorMessageId,
            proposal = proposal,
            serverStore = ronovaServerStore,
            checkActiveFirst = false
        )
    }

    fun retryMozartJob(
        anchorMessageId: String,
        proposal: MozartProposal
    ) {
        val manager = mozartExecutionManager ?: return
        ronovaServerStore?.saveMessageMozartProposal(anchorMessageId, proposal)
        manager.executeProposal(
            conversationId = conversationId,
            anchorMessageId = anchorMessageId,
            proposal = proposal,
            serverStore = ronovaServerStore,
            checkActiveFirst = true
        )
    }

    fun cancelMozartJob(anchorMessageId: String) {
        mozartExecutionManager?.cancelJob(
            anchorMessageId = anchorMessageId,
            serverStore = ronovaServerStore
        )
    }

    fun clearMozartSafetyEvent(anchorMessageId: String) {
        mozartExecutionManager?.clearJobSafetyEvent(anchorMessageId)
    }

    fun sendMozartQuickTweak(
        tweakInstruction: String,
        proposal: MozartProposal
    ) {
        val clean = tweakInstruction.trim()
        if (clean.isEmpty()) return
        val state = _uiState.value
        if (state.isGenerating) return
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        viewModelScope.launch {
            val userMsg = conversationRepository.createUserMessageWithAttachments(
                conversationId = conversationId,
                content = clean,
                explicitAttachmentIds = emptyList(),
                promoteDraftAttachments = false,
                generationStatus = MessageGenerationStatus.GENERATING,
                metadataOnlyAttachments = emptyList()
            )
            val initialQv = userMsg.effectiveQuestionVersions.last()
            executeStreamForUserMessage(
                userMessage = userMsg,
                questionVersion = initialQv,
                profile = profile
            )
        }
    }

    fun togglePlayPauseMozartTrack(track: MozartTrackItem) {
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        mozartAudioController?.togglePlayPause(
            track = track,
            serverBaseUrl = serverState.serverBaseUrl,
            username = serverState.username,
            pin = serverState.pin
        )
    }

    fun seekMozartTrack(trackId: String, fraction: Float) {
        mozartAudioController?.seekToFraction(trackId, fraction)
    }

    suspend fun downloadMozartAudioBytes(track: MozartTrackItem): Result<ByteArray> {
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        val url = MozartUrlHelper.resolveAudioUrl(serverState.serverBaseUrl, track)
        return mozartClient.downloadAudioBytes(
            audioUrl = url,
            username = serverState.username,
            pin = serverState.pin
        )
    }

    fun onAppResumed() {
        collamExecutionManager?.reattachActiveJobsIfNeeded(ronovaServerStore)
        mozartExecutionManager?.reattachActiveJobsIfNeeded(ronovaServerStore)
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        if (serverState.serverBaseUrl.isNotBlank() && !serverState.isConnected) {
            scheduleSilentAutoReconnect("app_resumed_offline", verifyImmediatelyFirst = true)
        } else {
            syncSafetyStatusNonBlocking()
            refreshVisionStatus()
            refreshToolsCatalog()
        }
    }

    fun syncSafetyStatusNonBlocking() {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        viewModelScope.launch {
            ronovaServerClient.fetchSafetyStatus(
                baseUrl = serverState.serverBaseUrl,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { status ->
                store.saveSafetyStatus(status)
            }
        }
    }

    fun clearSafetyEvent() {
        generationManager.clearSafetyEvent(conversationId)
        _uiState.update {
            it.copy(activeSafetyEvent = null, safetyUnlockError = null)
        }
    }

    fun clearSafetyUnlockError() {
        _uiState.update { it.copy(safetyUnlockError = null) }
    }

    fun clearCollamSafetyEvent(anchorMessageId: String) {
        collamExecutionManager?.clearJobSafetyEvent(anchorMessageId)
    }

    fun unlockSafetyModeWithPin(
        targetMode: SafetyMode = SafetyMode.NSFW,
        safetyPin: String,
        onUnlocked: () -> Unit = {}
    ) {
        val store = ronovaServerStore
        val serverState = store?.state?.value ?: _uiState.value.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            _uiState.update {
                it.copy(safetyUnlockError = "Ronova Server is not connected.")
            }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSafetyUnlocking = true, safetyUnlockError = null) }
            ronovaServerClient.setSafetyMode(
                baseUrl = serverState.serverBaseUrl,
                mode = targetMode,
                safetyPin = safetyPin,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { updatedStatus ->
                store?.saveSafetyStatus(updatedStatus)
                generationManager.clearSafetyEvent(conversationId)
                _uiState.update {
                    it.copy(
                        isSafetyUnlocking = false,
                        safetyUnlockError = null,
                        activeSafetyEvent = null
                    )
                }
                onUnlocked()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSafetyUnlocking = false,
                        safetyUnlockError = err.localizedMessage ?: "Incorrect Safety PIN."
                    )
                }
            }
        }
    }

    suspend fun unlockAdultModeDirect(safetyPin: String): Result<Unit> {
        val store = ronovaServerStore
        val serverState = store?.state?.value ?: _uiState.value.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            return Result.failure(IllegalStateException("Ronova Server is not connected."))
        }
        return ronovaServerClient.setSafetyMode(
            baseUrl = serverState.serverBaseUrl,
            mode = SafetyMode.NSFW,
            safetyPin = safetyPin,
            username = serverState.username,
            pin = serverState.pin
        ).map { status ->
            store?.saveSafetyStatus(status)
        }
    }

    fun sendCollamQuickTweak(
        tweakInstruction: String,
        proposal: CollamProposal
    ) {
        val clean = tweakInstruction.trim()
        if (clean.isEmpty()) return
        val state = _uiState.value
        if (state.isGenerating) return
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        viewModelScope.launch {
            val userMsg = conversationRepository.createUserMessageWithAttachments(
                conversationId = conversationId,
                content = clean,
                explicitAttachmentIds = emptyList(),
                promoteDraftAttachments = false,
                generationStatus = MessageGenerationStatus.GENERATING,
                metadataOnlyAttachments = emptyList()
            )
            val initialQv = userMsg.effectiveQuestionVersions.last()
            val refIds = listOfNotNull(proposal.refImageId?.takeIf { it.isNotBlank() })
            executeStreamForUserMessage(
                userMessage = userMsg,
                questionVersion = initialQv,
                profile = profile,
                extraRefIds = refIds
            )
        }
    }

    fun sendCollamEditRequest(
        sourceImage: StudioImageItem,
        instruction: String,
        strength: Float,
        explicitRefId: String? = null,
        markedImageBytes: ByteArray? = null
    ) {
        val cleanInstruction = instruction.trim()
        if (cleanInstruction.isEmpty()) return
        val state = _uiState.value
        if (state.isGenerating) return
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        val serverState = ronovaServerStore?.state?.value ?: state.ronovaServerState
        val baseUrl = serverState.serverBaseUrl

        viewModelScope.launch {
            val imageBytes = markedImageBytes ?: run {
                val url = CollamUrlHelper.resolveStudioImageUrl(baseUrl, sourceImage)
                collamClient.downloadImageBytes(
                    imageUrl = url,
                    username = serverState.username,
                    pin = serverState.pin
                ).getOrNull()
            }

            val isPrivateWs = resolveIsPrivateWorkspace()
            val resolvedRefId = explicitRefId?.takeIf { it.isNotBlank() } ?: run {
                if (!isPrivateWs && imageBytes != null && serverState.isConnected && baseUrl.isNotBlank()) {
                    collamClient.uploadImage(
                        baseUrl = baseUrl,
                        bytes = imageBytes,
                        fileName = "edit_${sourceImage.id}.png",
                        mimeType = "image/png",
                        username = serverState.username,
                        pin = serverState.pin
                    ).getOrNull()?.refId
                } else if (isPrivateWs) {
                    null
                } else {
                    sourceImage.refImageId
                }
            }

            val composerAttachments = if (imageBytes != null) {
                val b64 = Base64.encodeToString(imageBytes, Base64.NO_WRAP)
                val att = Attachment(
                    name = if (markedImageBytes != null) "markup_${sourceImage.id}.png" else "ref_${sourceImage.id}.png",
                    mimeType = "image/png",
                    sizeBytes = imageBytes.size.toLong(),
                    base64Data = b64,
                    isImage = true,
                    serverRefId = resolvedRefId
                )
                transientSessionAttachments[att.id] = att
                if (!resolvedRefId.isNullOrBlank()) {
                    uploadedRefIdsByAttachment[att.id] = resolvedRefId
                }
                listOf(att)
            } else {
                emptyList()
            }

            val clampedStrength = strength.coerceIn(0.20f, 0.95f)
            val promptText = buildString {
                append(cleanInstruction)
                append(" (I2I edit, strength: ")
                append(String.format(Locale.US, "%.2f", clampedStrength))
                if (!resolvedRefId.isNullOrBlank()) {
                    append(", ref_id: ")
                    append(resolvedRefId)
                }
                append(")")
            }

            val (explicitIds, promoteDrafts, metadataOnlyDocs) = prepareComposerAttachmentsForCommit(composerAttachments)
            val userMsg = conversationRepository.createUserMessageWithAttachments(
                conversationId = conversationId,
                content = promptText,
                explicitAttachmentIds = explicitIds,
                promoteDraftAttachments = promoteDrafts,
                generationStatus = MessageGenerationStatus.GENERATING,
                metadataOnlyAttachments = metadataOnlyDocs
            )
            persistedDraftImageIds.clear()
            val initialQv = userMsg.effectiveQuestionVersions.last()
            executeStreamForUserMessage(
                userMessage = userMsg,
                questionVersion = initialQv,
                profile = profile,
                extraRefIds = listOfNotNull(resolvedRefId)
            )
        }
    }

    fun sendCollamCompareWithOriginal(resultImage: StudioImageItem) {
        val state = _uiState.value
        if (state.isGenerating) return
        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        val serverState = ronovaServerStore?.state?.value ?: state.ronovaServerState
        val baseUrl = serverState.serverBaseUrl

        viewModelScope.launch {
            val origUrl = CollamUrlHelper.resolveSourceRefUrl(baseUrl, resultImage)
            val resultUrl = CollamUrlHelper.resolveStudioImageUrl(baseUrl, resultImage)

            val origBytes = origUrl?.let { url ->
                collamClient.downloadImageBytes(url, serverState.username, serverState.pin).getOrNull()
            }
            val resultBytes = collamClient.downloadImageBytes(resultUrl, serverState.username, serverState.pin).getOrNull()

            val compareAttachments = buildList {
                if (origBytes != null) {
                    val att = Attachment(
                        name = "original_${resultImage.refImageId ?: resultImage.sourceImageId ?: "ref"}.png",
                        mimeType = "image/png",
                        sizeBytes = origBytes.size.toLong(),
                        base64Data = Base64.encodeToString(origBytes, Base64.NO_WRAP),
                        isImage = true,
                        serverRefId = resultImage.refImageId
                    )
                    transientSessionAttachments[att.id] = att
                    resultImage.refImageId?.let { uploadedRefIdsByAttachment[att.id] = it }
                    add(att)
                }
                if (resultBytes != null) {
                    val att = Attachment(
                        name = "result_${resultImage.id}.png",
                        mimeType = "image/png",
                        sizeBytes = resultBytes.size.toLong(),
                        base64Data = Base64.encodeToString(resultBytes, Base64.NO_WRAP),
                        isImage = true
                    )
                    transientSessionAttachments[att.id] = att
                    add(att)
                }
            }

            if (compareAttachments.isEmpty()) {
                _uiState.update {
                    it.copy(errorMessage = "Unable to load both images for comparison.")
                }
                return@launch
            }

            val (explicitIds, promoteDrafts, metadataOnlyDocs) = prepareComposerAttachmentsForCommit(compareAttachments)
            val userMsg = conversationRepository.createUserMessageWithAttachments(
                conversationId = conversationId,
                content = "Compare the new I2I result against the original image and summarize key differences and edit accuracy.",
                explicitAttachmentIds = explicitIds,
                promoteDraftAttachments = promoteDrafts,
                generationStatus = MessageGenerationStatus.GENERATING,
                metadataOnlyAttachments = metadataOnlyDocs
            )
            persistedDraftImageIds.clear()
            val initialQv = userMsg.effectiveQuestionVersions.last()
            executeStreamForUserMessage(
                userMessage = userMsg,
                questionVersion = initialQv,
                profile = profile,
                extraRefIds = listOfNotNull(resultImage.refImageId)
            )
        }
    }

    suspend fun uploadMarkupImage(
        bytes: ByteArray,
        fileName: String = "markup_${System.currentTimeMillis()}.png"
    ): Result<CollamUploadResult> {
        if (resolveIsPrivateWorkspace()) {
            return Result.failure(IllegalStateException("Cloud uploads are disabled in Private Vault."))
        }
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            return Result.failure(IllegalStateException("Ronova Server is not connected."))
        }
        return collamClient.uploadImage(
            baseUrl = serverState.serverBaseUrl,
            bytes = bytes,
            fileName = fileName,
            mimeType = "image/png",
            username = serverState.username,
            pin = serverState.pin
        )
    }

    suspend fun downloadStudioImageBytes(image: StudioImageItem): Result<ByteArray> {
        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        val url = CollamUrlHelper.resolveStudioImageUrl(serverState.serverBaseUrl, image)
        return collamClient.downloadImageBytes(
            imageUrl = url,
            username = serverState.username,
            pin = serverState.pin
        )
    }

    suspend fun deleteStudioImageFromChat(imageId: String): Result<Unit> {
        val manager = collamExecutionManager
            ?: return Result.failure(IllegalStateException("Studio manager unavailable."))
        return manager.deleteStudioImage(imageId, ronovaServerStore)
    }

    fun startViewerUpscale(
        sourceImage: StudioImageItem,
        scale: String = "4x AnimeSharp",
        targetSize: Int? = null,
        onCompleted: (StudioImageItem) -> Unit = {}
    ) {
        collamExecutionManager?.startViewerUpscale(
            sourceImage = sourceImage,
            scale = scale,
            targetSize = targetSize,
            conversationId = conversationId,
            serverStore = ronovaServerStore,
            onCompleted = onCompleted
        )
    }

    fun consumePendingStudioEditIfAny() {
        val pending = collamExecutionManager?.consumePendingChatEdit() ?: return
        if (pending.comparisonResultImage != null) {
            sendCollamCompareWithOriginal(pending.comparisonResultImage)
        } else {
            sendCollamEditRequest(
                sourceImage = pending.sourceImage,
                instruction = pending.instruction,
                strength = pending.strength,
                explicitRefId = pending.refImageId,
                markedImageBytes = pending.markedImageBytes
            )
        }
    }

    private var ttsFetchJob: Job? = null
    private var sttTranscribeJob: Job? = null

    fun toggleSpeakMessage(messageId: String, rawText: String) {
        val cleanText = rawText.trim()
        if (cleanText.isEmpty()) return
        val key = "msg:$messageId"
        val currentPlayback = _uiState.value.ttsPlaybackState
        if (currentPlayback.activeKey == key && (currentPlayback.isLoading || currentPlayback.isPlaying)) {
            ttsFetchJob?.cancel()
            ttsPlaybackController?.stop()
            return
        }

        val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Connect to Ronova Server to synthesize speech.") }
            return
        }

        ttsFetchJob?.cancel()
        ttsPlaybackController?.setLoading(key)
        val activeVoice = serverState.activeVoiceId.ifBlank {
            serverState.selection.tts.takeIf { !it.equals("Auto", ignoreCase = true) }.orEmpty()
        }.ifBlank { "auto" }

        ttsFetchJob = viewModelScope.launch {
            audioApiClient.synthesizeTts(
                baseUrl = serverState.serverBaseUrl,
                text = cleanText,
                voiceId = activeVoice,
                speed = serverState.ttsSpeed,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { bytes ->
                ttsPlaybackController?.playAudioBytes(key, bytes)
            }.onFailure { err ->
                val msg = err.localizedMessage ?: "Unable to synthesize speech."
                ttsPlaybackController?.setError(key, msg)
                _uiState.update { it.copy(errorMessage = msg) }
            }
        }
    }

    fun startSttRecording() {
        ttsFetchJob?.cancel()
        ttsPlaybackController?.stop()
        _uiState.update { it.copy(errorMessage = null) }
        sttRecorderController?.startRecording(maxDurationSeconds = 60f)
    }

    fun stopAndTranscribeStt() {
        val recorder = sttRecorderController ?: return
        sttTranscribeJob?.cancel()
        sttTranscribeJob = viewModelScope.launch {
            val wavBytes = recorder.stopRecording()
            if (wavBytes == null || wavBytes.isEmpty()) {
                return@launch
            }
            val serverState = ronovaServerStore?.state?.value ?: _uiState.value.ronovaServerState
            if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
                _uiState.update { it.copy(errorMessage = "Connect to Ronova Server for voice transcription.") }
                return@launch
            }
            _uiState.update { it.copy(isSttTranscribing = true, errorMessage = null) }
            audioApiClient.transcribeStt(
                baseUrl = serverState.serverBaseUrl,
                audioBytes = wavBytes,
                sttModel = serverState.activeSttModel.takeIf { it.isNotBlank() },
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { transcript ->
                val trimmed = transcript.trim()
                _uiState.update { state ->
                    val mergedInput = if (state.inputText.isBlank()) {
                        trimmed
                    } else if (state.inputText.endsWith(" ") || state.inputText.endsWith("\n")) {
                        state.inputText + trimmed
                    } else {
                        state.inputText + " " + trimmed
                    }
                    state.copy(
                        inputText = mergedInput,
                        isSttTranscribing = false
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isSttTranscribing = false,
                        errorMessage = err.localizedMessage ?: "Unable to transcribe speech."
                    )
                }
            }
        }
    }

    fun cancelSttRecording() {
        sttTranscribeJob?.cancel()
        sttRecorderController?.cancelRecording()
        _uiState.update { it.copy(isSttRecording = false, isSttTranscribing = false) }
    }

    override fun onCleared() {
        super.onCleared()
        isScreenActive = false
        autoDispatchJob?.cancel()
        autoDispatchJob = null
        autoReconnectJob?.cancel()
        ttsFetchJob?.cancel()
        sttTranscribeJob?.cancel()
        ttsPlaybackController?.stop()
        sttRecorderController?.cancelRecording()
    }
}
