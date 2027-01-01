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
import com.example.domain.workspaces.PendingDeleteAction
import com.example.domain.workspaces.PendingDeleteType
import com.example.domain.workspaces.SilverPlaceProgressEvent
import com.example.domain.workspaces.SourceIndexStatus
import com.example.domain.workspaces.WorkspaceApiClient
import com.example.domain.workspaces.WorkspaceColorKey
import com.example.domain.workspaces.WorkspaceIconKey
import com.example.domain.workspaces.WorkspaceMapEntry
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceNotFoundException
import com.example.domain.workspaces.WorkspaceSourceItem
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

data class HomeUiState(
    val isVaultUnlocked: Boolean = false,
    val workspaces: List<Workspace> = emptyList(),
    val currentWorkspace: Workspace? = null,
    val conversations: List<Conversation> = emptyList(),
    val detailWorkspaceConversations: List<Conversation> = emptyList(),
    val conversationPreviews: Map<String, String> = emptyMap(),
    val workspaceMetadataById: Map<String, WorkspaceMetadata> = emptyMap(),
    val workspaceSourcesById: Map<String, List<WorkspaceSourceItem>> = emptyMap(),
    val workspaceMapsById: Map<String, List<WorkspaceMapEntry>> = emptyMap(),
    val sourceProgressById: Map<String, SilverPlaceProgressEvent> = emptyMap(),
    val isSyncingWorkspaces: Boolean = false,
    val isUploadingSource: Boolean = false,
    val indexingWorkspaceIds: Set<String> = emptySet(),
    val indexingStatusMessage: String? = null,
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

    private val _isVaultUnlocked = MutableStateFlow(false)
    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var conversationsJob: Job? = null
    private var detailConversationsJob: Job? = null
    private var sourcePollingJob: Job? = null
    private var silverPlaceSseJob: Job? = null
    private var silverPlaceSseWorkspaceKey: String? = null
    private var observedDetailWorkspaceId: String? = null
    private val pendingDeleteMutex = Mutex()

    init {
        initializeData()
    }

    private suspend fun isWorkspacePrivate(workspaceId: String?): Boolean {
        if (workspaceId.isNullOrBlank()) return false
        if (workspaceId == AppDatabase.DEFAULT_VAULT_WORKSPACE_ID) return true
        return workspaceRepository.isWorkspacePrivate(workspaceId)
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
        observedDetailWorkspaceId = workspaceId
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
            val savedPublicWs = if (savedActiveWsId.isNotBlank()) {
                workspaceRepository.getWorkspace(savedActiveWsId)?.takeIf { !it.isPrivate }
            } else {
                null
            }
            val initialWs = savedPublicWs ?: defaultWs
            _uiState.update { it.copy(currentWorkspace = initialWs) }
            observeConversationsForWorkspace(initialWs.id)

            // Observe RonovaServerStore for workspace metadata & sources & server connection
            ronovaServerStore?.let { store ->
                launch {
                    var lastConnectedUrl = ""
                    var wasConnected = false
                    store.state.collect { serverState ->
                        _uiState.update { state ->
                            state.copy(
                                workspaceMetadataById = serverState.workspaceMetadataById,
                                workspaceSourcesById = serverState.workspaceSourcesById,
                                workspaceMapsById = serverState.workspaceMapsById
                            )
                        }
                        if (serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                            if (!wasConnected || serverState.serverBaseUrl != lastConnectedUrl) {
                                wasConnected = true
                                lastConnectedUrl = serverState.serverBaseUrl
                                syncWorkspacesFromServer()
                            }
                        } else {
                            wasConnected = false
                        }
                    }
                }
            }

            // Observe public OR private workspaces strictly based on vault lock state
            launch {
                combine(
                    _isVaultUnlocked,
                    workspaceRepository.publicWorkspaces,
                    workspaceRepository.privateWorkspaces
                ) { unlocked, pubList, privList ->
                    unlocked to if (unlocked) privList else pubList
                }.collect { (unlocked, list) ->
                    val currentId = _uiState.value.currentWorkspace?.id
                    val preferredDefaultId = if (unlocked) {
                        AppDatabase.DEFAULT_VAULT_WORKSPACE_ID
                    } else {
                        AppDatabase.DEFAULT_WORKSPACE_ID
                    }
                    val selected = list.firstOrNull { it.id == currentId }
                        ?: list.firstOrNull { it.id == preferredDefaultId }
                        ?: list.firstOrNull()
                    _uiState.update { state ->
                        state.copy(
                            isVaultUnlocked = unlocked,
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

    fun setVaultUnlocked(unlocked: Boolean) {
        viewModelScope.launch {
            if (unlocked) {
                silverPlaceSseJob?.cancel()
                sourcePollingJob?.cancel()
                val vaultWs = workspaceRepository.ensureDefaultVaultWorkspace()
                _isVaultUnlocked.value = true
                _uiState.update {
                    it.copy(
                        isVaultUnlocked = true,
                        currentWorkspace = vaultWs
                    )
                }
                observeConversationsForWorkspace(vaultWs.id)
            } else {
                val savedActiveWsId = ronovaServerStore?.state?.value?.activeWorkspaceId.orEmpty()
                val publicWs = if (savedActiveWsId.isNotBlank()) {
                    workspaceRepository.getWorkspace(savedActiveWsId)?.takeIf { !it.isPrivate }
                } else {
                    null
                } ?: workspaceRepository.ensureDefaultWorkspace()
                _isVaultUnlocked.value = false
                _uiState.update {
                    it.copy(
                        isVaultUnlocked = false,
                        currentWorkspace = publicWs
                    )
                }
                observeConversationsForWorkspace(publicWs.id)
            }
        }
    }

    suspend fun getPublicWorkspacesSnapshot(): List<Workspace> {
        workspaceRepository.ensureDefaultWorkspace()
        return workspaceRepository.publicWorkspaces.first()
    }

    suspend fun getPrivateWorkspacesSnapshot(): List<Workspace> {
        workspaceRepository.ensureDefaultVaultWorkspace()
        return workspaceRepository.privateWorkspaces.first()
    }

    fun moveConversationToWorkspace(
        conversationId: String,
        targetWorkspaceId: String,
        onMoved: (() -> Unit)? = null
    ) {
        viewModelScope.launch {
            val targetWs = workspaceRepository.getWorkspace(targetWorkspaceId) ?: return@launch
            conversationRepository.moveConversationToWorkspace(conversationId, targetWs.id)
            if (targetWs.isPrivate) {
                ronovaServerStore?.saveChatMemorySettings(
                    conversationId = conversationId,
                    excludeFromMemory = true,
                    pinnedNote = ""
                )
            }
            val currentWsId = _uiState.value.currentWorkspace?.id
            if (!currentWsId.isNullOrBlank()) {
                observeConversationsForWorkspace(currentWsId)
            }
            observedDetailWorkspaceId?.let { detailId ->
                observeDetailWorkspace(detailId)
            }
            onMoved?.invoke()
        }
    }

    fun createPrivateWorkspaceAndMove(
        name: String,
        conversationId: String,
        onCompleted: ((Workspace) -> Unit)? = null
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        viewModelScope.launch {
            val created = workspaceRepository.createWorkspace(
                name = cleanName,
                isPrivate = true
            )
            ronovaServerStore?.saveWorkspaceMetadata(
                WorkspaceMetadata(
                    localWorkspaceId = created.id,
                    serverWorkspaceId = "",
                    name = created.name,
                    iconKey = WorkspaceIconKey.LAYERS,
                    colorKey = WorkspaceColorKey.CRIMSON,
                    systemPrompt = "",
                    strictMemoryIsolation = true,
                    updatedAtMs = created.createdAt
                )
            )
            conversationRepository.moveConversationToWorkspace(conversationId, created.id)
            ronovaServerStore?.saveChatMemorySettings(
                conversationId = conversationId,
                excludeFromMemory = true,
                pinnedNote = ""
            )
            if (_isVaultUnlocked.value) {
                _uiState.update { it.copy(currentWorkspace = created) }
                observeConversationsForWorkspace(created.id)
            }
            onCompleted?.invoke(created)
        }
    }

    fun selectWorkspace(workspace: Workspace) {
        if (!workspace.isPrivate) {
            ronovaServerStore?.saveActiveWorkspaceId(workspace.id)
        }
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

    fun clearIndexingStatusMessage() {
        _uiState.update { it.copy(indexingStatusMessage = null) }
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
        isPrivate: Boolean? = null,
        onCreated: ((Workspace) -> Unit)? = null
    ) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val cleanPrompt = systemPrompt.trim()
        viewModelScope.launch {
            val effectiveIsPrivate = isPrivate ?: _isVaultUnlocked.value
            val localId = UUID.randomUUID().toString()
            val serverState = ronovaServerStore?.state?.value
            val remoteDto = if (!effectiveIsPrivate &&
                serverState != null &&
                serverState.isConnected &&
                serverState.serverBaseUrl.isNotBlank()
            ) {
                workspaceApiClient.createWorkspace(
                    baseUrl = serverState.serverBaseUrl,
                    name = cleanName,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = cleanPrompt,
                    strictMemoryIsolation = true,
                    username = serverState.username,
                    pin = serverState.pin,
                    id = localId
                ).getOrNull()
            } else {
                null
            }

            val canonicalId = if (effectiveIsPrivate) {
                localId
            } else {
                remoteDto?.id?.takeIf { it.isNotBlank() } ?: localId
            }
            val resolvedName = if (effectiveIsPrivate) {
                cleanName
            } else {
                remoteDto?.name?.takeIf { it.isNotBlank() } ?: cleanName
            }
            val now = System.currentTimeMillis()
            val updatedAtMs = if (effectiveIsPrivate) now else (remoteDto?.updatedAtMs?.takeIf { it > 0L } ?: now)
            val createdAtMs = if (effectiveIsPrivate) now else (remoteDto?.createdAtMs?.takeIf { it > 0L } ?: updatedAtMs)

            val created = workspaceRepository.upsertWorkspaceWithId(
                id = canonicalId,
                name = resolvedName,
                createdAt = createdAtMs,
                isPrivate = effectiveIsPrivate
            )
            ronovaServerStore?.saveWorkspaceMetadata(
                WorkspaceMetadata(
                    localWorkspaceId = created.id,
                    serverWorkspaceId = if (effectiveIsPrivate) "" else remoteDto?.id.orEmpty(),
                    name = created.name,
                    iconKey = if (effectiveIsPrivate) iconKey else (remoteDto?.iconKey ?: iconKey),
                    colorKey = if (effectiveIsPrivate) colorKey else (remoteDto?.colorKey ?: colorKey),
                    systemPrompt = if (effectiveIsPrivate) {
                        cleanPrompt
                    } else {
                        remoteDto?.systemPrompt?.ifBlank { cleanPrompt } ?: cleanPrompt
                    },
                    strictMemoryIsolation = if (effectiveIsPrivate) {
                        true
                    } else {
                        remoteDto?.strictMemoryIsolation ?: true
                    },
                    updatedAtMs = updatedAtMs
                )
            )
            if (!effectiveIsPrivate) {
                ronovaServerStore?.saveActiveWorkspaceId(created.id)
            }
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
            val isPrivate = target.isPrivate || isWorkspacePrivate(target.id)
            val updated = workspaceRepository.updateWorkspaceName(target.id, cleanName)
                ?: target.copy(name = cleanName)
            val existingMeta = _uiState.value.workspaceMetadataById[target.id]
            val now = System.currentTimeMillis()
            val nextMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = target.id)).copy(
                name = cleanName,
                iconKey = icon,
                colorKey = color,
                systemPrompt = prompt,
                strictMemoryIsolation = if (isPrivate) true else (existingMeta?.strictMemoryIsolation ?: true),
                serverWorkspaceId = if (isPrivate) "" else (existingMeta?.serverWorkspaceId.orEmpty()),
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
            if (!isPrivate) {
                patchRemoteWorkspaceIfConnected(target.id, nextMeta)
            }
        }
    }

    fun updateWorkspaceSystemPrompt(workspaceId: String, systemPrompt: String) {
        val cleanPrompt = systemPrompt.trim()
        val existingMeta = _uiState.value.workspaceMetadataById[workspaceId]
        val wsName = _uiState.value.workspaces.firstOrNull { it.id == workspaceId }?.name.orEmpty()
        viewModelScope.launch {
            val isPrivate = isWorkspacePrivate(workspaceId)
            val nextMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = workspaceId, name = wsName)).copy(
                systemPrompt = cleanPrompt,
                strictMemoryIsolation = if (isPrivate) true else (existingMeta?.strictMemoryIsolation ?: true),
                serverWorkspaceId = if (isPrivate) "" else (existingMeta?.serverWorkspaceId.orEmpty()),
                updatedAtMs = System.currentTimeMillis()
            )
            ronovaServerStore?.saveWorkspaceMetadata(nextMeta)
            if (!isPrivate) {
                patchRemoteWorkspaceIfConnected(workspaceId, nextMeta)
            }
        }
    }

    fun updateWorkspaceStrictIsolation(workspaceId: String, enabled: Boolean) {
        val existingMeta = _uiState.value.workspaceMetadataById[workspaceId]
        val wsName = _uiState.value.workspaces.firstOrNull { it.id == workspaceId }?.name.orEmpty()
        viewModelScope.launch {
            val isPrivate = isWorkspacePrivate(workspaceId)
            val effectiveEnabled = if (isPrivate) true else enabled
            val nextMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = workspaceId, name = wsName)).copy(
                strictMemoryIsolation = effectiveEnabled,
                serverWorkspaceId = if (isPrivate) "" else (existingMeta?.serverWorkspaceId.orEmpty()),
                updatedAtMs = System.currentTimeMillis()
            )
            ronovaServerStore?.saveWorkspaceMetadata(nextMeta)
            if (!isPrivate) {
                patchRemoteWorkspaceIfConnected(workspaceId, nextMeta)
            }
        }
    }

    fun deleteWorkspace(workspace: Workspace, onDeleted: (() -> Unit)? = null) {
        if (workspace.id == AppDatabase.DEFAULT_WORKSPACE_ID ||
            workspace.id == AppDatabase.DEFAULT_VAULT_WORKSPACE_ID
        ) return
        viewModelScope.launch {
            val wasPrivate = workspace.isPrivate || isWorkspacePrivate(workspace.id)
            val meta = _uiState.value.workspaceMetadataById[workspace.id]
            val serverState = ronovaServerStore?.state?.value
            val remoteId = meta?.serverWorkspaceId?.takeIf { it.isNotBlank() } ?: workspace.id

            conversationRepository.deleteConversationsForWorkspace(workspace.id)
            workspaceRepository.deleteWorkspace(workspace.id)
            ronovaServerStore?.removeWorkspaceMetadataAndSources(workspace.id)

            val fallback = if (_isVaultUnlocked.value || wasPrivate) {
                workspaceRepository.ensureDefaultVaultWorkspace()
            } else {
                workspaceRepository.ensureDefaultWorkspace()
            }
            if (_uiState.value.currentWorkspace?.id == workspace.id) {
                selectWorkspace(fallback)
            }
            onDeleted?.invoke()

            if (!wasPrivate && ronovaServerStore != null) {
                if (serverState != null && serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                    val result = workspaceApiClient.deleteWorkspace(
                        baseUrl = serverState.serverBaseUrl,
                        workspaceId = remoteId,
                        username = serverState.username,
                        pin = serverState.pin
                    )
                    if (result.isFailure) {
                        ronovaServerStore.enqueuePendingDelete(
                            PendingDeleteAction(
                                id = "ws:$remoteId:${System.nanoTime()}",
                                type = PendingDeleteType.WORKSPACE,
                                targetId = remoteId
                            )
                        )
                    }
                } else {
                    ronovaServerStore.enqueuePendingDelete(
                        PendingDeleteAction(
                            id = "ws:$remoteId:${System.nanoTime()}",
                            type = PendingDeleteType.WORKSPACE,
                            targetId = remoteId
                        )
                    )
                }
            }
        }
    }

    suspend fun flushPendingDeletes(): Boolean = pendingDeleteMutex.withLock {
        val store = ronovaServerStore ?: return@withLock true
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            return@withLock false
        }
        val snapshot = store.state.value.pendingDeletes
        if (snapshot.isEmpty()) return@withLock true

        var allSucceeded = true
        for (action in snapshot) {
            val result = when (action.type) {
                PendingDeleteType.CHAT -> workspaceApiClient.deleteChat(
                    baseUrl = serverState.serverBaseUrl,
                    chatId = action.targetId,
                    username = serverState.username,
                    pin = serverState.pin
                )
                PendingDeleteType.SOURCE -> {
                    if (action.parentWorkspaceId.isBlank()) {
                        Result.success(Unit)
                    } else {
                        workspaceApiClient.deleteWorkspaceSource(
                            baseUrl = serverState.serverBaseUrl,
                            workspaceId = action.parentWorkspaceId,
                            sourceId = action.targetId,
                            username = serverState.username,
                            pin = serverState.pin
                        )
                    }
                }
                PendingDeleteType.WORKSPACE -> workspaceApiClient.deleteWorkspace(
                    baseUrl = serverState.serverBaseUrl,
                    workspaceId = action.targetId,
                    username = serverState.username,
                    pin = serverState.pin
                )
            }
            if (result.isSuccess) {
                store.removePendingDelete(action.id)
            } else {
                allSucceeded = false
            }
        }
        allSucceeded
    }

    private suspend fun patchRemoteWorkspaceIfConnected(
        localWorkspaceId: String,
        metadata: WorkspaceMetadata
    ) {
        if (isWorkspacePrivate(localWorkspaceId)) return
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val resolvedName = metadata.name.ifBlank {
            workspaceRepository.getWorkspace(localWorkspaceId)?.name
                ?: _uiState.value.workspaces.firstOrNull { it.id == localWorkspaceId }?.name
                ?: "Workspace"
        }
        val remoteId = metadata.serverWorkspaceId.takeIf { it.isNotBlank() }
        if (remoteId == null) {
            if (localWorkspaceId == AppDatabase.DEFAULT_WORKSPACE_ID) return
            syncLocalWorkspaceToServer(localWorkspaceId = localWorkspaceId, forceCreate = true)
            return
        }

        val patchResult = workspaceApiClient.updateWorkspace(
            baseUrl = serverState.serverBaseUrl,
            workspaceId = remoteId,
            name = resolvedName,
            iconKey = metadata.iconKey,
            colorKey = metadata.colorKey,
            systemPrompt = metadata.systemPrompt,
            strictMemoryIsolation = metadata.strictMemoryIsolation,
            username = serverState.username,
            pin = serverState.pin
        )
        if (patchResult.exceptionOrNull() is WorkspaceNotFoundException) {
            syncLocalWorkspaceToServer(localWorkspaceId = localWorkspaceId, forceCreate = true)
        }
    }

    fun syncWorkspacesFromServer() {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSyncingWorkspaces = true) }
            try {
                // Flush queued offline deletes FIRST so deleted items never reappear on merge
                flushPendingDeletes()

                val latestServerState = store.state.value
                if (!latestServerState.isConnected || latestServerState.serverBaseUrl.isBlank()) {
                    return@launch
                }
                val remoteResult = workspaceApiClient.fetchWorkspaces(
                    baseUrl = latestServerState.serverBaseUrl,
                    username = latestServerState.username,
                    pin = latestServerState.pin
                )
                val pendingDeletedWorkspaceIds = store.state.value.pendingDeletes
                    .filter { it.type == PendingDeleteType.WORKSPACE }
                    .mapTo(mutableSetOf()) { it.targetId }
                val privateIds = workspaceRepository.privateWorkspaces.first().mapTo(mutableSetOf()) { it.id } +
                    AppDatabase.DEFAULT_VAULT_WORKSPACE_ID
                val remoteList = remoteResult.getOrNull()
                    ?.filterNot { it.id in pendingDeletedWorkspaceIds || it.id in privateIds }
                if (remoteList != null) {
                    val currentLocal = workspaceRepository.publicWorkspaces.first()
                    val existingMeta = store.state.value.workspaceMetadataById
                    val matchedLocalIds = mutableSetOf<String>()
                    val syncedRemoteIds = remoteList.mapTo(mutableSetOf()) { it.id }

                    for (remote in remoteList) {
                        val matchedLocal = currentLocal.firstOrNull { localWs ->
                            localWs.id !in matchedLocalIds && (
                                localWs.id == remote.id ||
                                    existingMeta[localWs.id]?.serverWorkspaceId == remote.id ||
                                    (localWs.id != AppDatabase.DEFAULT_WORKSPACE_ID &&
                                        localWs.name.equals(remote.name, ignoreCase = true))
                                )
                        }
                        val targetLocalId = if (matchedLocal != null) {
                            matchedLocalIds.add(matchedLocal.id)
                            if (matchedLocal.id == AppDatabase.DEFAULT_WORKSPACE_ID) {
                                matchedLocal.id
                            } else {
                                remote.id
                            }
                        } else {
                            remote.id
                        }
                        val prevMeta = matchedLocal?.let { existingMeta[it.id] }
                        val mergedMeta = WorkspaceMetadata(
                            localWorkspaceId = targetLocalId,
                            serverWorkspaceId = remote.id,
                            name = remote.name,
                            iconKey = remote.iconKey,
                            colorKey = remote.colorKey,
                            systemPrompt = remote.systemPrompt.ifBlank { prevMeta?.systemPrompt.orEmpty() },
                            strictMemoryIsolation = remote.strictMemoryIsolation,
                            updatedAtMs = remote.updatedAtMs.takeIf { it > 0L }
                                ?: matchedLocal?.createdAt
                                ?: System.currentTimeMillis()
                        )
                        val createdAt = remote.createdAtMs.takeIf { it > 0L }
                            ?: matchedLocal?.createdAt
                            ?: System.currentTimeMillis()

                        if (matchedLocal != null) {
                            reconcileLocalWorkspaceId(
                                oldLocalId = matchedLocal.id,
                                canonicalId = targetLocalId,
                                name = remote.name,
                                createdAtMs = createdAt,
                                updatedMetadata = mergedMeta
                            )
                        } else {
                            val inserted = workspaceRepository.upsertWorkspaceWithId(
                                id = remote.id,
                                name = remote.name,
                                createdAt = createdAt,
                                isPrivate = false
                            )
                            store.saveWorkspaceMetadata(mergedMeta.copy(localWorkspaceId = inserted.id))
                        }
                    }

                    // Push ONLY public unsynced local workspaces up to ronova-server (NEVER Private Vault!)
                    val localAfterPull = workspaceRepository.publicWorkspaces.first()
                    for (localWs in localAfterPull) {
                        if (localWs.id == AppDatabase.DEFAULT_WORKSPACE_ID || localWs.isPrivate) continue
                        val meta = store.state.value.metadataForWorkspace(localWs.id)
                        val alreadyOnServer = localWs.id in syncedRemoteIds ||
                            (meta?.serverWorkspaceId?.takeIf { it.isNotBlank() }?.let { it in syncedRemoteIds } == true)
                        if (!alreadyOnServer) {
                            syncLocalWorkspaceToServer(localWorkspaceId = localWs.id, forceCreate = true)
                        }
                    }
                }
            } finally {
                _uiState.update { it.copy(isSyncingWorkspaces = false) }
            }
        }
    }

    fun refreshWorkspaceSources(localWorkspaceId: String) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
        viewModelScope.launch {
            if (isWorkspacePrivate(localWorkspaceId)) return@launch
            flushPendingDeletes()
            workspaceApiClient.fetchWorkspaceSources(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = remoteId,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { sources ->
                val pendingDeletedSourceIds = store.state.value.pendingDeletes
                    .filter {
                        it.type == PendingDeleteType.SOURCE &&
                            (it.parentWorkspaceId == remoteId || it.parentWorkspaceId == localWorkspaceId)
                    }
                    .mapTo(mutableSetOf()) { it.targetId }
                val filtered = sources.filterNot { it.id in pendingDeletedSourceIds }
                store.saveWorkspaceSources(localWorkspaceId, filtered)
                syncFallbackProgressFromSources(filtered)
                if (filtered.any { it.status == SourceIndexStatus.INDEXING || it.status == SourceIndexStatus.QUEUED }) {
                    startSilverPlaceProgressStream(localWorkspaceId)
                    if (filtered.any { it.status == SourceIndexStatus.INDEXING }) {
                        scheduleSourceIndexingPoll(localWorkspaceId)
                    }
                }
            }
            workspaceApiClient.fetchWorkspaceMap(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = remoteId,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { entries ->
                store.saveWorkspaceMap(localWorkspaceId, entries)
            }
        }
    }

    private fun startSilverPlaceProgressStream(
        localWorkspaceId: String,
        forceRestart: Boolean = false
    ) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) return
        val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
        val streamKey = "${serverState.serverBaseUrl}|$localWorkspaceId|$remoteId"
        if (!forceRestart && silverPlaceSseJob?.isActive == true && silverPlaceSseWorkspaceKey == streamKey) {
            return
        }
        silverPlaceSseJob?.cancel()
        silverPlaceSseWorkspaceKey = streamKey
        silverPlaceSseJob = viewModelScope.launch {
            if (isWorkspacePrivate(localWorkspaceId)) return@launch
            try {
                workspaceApiClient.observeSilverPlaceProgress(
                    baseUrl = serverState.serverBaseUrl,
                    workspaceId = remoteId,
                    username = serverState.username,
                    pin = serverState.pin
                ).collect { evt ->
                    applySilverPlaceProgressEvent(localWorkspaceId, evt)
                }
            } finally {
                if (silverPlaceSseWorkspaceKey == streamKey) {
                    silverPlaceSseWorkspaceKey = null
                }
            }
        }
    }

    private fun syncFallbackProgressFromSources(sources: List<WorkspaceSourceItem>) {
        if (sources.isEmpty()) return
        _uiState.update { state ->
            val updated = state.sourceProgressById.toMutableMap()
            for (source in sources) {
                when (source.status) {
                    SourceIndexStatus.INDEXING -> {
                        val fallback = source.toFallbackProgressEvent()
                        if (fallback != null) {
                            updated[source.id] = fallback
                        }
                    }
                    SourceIndexStatus.INDEXED,
                    SourceIndexStatus.FAILED,
                    SourceIndexStatus.QUEUED -> {
                        updated.remove(source.id)
                    }
                }
            }
            state.copy(sourceProgressById = updated)
        }
    }

    fun applySilverPlaceProgressEvent(
        localWorkspaceId: String,
        event: SilverPlaceProgressEvent
    ) {
        val store = ronovaServerStore ?: return
        val currentSources = store.state.value.sourcesForWorkspace(localWorkspaceId)
        val matchedSource = when {
            event.sourceId.isNotBlank() -> currentSources.firstOrNull { it.id == event.sourceId }
            else -> null
        } ?: when {
            event.filename.isNotBlank() -> currentSources.firstOrNull {
                it.filename.equals(event.filename, ignoreCase = true)
            }
            else -> null
        } ?: if (event.sourceId.isBlank() && event.filename.isBlank()) {
            currentSources.singleOrNull { it.status == SourceIndexStatus.INDEXING }
                ?: currentSources.singleOrNull { it.status == SourceIndexStatus.QUEUED }
        } else {
            null
        }

        val targetSourceId = matchedSource?.id ?: event.sourceId
        var completedSourceTransition = false
        var allFinishedInWorkspace = false

        if (matchedSource != null) {
            val resolvedError = when (event.status) {
                SourceIndexStatus.FAILED -> event.errorMessage ?: matchedSource.errorMessage
                SourceIndexStatus.INDEXED -> null
                else -> matchedSource.errorMessage
            }
            val updatedSource = matchedSource.copy(
                status = event.status,
                errorMessage = resolvedError,
                progressPercent = if (event.status == SourceIndexStatus.INDEXING) {
                    event.resolvedPercent ?: matchedSource.progressPercent
                } else {
                    null
                },
                processedCount = if (event.status == SourceIndexStatus.INDEXING) {
                    event.processed.takeIf { it > 0 || event.total > 0 } ?: matchedSource.processedCount
                } else {
                    null
                },
                totalCount = if (event.status == SourceIndexStatus.INDEXING) {
                    event.total.takeIf { it > 0 } ?: matchedSource.totalCount
                } else {
                    null
                },
                currentEntry = if (event.status == SourceIndexStatus.INDEXING) {
                    event.currentEntry.takeIf { it.isNotBlank() } ?: matchedSource.currentEntry
                } else {
                    null
                }
            )
            val updatedList = currentSources.map {
                if (it.id == matchedSource.id) updatedSource else it
            }
            store.saveWorkspaceSources(localWorkspaceId, updatedList)
            completedSourceTransition = event.status == SourceIndexStatus.INDEXED ||
                event.status == SourceIndexStatus.FAILED
            allFinishedInWorkspace = updatedList.none {
                it.status == SourceIndexStatus.INDEXING || it.status == SourceIndexStatus.QUEUED
            }
        } else {
            completedSourceTransition = event.status == SourceIndexStatus.INDEXED ||
                event.status == SourceIndexStatus.FAILED
        }

        _uiState.update { state ->
            val updatedProgress = state.sourceProgressById.toMutableMap()
            if (targetSourceId.isNotBlank()) {
                if (event.status == SourceIndexStatus.INDEXING) {
                    updatedProgress[targetSourceId] = event
                } else {
                    updatedProgress.remove(targetSourceId)
                }
            }
            val nextIndexingIds = if (completedSourceTransition && allFinishedInWorkspace) {
                state.indexingWorkspaceIds - localWorkspaceId
            } else {
                state.indexingWorkspaceIds
            }
            val nextStatusMessage = if (completedSourceTransition && allFinishedInWorkspace) {
                val hasErrors = store.state.value.sourcesForWorkspace(localWorkspaceId)
                    .any { it.status == SourceIndexStatus.FAILED }
                if (hasErrors) {
                    "SilverPlace indexing finished with errors."
                } else {
                    "SilverPlace indexing complete."
                }
            } else {
                state.indexingStatusMessage
            }
            state.copy(
                sourceProgressById = updatedProgress,
                indexingWorkspaceIds = nextIndexingIds,
                indexingStatusMessage = nextStatusMessage
            )
        }

        if (completedSourceTransition) {
            val serverState = store.state.value
            if (serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
                viewModelScope.launch {
                    workspaceApiClient.fetchWorkspaceMap(
                        baseUrl = serverState.serverBaseUrl,
                        workspaceId = remoteId,
                        username = serverState.username,
                        pin = serverState.pin
                    ).onSuccess { entries ->
                        store.saveWorkspaceMap(localWorkspaceId, entries)
                    }
                }
            }
        }
    }

    private fun scheduleSourceIndexingPoll(
        localWorkspaceId: String,
        waitForQueued: Boolean = false
    ) {
        sourcePollingJob?.cancel()
        sourcePollingJob = viewModelScope.launch {
            var completedNaturally = false
            try {
                var consecutiveFailures = 0
                repeat(120) {
                    delay(3_000L)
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
                        consecutiveFailures = 0
                        val pendingDeletedSourceIds = store.state.value.pendingDeletes
                            .filter {
                                it.type == PendingDeleteType.SOURCE &&
                                    (it.parentWorkspaceId == remoteId || it.parentWorkspaceId == localWorkspaceId)
                            }
                            .mapTo(mutableSetOf()) { it.targetId }
                        val filtered = sources.filterNot { it.id in pendingDeletedSourceIds }
                        store.saveWorkspaceSources(localWorkspaceId, filtered)
                        syncFallbackProgressFromSources(filtered)
                        val stillActive = if (waitForQueued) {
                            filtered.any { it.status == SourceIndexStatus.QUEUED || it.status == SourceIndexStatus.INDEXING }
                        } else {
                            filtered.any { it.status == SourceIndexStatus.INDEXING }
                        }
                        if (!stillActive) {
                            workspaceApiClient.fetchWorkspaceMap(
                                baseUrl = serverState.serverBaseUrl,
                                workspaceId = remoteId,
                                username = serverState.username,
                                pin = serverState.pin
                            ).onSuccess { entries ->
                                store.saveWorkspaceMap(localWorkspaceId, entries)
                            }
                            completedNaturally = true
                            return@launch
                        }
                    }.onFailure {
                        consecutiveFailures += 1
                        if (consecutiveFailures >= 3) return@launch
                    }
                }
            } finally {
                if (waitForQueued) {
                    _uiState.update {
                        it.copy(
                            indexingWorkspaceIds = it.indexingWorkspaceIds - localWorkspaceId,
                            indexingStatusMessage = if (completedNaturally) {
                                "SilverPlace indexing complete."
                            } else {
                                it.indexingStatusMessage
                            }
                        )
                    }
                }
            }
        }
    }

    fun triggerWorkspaceIndexing(localWorkspaceId: String) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            _uiState.update { it.copy(workspaceErrorMessage = "Connect to Ronova Server to index sources.") }
            return
        }
        viewModelScope.launch {
            if (isWorkspacePrivate(localWorkspaceId)) return@launch
            _uiState.update {
                it.copy(
                    indexingWorkspaceIds = it.indexingWorkspaceIds + localWorkspaceId,
                    workspaceErrorMessage = null
                )
            }
            var effectiveLocalId = localWorkspaceId
            try {
                var (syncedLocalId, remoteId) = syncLocalWorkspaceToServer(
                    localWorkspaceId = localWorkspaceId,
                    forceCreate = false
                )
                effectiveLocalId = syncedLocalId
                if (effectiveLocalId != localWorkspaceId) {
                    _uiState.update {
                        it.copy(
                            indexingWorkspaceIds = (it.indexingWorkspaceIds - localWorkspaceId) + effectiveLocalId
                        )
                    }
                }
                startSilverPlaceProgressStream(effectiveLocalId, forceRestart = true)
                var triggerResult = workspaceApiClient.triggerSilverPlace(
                    baseUrl = serverState.serverBaseUrl,
                    workspaceId = remoteId,
                    username = serverState.username,
                    pin = serverState.pin,
                    onProgressEvent = { evt ->
                        applySilverPlaceProgressEvent(effectiveLocalId, evt)
                    }
                )
                val firstErr = triggerResult.exceptionOrNull()
                if (firstErr is WorkspaceNotFoundException ||
                    firstErr?.message?.contains("404") == true
                ) {
                    val resynced = syncLocalWorkspaceToServer(
                        localWorkspaceId = effectiveLocalId,
                        forceCreate = true
                    )
                    effectiveLocalId = resynced.first
                    remoteId = resynced.second
                    triggerResult = workspaceApiClient.triggerSilverPlace(
                        baseUrl = serverState.serverBaseUrl,
                        workspaceId = remoteId,
                        username = serverState.username,
                        pin = serverState.pin,
                        onProgressEvent = { evt ->
                            applySilverPlaceProgressEvent(effectiveLocalId, evt)
                        }
                    )
                }

                triggerResult.onSuccess { statusOpt ->
                    statusOpt?.let { store.saveIndexingStatus(it) }
                    _uiState.update {
                        it.copy(
                            indexingWorkspaceIds = it.indexingWorkspaceIds + effectiveLocalId,
                            indexingStatusMessage = "SilverPlace indexing triggered."
                        )
                    }
                    val immediateSources = workspaceApiClient.fetchWorkspaceSources(
                        baseUrl = serverState.serverBaseUrl,
                        workspaceId = remoteId,
                        username = serverState.username,
                        pin = serverState.pin
                    ).getOrNull()
                    if (immediateSources != null) {
                        store.saveWorkspaceSources(effectiveLocalId, immediateSources)
                        syncFallbackProgressFromSources(immediateSources)
                        val stillPending = immediateSources.any {
                            it.status == SourceIndexStatus.QUEUED || it.status == SourceIndexStatus.INDEXING
                        }
                        if (stillPending) {
                            startSilverPlaceProgressStream(effectiveLocalId)
                            scheduleSourceIndexingPoll(effectiveLocalId, waitForQueued = true)
                        } else {
                            workspaceApiClient.fetchWorkspaceMap(
                                baseUrl = serverState.serverBaseUrl,
                                workspaceId = remoteId,
                                username = serverState.username,
                                pin = serverState.pin
                            ).onSuccess { entries ->
                                store.saveWorkspaceMap(effectiveLocalId, entries)
                            }
                            _uiState.update {
                                it.copy(
                                    indexingWorkspaceIds = it.indexingWorkspaceIds - effectiveLocalId,
                                    indexingStatusMessage = "SilverPlace indexing complete."
                                )
                            }
                        }
                    } else {
                        startSilverPlaceProgressStream(effectiveLocalId)
                        scheduleSourceIndexingPoll(effectiveLocalId, waitForQueued = true)
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            indexingWorkspaceIds = it.indexingWorkspaceIds - effectiveLocalId - localWorkspaceId,
                            workspaceErrorMessage = err.message ?: "Unable to start indexing."
                        )
                    }
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        indexingWorkspaceIds = it.indexingWorkspaceIds - effectiveLocalId - localWorkspaceId,
                        workspaceErrorMessage = e.message ?: "Unable to start indexing."
                    )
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
            if (isWorkspacePrivate(localWorkspaceId)) return@launch
            _uiState.update { it.copy(isUploadingSource = true, workspaceErrorMessage = null) }
            try {
                var (effectiveLocalId, remoteId) = syncLocalWorkspaceToServer(
                    localWorkspaceId = localWorkspaceId,
                    forceCreate = false
                )
                val wsName = resolveWorkspaceName(effectiveLocalId)
                var uploadResult = workspaceApiClient.uploadWorkspaceSource(
                    baseUrl = serverState.serverBaseUrl,
                    workspaceId = remoteId,
                    filename = filename,
                    mimeType = mimeType,
                    bytes = bytes,
                    username = serverState.username,
                    pin = serverState.pin,
                    workspaceName = wsName
                )

                val firstError = uploadResult.exceptionOrNull()
                if (firstError is WorkspaceNotFoundException ||
                    firstError?.message?.contains("404") == true
                ) {
                    val resynced = syncLocalWorkspaceToServer(
                        localWorkspaceId = effectiveLocalId,
                        forceCreate = true
                    )
                    effectiveLocalId = resynced.first
                    remoteId = resynced.second
                    val resyncedName = resolveWorkspaceName(effectiveLocalId)
                    uploadResult = workspaceApiClient.uploadWorkspaceSource(
                        baseUrl = serverState.serverBaseUrl,
                        workspaceId = remoteId,
                        filename = filename,
                        mimeType = mimeType,
                        bytes = bytes,
                        username = serverState.username,
                        pin = serverState.pin,
                        workspaceName = resyncedName
                    )
                }

                uploadResult.onSuccess { uploaded ->
                    val normalizedUploaded = if (uploaded.workspaceId != effectiveLocalId) {
                        uploaded.copy(workspaceId = effectiveLocalId)
                    } else {
                        uploaded
                    }
                    val current = store.state.value.sourcesForWorkspace(effectiveLocalId)
                    val updated = (listOf(normalizedUploaded) + current.filterNot { it.id == normalizedUploaded.id })
                    store.saveWorkspaceSources(effectiveLocalId, updated)
                    syncFallbackProgressFromSources(updated)
                    if (normalizedUploaded.status == SourceIndexStatus.INDEXING) {
                        startSilverPlaceProgressStream(effectiveLocalId)
                        scheduleSourceIndexingPoll(effectiveLocalId)
                    } else if (normalizedUploaded.isZipArchive) {
                        workspaceApiClient.fetchWorkspaceMap(
                            baseUrl = serverState.serverBaseUrl,
                            workspaceId = remoteId,
                            username = serverState.username,
                            pin = serverState.pin
                        ).onSuccess { entries ->
                            store.saveWorkspaceMap(effectiveLocalId, entries)
                        }
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(workspaceErrorMessage = err.message ?: "Unable to upload source file.")
                    }
                }
            } finally {
                _uiState.update { it.copy(isUploadingSource = false) }
            }
        }
    }

    fun deleteWorkspaceSource(localWorkspaceId: String, sourceId: String) {
        val store = ronovaServerStore ?: return
        val serverState = store.state.value
        val remoteId = resolveRemoteWorkspaceId(localWorkspaceId)
        val existing = store.state.value.sourcesForWorkspace(localWorkspaceId)
        store.saveWorkspaceSources(localWorkspaceId, existing.filterNot { it.id == sourceId })
        viewModelScope.launch {
            if (isWorkspacePrivate(localWorkspaceId)) return@launch
            if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
                store.enqueuePendingDelete(
                    PendingDeleteAction(
                        id = "src:$remoteId:$sourceId",
                        type = PendingDeleteType.SOURCE,
                        targetId = sourceId,
                        parentWorkspaceId = remoteId
                    )
                )
                return@launch
            }
            val result = workspaceApiClient.deleteWorkspaceSource(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = remoteId,
                sourceId = sourceId,
                username = serverState.username,
                pin = serverState.pin
            )
            if (result.isFailure) {
                store.enqueuePendingDelete(
                    PendingDeleteAction(
                        id = "src:$remoteId:$sourceId",
                        type = PendingDeleteType.SOURCE,
                        targetId = sourceId,
                        parentWorkspaceId = remoteId
                    )
                )
            }
        }
    }

    private fun resolveRemoteWorkspaceId(localWorkspaceId: String): String {
        val meta = ronovaServerStore?.state?.value?.metadataForWorkspace(localWorkspaceId)
        return meta?.serverWorkspaceId?.takeIf { it.isNotBlank() } ?: localWorkspaceId
    }

    private suspend fun resolveWorkspaceName(localWorkspaceId: String): String {
        val ws = workspaceRepository.getWorkspace(localWorkspaceId)
        val meta = ronovaServerStore?.state?.value?.metadataForWorkspace(localWorkspaceId)
        return ws?.name?.takeIf { it.isNotBlank() }
            ?: meta?.name?.takeIf { it.isNotBlank() }
            ?: "Workspace"
    }

    /**
     * Ensures [localWorkspaceId] exists on ronova-server, returning Pair(effectiveLocalId, remoteId).
     * When [forceCreate] is false, skips network calls if a non-blank `serverWorkspaceId` is cached.
     * When the server returns a canonical `id`, reconciles Room + RonovaServerStore to that ID.
     */
    private suspend fun syncLocalWorkspaceToServer(
        localWorkspaceId: String,
        forceCreate: Boolean
    ): Pair<String, String> {
        if (isWorkspacePrivate(localWorkspaceId)) return localWorkspaceId to localWorkspaceId
        val store = ronovaServerStore ?: return localWorkspaceId to localWorkspaceId
        val existingMeta = store.state.value.metadataForWorkspace(localWorkspaceId)
        val existingRemote = existingMeta?.serverWorkspaceId?.takeIf { it.isNotBlank() }
        if (!forceCreate && existingRemote != null) {
            return localWorkspaceId to existingRemote
        }

        val serverState = store.state.value
        if (!serverState.isConnected || serverState.serverBaseUrl.isBlank()) {
            return localWorkspaceId to (existingRemote ?: localWorkspaceId)
        }

        val ws = workspaceRepository.getWorkspace(localWorkspaceId)
        val wsName = ws?.name?.takeIf { it.isNotBlank() }
            ?: existingMeta?.name?.takeIf { it.isNotBlank() }
            ?: "Workspace"
        val requestedRemoteId = existingRemote ?: localWorkspaceId
        val iconKey = existingMeta?.iconKey ?: WorkspaceIconKey.FOLDER
        val colorKey = existingMeta?.colorKey ?: WorkspaceColorKey.CHARCOAL
        val systemPrompt = existingMeta?.systemPrompt.orEmpty()
        val strictIsolation = existingMeta?.strictMemoryIsolation ?: true

        val created = workspaceApiClient.createWorkspace(
            baseUrl = serverState.serverBaseUrl,
            name = wsName,
            iconKey = iconKey,
            colorKey = colorKey,
            systemPrompt = systemPrompt,
            strictMemoryIsolation = strictIsolation,
            username = serverState.username,
            pin = serverState.pin,
            id = requestedRemoteId
        ).getOrElse {
            workspaceApiClient.putWorkspace(
                baseUrl = serverState.serverBaseUrl,
                workspaceId = requestedRemoteId,
                name = wsName,
                iconKey = iconKey,
                colorKey = colorKey,
                systemPrompt = systemPrompt,
                strictMemoryIsolation = strictIsolation,
                username = serverState.username,
                pin = serverState.pin
            ).getOrNull()
        } ?: return localWorkspaceId to requestedRemoteId

        val targetLocalId = if (localWorkspaceId == AppDatabase.DEFAULT_WORKSPACE_ID) {
            localWorkspaceId
        } else {
            created.id
        }
        val updatedMeta = (existingMeta ?: WorkspaceMetadata(localWorkspaceId = targetLocalId, name = wsName)).copy(
            localWorkspaceId = targetLocalId,
            serverWorkspaceId = created.id,
            name = created.name.ifBlank { wsName },
            iconKey = created.iconKey,
            colorKey = created.colorKey,
            systemPrompt = created.systemPrompt.ifBlank { systemPrompt },
            strictMemoryIsolation = created.strictMemoryIsolation,
            updatedAtMs = created.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
        reconcileLocalWorkspaceId(
            oldLocalId = localWorkspaceId,
            canonicalId = targetLocalId,
            name = updatedMeta.name,
            createdAtMs = created.createdAtMs.takeIf { it > 0L } ?: ws?.createdAt ?: System.currentTimeMillis(),
            updatedMetadata = updatedMeta
        )
        return targetLocalId to created.id
    }

    private suspend fun reconcileLocalWorkspaceId(
        oldLocalId: String,
        canonicalId: String,
        name: String,
        createdAtMs: Long,
        updatedMetadata: WorkspaceMetadata
    ): Workspace {
        val store = ronovaServerStore
        if (oldLocalId == canonicalId || oldLocalId == AppDatabase.DEFAULT_WORKSPACE_ID) {
            val saved = workspaceRepository.upsertWorkspaceWithId(
                id = oldLocalId,
                name = name,
                createdAt = createdAtMs
            )
            store?.saveWorkspaceMetadata(updatedMetadata.copy(localWorkspaceId = oldLocalId))
            return saved
        }

        conversationRepository.reassignWorkspaceId(oldLocalId, canonicalId)
        val canonicalWorkspace = workspaceRepository.replaceWorkspaceId(
            oldId = oldLocalId,
            newId = canonicalId,
            name = name,
            createdAt = createdAtMs
        )
        store?.migrateWorkspaceData(
            oldWorkspaceId = oldLocalId,
            newWorkspaceId = canonicalId,
            updatedMetadata = updatedMetadata.copy(localWorkspaceId = canonicalId)
        )
        _uiState.update { state ->
            if (state.currentWorkspace?.id == oldLocalId) {
                state.copy(currentWorkspace = canonicalWorkspace)
            } else {
                state
            }
        }
        if (observedDetailWorkspaceId == oldLocalId) {
            observeDetailWorkspace(canonicalId)
        }
        if (_uiState.value.currentWorkspace?.id == canonicalId) {
            observeConversationsForWorkspace(canonicalId)
        }
        return canonicalWorkspace
    }

    fun createNewChat(onConversationCreated: (Conversation) -> Unit) {
        val fallbackId = if (_isVaultUnlocked.value) {
            AppDatabase.DEFAULT_VAULT_WORKSPACE_ID
        } else {
            AppDatabase.DEFAULT_WORKSPACE_ID
        }
        val targetWsId = _uiState.value.currentWorkspace?.id ?: fallbackId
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
                    ?: if (_isVaultUnlocked.value) {
                        workspaceRepository.ensureDefaultVaultWorkspace()
                    } else {
                        workspaceRepository.ensureDefaultWorkspace()
                    }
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
            if (!isWorkspacePrivate(target.workspaceId)) {
                syncChatMetaNonBlocking(
                    chatId = target.id,
                    title = resolvedTitle,
                    workspaceName = workspaceName
                )
            }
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
            val conv = conversationRepository.getConversation(id)
            val isPrivate = isWorkspacePrivate(conv?.workspaceId)
            conversationRepository.deleteConversation(id)
            onDeleted?.invoke()
            if (isPrivate) return@launch
            val store = ronovaServerStore ?: return@launch
            val serverState = store.state.value
            if (serverState.isConnected && serverState.serverBaseUrl.isNotBlank()) {
                val result = workspaceApiClient.deleteChat(
                    baseUrl = serverState.serverBaseUrl,
                    chatId = id,
                    username = serverState.username,
                    pin = serverState.pin
                )
                if (result.isFailure) {
                    store.enqueuePendingDelete(
                        PendingDeleteAction(
                            id = "chat:$id",
                            type = PendingDeleteType.CHAT,
                            targetId = id
                        )
                    )
                }
            } else {
                store.enqueuePendingDelete(
                    PendingDeleteAction(
                        id = "chat:$id",
                        type = PendingDeleteType.CHAT,
                        targetId = id
                    )
                )
            }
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
