package com.example.ui.screens.addmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.ConnectionStatus
import com.example.data.model.EndpointProfile
import com.example.data.model.ModelInfo
import com.example.data.model.ProfileCapabilities
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.repository.EndpointRepository
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.diagnostics.RonovaLogSanitizer
import com.example.domain.ronova.RonovaServerCatalog
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaUserSelection
import com.example.domain.ronova.ServerEndpointPreset
import com.example.domain.ronova.ServerUrlSlot
import com.example.domain.tester.ConnectionTester
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class ConnectionType {
    CLOUD_API,
    LOCAL_CLOUD
}

data class AddModelUiState(
    val connectionType: ConnectionType = ConnectionType.LOCAL_CLOUD,
    val providerType: String = ProviderType.OPENAI_COMPATIBLE,
    val name: String = "Ronova Server",
    val baseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val isApiKeyVisible: Boolean = false,
    val isTesting: Boolean = false,
    val testError: String? = null,
    val testSuccess: ConnectionStatus? = null,
    val discoveredModels: List<ModelInfo> = emptyList(),
    val selectedModel: String = "",
    val category: String = ProfileCategory.ASTRA,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    val saveError: String? = null,
    val hasTestedSuccessfully: Boolean = false,
    // Ronova Server (Local Cloud) Controller Panel state
    val ronovaServerUrl: String = "http://192.168.1.10:1234",
    val isRonovaSyncing: Boolean = false,
    val isRonovaConnected: Boolean = false,
    val ronovaCatalog: RonovaServerCatalog? = null,
    val ronovaSelection: RonovaUserSelection = RonovaUserSelection(),
    val ronovaError: String? = null,
    val isPushingSelection: Boolean = false,
    val ronovaSyncStatusMessage: String? = null,
    val ronovaPushError: String? = null,
    val ronovaUsername: String = "",
    val ronovaPin: String = "",
    val isRonovaPinVisible: Boolean = false,
    val localServerUrl: String = "",
    val remoteServerUrl: String = "",
    val savedServerPresets: List<ServerEndpointPreset> = emptyList(),
    val hasSavedPasswordForActiveUrl: Boolean = false,
    val savedPasswordUrls: Set<String> = emptySet()
)

