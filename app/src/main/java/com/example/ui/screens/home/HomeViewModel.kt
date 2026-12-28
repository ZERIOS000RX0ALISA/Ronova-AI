package com.example.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.local.AppDatabase
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.Workspace
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.workspaces.SourceIndexStatus
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.domain.workspaces.WorkspaceColorKey
import com.example.domain.workspaces.WorkspaceIconKey
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceSourceItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HomeUiState(
    val workspaces: List<Workspace> = emptyList(),
    val currentWorkspace: Workspace? = null,
    val conversations: List<Conversation> = emptyList(),
    val detailWorkspaceConversations: List<Conversation> = emptyList(),
    val conversationPreviews: Map<String, String> = emptyMap(),
    val workspaceMetadataById: Map<String, WorkspaceMetadata> = emptyMap(),
    val workspaceSourcesById: Map<String, List<WorkspaceSourceItem>> = emptyMap(),
    val isSyncingWorkspaces: Boolean = false,
    val isUploadingSource: Boolean = false,
    val workspaceErrorMessage: String? = null,
    val profiles: List<EndpointProfile> = emptyList(),
    val activeProfilesByCategory: Map<String, String> = emptyMap(),
    val selectedTab: Int = 0, // 0: Chats, 1: Model Profiles
    val isCreateWorkspaceDialogOpen: Boolean = false,
    val editingWorkspaceTarget: Workspace? = null,
    val newWorkspaceName: String = "",
    val newWorkspaceIcon: WorkspaceIconKey = WorkspaceIconKey.FOLDER,
    val newWorkspaceColor: WorkspaceColorKey = WorkspaceColorKey.CHARCOAL,
    val newWorkspaceSystemPrompt: String = "",
    val renameConversationDialogTarget: Conversation? = null,
    val newConversationTitle: String = ""
)

