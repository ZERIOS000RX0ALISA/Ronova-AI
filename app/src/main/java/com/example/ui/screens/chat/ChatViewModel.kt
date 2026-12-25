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
import com.example.data.model.StreamChunk
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.data.repository.AttachmentRepository
import com.example.data.repository.AttachmentRepositoryResult
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.storage.AttachmentImportRequest
import com.example.domain.adapter.ModelAdapter
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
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
import java.util.UUID
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager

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
    val isRonovaServerActive: Boolean = false
)

class ChatViewModel(
    private val conversationId: String,
    private val conversationRepository: ConversationRepository,
    private val endpointRepository: EndpointRepository,
    private val adapterFactory: (EndpointProfile) -> ModelAdapter = { ModelAdapterFactory.create(it) },
    private val attachmentRepository: AttachmentRepository? = null,
    private val ronovaServerStore: RonovaServerStore? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private var activeAdapter: ModelAdapter? = null
    private var streamJob: Job? = null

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

    init {
        observeRonovaServerState()
        loadConversationAndProfiles()
        observeMessages()
    }

    private fun observeRonovaServerState() {
        val store = ronovaServerStore ?: return
        viewModelScope.launch {
            store.state.collect { serverState ->
                _uiState.update { state ->
                    val current = state.currentProfile
                    val isRonova = current != null && store.isRonovaServerProfile(current)
                    val refreshedProfile = if (isRonova && serverState.serverBaseUrl.isNotBlank()) {
                        val resolvedModel = RonovaServerClient.resolveModelForCategory(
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
                    state.copy(
                        ronovaServerState = serverState,
                        currentProfile = refreshedProfile,
                        isRonovaServerActive = isRonova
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
        val resolvedModel = RonovaServerClient.resolveModelForCategory(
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
            // Recover any messages left stuck in GENERATING after an interrupted process/stream
            runCatching {
                conversationRepository.recoverInterruptedGeneratingMessages(
                    conversationId = conversationId,
                    targetStatus = MessageGenerationStatus.FAILED
                )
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
            _uiState.update { it.copy(conversation = conv) }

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
                            selectedModel = RonovaServerClient.resolveModelForCategory(
                                category = targetCategory,
                                selection = state.ronovaServerState.selection,
                                catalog = state.ronovaServerState.catalog
                            )
                        )
                    } else {
                        rawProfile
                    }
                    state.copy(
                        allProfiles = profiles,
                        currentProfile = resolvedProfile,
                        activeCategory = targetCategory,
                        isRonovaServerActive = isRonova
                    )
                }
            }
        }
    }

    private fun observeMessages() {
        viewModelScope.launch {
            conversationRepository.getMessages(conversationId).collect { msgs ->
                val latestUser = msgs.lastOrNull { it.role == "user" }
                val canRetry = latestUser != null && (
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

    fun toggleReasoningEnabled() {
        _uiState.update { it.copy(isReasoningEnabled = !it.isReasoningEnabled) }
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
            _uiState.update {
                it.copy(
                    currentProfile = effective,
                    activeCategory = nextCategory,
                    isRonovaServerActive = isRonova,
                    isModelPickerOpen = false
                )
            }
        }
    }

    fun switchCategory(category: String) {
        viewModelScope.launch {
            val state = _uiState.value
            val store = ronovaServerStore
            val ronovaState = state.ronovaServerState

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
            }
        }
    }

    fun updateTitle(newTitle: String) {
        viewModelScope.launch {
            conversationRepository.updateTitle(conversationId, newTitle)
            _uiState.update { state ->
                state.copy(conversation = state.conversation?.copy(title = newTitle))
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
                            persistedDraftImageIds.add(importRes.value.metadata.attachmentId)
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
    private suspend fun hydrateAttachmentsForSend(attachments: List<Attachment>): List<Attachment> {
        if (attachments.isEmpty()) return attachments
        return withContext(Dispatchers.IO) {
            attachments.map { att ->
                val transient = transientSessionAttachments[att.id]
                when {
                    att.isImage && att.base64Data.isNullOrBlank() -> {
                        val hydratedBase64 = attachmentRepository?.readImageBase64ForSend(att.id)
                            ?: transient?.base64Data
                        if (!hydratedBase64.isNullOrBlank()) {
                            att.copy(base64Data = hydratedBase64)
                        } else {
                            att
                        }
                    }
                    !att.isImage && att.extractedText == null && att.base64Data == null && transient != null -> {
                        att.copy(
                            uriString = transient.uriString,
                            base64Data = transient.base64Data,
                            extractedText = transient.extractedText
                        )
                    }
                    else -> att
                }
            }
        }
    }

    private fun executeStreamForUserMessage(
        userMessage: Message,
        questionVersion: QuestionVersion,
        profile: EndpointProfile
    ) {
        _uiState.update {
            it.copy(
                generatingForUserMessageId = userMessage.id,
                canRetryLastMessage = false,
                isGenerating = true,
                isWaitingForFirstToken = true,
                isReasoningActive = false,
                streamingReasoningContent = "",
                streamingAnswerContent = "",
                streamingThoughtDurationSeconds = null,
                errorMessage = null
            )
        }

        viewModelScope.launch {
            val currentMsgs = conversationRepository.getMessagesList(conversationId)
            val userMsgIndex = currentMsgs.indexOfFirst { it.id == userMessage.id }
            val contextSlice = if (userMsgIndex != -1) {
                currentMsgs.subList(0, userMsgIndex + 1)
            } else {
                currentMsgs
            }

            // Prepare context history: send ONLY active content, hydrating persisted images on-demand
            val unifiedMsgs = contextSlice.map { msg ->
                UnifiedMessage(
                    role = msg.role,
                    content = msg.content,
                    attachments = hydrateAttachmentsForSend(msg.attachments)
                )
            }
            val hydratedActiveAttachments = hydrateAttachmentsForSend(questionVersion.attachments)

            val effectiveProfile = resolveEffectiveProfile(profile)

            val request = UnifiedChatRequest(
                messages = unifiedMsgs,
                model = effectiveProfile.selectedModel,
                thinkingEnabled = _uiState.value.isReasoningEnabled,
                thinkingBudget = effectiveProfile.thinkingBudget ?: 2048,
                attachments = hydratedActiveAttachments
            )

            val adapter = adapterFactory(effectiveProfile)
            activeAdapter = adapter

            val streamCorrelationId = UUID.randomUUID().toString()
            val streamStartTime = System.currentTimeMillis()
            RonovaLogManager.getInstance().log(
                level = LogLevel.INFO,
                category = LogCategory.STREAMING,
                eventName = "STREAM_STARTED",
                message = "Started stream for model '${effectiveProfile.selectedModel}' (prompt chars: ${questionVersion.content.length}, attachments: ${questionVersion.attachments.size}, thread: ${Thread.currentThread().name})",
                correlationId = streamCorrelationId,
                component = "ChatViewModel"
            )

            val reasoningBuffer = StringBuilder()
            val contentBuffer = StringBuilder()
            var reasoningStartTime: Long? = null
            var thoughtDurationSeconds: Int? = null
            var chunkCount = 0
            var firstChunkLogged = false
            var streamFailed = false
            var answerPersisted = false

            suspend fun persistCompletedAnswer(): Boolean {
                if (answerPersisted) return true
                val completeAnswer = contentBuffer.toString()
                val completeReasoning = reasoningBuffer.toString().takeIf { it.isNotEmpty() }
                if (completeAnswer.isEmpty() && completeReasoning == null) {
                    // Never silently persist an empty response as COMPLETED
                    return false
                }
                answerPersisted = true

                val rStart = reasoningStartTime
                if (rStart != null && thoughtDurationSeconds == null) {
                    thoughtDurationSeconds = ((System.currentTimeMillis() - rStart) / 1000).toInt().coerceAtLeast(1)
                }

                val allMessages = conversationRepository.getMessagesList(conversationId)
                val uIdx = allMessages.indexOfFirst { it.id == userMessage.id }
                val existingAssistant = allMessages.firstOrNull {
                    it.role == "assistant" && it.parentUserMessageId == userMessage.id
                } ?: if (uIdx != -1 && uIdx + 1 < allMessages.size && allMessages[uIdx + 1].role == "assistant") {
                    allMessages[uIdx + 1]
                } else {
                    null
                }

                val validQvId = questionVersion.versionId.takeIf { it.isNotBlank() }
                if (existingAssistant != null) {
                    conversationRepository.addAnswerVersion(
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
                } else {
                    conversationRepository.createAssistantMessage(
                        conversationId = conversationId,
                        parentUserMessageId = userMessage.id,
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
                }

                // Atomically mark ONLY the user message generationStatus as COMPLETED
                conversationRepository.updateMessageGenerationStatus(
                    conversationId = conversationId,
                    messageId = userMessage.id,
                    newStatus = MessageGenerationStatus.COMPLETED
                )
                return true
            }

            streamJob = launch {
                try {
                    adapter.streamMessage(request)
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
                                component = "ChatViewModel"
                            )
                            conversationRepository.updateMessageGenerationStatus(
                                conversationId = conversationId,
                                messageId = userMessage.id,
                                newStatus = MessageGenerationStatus.FAILED
                            )
                            _uiState.update {
                                it.copy(
                                    generatingForUserMessageId = null,
                                    canRetryLastMessage = true,
                                    isGenerating = false,
                                    isWaitingForFirstToken = false,
                                    isReasoningActive = false,
                                    streamingReasoningContent = "",
                                    streamingAnswerContent = "",
                                    streamingThoughtDurationSeconds = null,
                                    errorMessage = e.localizedMessage ?: "Stream connection error."
                                )
                            }
                        }
                        .collect { chunk ->
                            chunkCount++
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
                                    component = "ChatViewModel"
                                )
                            }

                            val reasoningChunk = chunk.reasoningContent
                            if (_uiState.value.isReasoningEnabled && !reasoningChunk.isNullOrEmpty() && reasoningChunk != "null") {
                                if (reasoningStartTime == null) {
                                    reasoningStartTime = System.currentTimeMillis()
                                }
                                reasoningBuffer.append(reasoningChunk)
                                _uiState.update {
                                    it.copy(
                                        isWaitingForFirstToken = false,
                                        isReasoningActive = true,
                                        streamingReasoningContent = reasoningBuffer.toString()
                                    )
                                }
                            }

                            val contentChunk = chunk.text
                            if (contentChunk.isNotEmpty() && contentChunk != "null") {
                                if (reasoningStartTime != null && thoughtDurationSeconds == null) {
                                    thoughtDurationSeconds = ((System.currentTimeMillis() - reasoningStartTime) / 1000).toInt().coerceAtLeast(1)
                                }
                                contentBuffer.append(contentChunk)
                                _uiState.update {
                                    it.copy(
                                        isWaitingForFirstToken = false,
                                        isReasoningActive = false,
                                        streamingAnswerContent = contentBuffer.toString(),
                                        streamingThoughtDurationSeconds = thoughtDurationSeconds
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
                                    component = "ChatViewModel"
                                )
                            }

                            if (chunk.isFinished) {
                                val streamDuration = System.currentTimeMillis() - streamStartTime
                                RonovaLogManager.getInstance().log(
                                    level = LogLevel.INFO,
                                    category = LogCategory.STREAMING,
                                    eventName = "STREAM_COMPLETED",
                                    message = "Stream completed (chunks: $chunkCount, answer chars: ${contentBuffer.length}, reasoning chars: ${reasoningBuffer.length}, thread: ${Thread.currentThread().name})",
                                    durationMs = streamDuration,
                                    correlationId = streamCorrelationId,
                                    component = "ChatViewModel"
                                )
                                val persisted = persistCompletedAnswer()
                                if (!persisted) {
                                    conversationRepository.updateMessageGenerationStatus(
                                        conversationId = conversationId,
                                        messageId = userMessage.id,
                                        newStatus = MessageGenerationStatus.FAILED
                                    )
                                }
                                _uiState.update {
                                    it.copy(
                                        generatingForUserMessageId = null,
                                        canRetryLastMessage = !persisted,
                                        isGenerating = false,
                                        isWaitingForFirstToken = false,
                                        isReasoningActive = false,
                                        streamingReasoningContent = "",
                                        streamingAnswerContent = "",
                                        streamingThoughtDurationSeconds = null
                                    )
                                }
                            }
                        }

                    if (!streamFailed && !answerPersisted) {
                        val persisted = persistCompletedAnswer()
                        if (!persisted) {
                            conversationRepository.updateMessageGenerationStatus(
                                conversationId = conversationId,
                                messageId = userMessage.id,
                                newStatus = MessageGenerationStatus.FAILED
                            )
                        }
                        _uiState.update {
                            it.copy(
                                generatingForUserMessageId = null,
                                canRetryLastMessage = !persisted,
                                isGenerating = false,
                                isWaitingForFirstToken = false,
                                isReasoningActive = false,
                                streamingReasoningContent = "",
                                streamingAnswerContent = "",
                                streamingThoughtDurationSeconds = null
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
                        component = "ChatViewModel"
                    )
                    // Retain existing completed answer history cleanly without polluting it with a cancelled entry
                    withContext(NonCancellable) {
                        conversationRepository.updateMessageGenerationStatus(
                            conversationId = conversationId,
                            messageId = userMessage.id,
                            newStatus = MessageGenerationStatus.CANCELLED,
                            expectedCurrentStatus = MessageGenerationStatus.GENERATING
                        )
                    }
                    _uiState.update {
                        it.copy(
                            generatingForUserMessageId = null,
                            canRetryLastMessage = true,
                            isGenerating = false,
                            isWaitingForFirstToken = false,
                            isReasoningActive = false,
                            streamingReasoningContent = "",
                            streamingAnswerContent = "",
                            streamingThoughtDurationSeconds = null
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
                        component = "ChatViewModel"
                    )
                    conversationRepository.updateMessageGenerationStatus(
                        conversationId = conversationId,
                        messageId = userMessage.id,
                        newStatus = MessageGenerationStatus.FAILED
                    )
                    _uiState.update {
                        it.copy(
                            generatingForUserMessageId = null,
                            canRetryLastMessage = true,
                            isGenerating = false,
                            isWaitingForFirstToken = false,
                            isReasoningActive = false,
                            streamingReasoningContent = "",
                            streamingAnswerContent = "",
                            streamingThoughtDurationSeconds = null,
                            errorMessage = e.localizedMessage ?: "Failed to generate response."
                        )
                    }
                } finally {
                    activeAdapter = null
                    streamJob = null
                }
            }
        }
    }

    fun cancelGeneration() {
        val targetUserId = _uiState.value.generatingForUserMessageId
        activeAdapter?.cancel()
        streamJob?.cancel()
        activeAdapter = null
        streamJob = null
        if (targetUserId != null) {
            viewModelScope.launch {
                conversationRepository.updateMessageGenerationStatus(
                    conversationId = conversationId,
                    messageId = targetUserId,
                    newStatus = MessageGenerationStatus.CANCELLED,
                    expectedCurrentStatus = MessageGenerationStatus.GENERATING
                )
            }
        }
        _uiState.update {
            it.copy(
                generatingForUserMessageId = null,
                canRetryLastMessage = targetUserId != null,
                isGenerating = false,
                isWaitingForFirstToken = false,
                isReasoningActive = false,
                streamingReasoningContent = "",
                streamingAnswerContent = "",
                streamingThoughtDurationSeconds = null
            )
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }
}
