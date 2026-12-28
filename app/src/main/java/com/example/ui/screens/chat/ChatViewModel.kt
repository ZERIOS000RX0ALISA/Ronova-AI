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
import com.example.domain.collam.CollamClient
import com.example.domain.collam.CollamExecutionManager
import com.example.domain.collam.CollamJobState
import com.example.domain.collam.CollamProposal
import com.example.domain.collam.CollamUploadResult
import com.example.domain.collam.CollamUrlHelper
import com.example.domain.collam.StudioImageItem
import com.example.domain.export.ConversationExporter
import com.example.domain.export.ExportFormat
import com.example.domain.export.ExportTraceData
import com.example.domain.export.ExportedConversationFile
import com.example.domain.generation.RonovaGenerationManager
import com.example.domain.mozart.MozartAudioController
import com.example.domain.mozart.MozartClient
import com.example.domain.mozart.MozartExecutionManager
import com.example.domain.mozart.MozartJobState
import com.example.domain.mozart.MozartPlaybackState
import com.example.domain.mozart.MozartProposal
import com.example.domain.mozart.MozartTrackItem
import com.example.domain.mozart.MozartUrlHelper
import com.example.domain.ronova.MessagePerformanceMetrics
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaToolEvent
import com.example.domain.safety.SafetyEvent
import com.example.domain.safety.SafetyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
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