class AddModelViewModel(
    private val endpointRepository: EndpointRepository,
    private val ronovaServerStore: RonovaServerStore? = null,
    private val ronovaServerClient: RonovaServerClient = RonovaServerClient(),
    initialConnectionType: ConnectionType? = null
) : ViewModel() {

    private val initialRonovaState = ronovaServerStore?.state?.value
    private val initialType = initialConnectionType ?: ConnectionType.LOCAL_CLOUD

    private val _uiState = MutableStateFlow(
        AddModelUiState(
            connectionType = initialType,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            name = if (initialType == ConnectionType.LOCAL_CLOUD) "Ronova Server" else "OpenAI Cloud",
            baseUrl = if (initialType == ConnectionType.LOCAL_CLOUD) {
                initialRonovaState?.serverBaseUrl?.let { RonovaServerClient.buildOpenAiBaseUrl(it) }
                    ?.ifBlank { "http://192.168.1.10:1234/v1" }
                    ?: "http://192.168.1.10:1234/v1"
            } else {
                "https://api.openai.com/v1"
            },
            category = if (initialType == ConnectionType.LOCAL_CLOUD) ProfileCategory.ASTRA else ProfileCategory.FLASH,
            ronovaServerUrl = initialRonovaState?.serverBaseUrl?.ifBlank { "http://192.168.1.10:1234" }
                ?: "http://192.168.1.10:1234",
            isRonovaConnected = initialRonovaState?.isConnected ?: false,
            ronovaCatalog = initialRonovaState?.catalog,
            ronovaSelection = initialRonovaState?.selection ?: RonovaUserSelection(),
            ronovaUsername = initialRonovaState?.username ?: "",
            ronovaPin = initialRonovaState?.pin ?: "",
            localServerUrl = initialRonovaState?.localServerUrl ?: "",
            remoteServerUrl = initialRonovaState?.remoteServerUrl ?: "",
            savedServerPresets = initialRonovaState?.savedServerPresets ?: emptyList(),
            hasSavedPasswordForActiveUrl = initialRonovaState?.hasSavedPasswordForActiveUrl ?: false,
            savedPasswordUrls = initialRonovaState?.savedPasswordUrls ?: emptySet()
        )
    )
    val uiState: StateFlow<AddModelUiState> = _uiState.asStateFlow()

    private val connectionTester = ConnectionTester()

    init {
        ronovaServerStore?.let { store ->
            viewModelScope.launch {
                store.state.collect { serverState ->
                    _uiState.update { current ->
                        val activeInputNorm = RonovaServerClient.normalizeServerBaseUrl(current.ronovaServerUrl)
                        current.copy(
                            localServerUrl = serverState.localServerUrl,
                            remoteServerUrl = serverState.remoteServerUrl,
                            savedServerPresets = serverState.savedServerPresets,
                            savedPasswordUrls = serverState.savedPasswordUrls,
                            hasSavedPasswordForActiveUrl = if (activeInputNorm.isNotBlank()) {
                                serverState.hasPasswordFor(activeInputNorm)
                            } else {
                                serverState.hasSavedPasswordForActiveUrl
                            },
                            isRonovaConnected = if (
                                !current.isRonovaSyncing &&
                                activeInputNorm.equals(RonovaServerClient.normalizeServerBaseUrl(serverState.serverBaseUrl), ignoreCase = true)
                            ) {
                                serverState.isConnected
                            } else {
                                current.isRonovaConnected
                            },
                            ronovaError = if (
                                !current.isRonovaSyncing &&
                                serverState.isConnected &&
                                activeInputNorm.equals(RonovaServerClient.normalizeServerBaseUrl(serverState.serverBaseUrl), ignoreCase = true)
                            ) {
                                null
                            } else {
                                current.ronovaError
                            },
                            ronovaCatalog = if (serverState.isConnected && serverState.catalog != null) {
                                serverState.catalog
                            } else {
                                current.ronovaCatalog
                            }
                        )
                    }
                }
            }
        }
    }

    // --- Ronova Server (Local Cloud) Controller Panel actions ---

    fun updateRonovaServerUrl(url: String) {
        val norm = RonovaServerClient.normalizeServerBaseUrl(url)
        val hasPwd = if (norm.isNotBlank()) {
            ronovaServerStore?.hasPasswordForUrl(norm) == true
        } else {
            false
        }
        _uiState.update { current ->
            current.copy(
                ronovaServerUrl = url,
                ronovaError = null,
                ronovaPushError = null,
                ronovaSyncStatusMessage = null,
                hasSavedPasswordForActiveUrl = hasPwd
            )
        }
    }

    fun applyRonovaServerPreset(url: String) {
        val norm = RonovaServerClient.normalizeServerBaseUrl(url)
        val hasPwd = if (norm.isNotBlank()) {
            ronovaServerStore?.hasPasswordForUrl(norm) == true
        } else {
            false
        }
        _uiState.update {
            it.copy(
                ronovaServerUrl = url,
                ronovaError = null,
                ronovaPushError = null,
                ronovaSyncStatusMessage = null,
                hasSavedPasswordForActiveUrl = hasPwd
            )
        }
    }

    fun switchToServerUrl(url: String, slotHint: ServerUrlSlot? = null, syncNow: Boolean = true) {
        val normalized = ronovaServerStore?.switchActiveServerUrl(url, slotHint)
            ?: RonovaServerClient.normalizeServerBaseUrl(url)
        if (normalized.isBlank()) return
        val hasPwd = ronovaServerStore?.hasPasswordForUrl(normalized) == true
        _uiState.update {
            it.copy(
                ronovaServerUrl = normalized,
                baseUrl = RonovaServerClient.buildOpenAiBaseUrl(normalized),
                ronovaError = null,
                ronovaPushError = null,
                ronovaSyncStatusMessage = null,
                hasSavedPasswordForActiveUrl = hasPwd
            )
        }
        viewModelScope.launch {
            upsertRonovaEndpointProfile(
                normalizedServerUrl = normalized,
                selection = ronovaServerStore?.state?.value?.selection ?: _uiState.value.ronovaSelection,
                catalog = ronovaServerStore?.state?.value?.catalog ?: _uiState.value.ronovaCatalog
            )
        }
        if (syncNow) {
            connectAndSyncRonovaServer()
        }
    }

    fun saveCurrentUrlToSlot(slot: ServerUrlSlot) {
        val raw = _uiState.value.ronovaServerUrl.trim()
        if (raw.isEmpty()) return
        ronovaServerStore?.saveServerSlotUrl(slot, raw)
    }

    fun saveCustomServerPreset(label: String, url: String = _uiState.value.ronovaServerUrl, slot: ServerUrlSlot? = null) {
        ronovaServerStore?.saveServerPreset(label = label, url = url, slot = slot)
    }

    fun deleteCustomServerPreset(presetId: String) {
        ronovaServerStore?.deleteServerPreset(presetId)
    }

    fun saveServerPassword(url: String, password: String, connectAfterSave: Boolean = true) {
        val targetUrl = RonovaServerClient.normalizeServerBaseUrl(
            url.ifBlank { _uiState.value.ronovaServerUrl }
        )
        if (targetUrl.isBlank()) return
        ronovaServerStore?.savePasswordForUrl(targetUrl, password)
        _uiState.update {
            it.copy(
                hasSavedPasswordForActiveUrl = true,
                ronovaError = null
            )
        }
        if (connectAfterSave &&
            targetUrl.equals(RonovaServerClient.normalizeServerBaseUrl(_uiState.value.ronovaServerUrl), ignoreCase = true)
        ) {
            connectAndSyncRonovaServer()
        }
    }

    fun clearServerPassword(url: String = _uiState.value.ronovaServerUrl) {
        val targetUrl = RonovaServerClient.normalizeServerBaseUrl(url)
        if (targetUrl.isBlank()) return
        ronovaServerStore?.clearPasswordForUrl(targetUrl)
        _uiState.update {
            it.copy(
                hasSavedPasswordForActiveUrl = false
            )
        }
    }

    fun updateRonovaUsername(username: String) {
        val sanitized = RonovaServerClient.sanitizeUsername(username)
        val currentPin = _uiState.value.ronovaPin
        ronovaServerStore?.saveUserCredentials(sanitized, currentPin)
        _uiState.update {
            it.copy(
                ronovaUsername = sanitized,
                ronovaError = null,
                ronovaPushError = null
            )
        }
    }

    fun updateRonovaPin(pin: String) {
        val currentUsername = _uiState.value.ronovaUsername
        ronovaServerStore?.saveUserCredentials(currentUsername, pin)
        _uiState.update {
            it.copy(
                ronovaPin = pin,
                ronovaError = null,
                ronovaPushError = null
            )
        }
    }

    fun toggleRonovaPinVisibility() {
        _uiState.update { it.copy(isRonovaPinVisible = !it.isRonovaPinVisible) }
    }

    fun connectAndSyncRonovaServer() {
        val currentState = _uiState.value
        val rawUrl = currentState.ronovaServerUrl.trim()
        if (rawUrl.isEmpty()) {
            _uiState.update {
                it.copy(ronovaError = "Please enter your Ronova Server URL (e.g. http://192.168.1.10:1234).")
            }
            return
        }

        val normalizedUrl = RonovaServerClient.normalizeServerBaseUrl(rawUrl)
        ronovaServerStore?.resetAuthChallengeSuppression(normalizedUrl)
        ronovaServerStore?.switchActiveServerUrl(normalizedUrl, markDisconnectedIfChanged = false)
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.NETWORK,
            eventName = "RONOVA_SERVER_SYNC_STARTED",
            message = "Connecting to Ronova Server at ${RonovaLogSanitizer.maskUrl(normalizedUrl)}",
            component = "AddModelViewModel"
        )

        val startTime = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                isRonovaSyncing = true,
                ronovaError = null,
                ronovaPushError = null,
                ronovaSyncStatusMessage = null
            )
        }

        viewModelScope.launch {
            val result = ronovaServerClient.fetchSettingTxt(
                baseUrl = normalizedUrl,
                username = currentState.ronovaUsername,
                pin = currentState.ronovaPin
            )
            val duration = System.currentTimeMillis() - startTime
            result.fold(
                onSuccess = { catalog ->
                    ronovaServerStore?.saveConnection(
                        serverBaseUrl = normalizedUrl,
                        isConnected = true,
                        catalog = catalog
                    )
                    ronovaServerClient.fetchSafetyStatus(
                        baseUrl = normalizedUrl,
                        username = currentState.ronovaUsername,
                        pin = currentState.ronovaPin
                    ).onSuccess { safetyStatus ->
                        ronovaServerStore?.saveSafetyStatus(safetyStatus)
                    }
                    val currentSelection = ronovaServerStore?.state?.value?.selection
                        ?: _uiState.value.ronovaSelection
                    val savedProfile = upsertRonovaEndpointProfile(
                        normalizedServerUrl = normalizedUrl,
                        selection = currentSelection,
                        catalog = catalog
                    )
                    RonovaLogManager.getInstance().log(
                        level = LogLevel.INFO,
                        category = LogCategory.NETWORK,
                        eventName = "RONOVA_SERVER_SYNC_SUCCEEDED",
                        message = "Synced Ronova Server catalog (portModel=${catalog.portModel}, llmModels=${catalog.llmModels.size})",
                        durationMs = duration,
                        component = "AddModelViewModel"
                    )
                    _uiState.update {
                        it.copy(
                            ronovaServerUrl = normalizedUrl,
                            isRonovaSyncing = false,
                            isRonovaConnected = true,
                            ronovaCatalog = catalog,
                            ronovaSelection = currentSelection,
                            ronovaError = null,
                            baseUrl = savedProfile.baseUrl,
                            selectedModel = savedProfile.selectedModel
                        )
                    }
                },
                onFailure = { error ->
                    val errMsg = error.localizedMessage ?: "Failed to connect to Ronova Server."
                    ronovaServerStore?.markDisconnected(normalizedUrl)
                    RonovaLogManager.getInstance().log(
                        level = LogLevel.ERROR,
                        category = LogCategory.NETWORK,
                        eventName = "RONOVA_SERVER_SYNC_FAILED",
                        message = errMsg,
                        durationMs = duration,
                        component = "AddModelViewModel"
                    )
                    _uiState.update {
                        it.copy(
                            isRonovaSyncing = false,
                            isRonovaConnected = false,
                            ronovaError = errMsg
                        )
                    }
                }
            )
        }
    }

    fun updateRonovaSelection(transform: (RonovaUserSelection) -> RonovaUserSelection) {
        val currentState = _uiState.value
        val updatedSelection = transform(currentState.ronovaSelection)
        ronovaServerStore?.saveSelection(updatedSelection)

        _uiState.update {
            it.copy(
                ronovaSelection = updatedSelection,
                isPushingSelection = true,
                ronovaPushError = null,
                ronovaSyncStatusMessage = null
            )
        }

        val targetBaseUrl = RonovaServerClient.normalizeServerBaseUrl(
            currentState.ronovaServerUrl.ifBlank {
                ronovaServerStore?.state?.value?.serverBaseUrl ?: ""
            }
        )

        viewModelScope.launch {
            if (targetBaseUrl.isNotBlank() && currentState.ronovaCatalog != null) {
                upsertRonovaEndpointProfile(
                    normalizedServerUrl = targetBaseUrl,
                    selection = updatedSelection,
                    catalog = currentState.ronovaCatalog
                )
            }

            if (targetBaseUrl.isBlank()) {
                _uiState.update {
                    it.copy(
                        isPushingSelection = false,
                        ronovaPushError = "Server URL is missing. Connect & Sync first."
                    )
                }
                return@launch
            }

            val pushResult = ronovaServerClient.pushSettingUsTxt(
                baseUrl = targetBaseUrl,
                selection = updatedSelection,
                username = currentState.ronovaUsername,
                pin = currentState.ronovaPin
            )
            pushResult.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isPushingSelection = false,
                            ronovaPushError = null,
                            ronovaSyncStatusMessage = "Synced to Ronova Server"
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(
                            isPushingSelection = false,
                            ronovaSyncStatusMessage = null,
                            ronovaPushError = error.localizedMessage
                                ?: "Offline: failed to push settingus.txt to Ronova Server."
                        )
                    }
                }
            )
        }
    }

    fun retryPushRonovaSelection() {
        updateRonovaSelection { it }
    }

    fun useRonovaServerInChat(onProfileReady: (EndpointProfile) -> Unit) {
        val state = _uiState.value
        val normalizedUrl = RonovaServerClient.normalizeServerBaseUrl(
            state.ronovaServerUrl.ifBlank { ronovaServerStore?.state?.value?.serverBaseUrl ?: "" }
        )
        if (normalizedUrl.isBlank()) {
            _uiState.update {
                it.copy(ronovaError = "Please connect to your Ronova Server first.")
            }
            return
        }
        viewModelScope.launch {
            val profile = upsertRonovaEndpointProfile(
                normalizedServerUrl = normalizedUrl,
                selection = state.ronovaSelection,
                catalog = state.ronovaCatalog
            )
            onProfileReady(profile)
        }
    }

    private suspend fun upsertRonovaEndpointProfile(
        normalizedServerUrl: String,
        selection: RonovaUserSelection,
        catalog: RonovaServerCatalog?
    ): EndpointProfile {
        val resolvedModel = RonovaServerClient.resolveModelForCategory(
            category = ProfileCategory.ASTRA,
            selection = selection,
            catalog = catalog
        )
        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.ASTRA,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = RonovaServerClient.buildOpenAiBaseUrl(normalizedServerUrl),
            apiKey = null,
            selectedModel = resolvedModel,
            capabilities = ProfileCapabilities(
                chat = true,
                vision = true,
                tools = true,
                streaming = true,
                thinking = true
            )
        )
        endpointRepository.saveProfile(profile)
        return profile
    }

    // --- Cloud API / Direct Endpoint actions ---

    fun setProviderType(provider: String) {
        _uiState.update { current ->
            when (provider) {
                ProviderType.GEMINI -> current.copy(
                    providerType = provider,
                    connectionType = ConnectionType.CLOUD_API,
                    name = "Google Gemini",
                    baseUrl = "https://generativelanguage.googleapis.com",
                    category = ProfileCategory.FLASH,
                    hasTestedSuccessfully = false,
                    testSuccess = null,
                    testError = null,
                    discoveredModels = emptyList(),
                    selectedModel = "gemini-2.5-flash"
                )
                ProviderType.ANTHROPIC -> current.copy(
                    providerType = provider,
                    connectionType = ConnectionType.CLOUD_API,
                    name = "Anthropic Claude",
                    baseUrl = "https://api.anthropic.com/v1",
                    category = ProfileCategory.SYSTEM,
                    hasTestedSuccessfully = false,
                    testSuccess = null,
                    testError = null,
                    discoveredModels = emptyList(),
                    selectedModel = "claude-3-7-sonnet-20250219"
                )
                else -> current.copy(
                    providerType = ProviderType.OPENAI_COMPATIBLE,
                    connectionType = current.connectionType,
                    name = if (current.connectionType == ConnectionType.LOCAL_CLOUD) "Ronova Server" else "OpenAI Cloud",
                    baseUrl = if (current.connectionType == ConnectionType.LOCAL_CLOUD) {
                        RonovaServerClient.buildOpenAiBaseUrl(current.ronovaServerUrl).ifBlank { "http://192.168.1.10:1234/v1" }
                    } else {
                        "https://api.openai.com/v1"
                    },
                    category = if (current.connectionType == ConnectionType.LOCAL_CLOUD) ProfileCategory.ASTRA else ProfileCategory.FLASH,
                    hasTestedSuccessfully = false,
                    testSuccess = null,
                    testError = null,
                    discoveredModels = emptyList(),
                    selectedModel = ""
                )
            }
        }
    }

    fun setConnectionType(type: ConnectionType) {
        _uiState.update { current ->
            when (type) {
                ConnectionType.CLOUD_API -> current.copy(
                    connectionType = type,
                    providerType = ProviderType.OPENAI_COMPATIBLE,
                    name = if (current.name == "Local Ollama" || current.name == "Ronova Server") "OpenAI Cloud" else current.name,
                    baseUrl = if (current.baseUrl.contains("11434") || current.baseUrl.contains("1234")) "https://api.openai.com/v1" else current.baseUrl,
                    category = if (current.category == ProfileCategory.ASTRA) ProfileCategory.FLASH else current.category,
                    hasTestedSuccessfully = false,
                    testSuccess = null,
                    testError = null,
                    discoveredModels = emptyList()
                )
                ConnectionType.LOCAL_CLOUD -> current.copy(
                    connectionType = type,
                    providerType = ProviderType.OPENAI_COMPATIBLE,
                    name = "Ronova Server",
                    category = ProfileCategory.ASTRA,
                    hasTestedSuccessfully = false,
                    testSuccess = null,
                    testError = null,
                    discoveredModels = emptyList()
                )
            }
        }
    }

    fun applyPreset(
        name: String,
        url: String,
        category: String,
        provider: String = ProviderType.OPENAI_COMPATIBLE,
        suggestedModel: String = ""
    ) {
        _uiState.update {
            it.copy(
                name = name,
                baseUrl = url,
                category = category,
                providerType = provider,
                connectionType = if (provider != ProviderType.OPENAI_COMPATIBLE || url.startsWith("https://")) ConnectionType.CLOUD_API else ConnectionType.LOCAL_CLOUD,
                hasTestedSuccessfully = false,
                testSuccess = null,
                testError = null,
                discoveredModels = emptyList(),
                selectedModel = suggestedModel
            )
        }
    }

    fun updateName(name: String) {
        _uiState.update { it.copy(name = name) }
    }

    fun updateBaseUrl(url: String) {
        _uiState.update {
            it.copy(
                baseUrl = url,
                hasTestedSuccessfully = false,
                testSuccess = null,
                testError = null
            )
        }
    }

    fun updateApiKey(key: String) {
        _uiState.update {
            it.copy(
                apiKey = key,
                hasTestedSuccessfully = false,
                testSuccess = null,
                testError = null
            )
        }
    }

    fun toggleApiKeyVisibility() {
        _uiState.update { it.copy(isApiKeyVisible = !it.isApiKeyVisible) }
    }

    fun updateCategory(category: String) {
        _uiState.update { it.copy(category = category) }
    }

    fun selectModel(modelId: String) {
        _uiState.update { it.copy(selectedModel = modelId) }
    }

    fun testConnection() {
        val state = _uiState.value
        val tempProfile = EndpointProfile(
            name = state.name.ifBlank { "Test Endpoint" },
            category = state.category,
            providerType = state.providerType,
            baseUrl = state.baseUrl.trim(),
            apiKey = state.apiKey.trim().ifEmpty { null },
            selectedModel = state.selectedModel.trim()
        )

        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.NETWORK,
            eventName = "MODEL_CONNECTION_TEST_STARTED",
            message = "Testing connection for provider=${state.providerType}, baseUrl=${RonovaLogSanitizer.maskUrl(state.baseUrl)}",
            component = "AddModelViewModel"
        )

        val startTime = System.currentTimeMillis()
        _uiState.update {
            it.copy(
                isTesting = true,
                testError = null,
                testSuccess = null,
                saveError = null
            )
        }

        viewModelScope.launch {
            val result = connectionTester.test(tempProfile, ronovaServerStore)
            val duration = System.currentTimeMillis() - startTime
            result.fold(
                onSuccess = { status ->
                    RonovaLogManager.getInstance().log(
                        level = LogLevel.INFO,
                        category = LogCategory.NETWORK,
                        eventName = "MODEL_CONNECTION_TEST_SUCCEEDED",
                        message = "Connection test passed: modelsFound=${status.models.size}, latencyMs=${status.latencyMs}",
                        durationMs = duration,
                        component = "AddModelViewModel"
                    )
                    val defaultSelection = status.models.firstOrNull()?.id ?: ""
                    _uiState.update { current ->
                        val resolvedModel = when {
                            current.selectedModel.isNotBlank() && (status.models.isEmpty() || status.models.any { m -> m.id == current.selectedModel }) -> current.selectedModel
                            defaultSelection.isNotBlank() -> defaultSelection
                            current.selectedModel.isNotBlank() -> current.selectedModel
                            current.providerType == ProviderType.GEMINI -> "gemini-2.5-flash"
                            current.providerType == ProviderType.ANTHROPIC -> "claude-3-7-sonnet-20250219"
                            else -> "default"
                        }
                        current.copy(
                            isTesting = false,
                            testSuccess = status,
                            testError = null,
                            discoveredModels = status.models,
                            selectedModel = resolvedModel,
                            hasTestedSuccessfully = true
                        )
                    }
                },
                onFailure = { error ->
                    val errorMsg = error.localizedMessage ?: "Connection failed with unknown error."
                    RonovaLogManager.getInstance().log(
                        level = LogLevel.ERROR,
                        category = LogCategory.NETWORK,
                        eventName = "MODEL_CONNECTION_TEST_FAILED",
                        message = "Connection test failed: $errorMsg",
                        durationMs = duration,
                        component = "AddModelViewModel"
                    )
                    _uiState.update {
                        it.copy(
                            isTesting = false,
                            testError = errorMsg,
                            testSuccess = null,
                            hasTestedSuccessfully = false
                        )
                    }
                }
            )
        }
    }

    fun cancelTest() {
        connectionTester.cancel()
        _uiState.update {
            it.copy(
                isTesting = false,
                testError = "Connection test cancelled by user."
            )
        }
    }

    fun saveProfile(onSuccess: (EndpointProfile) -> Unit) {
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.STORAGE,
            eventName = "MODEL_SAVE_ACTION_RECEIVED",
            message = "Save profile action triggered",
            component = "AddModelViewModel"
        )

        val state = _uiState.value
        if (!state.hasTestedSuccessfully) {
            val errorMsg = "Cannot save model profile: connection has not been verified."
            RonovaLogManager.getInstance().log(
                level = LogLevel.WARN,
                category = LogCategory.STORAGE,
                eventName = "MODEL_SAVE_VALIDATION_FAILED",
                message = errorMsg,
                component = "AddModelViewModel"
            )
            _uiState.update { it.copy(saveError = errorMsg) }
            return
        }
        if (state.selectedModel.isBlank()) {
            val errorMsg = "Cannot save model profile: model identifier is blank."
            RonovaLogManager.getInstance().log(
                level = LogLevel.WARN,
                category = LogCategory.STORAGE,
                eventName = "MODEL_SAVE_VALIDATION_FAILED",
                message = errorMsg,
                component = "AddModelViewModel"
            )
            _uiState.update { it.copy(saveError = errorMsg) }
            return
        }

        _uiState.update { it.copy(isSaving = true, saveError = null) }
        RonovaLogManager.getInstance().log(
            level = LogLevel.INFO,
            category = LogCategory.STORAGE,
            eventName = "MODEL_SAVE_STARTED",
            message = "Starting persistence for model=${state.selectedModel}, provider=${state.providerType}, name=${state.name}",
            component = "AddModelViewModel"
        )

        val selectedModelInfo = state.discoveredModels.firstOrNull { it.id == state.selectedModel }
        val isGemini = state.providerType == ProviderType.GEMINI
        val isAnthropic = state.providerType == ProviderType.ANTHROPIC
        val supportsVision = selectedModelInfo?.supportsVision ?: (isGemini || isAnthropic || state.selectedModel.contains("vision", true) || state.selectedModel.contains("4o", true))
        val supportsThinking = selectedModelInfo?.supportsThinking ?: (state.selectedModel.contains("r1", true) || state.selectedModel.contains("3-7", true) || state.selectedModel.contains("thinking", true) || state.selectedModel.contains("2.5", true))

        val profile = EndpointProfile(
            name = state.name.trim().ifEmpty { state.selectedModel },
            category = state.category,
            providerType = state.providerType,
            baseUrl = state.baseUrl.trim(),
            apiKey = state.apiKey.trim().ifEmpty { null },
            selectedModel = state.selectedModel.trim(),
            capabilities = ProfileCapabilities(
                chat = true,
                vision = supportsVision,
                tools = selectedModelInfo?.supportsTools ?: false,
                streaming = true,
                thinking = supportsThinking
            )
        )

        val startTime = System.currentTimeMillis()
        viewModelScope.launch {
            try {
                endpointRepository.saveProfile(profile)
                val duration = System.currentTimeMillis() - startTime
                RonovaLogManager.getInstance().log(
                    level = LogLevel.INFO,
                    category = LogCategory.STORAGE,
                    eventName = "MODEL_SAVE_SUCCEEDED",
                    message = "Model profile saved successfully: id=${profile.id}, name=${profile.name}",
                    durationMs = duration,
                    component = "AddModelViewModel"
                )
                _uiState.update { it.copy(isSaving = false, isSaved = true) }
                onSuccess(profile)
            } catch (e: Exception) {
                val duration = System.currentTimeMillis() - startTime
                val errorMsg = e.localizedMessage ?: "Failed to save profile: ${e.javaClass.simpleName}"
                RonovaLogManager.getInstance().log(
                    level = LogLevel.ERROR,
                    category = LogCategory.STORAGE,
                    eventName = "MODEL_SAVE_FAILED",
                    message = errorMsg,
                    durationMs = duration,
                    component = "AddModelViewModel"
                )
                _uiState.update { it.copy(isSaving = false, saveError = errorMsg) }
            }
        }
    }
}
