package com.example.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.Conversation
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCategory
import com.example.data.model.Workspace
import com.example.data.repository.ConversationRepository
import com.example.data.repository.EndpointRepository
import com.example.data.repository.WorkspaceRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager

data class HomeUiState(
    val workspaces: List<Workspace> = emptyList(),
    val currentWorkspace: Workspace? = null,
    val conversations: List<Conversation> = emptyList(),
    val profiles: List<EndpointProfile> = emptyList(),
    val activeProfilesByCategory: Map<String, String> = emptyMap(),
    val selectedTab: Int = 0, // 0: Chats, 1: Model Profiles
    val isCreateWorkspaceDialogOpen: Boolean = false,
    val newWorkspaceName: String = "",
    val renameConversationDialogTarget: Conversation? = null,
    val newConversationTitle: String = ""
)

class HomeViewModel(
    private val workspaceRepository: WorkspaceRepository,
    private val conversationRepository: ConversationRepository,
    private val endpointRepository: EndpointRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private var conversationsJob: Job? = null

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
                val duration = System.currentTimeMillis() - startTime
                RonovaLogManager.getInstance().log(
                    level = LogLevel.INFO,
                    category = LogCategory.CONVERSATION,
                    eventName = "CONVERSATION_LIST_LOAD_COMPLETED",
                    message = "Loaded ${convs.size} conversation(s) for workspace $wsId",
                    durationMs = duration,
                    correlationId = wsId,
                    component = "HomeViewModel"
                )
                _uiState.update { it.copy(conversations = convs) }
            }
        }
    }

    private fun initializeData() {
        viewModelScope.launch {
            // Ensure default workspace exists
            val defaultWs = workspaceRepository.ensureDefaultWorkspace()
            _uiState.update { it.copy(currentWorkspace = defaultWs) }
            defaultWs?.let { observeConversationsForWorkspace(it.id) }

            // Observe workspaces
            launch {
                workspaceRepository.allWorkspaces.collect { list ->
                    val selected = _uiState.value.currentWorkspace ?: list.firstOrNull()
                    _uiState.update { state ->
                        state.copy(
                            workspaces = list,
                            currentWorkspace = selected
                        )
                    }
                    if (selected != null && _uiState.value.conversations.isEmpty()) {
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
        _uiState.update { it.copy(currentWorkspace = workspace) }
        observeConversationsForWorkspace(workspace.id)
    }

    fun openCreateWorkspaceDialog(open: Boolean) {
        _uiState.update { it.copy(isCreateWorkspaceDialogOpen = open, newWorkspaceName = "") }
    }

    fun updateNewWorkspaceName(name: String) {
        _uiState.update { it.copy(newWorkspaceName = name) }
    }

    fun createWorkspace() {
        val name = _uiState.value.newWorkspaceName.trim()
        if (name.isEmpty()) return
        viewModelScope.launch {
            val created = workspaceRepository.createWorkspace(name)
            _uiState.update {
                it.copy(
                    isCreateWorkspaceDialogOpen = false,
                    currentWorkspace = created
                )
            }
        }
    }

    fun createNewChat(onConversationCreated: (Conversation) -> Unit) {
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.CONVERSATION,
            eventName = "CHAT_OPEN_ACTION_RECEIVED",
            message = "New chat requested by user",
            component = "HomeViewModel"
        )
        viewModelScope.launch {
            try {
                val ws = _uiState.value.currentWorkspace ?: workspaceRepository.ensureDefaultWorkspace()
                val wsId = ws.id
                val profiles = _uiState.value.profiles
                val activeMap = _uiState.value.activeProfilesByCategory
                // Find default profile or first available
                val defaultProfile = profiles.firstOrNull { it.id == activeMap[ProfileCategory.ASTRA] }
                    ?: profiles.firstOrNull { it.id == activeMap[ProfileCategory.FLASH] }
                    ?: profiles.firstOrNull()

                val conv = conversationRepository.createConversation(
                    workspaceId = wsId,
                    title = "New Chat",
                    profileId = defaultProfile?.id ?: ""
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
        viewModelScope.launch {
            conversationRepository.updateTitle(target.id, newTitle)
            _uiState.update { it.copy(renameConversationDialogTarget = null) }
        }
    }

    fun deleteConversation(id: String) {
        viewModelScope.launch {
            conversationRepository.deleteConversation(id)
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