data class ChatUiState(
    val conversation: Conversation? = null,
    val currentProfile: EndpointProfile? = null,
    val allProfiles: List<EndpointProfile> = emptyList(),
    val messages: List<Message> = emptyList(),
    val inputText: String = "",
    val attachments: List<Attachment> = emptyList(),
    val editingMessageId: String? = null,
    val generatingForUserMessageId: String? = null,
    val canRetryLastMessage: Boolean = false,
    val isGenerating: Boolean = false,
    val isWaitingForFirstToken: Boolean = false,
    val isReasoningEnabled: Boolean = true,
    val selectedReasoningMode: ReasoningMode = ReasoningMode.AUTO,
    val effectiveReasoningMode: ReasoningMode = ReasoningMode.HIGH,
    val isReasoningActive: Boolean = false,
    val streamingReasoningContent: String = "",
    val streamingAnswerContent: String = "",
    val streamingThoughtDurationSeconds: Int? = null,
    val activeCategory: String = ProfileCategory.ASTRA,
    val errorMessage: String? = null,
    val pasteNotice: String? = null,
    val isModelPickerOpen: Boolean = false,
    val isAttachmentMenuOpen: Boolean = false,
    val ronovaServerState: RonovaServerState = RonovaServerState(),
    val isRonovaServerActive: Boolean = false,
    val connectionHealth: ConnectionHealthStatus = ConnectionHealthStatus.DISCONNECTED,
    val liveStatusMessage: String? = null,
    val activeToolEvent: RonovaToolEvent? = null,
    val streamingToolEventHistory: List<RonovaToolEvent> = emptyList(),
    val messageToolEvents: Map<String, List<RonovaToolEvent>> = emptyMap(),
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
    val safetyUnlockError: String? = null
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
    private val mozartAudioController: MozartAudioController? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var hasManualReasoningOverride: Boolean = false
    private var initialTierReasoningApplied: Boolean = false
    private var selectedRonovaModelOverride: String? = null
    private var waitingFirstTokenStartedAtMs: Long? = null
    private var lastResponseLatencyMs: Long? = null

    companion object {
        private const val HIGH_LATENCY_THRESHOLD_MS = 4_000L

        fun defaultReasoningForCategory(category: String): Boolean {
            return !category.equals(ProfileCategory.FLASH, ignoreCase = true)
        }
    }

    private fun computeConnectionHealth(
        currentProfile: EndpointProfile?,
        isRonovaServerActive: Boolean,
        ronovaServerState: RonovaServerState,
        isWaitingForFirstToken: Boolean,
        errorMessage: String?
    ): ConnectionHealthStatus {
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
        observeGenerationState()
        observePersistedToolEvents()
        observeCollamState()
        observeMozartState()
        observeRonovaServerState()
        loadConversationAndProfiles()
        observeMessages()
    }

    private fun mergeToolEventsMap(
        storeEvents: Map<String, List<RonovaToolEvent>>,
        managerEvents: Map<String, List<RonovaToolEvent>>
    ): Map<String, List<RonovaToolEvent>> {
        if (storeEvents.isEmpty()) return managerEvents
        if (managerEvents.isEmpty()) return storeEvents
        return storeEvents + managerEvents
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
                        }.toMap()
                    )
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
                _uiState.update { state ->
                    state.copy(mozartJobsByMessageId = jobsMap)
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
                        liveStatusMessage = if (isForThisConv) genState.liveStatusMessage else null,
                        activeToolEvent = if (isForThisConv) genState.activeToolEvent else null,
                        streamingToolEventHistory = if (isForThisConv) genState.toolEventHistory else emptyList(),
                        streamingCollamProposal = if (isForThisConv) genState.streamingCollamProposal else null,
                        streamingMozartProposal = if (isForThisConv) genState.streamingMozartProposal else null,
                        canRetryLastMessage = if (isForThisConv) false else canRetryFromMessages,
                        errorMessage = nextError,
                        activeSafetyEvent = convSafetyEvent,
                        connectionHealth = computeConnectionHealth(
                            currentProfile = state.currentProfile,
                            isRonovaServerActive = state.isRonovaServerActive,
                            ronovaServerState = state.ronovaServerState,
                            isWaitingForFirstToken = isWaiting,
                            errorMessage = nextError
                        )
                    )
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
                    val nextSelectedMode = if (!hasManualReasoningOverride) {
                        serverState.defaultReasoningMode
                    } else {
                        state.selectedReasoningMode
                    }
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
                        connectionHealth = computeConnectionHealth(
                            currentProfile = refreshedProfile,
                            isRonovaServerActive = isRonova,
                            ronovaServerState = serverState,
                            isWaitingForFirstToken = state.isWaitingForFirstToken,
                            errorMessage = state.errorMessage
                        )
                    )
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
            val wsName = conv?.workspaceId?.let { wsId ->
                workspaceRepository?.getWorkspace(wsId)?.name
            } ?: _uiState.value.workspaceName
            val initialMem = ronovaServerStore?.memorySettingsForChat(conversationId)
            _uiState.update {
                it.copy(
                    conversation = conv,
                    workspaceName = wsName,
                    excludeFromMemory = initialMem?.excludeFromMemory ?: it.excludeFromMemory,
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

            // Observe all saved profiles
            endpointRepository.allProfiles.collect { profiles ->
                _uiState.update { state ->
                    val rawProfile = profiles.firstOrNull { it.id == state.conversation?.endpointProfileId }
                        ?: profiles.firstOrNull()
                    val isRonova = ronovaServerStore?.isRonovaServerProfile(rawProfile) == true
                    val targetCategory = if (isRonova && state.isRonovaServerActive) {
                        state.activeCategory
                    } else {
                        rawProfile?.category ?: ProfileCategory.ASTRA
                    }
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
                    val nextSelectedMode = if (!hasManualReasoningOverride && !initialTierReasoningApplied && rawProfile != null) {
                        initialTierReasoningApplied = true
                        state.ronovaServerState.defaultReasoningMode
                    } else {
                        state.selectedReasoningMode
                    }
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
        val lineCount = text.lines().size

        // Auto-Paste-to-File threshold (only when not editing an existing message text in-place):
        // When user pastes a block exceeding 15 lines or > 800 characters,
        // automatically convert to a file attachment to keep the chat input clean.
        if (_uiState.value.editingMessageId == null && (lineCount > 15 || addedLength > 800) && text.trim().isNotEmpty()) {
            val detectedFileName = when {
                text.contains("fun ") || text.contains("class ") || text.contains("val ") -> "snippet.kt"
                text.contains("def ") || text.contains("import ") && text.contains(":\n") -> "snippet.py"
                text.startsWith("{") || text.startsWith("[") -> "data.json"
                else -> "pasted_text.txt"
            }
            val attachment = Attachment(
                name = detectedFileName,
                mimeType = "text/plain",
                sizeBytes = text.toByteArray().size.toLong(),
                extractedText = text,
                lineCount = lineCount,
                isImage = false
            )
            transientSessionAttachments[attachment.id] = attachment
            _uiState.update {
                it.copy(
                    inputText = "",
                    attachments = it.attachments + attachment,
                    pasteNotice = "Converted large pasted text ($lineCount lines) to $detectedFileName"
                )
            }
            return
        }

        _uiState.update { it.copy(inputText = text) }
    }

    fun addAttachment(attachment: Attachment) {
        if (!attachment.base64Data.isNullOrEmpty() || !attachment.extractedText.isNullOrEmpty() || !attachment.uriString.isNullOrEmpty()) {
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
                    val isBinaryDocOrImage = openKind == AttachmentOpenKind.EXTERNAL_DOCUMENT || openKind == AttachmentOpenKind.IMAGE
                    val textContent = if (!isBinaryDocOrImage) {
                        try {
                            String(bytes, Charsets.UTF_8)
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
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
            if (!isRonova) {
                hasManualReasoningOverride = false
            }
            val nextSelected = if (!isRonova) state.ronovaServerState.defaultReasoningMode else state.selectedReasoningMode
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
    }

    fun switchCategory(category: String) {
        viewModelScope.launch {
            val state = _uiState.value
            val store = ronovaServerStore
            val ronovaState = state.ronovaServerState
            hasManualReasoningOverride = false
            selectedRonovaModelOverride = null
            val nextSelected = ronovaState.defaultReasoningMode
            val nextEffective = ReasoningMode.resolveEffectiveForTier(nextSelected, category)

            if (state.isRonovaServerActive && state.currentProfile != null) {
                val resolvedModel = RonovaServerClient.resolveModelForCategory(
                    category = category,
                    selection = ronovaState.selection,
                    catalog = ronovaState.catalog
                )
                val resolvedBaseUrl = if (ronovaState.serverBaseUrl.isNotBlank()) {
                    RonovaServerClient.buildOpenAiBaseUrl(ronovaState.serverBaseUrl)
                } else {
                    state.currentProfile.baseUrl
                }
                _uiState.update {
                    it.copy(
                        activeCategory = category,
                        selectedReasoningMode = nextSelected,
                        effectiveReasoningMode = nextEffective,
                        isReasoningEnabled = nextEffective.enableThinking,
                        currentProfile = state.currentProfile.copy(
                            category = category,
                            baseUrl = resolvedBaseUrl,
                            selectedModel = resolvedModel
                        ),
                        isModelPickerOpen = false
                    )
                }
                return@launch
            }

            val activeId = endpointRepository.getActiveProfileForCategory(category)
            val profile = state.allProfiles.firstOrNull { it.id == activeId }
                ?: state.allProfiles.firstOrNull { it.category == category }
                ?: if (ronovaState.isConnected && store != null) {
                    state.allProfiles.firstOrNull { store.isRonovaServerProfile(it) }
                } else null

            if (profile != null) {
                if (store?.isRonovaServerProfile(profile) == true) {
                    conversationRepository.updateProfile(conversationId, profile.id)
                    val resolvedModel = RonovaServerClient.resolveModelForCategory(
                        category = category,
                        selection = ronovaState.selection,
                        catalog = ronovaState.catalog
                    )
                    val resolvedBaseUrl = if (ronovaState.serverBaseUrl.isNotBlank()) {
                        RonovaServerClient.buildOpenAiBaseUrl(ronovaState.serverBaseUrl)
                    } else {
                        profile.baseUrl
                    }
                    _uiState.update {
                        it.copy(
                            activeCategory = category,
                            selectedReasoningMode = nextSelected,
                            effectiveReasoningMode = nextEffective,
                            isReasoningEnabled = nextEffective.enableThinking,
                            currentProfile = profile.copy(
                                category = category,
                                baseUrl = resolvedBaseUrl,
                                selectedModel = resolvedModel
                            ),
                            isRonovaServerActive = true,
                            isModelPickerOpen = false
                        )
                    }
                } else {
                    selectProfile(profile)
                }
            } else {
                _uiState.update {
                    it.copy(
                        activeCategory = category,
                        selectedReasoningMode = nextSelected,
                        effectiveReasoningMode = nextEffective,
                        isReasoningEnabled = nextEffective.enableThinking,
                        isModelPickerOpen = false
                    )
                }
            }
        }
    }

    fun setWorkspaceName(name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty() && _uiState.value.workspaceName != clean) {
            _uiState.update { it.copy(workspaceName = clean) }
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
        if ((prompt.isEmpty() && currentAttachments.isEmpty()) || state.isGenerating) return

        val profile = state.currentProfile
        if (profile == null) {
            _uiState.update { it.copy(errorMessage = "No model endpoint configured. Please add or select a model first.") }
            return
        }
        generationManager.clearSafetyEvent(conversationId)

        val finalPrompt = if (prompt.isEmpty() && currentAttachments.isNotEmpty()) {
            "Please analyze the attached ${if (currentAttachments.size == 1) "file" else "files"}."
        } else {
            prompt
        }

        val editingId = state.editingMessageId

        viewModelScope.launch {
            if (editingId != null) {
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
            } else {
                // Submitting a brand-new user message via atomic ConversationRepository API
                _uiState.update {
                    it.copy(
                        inputText = "",
                        attachments = emptyList(),
                        pasteNotice = null,
                        errorMessage = null
                    )
                }

                val (explicitIds, promoteDrafts, metadataOnlyDocs) = prepareComposerAttachmentsForCommit(currentAttachments)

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
                            uriString = transient.uriString,
                            base64Data = transient.base64Data,
                            extractedText = transient.extractedText,
                            serverRefId = cachedRefId
                        )
                    }
                    else -> att.copy(serverRefId = cachedRefId)
                }
                if (shouldUploadToRonova && hydrated.isImage && hydrated.serverRefId.isNullOrBlank()) {
                    val uploadedRef = uploadAttachmentIfConnected(hydrated)
                    if (!uploadedRef.isNullOrBlank()) {
                        hydrated.copy(serverRefId = uploadedRef)
                    } else {
                        hydrated
                    }
                } else {
                    hydrated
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

            val hydratedActiveAttachments = hydrateAttachmentsForSend(
                attachments = questionVersion.attachments,
                shouldUploadToRonova = isRonovaTarget && ronovaState.isConnected
            )

            val activeConversation = uiSnapshot.conversation ?: conversationRepository.getConversation(conversationId)
            val convWorkspaceId = activeConversation?.workspaceId
            val wsMetadata = convWorkspaceId?.let { ronovaState.metadataForWorkspace(it) }
            val resolvedWorkspaceIdForServer = wsMetadata?.serverWorkspaceId?.takeIf { it.isNotBlank() }
                ?: convWorkspaceId?.takeIf { it.isNotBlank() && it != com.example.data.local.AppDatabase.DEFAULT_WORKSPACE_ID }
            val workspaceSystemPrompt = wsMetadata?.systemPrompt?.takeIf { it.isNotBlank() }
            val strictIsolation = wsMetadata?.strictMemoryIsolation ?: true

            val unifiedMsgs = RonovaContextWindowBuilder.buildOutgoingMessages(
                historyBeforeCurrent = priorHistory,
                currentUserPrompt = questionVersion.content,
                currentTurnAttachments = hydratedActiveAttachments,
                contextWindowTurns = ronovaState.contextWindowTurns,
                personaTraits = ronovaState.personaTraits,
                pinnedNote = memSettings.pinnedNote,
                workspaceSystemPrompt = workspaceSystemPrompt
            )

            val resolvedReasoning = ReasoningMode.resolveEffectiveForTier(
                uiSnapshot.selectedReasoningMode,
                uiSnapshot.activeCategory
            )
            val refIds = (hydratedActiveAttachments.mapNotNull { it.serverRefId?.takeIf { ref -> ref.isNotBlank() } } + extraRefIds)
                .distinct()

            val request = UnifiedChatRequest(
                messages = unifiedMsgs,
                model = effectiveProfile.selectedModel,
                temperature = ronovaState.generationTemperature.toDouble(),
                thinkingEnabled = resolvedReasoning.enableThinking,
                thinkingBudget = resolvedReasoning.budgetTokens ?: effectiveProfile.thinkingBudget ?: 2048,
                attachments = hydratedActiveAttachments,
                isRonovaServer = isRonovaTarget,
                reasoningMode = resolvedReasoning,
                ronovaChatId = if (isRonovaTarget) conversationId else null,
                ronovaChatTitle = if (isRonovaTarget) (activeConversation?.title ?: "Chat") else null,
                ronovaWorkspace = if (isRonovaTarget) uiSnapshot.workspaceName.ifBlank { "Default Workspace" } else null,
                ronovaWorkspaceId = if (isRonovaTarget) resolvedWorkspaceIdForServer else null,
                ronovaWorkspaceSystemPrompt = if (isRonovaTarget) workspaceSystemPrompt else null,
                ronovaStrictMemoryIsolation = if (isRonovaTarget) strictIsolation else null,
                ronovaMaxTurns = if (isRonovaTarget) ronovaState.contextWindowTurns else null,
                ronovaMiyoEnabled = if (isRonovaTarget) ronovaState.miyoEnabled else null,
                ronovaExcludeMemory = if (isRonovaTarget) memSettings.excludeFromMemory else null,
                ronovaPinnedNote = if (isRonovaTarget) memSettings.pinnedNote.takeIf { it.isNotBlank() } else null,
                ronovaCollamRefIds = if (isRonovaTarget) refIds else emptyList()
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
        val genState = generationManager.state.value
        if (genState.activeConversationId == conversationId || genState.activeConversationId == null) {
            generationManager.cancelGeneration()
        }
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

        return ConversationExporter.export(
            data = ExportTraceData(
                conversation = conversation,
                messages = messages,
                modelName = modelLabel,
                workspaceName = wsName,
                toolEventsByMessageId = combinedToolEvents
            ),
            format = format
        )
    }

    private suspend fun uploadAttachmentIfConnected(attachment: Attachment): String? {
        if (!attachment.isImage) return null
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
        syncSafetyStatusNonBlocking()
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

            val resolvedRefId = explicitRefId?.takeIf { it.isNotBlank() } ?: run {
                if (imageBytes != null && serverState.isConnected && baseUrl.isNotBlank()) {
                    collamClient.uploadImage(
                        baseUrl = baseUrl,
                        bytes = imageBytes,
                        fileName = "edit_${sourceImage.id}.png",
                        mimeType = "image/png",
                        username = serverState.username,
                        pin = serverState.pin
                    ).getOrNull()?.refId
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
}
