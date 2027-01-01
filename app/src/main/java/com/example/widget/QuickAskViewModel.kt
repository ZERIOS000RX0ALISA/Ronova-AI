package com.example.widget

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.EndpointProfile
import com.example.data.model.Message
import com.example.data.model.MessageGenerationStatus
import com.example.data.model.ProfileCapabilities
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.ReasoningMode
import com.example.data.model.UnifiedChatRequest
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.domain.adapter.ModelAdapter
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.audio.AudioApiClient
import com.example.domain.audio.VoiceRecorderController
import com.example.domain.ronova.RonovaContextWindowBuilder
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.ui.screens.chat.RonovaSessionModelState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

data class QuickAskTurn(
    val id: String = UUID.randomUUID().toString(),
    val role: String,
    val content: String = "",
    val reasoningContent: String? = null,
    val isStreaming: Boolean = false
)

data class QuickAskUiState(
    val inputText: String = "",
    val turns: List<QuickAskTurn> = emptyList(),
    val isStreaming: Boolean = false,
    val isWaitingForFirstToken: Boolean = false,
    val activeStatusLabel: String? = null,
    val errorMessage: String? = null,
    val modelDisplayName: String = "",
    val isServerConnected: Boolean = false,
    val isSttRecording: Boolean = false,
    val isSttTranscribing: Boolean = false,
    val sttElapsedSeconds: Float = 0f,
    val copiedTurnId: String? = null,
    val persistedConversationId: String? = null,
    val isContinuingToApp: Boolean = false
) {
    val hasConversation: Boolean get() = turns.isNotEmpty()
    val latestAssistantTurn: QuickAskTurn? get() = turns.lastOrNull { it.role == "assistant" }
}