class HomeViewModel(
    private val workspaceRepository: WorkspaceRepository,
    private val conversationRepository: ConversationRepository,
    private val endpointRepository: EndpointRepository,
    private val ronovaServerStore: RonovaServerStore? = null,
    private val ronovaServerClient: RonovaServerClient = RonovaServerClient(),
    private val workspaceApiClient: WorkspaceApiClient = WorkspaceApiClient()
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var conversationsJob: Job? = null
    private var detailConversationsJob: Job? = null
    private var sourcePollingJob: Job? = null

    init {
        initializeData()
    }

    private fun observeConversationsForWorkspace(wsId: String) {
        conversationsJob?.cancel()
        conversationsJob = viewModelScope.launch {
            val startTime = System.currentTimeMillis()
            RonovaLogManager.getInstance().log(
                level = LogLevel.INFO,
                category = LogCategory.CONVERSATION,
                eventName = "CONVERSATION_LIST_LOAD_STARTED",
                message = "Loading conversations for workspace $wsId",
                correlationId = wsId,
                component = "HomeViewModel"
            )
            conversationRepository.getConversations(wsId).collect { convs ->
                val sorted = convs.sortedByDescending { it.updatedAt }
                val duration = System.currentTimeMillis() - startTime
                RonovaLogManager.getInstance().log(
                    level = LogLevel.INFO,
                    category = LogCategory.CONVERSATION,
                    eventName = "CONVERSATION_LIST_LOAD_COMPLETED",
                    message = "Loaded ${sorted.size} conversation(s) for workspace $wsId",
                    durationMs = duration,
                    correlationId = wsId,
                    component = "HomeViewModel"
                )
                _uiState.update { it.copy(conversations = sorted) }
            }
        }
    }

    fun observeDetailWorkspace(workspaceId: String) {
        detailConversationsJob?.cancel()
        detailConversationsJob = viewModelScope.launch {
            conversationRepository.getConversations(workspaceId).collect { convs ->
                val sorted = convs.sortedByDescending { it.updatedAt }
                val previews = runCatching {
                    conversationRepository.getLastMessagePreviews(sorted.map { it.id })
                }.getOrDefault(emptyMap())
                _uiState.update { state ->
                    state.copy(
                        detailWorkspaceConversations = sorted,
                        conversationPreviews = state.conversationPreviews + previews
                    )
                }
            }
        }
        refreshWorkspaceSources(workspaceId)
    }

    private fun initializeData() {
        viewModelScope.launch {
            val defaultWs = workspaceRepository.ensureDefaultWorkspace()
            val savedActiveWsId = ronovaServerStore?.state?.value?.activeWorkspaceId.orEmpty()
            val initialWs = if (savedActiveWsId.isNotBlank()) {
                workspaceRepository.getWorkspace(savedActiveWsId) ?: defaultWs
            } else {
                defaultWs
            }
            _uiState.update { it.copy(currentWorkspace = initialWs) }
            observeConversationsForWorkspace(initialWs.id)

            // Observe RonovaServerStore for workspace metadata & sources & server connection
            ronovaServerStore?.let { store ->
                launch {
                    var lastConnectedUrl = ""
                    store.state.collect { serverState ->
                        _uiState.update { state ->
                            state.copy(
                                workspaceMetadataById = serverState.workspaceMetadataById,
                                workspaceSourcesById = serverState.workspaceSourcesById
                            )
                        }
                        if (serverState.isConnected &&
                            serverState.serverBaseUrl.isNotBlank() &&
                            serverState.serverBaseUrl != lastConnectedUrl
                        ) {
                            lastConnectedUrl = serverState.serverBaseUrl
                            syncWorkspacesFromServer()
                        }
                    }
                }
            }

            // Observe workspaces
            launch {
                workspaceRepository.allWorkspaces.collect { list ->
                    val currentId = _uiState.value.currentWorkspace?.id
                    val selected = list.firstOrNull { it.id == currentId }
                        ?: list.firstOrNull { it.id == AppDatabase.DEFAULT_WORKSPACE_ID }
                        ?: list.firstOrNull()
                    _uiState.update { state ->
                        state.copy(
                            workspaces = list,
                            currentWorkspace = selected
                        )
                    }
                    if (selected != null && selected.id != currentId) {
                        observeConversationsForWorkspace(selected.id)
                    }
                }
            }

            // Observe endpoint profiles
            launch {
                endpointRepository.allProfiles.collect { profiles ->
                    _uiState.update { it.copy(profiles = profiles) }
                }
            }

            // Observe active category mapping
            launch {
                endpointRepository.activeCategoryProfiles.collect { map ->
                    _uiState.update { it.copy(activeProfilesByCategory = map) }
                }
            }
        }
    }

    fun selectTab(tab: Int) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectWorkspace(workspace: Workspace) {
        ronovaServerStore?.saveActiveWorkspaceId(workspace.id)
        _uiState.update { it.copy(currentWorkspace = workspace) }
        observeConversationsForWorkspace(workspace.id)
    }

    fun openCreateWorkspaceDialog(open: Boolean) {
        _uiState.update {
            it.copy(
                isCreateWorkspaceDialogOpen = open,
                editingWorkspaceTarget = null,
                newWorkspaceName = "",
                newWorkspaceIcon = WorkspaceIconKey.FOLDER,
                newWorkspaceColor = WorkspaceColorKey.CHARCOAL,
                newWorkspaceSystemPrompt = "",
                workspaceErrorMessage = null
            )
        }
    }

    fun openEditWorkspaceDialog(workspace: Workspace) {
        val meta = _uiState.value.workspaceMetadataById[workspace.id]
        _uiState.update {
            it.copy(
                isCreateWorkspaceDialogOpen = true,
                editingWorkspaceTarget = workspace,
                newWorkspaceName = workspace.name,
                newWorkspaceIcon = meta?.iconKey ?: WorkspaceIconKey.FOLDER,
                newWorkspaceColor = meta?.colorKey ?: WorkspaceColorKey.CHARCOAL,
                newWorkspaceSystemPrompt = meta?.systemPrompt.orEmpty(),
                workspaceErrorMessage = null
            )
        }
    }

    fun updateNewWorkspaceName(name: String) {
        _uiState.update { it.copy(newWorkspaceName = name) }
    }

    fun updateNewWorkspaceIcon(icon: WorkspaceIconKey) {
        _uiState.update { it.copy(newWorkspaceIcon = icon) }
    }

    fun updateNewWorkspaceColor(color: WorkspaceColorKey) {
        _uiState.update { it.copy(newWorkspaceColor = color) }
    }

    fun updateNewWorkspaceSystemPrompt(prompt: String) {
        _uiState.update { it.copy(newWorkspaceSystemPrompt = prompt) }
    }

    fun clearWorkspaceError() {
        _uiState.update { it.copy(workspaceErrorMessage = null) }
    }

    fun createWorkspace() {
        val target = _uiState.value.editingWorkspaceTarget
        if (target != null) {
            saveEditedWorkspace(target)
        } else {
            createWorkspaceFull(
                name = _uiState.value.newWorkspaceName,
                iconKey = _uiState.value.newWorkspaceIcon,
                colorKey = _uiState.value.newWorkspaceColor,
                systemPrompt = _uiState.value.newWorkspaceSystemPrompt
            )
        }
    }

    fun createWorkspaceFull(
        name: String,
        iconKey: WorkspaceIconKey = WorkspaceIconKey.FOLDER,
        colorKey: WorkspaceColorKey = WorkspaceColorKey.CHARCOAL,
        systemPrompt: String = "",
        onCreated: ((Workspace) -> Unit)? = null
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val cleanPrompt = systemPrompt.trim()
        viewModelScope.launch {
            val serverState = ronovaServerStore?.state?.value
            var remoteDtoId = ""
            var updatedAtMs = System.currentTimeMillis()
            if (serverState != null && serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                workspaceApiClient.createWorkspace(
                    baseUrl = serverState.serverBaseUrl,
                    name = cleanName,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = cleanPrompt,
                    strictMemoryIsolation = true,
                    username = serverState.username,
                    pin = serverState.pin
                ).onSuccess { remote ->
                    remoteDtoId = remote.id
                    if (remote.updatedAtMs > 0L) updatedAtMs = remote.updatedAtMs
                }
            }

            val created = workspaceRepository.createWorkspace(
                name = cleanName,
                createdAt = updatedAtMs
            )
            ronovaServerStore?.saveWorkspaceMetadata(
                WorkspaceMetadata(
                    localWorkspaceId = created.id,
                    serverWorkspaceId = remoteDtoId,
                    name = created.name,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = cleanPrompt,
                    strictMemoryIsolation = true,
                    updatedAtMs = updatedAtMs
                )
            )
            ronovaServerStore?.saveActiveWorkspaceId(created.id)
            _uiState.update {
                it.copy(
                    isCreateWorkspaceDialogOpen = false,
                    editingWorkspaceTarget = null,
                    currentWorkspace = created
                )
            }
            observeConversationsForWorkspace(created.id)
            onCreated?.invoke(created)
        }
    }

    private fun saveEditedWorkspace(target: Workspace) {
        val cleanName = _uiState.value.newWorkspaceName.trim()
        if (cleanName.isEmpty()) return
        val icon = _uiState.value.newWorkspaceIcon
        val color = _uiState.value.newWorkspaceColor
        val prompt = _uiState.value.newWorkspaceSystemPrompt.trim()
        viewModelScope.launch {
            val updated = workspaceRepository.updateWorkspaceName(target.id, cleanName)
                ?: target.copy(name = cleanName)
            val existingMeta = _uiState.value.workspaceMetadataById[target.id]
            val now = System.currentTimeMillis()
            val nextMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = target.id)).copy(
                name = cleanName,
                iconKey = icon,
                colorKey = color,
                systemPrompt = prompt,
                updatedAtMs = now
            )
            ronovaServerStore?.saveWorkspaceMetadata(nextMeta)
            _uiState.update { state ->
                state.copy(
                    isCreateWorkspaceDialogOpen = false,
                    editingWorkspaceTarget = null,
                    currentWorkspace = if (state.currentWorkspace?.id == target.id) updated else state.currentWorkspace
                )
            }
            patchRemoteWorkspaceIfConnected(target.id, nextMeta)
        }
    }

    fun updateWorkspaceSystemPrompt(workspaceId: String, systemPrompt: String) {
        val cleanPrompt = systemPrompt.trim()
        val existingMeta = _uiState.value.workspaceMetadataById[workspaceId]
        val wsName = _uiState.value.workspaces.firstOrNull { it.id == workspaceId }?.name.orEmpty()
        val nextMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = workspaceId, name = wsName)).copy(
            systemPrompt = cleanPrompt,
            updatedAtMs = System.currentTimeMillis()
        )
        ronovaServerStore?.saveWorkspaceMetadata(nextMeta)
        viewModelScope.launch {
            patchRemoteWorkspaceIfConnected(workspaceId, nextMeta)
        }
    }

    fun updateWorkspaceStrictIsolation(workspaceId: String, enabled: Boolean) {
        val existingMeta = _uiState.value.workspaceMetadataById[workspaceId]
        val wsName = _uiState.value.workspaces.firstOrNull { it.id == workspaceId }?.name.orEmpty()
        val nextMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = workspaceId, name = wsName)).copy(
            strictMemoryIsolation = enabled,
            updatedAtMs = System.currentTimeMillis()
        )
        ronovaServerStore?.saveWorkspaceMetadata(nextMeta)
        viewModelScope.launch {
            patchRemoteWorkspaceIfConnected(workspaceId, nextMeta)
        }
    }

    fun deleteWorkspace(workspace: Workspace, onDeleted: (() -> Unit)? = null) {
        if (workspace.id == AppDatabase.DEFAULT_WORKSPACE_ID) return
        viewModelScope.launch {
            val meta = _uiState.value.workspaceMetadataById[workspace.id]
            val serverState = ronovaServerStore?.state?.value
            val remoteId = meta?.serverWorkspaceId?.takeIf { it.isNotBlank() } ?: workspace.id
            if (serverState != null && serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                workspaceApiClient.deleteWorkspace(
                    baseUrl = serverState.serverBaseUrl,
                    workspaceId = remoteId,
                    username = serverState.username,
                    pin = serverState.pin
                )
            }
            conversationRepository.deleteConversationsForWorkspace(workspace.id)
            workspaceRepository.deleteWorkspace(workspace.id)
            ronovaServerStore?.removeWorkspaceMetadataAndSources(workspace.id)

            val fallback = workspaceRepository.ensureDefaultWorkspace()
            if (_uiState.value.currentWorkspace?.id == workspace.id) {
                selectWorkspace(fallback)
            }
            onDeleted?.invoke()
        }
    }

    private suspend fun patchRemoteWorkspaceIfConnected(
        localWorkspaceId: String,
        metadata: WorkspaceMetadata
    ) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val remoteId = metadata.serverWorkspaceId.takeIf { it.isNotBlank() }
        if (remoteId == null) {
            if (localWorkspaceId == AppDatabase.DEFAULT_WORKSPACE_ID) return
            workspaceApiClient.createWorkspace(
                baseUrl = serverState.serverBaseUrl,
                name = metadata.name.ifBlank {
                    _uiState.value.workspaces.firstOrNull { it.id == localWorkspaceId }?.name ?: "Workspace"
                },
                iconKey = metadata.iconKey,
                colorKey = metadata.colorKey,
                systemPrompt = metadata.systemPrompt,
                strictMemoryIsolation = metadata.strictMemoryIsolation,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { remote ->
                store.saveWorkspaceMetadata(metadata.copy(serverWorkspaceId = remote.id))
            }
            return
        }

        workspaceApiClient.updateWorkspace(
            baseUrl = serverState.serverBaseUrl,
            workspaceId = remoteId,
            name = metadata.name.takeIf { it.isNotBlank() },
            iconKey = metadata.iconKey,
            colorKey = metadata.colorKey,
            systemPrompt = metadata.systemPrompt,
            strictMemoryIsolation = metadata.strictMemoryIsolation,
            username = serverState.username,
            pin = serverState.pin
        )
    }

    fun syncWorkspacesFromServer() {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingWorkspaces = true) }
            workspaceApiClient.fetchWorkspaces(
                baseUrl = serverState.serverBaseUrl,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { remoteList ->
                val currentLocal = _uiState.value.workspaces
                val existingMeta = store.state.value.workspaceMetadataById
                for (remote in remoteList) {
                    val matchedLocal = currentLocal.firstOrNull { localWs ->
                        existingMeta[localWs.id]?.serverWorkspaceId == remote.id ||
                            localWs.id == remote.id ||
                            localWs.name.equals(remote.name, ignoreCase = true)
                    }
                    val localWs = if (matchedLocal != null) {
                        workspaceRepository.updateWorkspaceName(matchedLocal.id, remote.name) ?: matchedLocal
                    } else {
                        workspaceRepository.upsertWorkspaceWithId(
                            id = remote.id,
                            name = remote.name,
                            createdAt = remote.createdAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                        )
                    }
                    store.saveWorkspaceMetadata(
                        WorkspaceMetadata(
                            localWorkspaceId = localWs.id,
                            serverWorkspaceId = remote.id,
                            name = remote.name,
                            iconKey = remote.iconKey,
                            colorKey = remote.colorKey,
                            systemPrompt = remote.systemPrompt,
                            strictMemoryIsolation = remote.strictMemoryIsolation,
                            updatedAtMs = remote.updatedAtMs.takeIf { it > 0L } ?: localWs.createdAt
                        )
                    )
                }
            }
            _uiState.update { it.copy(isSyncingWorkspaces = false) }
        }
    }

    fun refreshWorkspaceSources(localWorkspaceId: String) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
        viewModelScope.launch {
            workspaceApiClient.fetchWorkspaceSources(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = remoteId,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { sources ->
                store.saveWorkspaceSources(localWorkspaceId, sources)
                if (sources.any { it.status == SourceIndexStatus.INDEXING }) {
                    scheduleSourceIndexingPoll(localWorkspaceId)
                }
            }
        }
    }

    private fun scheduleSourceIndexingPoll(localWorkspaceId: String) {
        sourcePollingJob?.cancel()
        sourcePollingJob = viewModelScope.launch {
            repeat(15) {
                delay(2000L)
                val store = ronovaServerStore ?: return@launch
                val serverState = store.state.value
                if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return@launch
                val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
                val result = workspaceApiClient.fetchWorkspaceSources(
                    baseUrl = serverState.serverBaseUrl,
                    workspaceId = remoteId,
                    username = serverState.username,
                    pin = serverState.pin
                )
                result.onSuccess { sources ->
                    store.saveWorkspaceSources(localWorkspaceId, sources)
                    if (sources.none { it.status == SourceIndexStatus.INDEXING }) {
                        return@launch
                    }
                }
            }
        }
    }

    fun uploadWorkspaceSource(
        localWorkspaceId: String,
        filename: String,
        mimeType: String,
        bytes: ByteArray
    ) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            _uiState.update { it.copy(workspaceErrorMessage = "Connect to Ronova Server to upload sources.") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isUploadingSource = true, workspaceErrorMessage = null) }
            val remoteId = ensureRemoteWorkspaceId(localWorkspaceId)
            workspaceApiClient.uploadWorkspaceSource(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = remoteId,
                filename = filename,
                mimeType = mimeType,
                bytes = bytes,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { uploaded ->
                val current = store.state.value.sourcesForWorkspace(localWorkspaceId)
                val updated = (listOf(uploaded) + current.filterNot { it.id == uploaded.id })
                store.saveWorkspaceSources(localWorkspaceId, updated)
                if (uploaded.status == SourceIndexStatus.INDEXING) {
                    scheduleSourceIndexingPoll(localWorkspaceId)
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(workspaceErrorMessage = err.message ?: "Unable to upload source file.")
                }
            }
            _uiState.update { it.copy(isUploadingSource = false) }
        }
    }

    fun deleteWorkspaceSource(localWorkspaceId: String, sourceId: String) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
        val existing = store.state.value.sourcesForWorkspace(localWorkspaceId)
        store.saveWorkspaceSources(localWorkspaceId, existing.filterNot { it.id == sourceId })
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        viewModelScope.launch {
            workspaceApiClient.deleteWorkspaceSource(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = remoteId,
                sourceId = sourceId,
                username = serverState.username,
                pin = serverState.pin
            ).onFailure { err ->
                _uiState.update {
                    it.copy(workspaceErrorMessage = err.message ?: "Unable to remove source.")
                }
            }
        }
    }

    private fun resolveRemoteWorkspaceId(localWorkspaceId: String): String {
        val meta = ronovaServerStore?.state?.value?.metadataForWorkspace(localWorkspaceId)
        return meta?.serverWorkspaceId?.takeIf { it.isNotBlank() } ?: localWorkspaceId
    }

    private suspend fun ensureRemoteWorkspaceId(localWorkspaceId: String): String {
        val store = ronovaServerStore ?: return localWorkspaceId
        val existingMeta = store.state.value.metadataForWorkspace(localWorkspaceId)
        val existingRemote = existingMeta?.serverWorkspaceId?.takeIf { it.isNotBlank() }
        if (existingRemote != null) return existingRemote

        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return localWorkspaceId
        val ws = workspaceRepository.getWorkspace(localWorkspaceId)
        val wsName = ws?.name ?: existingMeta?.name ?: "Workspace"
        val created = workspaceApiClient.createWorkspace(
            baseUrl = serverState.serverBaseUrl,
            name = wsName,
            iconKey = existingMeta?.iconKey ?: WorkspaceIconKey.FOLDER,
            colorKey = existingMeta?.colorKey ?: WorkspaceColorKey.CHARCOAL,
            systemPrompt = existingMeta?.systemPrompt.orEmpty(),
            strictMemoryIsolation = existingMeta?.strictMemoryIsolation ?: true,
            username = serverState.username,
            pin = serverState.pin
        ).getOrNull() ?: return localWorkspaceId

        val updatedMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = localWorkspaceId, name = wsName))
            .copy(serverWorkspaceId = created.id)
        store.saveWorkspaceMetadata(updatedMeta)
        return created.id
    }

    fun createNewChat(onConversationCreated: (Conversation) -> Unit) {
        val targetWsId = _uiState.value.currentWorkspace?.id ?: AppDatabase.DEFAULT_WORKSPACE_ID
        createNewChatInWorkspace(targetWsId, onConversationCreated)
    }

    fun createNewChatInWorkspace(
        workspaceId: String,
        onConversationCreated: (Conversation) -> Unit
    ) {
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.CONVERSATION,
            eventName = "CHAT_OPEN_ACTION_RECEIVED",
            message = "New chat requested in workspace $workspaceId",
            correlationId = workspaceId,
            component = "HomeViewModel"
        )
        viewModelScope.launch {
            try {
                val ws = workspaceRepository.getWorkspace(workspaceId)
                    ?: workspaceRepository.ensureDefaultWorkspace()
                if (_uiState.value.currentWorkspace?.id != ws.id) {
                    selectWorkspace(ws)
                }
                val profiles = _uiState.value.profiles
                val activeMap = _uiState.value.activeProfilesByCategory
                val defaultProfile = profiles.firstOrNull { it.id == activeMap[ProfileCategory.ASTRA] }
                    ?: profiles.firstOrNull { it.id == activeMap[ProfileCategory.FLASH] }
                    ?: profiles.firstOrNull()

                val conv = conversationRepository.getOrCreateEmptyConversation(
                    workspaceId = ws.id,
                    profileId = defaultProfile?.id ?: "",
                    title = "New Chat"
                )
                onConversationCreated(conv)
            } catch (e: Exception) {
                RonovaLogManager.getInstance().log(
                    level = LogLevel.ERROR,
                    category = LogCategory.CONVERSATION,
                    eventName = "CONVERSATION_CREATE_FAILED",
                    message = "Failed to create new chat: ${e.message}",
                    component = "HomeViewModel"
                )
            }
        }
    }

    fun openRenameConversationDialog(conversation: Conversation?) {
        _uiState.update {
            it.copy(
                renameConversationDialogTarget = conversation,
                newConversationTitle = conversation?.title ?: ""
            )
        }
    }

    fun updateNewConversationTitle(title: String) {
        _uiState.update { it.copy(newConversationTitle = title) }
    }

    fun saveRenamedConversation() {
        val target = _uiState.value.renameConversationDialogTarget ?: return
        val newTitle = _uiState.value.newConversationTitle.trim()
        if (newTitle.isEmpty()) return
        val workspaceName = _uiState.value.workspaces
            .firstOrNull { it.id == target.workspaceId }?.name
            ?: _uiState.value.currentWorkspace?.name
            ?: "Default Workspace"
        viewModelScope.launch {
            val resolvedTitle = conversationRepository.updateTitle(target.id, newTitle)
            _uiState.update { it.copy(renameConversationDialogTarget = null) }
            syncChatMetaNonBlocking(
                chatId = target.id,
                title = resolvedTitle,
                workspaceName = workspaceName
            )
        }
    }

    private fun syncChatMetaNonBlocking(
        chatId: String,
        title: String,
        workspaceName: String
    ) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val memSettings = serverState.memorySettingsForChat(chatId)
        viewModelScope.launch {
            runCatching {
                ronovaServerClient.postChatMeta(
                    baseUrl = serverState.serverBaseUrl,
                    chatId = chatId,
                    title = title,
                    workspace = workspaceName,
                    excludeFromMemory = memSettings.excludeFromMemory,
                    pinnedNote = memSettings.pinnedNote,
                    username = serverState.username,
                    pin = serverState.pin
                )
            }
        }
    }

    fun deleteConversation(id: String, onDeleted: (() -> Unit)? = null) {
        viewModelScope.launch {
            conversationRepository.deleteConversation(id)
            onDeleted?.invoke()
        }
    }

    fun deleteProfile(id: String) {
        viewModelScope.launch {
            endpointRepository.deleteProfile(id)
        }
    }

    fun setActiveProfileForCategory(category: String, profileId: String) {
        viewModelScope.launch {
            endpointRepository.setActiveProfileForCategory(category, profileId)
        }
    }
}