class QuickAskViewModel(
    private val ronovaServerStore: RonovaServerStore,
    private val endpointRepository: EndpointRepository,
    private val conversationRepository: ConversationRepository,
    private val workspaceRepository: WorkspaceRepository,
    private val sessionModelState: RonovaSessionModelState = RonovaSessionModelState.shared,
    private val adapterFactory: ((EndpointProfile) -> ModelAdapter)? = null,
    private val audioApiClient: AudioApiClient = AudioApiClient(),
    private val sttRecorderController: VoiceRecorderController? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val _uiState = MutableStateFlow(QuickAskUiState())
    val uiState: StateFlow<QuickAskUiState> = _uiState.asStateFlow()

    private var activeAdapter: ModelAdapter? = null
    private var streamJob: Job? = null
    private var sttTranscribeJob: Job? = null
    private var persistedTurnCount: Int = 0
    private var lastPersistedUserMessageId: String? = null
    private var lastPersistedQuestionVersionId: String? = null
    private var resolvedProfileId: String = ""
    private var resolvedModelName: String = ""
    private var resolvedProviderType: String = ProviderType.OPENAI_COMPATIBLE

    init {
        viewModelScope.launch {
            ronovaServerStore.state.collect { serverState ->
                val session = sessionModelState.current
                val displayModel = resolveModelDisplayLabel(serverState, session)
                _uiState.update {
                    it.copy(
                        isServerConnected = serverState.isConnected && serverState.serverBaseUrl.isNotBlank(),
                        modelDisplayName = displayModel
                    )
                }
            }
        }
        sttRecorderController?.let { controller ->
            viewModelScope.launch {
                controller.state.collect { capture ->
                    _uiState.update { current ->
                        current.copy(
                            isSttRecording = capture.isRecording,
                            sttElapsedSeconds = capture.elapsedSeconds,
                            errorMessage = capture.errorMessage ?: current.errorMessage
                        )
                    }
                }
            }
        }
    }

    fun updateInputText(value: String) {
        _uiState.update { it.copy(inputText = value) }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun markCopied(turnId: String) {
        _uiState.update { it.copy(copiedTurnId = turnId) }
    }

    fun submitPrompt() {
        val rawPrompt = _uiState.value.inputText.trim()
        if (rawPrompt.isEmpty() || _uiState.value.isStreaming) return
        if (_uiState.value.isSttRecording) {
            cancelSttRecording()
        }

        val priorTurnsSnapshot = _uiState.value.turns.filter {
            it.content.isNotBlank() || it.role == "user"
        }
        val userTurn = QuickAskTurn(role = "user", content = rawPrompt)
        val assistantTurn = QuickAskTurn(role = "assistant", content = "", isStreaming = true)

        _uiState.update {
            it.copy(
                inputText = "",
                turns = it.turns + userTurn + assistantTurn,
                isStreaming = true,
                isWaitingForFirstToken = true,
                activeStatusLabel = null,
                errorMessage = null,
                copiedTurnId = null
            )
        }

        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            val profile = resolveActiveProfile()
            if (profile == null) {
                finalizeAssistantError(
                    assistantTurn.id,
                    "Connect to Ronova Server in the app first."
                )
                return@launch
            }

            resolvedProfileId = profile.id
            resolvedModelName = profile.selectedModel
            resolvedProviderType = profile.providerType

            val serverState = ronovaServerStore.state.value
            val isRonovaTarget = ronovaServerStore.isRonovaServerProfile(profile)
            val session = sessionModelState.current
            val effectiveReasoning = ReasoningMode.resolveEffectiveForTier(
                session.selectedReasoningMode,
                session.activeCategory
            )

            val historyMessages = priorTurnsSnapshot.map { turn ->
                Message(
                    id = turn.id,
                    conversationId = _uiState.value.persistedConversationId.orEmpty(),
                    role = turn.role,
                    content = turn.content,
                    reasoningContent = turn.reasoningContent
                )
            }
            val outgoingMessages = RonovaContextWindowBuilder.buildOutgoingMessages(
                historyBeforeCurrent = historyMessages,
                currentUserPrompt = rawPrompt,
                contextWindowTurns = serverState.contextWindowTurns,
                personaTraits = serverState.personaTraits
            )

            val request = UnifiedChatRequest(
                messages = outgoingMessages,
                model = profile.selectedModel,
                temperature = serverState.generationTemperature.toDouble(),
                thinkingEnabled = effectiveReasoning.enableThinking,
                thinkingBudget = effectiveReasoning.budgetTokens ?: profile.thinkingBudget ?: 2048,
                isRonovaServer = isRonovaTarget,
                reasoningMode = effectiveReasoning,
                ronovaMaxTurns = if (isRonovaTarget) serverState.contextWindowTurns else null,
                ronovaMiyoEnabled = if (isRonovaTarget) serverState.miyoEnabled else null,
                ronovaEnabledTools = if (isRonovaTarget) session.enabledTools.toList() else null,
                ronovaScope = "chat"
            )

            val adapter = adapterFactory?.invoke(profile)
                ?: ModelAdapterFactory.create(profile, ronovaServerStore)
            activeAdapter = adapter

            val contentBuffer = StringBuilder()
            val reasoningBuffer = StringBuilder()
            var streamFailed = false

            try {
                adapter.streamMessage(request)
                    .catch { err ->
                        if (err is CancellationException) throw err
                        streamFailed = true
                        val msg = err.localizedMessage?.takeIf { it.isNotBlank() }
                            ?: "Unable to reach Ronova Server."
                        finalizeAssistantError(assistantTurn.id, msg)
                    }
                    .collect { chunk ->
                        if (!chunk.statusMessage.isNullOrBlank()) {
                            _uiState.update { it.copy(activeStatusLabel = chunk.statusMessage) }
                        }
                        var changed = false
                        val reasoningDelta = chunk.reasoningContent
                        if (!reasoningDelta.isNullOrEmpty() && effectiveReasoning.enableThinking) {
                            reasoningBuffer.append(reasoningDelta)
                            changed = true
                        }
                        if (chunk.text.isNotEmpty()) {
                            contentBuffer.append(chunk.text)
                            changed = true
                        }
                        if (changed) {
                            val updatedContent = contentBuffer.toString()
                            val updatedReasoning = reasoningBuffer.toString().takeIf { it.isNotBlank() }
                            _uiState.update { state ->
                                state.copy(
                                    isWaitingForFirstToken = updatedContent.isEmpty() && updatedReasoning == null,
                                    activeStatusLabel = if (updatedContent.isNotEmpty()) null else state.activeStatusLabel,
                                    turns = state.turns.map { turn ->
                                        if (turn.id == assistantTurn.id) {
                                            turn.copy(
                                                content = updatedContent,
                                                reasoningContent = updatedReasoning
                                            )
                                        } else {
                                            turn
                                        }
                                    }
                                )
                            }
                        }
                    }
                if (!streamFailed) {
                    finishStreamingTurn(assistantTurn.id)
                }
            } catch (_: CancellationException) {
                finishStreamingTurn(assistantTurn.id)
            } catch (e: Exception) {
                val msg = e.localizedMessage?.takeIf { it.isNotBlank() }
                    ?: "Stream failed."
                finalizeAssistantError(assistantTurn.id, msg)
            } finally {
                if (activeAdapter === adapter) {
                    activeAdapter = null
                }
            }
        }
    }

    fun stopStreaming() {
        val adapter = activeAdapter
        activeAdapter = null
        adapter?.cancel()
        streamJob?.cancel()
        streamJob = null
        _uiState.update { state ->
            state.copy(
                isStreaming = false,
                isWaitingForFirstToken = false,
                activeStatusLabel = null,
                turns = state.turns.map { if (it.isStreaming) it.copy(isStreaming = false) else it }
            )
        }
    }

    fun startSttRecording() {
        if (_uiState.value.isStreaming || _uiState.value.isSttTranscribing) return
        _uiState.update { it.copy(errorMessage = null) }
        sttRecorderController?.startRecording(maxDurationSeconds = 60f)
    }

    fun stopAndTranscribeStt() {
        val recorder = sttRecorderController ?: return
        sttTranscribeJob?.cancel()
        sttTranscribeJob = viewModelScope.launch {
            val wavBytes = recorder.stopRecording()
            if (wavBytes == null || wavBytes.isEmpty()) return@launch
            val serverState = ronovaServerStore.state.value
            if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
                _uiState.update {
                    it.copy(errorMessage = "Connect to Ronova Server for voice transcription.")
                }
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
                    val merged = when {
                        trimmed.isEmpty() -> state.inputText
                        state.inputText.isBlank() -> trimmed
                        state.inputText.endsWith(" ") || state.inputText.endsWith("\n") ->
                            state.inputText + trimmed
                        else -> state.inputText + " " + trimmed
                    }
                    state.copy(inputText = merged, isSttTranscribing = false)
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
        sttTranscribeJob = null
        sttRecorderController?.cancelRecording()
        _uiState.update { it.copy(isSttRecording = false, isSttTranscribing = false) }
    }

    fun persistAndContinueInApp(onReady: (conversationId: String) -> Unit) {
        if (_uiState.value.isContinuingToApp) return
        if (_uiState.value.isSttRecording) {
            cancelSttRecording()
        }
        if (_uiState.value.isStreaming) {
            stopStreaming()
        }
        val snapshotTurns = _uiState.value.turns
        if (snapshotTurns.isEmpty()) return

        _uiState.update { it.copy(isContinuingToApp = true, errorMessage = null) }

        viewModelScope.launch {
            try {
                val convId = withContext(ioDispatcher) {
                    val existingId = _uiState.value.persistedConversationId
                    val targetConvId = if (!existingId.isNullOrBlank()) {
                        existingId
                    } else {
                        val defaultWs = workspaceRepository.ensureDefaultWorkspace()
                        val firstPrompt = snapshotTurns.firstOrNull { it.role == "user" }?.content.orEmpty()
                        val title = firstPrompt.take(30).trim().ifEmpty { "Quick Ask" }
                        val created = conversationRepository.createConversation(
                            workspaceId = defaultWs.id,
                            title = title,
                            profileId = resolvedProfileId
                        )
                        created.id
                    }

                    val pendingTurns = snapshotTurns.drop(persistedTurnCount)
                    var parentUserMsgId = lastPersistedUserMessageId
                    var parentQuestionVerId = lastPersistedQuestionVersionId

                    pendingTurns.forEach { turn ->
                        if (turn.role == "user") {
                            val savedUser = conversationRepository.createUserMessageWithAttachments(
                                conversationId = targetConvId,
                                content = turn.content,
                                promoteDraftAttachments = false,
                                generationStatus = MessageGenerationStatus.COMPLETED
                            )
                            parentUserMsgId = savedUser.id
                            parentQuestionVerId = savedUser.activeQuestionVersionId
                        } else if (turn.content.isNotBlank() || !turn.reasoningContent.isNullOrBlank()) {
                            conversationRepository.createAssistantMessage(
                                conversationId = targetConvId,
                                parentUserMessageId = parentUserMsgId,
                                content = turn.content,
                                reasoningContent = turn.reasoningContent,
                                questionVersionId = parentQuestionVerId,
                                providerType = resolvedProviderType,
                                modelName = resolvedModelName.takeIf { it.isNotBlank() },
                                generationStatus = MessageGenerationStatus.COMPLETED
                            )
                        }
                    }

                    persistedTurnCount = snapshotTurns.size
                    lastPersistedUserMessageId = parentUserMsgId
                    lastPersistedQuestionVersionId = parentQuestionVerId
                    targetConvId
                }

                _uiState.update {
                    it.copy(
                        persistedConversationId = convId,
                        isContinuingToApp = false
                    )
                }
                onReady(convId)
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isContinuingToApp = false,
                        errorMessage = e.localizedMessage ?: "Unable to save conversation."
                    )
                }
            }
        }
    }

    fun dismissAndCleanup() {
        stopStreaming()
        cancelSttRecording()
    }

    override fun onCleared() {
        dismissAndCleanup()
        super.onCleared()
    }

    private fun finishStreamingTurn(assistantTurnId: String) {
        _uiState.update { state ->
            state.copy(
                isStreaming = false,
                isWaitingForFirstToken = false,
                activeStatusLabel = null,
                turns = state.turns.mapNotNull { turn ->
                    if (turn.id != assistantTurnId) {
                        turn
                    } else if (turn.content.isBlank() && turn.reasoningContent.isNullOrBlank()) {
                        null
                    } else {
                        turn.copy(isStreaming = false)
                    }
                }
            )
        }
    }

    private fun finalizeAssistantError(assistantTurnId: String, errorMsg: String) {
        _uiState.update { state ->
            state.copy(
                isStreaming = false,
                isWaitingForFirstToken = false,
                activeStatusLabel = null,
                errorMessage = errorMsg,
                turns = state.turns.mapNotNull { turn ->
                    if (turn.id != assistantTurnId) {
                        turn
                    } else if (turn.content.isBlank()) {
                        null
                    } else {
                        turn.copy(isStreaming = false)
                    }
                }
            )
        }
    }

    private suspend fun resolveActiveProfile(): EndpointProfile? = withContext(ioDispatcher) {
        val serverState = ronovaServerStore.state.value
        val session = sessionModelState.current
        val allProfiles = runCatching { endpointRepository.allProfiles.first() }.getOrDefault(emptyList())
        val activeMap = runCatching { endpointRepository.activeCategoryProfiles.first() }.getOrDefault(emptyMap())

        if (serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
            val openAiBaseUrl = RonovaServerClient.buildOpenAiBaseUrl(serverState.serverBaseUrl)
            val resolvedModel = session.selectedRonovaModelOverride?.takeIf { it.isNotBlank() }
                ?: RonovaServerClient.resolveModelForCategory(
                    category = session.activeCategory,
                    selection = serverState.selection,
                    catalog = serverState.catalog
                )
            val existing = allProfiles.firstOrNull {
                it.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
            }
            return@withContext existing?.copy(
                baseUrl = openAiBaseUrl,
                selectedModel = resolvedModel.ifBlank { existing.selectedModel },
                category = session.activeCategory
            ) ?: EndpointProfile(
                id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
                name = "Ronova Server",
                category = session.activeCategory,
                providerType = ProviderType.OPENAI_COMPATIBLE,
                baseUrl = openAiBaseUrl,
                apiKey = null,
                selectedModel = resolvedModel.ifBlank { "default" },
                capabilities = ProfileCapabilities(
                    chat = true,
                    vision = true,
                    tools = true,
                    streaming = true,
                    thinking = true
                )
            )
        }

        val sessionProfile = session.selectedProfileId?.let { id ->
            allProfiles.firstOrNull { it.id == id }
        }
        if (sessionProfile != null && !ronovaServerStore.isRonovaServerProfile(sessionProfile)) {
            return@withContext sessionProfile
        }
        val activeCatProfile = activeMap[session.activeCategory]?.let { id ->
            allProfiles.firstOrNull { it.id == id }
        }
        if (activeCatProfile != null && !ronovaServerStore.isRonovaServerProfile(activeCatProfile)) {
            return@withContext activeCatProfile
        }
        allProfiles.firstOrNull { !ronovaServerStore.isRonovaServerProfile(it) }
    }

    private fun resolveModelDisplayLabel(
        serverState: RonovaServerState,
        session: RonovaSessionModelState.SessionSelection
    ): String {
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            return "Offline"
        }
        val modelName = session.selectedRonovaModelOverride?.takeIf { it.isNotBlank() }
            ?: RonovaServerClient.resolveModelForCategory(
                category = session.activeCategory,
                selection = serverState.selection,
                catalog = serverState.catalog
            ).takeIf { it.isNotBlank() }
        return modelName ?: when {
            session.activeCategory.equals(ProfileCategory.FLASH, ignoreCase = true) -> "Flash"
            session.activeCategory.equals(ProfileCategory.SYSTEM, ignoreCase = true) -> "System"
            else -> "Astra"
        }
    }
}
