package com.example.domain.ronova

import android.content.Context
import android.content.SharedPreferences
import com.example.data.model.EndpointProfile
import com.example.data.model.ReasoningMode
import com.example.data.model.StreamUsageMetrics
import com.example.data.security.KeystoreSecurityHelper
import com.example.domain.audio.AudioCatalogResponse
import com.example.domain.audio.TtsVoiceItem
import com.example.domain.collam.CollamJsonParser
import com.example.domain.collam.CollamProposal
import com.example.domain.collam.StudioImageItem
import com.example.domain.mozart.MozartEngineStatus
import com.example.domain.mozart.MozartJsonParser
import com.example.domain.mozart.MozartProposal
import com.example.domain.mozart.MozartTrackItem
import com.example.domain.safety.SafetyMode
import com.example.domain.safety.SafetyStatusResponse
import com.example.domain.workspaces.IndexingStatusResponse
import com.example.domain.workspaces.PendingDeleteAction
import com.example.domain.workspaces.PendingDeleteType
import com.example.domain.workspaces.WorkspaceJsonParser
import com.example.domain.workspaces.WorkspaceMapEntry
import com.example.domain.workspaces.WorkspaceMetadata
import com.example.domain.workspaces.WorkspaceSourceItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RonovaUsageTelemetry(
    val contextSizeLimit: Int = RonovaServerCatalog.DEFAULT_CONTEXT_SIZE,
    val lastPromptTokens: Int = 0,
    val lastCompletionTokens: Int = 0,
    val lastTotalTokens: Int = 0,
    val lastPredictedTokensPerSecond: Double = 0.0,
    val lastPromptTokensPerSecond: Double = 0.0,
    val cumulativePromptTokens: Long = 0L,
    val cumulativeCompletionTokens: Long = 0L,
    val totalTurnsRecorded: Int = 0,
    val lastUpdatedMs: Long = 0L
) {
    val contextUsedTokens: Int
        get() = if (lastTotalTokens > 0) lastTotalTokens else (lastPromptTokens + lastCompletionTokens)
}

data class ChatMemorySettings(
    val excludeFromMemory: Boolean = false,
    val pinnedNote: String = ""
)

data class RonovaServerState(
    val serverBaseUrl: String = "",
    val isConnected: Boolean = false,
    val catalog: RonovaServerCatalog? = null,
    val selection: RonovaUserSelection = RonovaUserSelection(),
    val isOnboarded: Boolean = false,
    val username: String = "",
    val pin: String = "",
    val age: String = "",
    val email: String = "",
    val avatarIndex: Int = 0,
    val personaTraits: Set<String> = DEFAULT_PERSONA_TRAITS,
    val pinnedConversationIds: Set<String> = emptySet(),
    val generationTemperature: Float = 0.7f,
    val autoTierReasoningDefaults: Boolean = true,
    val defaultReasoningMode: ReasoningMode = ReasoningMode.AUTO,
    val contextWindowTurns: Int = DEFAULT_CONTEXT_WINDOW_TURNS,
    val miyoEnabled: Boolean = true,
    val chatMemorySettings: Map<String, ChatMemorySettings> = emptyMap(),
    val usageTelemetry: RonovaUsageTelemetry = RonovaUsageTelemetry(),
    val perModelTelemetry: Map<String, RonovaUsageTelemetry> = emptyMap(),
    val lastActiveModelName: String = "",
    val messageToolEvents: Map<String, List<RonovaToolEvent>> = emptyMap(),
    val messageTimelines: Map<String, List<RonovaTimelineEntry>> = emptyMap(),
    val messageSegments: Map<String, List<AssistantMessageSegment>> = emptyMap(),
    val messageCollamProposals: Map<String, CollamProposal> = emptyMap(),
    val messageCollamResults: Map<String, List<StudioImageItem>> = emptyMap(),
    val messageWebImages: Map<String, List<WebImageResult>> = emptyMap(),
    val messageMozartProposals: Map<String, MozartProposal> = emptyMap(),
    val messageMozartTracks: Map<String, MozartTrackItem> = emptyMap(),
    val mozartLibraryTracks: List<MozartTrackItem> = emptyList(),
    val mozartEngineStatus: MozartEngineStatus? = null,
    val messagePerformanceMetrics: Map<String, MessagePerformanceMetrics> = emptyMap(),
    val endpointProfileId: String = DEFAULT_RONOVA_ENDPOINT_ID,
    val lastSyncedAtMs: Long = 0L,
    val safetyMode: SafetyMode = SafetyMode.STANDARD,
    val hasSafetyPin: Boolean = false,
    val selfSafetyActive: Boolean = true,
    val isSafetySynced: Boolean = false,
    val activeWorkspaceId: String = "",
    val workspaceMetadataById: Map<String, WorkspaceMetadata> = emptyMap(),
    val workspaceSourcesById: Map<String, List<WorkspaceSourceItem>> = emptyMap(),
    val workspaceMapsById: Map<String, List<WorkspaceMapEntry>> = emptyMap(),
    val indexingStatus: IndexingStatusResponse? = null,
    val pendingDeletes: List<PendingDeleteAction> = emptyList(),
    val audioCatalog: AudioCatalogResponse? = null,
    val activeVoiceId: String = "",
    val activeSttModel: String = "",
    val ttsSpeed: Float = AudioCatalogResponse.DEFAULT_TTS_SPEED,
    val localServerUrl: String = "",
    val remoteServerUrl: String = "",
    val savedServerPresets: List<ServerEndpointPreset> = emptyList(),
    val hasSavedPasswordForActiveUrl: Boolean = false,
    val savedPasswordUrls: Set<String> = emptySet()
) {
    val activeServerSlot: ServerUrlSlot?
        get() {
            val activeNorm = RonovaServerClient.normalizeServerBaseUrl(serverBaseUrl)
            if (activeNorm.isBlank()) return null
            val localNorm = RonovaServerClient.normalizeServerBaseUrl(localServerUrl)
            val remoteNorm = RonovaServerClient.normalizeServerBaseUrl(remoteServerUrl)
            return when {
                localNorm.isNotBlank() && activeNorm.equals(localNorm, ignoreCase = true) -> ServerUrlSlot.LOCAL
                remoteNorm.isNotBlank() && activeNorm.equals(remoteNorm, ignoreCase = true) -> ServerUrlSlot.REMOTE
                else -> RonovaServerClient.classifyServerUrlSlot(activeNorm)
            }
        }

    fun hasPasswordFor(url: String): Boolean {
        val norm = RonovaServerClient.normalizeServerBaseUrl(url)
        val origin = RonovaServerClient.extractServerOrigin(url)
        return (norm.isNotBlank() && savedPasswordUrls.any { it.equals(norm, ignoreCase = true) }) ||
            (origin.isNotBlank() && savedPasswordUrls.any { it.equals(origin, ignoreCase = true) })
    }

    fun resolveActiveVoiceItem(): TtsVoiceItem? {
        return audioCatalog?.resolveActiveVoice(activeVoiceId.ifBlank { selection.tts })
    }
    fun telemetryForModel(modelName: String): RonovaUsageTelemetry {
        val clean = modelName.trim()
        if (clean.isEmpty()) return usageTelemetry
        perModelTelemetry[clean]?.let { return it }
        perModelTelemetry.entries.firstOrNull { it.key.equals(clean, ignoreCase = true) }?.value?.let { return it }
        val fallbackLimit = catalog?.contextSizeForModel(clean) ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
        return RonovaUsageTelemetry(contextSizeLimit = fallbackLimit)
    }

    fun memorySettingsForChat(conversationId: String): ChatMemorySettings {
        if (conversationId.isBlank()) return ChatMemorySettings()
        return chatMemorySettings[conversationId] ?: ChatMemorySettings()
    }

    fun toolEventsForMessage(messageId: String): List<RonovaToolEvent> {
        if (messageId.isBlank()) return emptyList()
        return messageToolEvents[messageId].orEmpty()
    }

    fun timelineForMessage(messageId: String): List<RonovaTimelineEntry> {
        if (messageId.isBlank()) return emptyList()
        return messageTimelines[messageId].orEmpty()
    }

    fun segmentsForMessage(messageId: String, answerId: String? = null): List<AssistantMessageSegment> {
        answerId?.trim()?.takeIf { it.isNotEmpty() }?.let { ansId ->
            messageSegments[SegmentStorageKey.answerKey(ansId)]?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        if (messageId.isBlank()) return emptyList()
        return messageSegments[messageId].orEmpty()
    }

    fun collamProposalForMessage(messageId: String): CollamProposal? {
        if (messageId.isBlank()) return null
        return messageCollamProposals[messageId]
    }

    fun collamResultsForMessage(messageId: String): List<StudioImageItem> {
        if (messageId.isBlank()) return emptyList()
        return messageCollamResults[messageId].orEmpty()
    }

    fun webImagesForMessage(messageId: String): List<WebImageResult> {
        if (messageId.isBlank()) return emptyList()
        return messageWebImages[messageId].orEmpty()
    }

    fun metadataForWorkspace(workspaceId: String): WorkspaceMetadata? {
        if (workspaceId.isBlank()) return null
        return workspaceMetadataById[workspaceId]
    }

    fun sourcesForWorkspace(workspaceId: String): List<WorkspaceSourceItem> {
        if (workspaceId.isBlank()) return emptyList()
        return workspaceSourcesById[workspaceId].orEmpty()
    }

    fun mapEntriesForWorkspace(workspaceId: String): List<WorkspaceMapEntry> {
        if (workspaceId.isBlank()) return emptyList()
        return workspaceMapsById[workspaceId].orEmpty()
    }

    companion object {
        const val DEFAULT_RONOVA_ENDPOINT_ID = "ronova-server-local-cloud"
        const val DEFAULT_CONTEXT_WINDOW_TURNS = 5
        val CONTEXT_WINDOW_TURN_OPTIONS = listOf(3, 5, 10, 20, 0)
        val DEFAULT_PERSONA_TRAITS: Set<String> = setOf("Technical", "Concise")
    }
}

class RonovaServerStore(
    private val prefs: SharedPreferences
) {
    private val encryptedPasswordsByUrl = LinkedHashMap<String, String>()
    private val dismissedChallengeAtByOrigin = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val _state = MutableStateFlow(loadFromPrefs())
    val state: StateFlow<RonovaServerState> = _state.asStateFlow()

    private val _authChallenge = MutableStateFlow<RonovaAuthChallenge?>(null)
    val authChallenge: StateFlow<RonovaAuthChallenge?> = _authChallenge.asStateFlow()

    init {
        RonovaServerAuthCoordinator.attachStore(this)
    }

    val isOnboarded: Boolean
        get() = _state.value.isOnboarded

    private fun loadFromPrefs(): RonovaServerState {
        val rawBaseUrl = prefs.getString(KEY_SERVER_BASE_URL, "") ?: ""
        val baseUrl = RonovaServerClient.normalizeServerBaseUrl(rawBaseUrl)
        val rawLocalUrl = prefs.getString(KEY_LOCAL_SERVER_URL, null)?.let {
            RonovaServerClient.normalizeServerBaseUrl(it)
        }
        val rawRemoteUrl = prefs.getString(KEY_REMOTE_SERVER_URL, null)?.let {
            RonovaServerClient.normalizeServerBaseUrl(it)
        }
        val initialSlot = if (baseUrl.isNotBlank()) RonovaServerClient.classifyServerUrlSlot(baseUrl) else null
        val localServerUrl = rawLocalUrl ?: if (initialSlot == ServerUrlSlot.LOCAL) baseUrl else ""
        val remoteServerUrl = rawRemoteUrl ?: if (initialSlot == ServerUrlSlot.REMOTE) baseUrl else ""
        val savedServerPresets = decodeServerPresets(prefs.getString(KEY_SAVED_SERVER_PRESETS_JSON, null))
        synchronized(encryptedPasswordsByUrl) {
            encryptedPasswordsByUrl.clear()
            encryptedPasswordsByUrl.putAll(
                decodeEncryptedPasswordsMap(prefs.getString(KEY_SERVER_PASSWORDS_JSON, null))
            )
        }
        val savedPwdKeys = synchronized(encryptedPasswordsByUrl) {
            encryptedPasswordsByUrl.keys.toSet()
        }
        val isConnected = prefs.getBoolean(KEY_IS_CONNECTED, false)
        val lastSyncedAtMs = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)
        val catalogJson = prefs.getString(KEY_CATALOG_JSON, null)
        val catalog = catalogJson?.let { decodeCatalog(it) }
        val isOnboarded = prefs.getBoolean(KEY_IS_ONBOARDED, false)
        val username = RonovaServerClient.sanitizeUsername(prefs.getString(KEY_USER_NAME, "") ?: "")
        val encryptedPin = prefs.getString(KEY_USER_PIN_ENC, null)
        val pin = RonovaServerClient.sanitizePin(KeystoreSecurityHelper.decrypt(encryptedPin) ?: "")
        val age = (prefs.getString(KEY_USER_AGE, "") ?: "").filter { it.isDigit() }.take(3)
        val email = (prefs.getString(KEY_USER_EMAIL, "") ?: "").trim()
        val avatarIndex = prefs.getInt(KEY_USER_AVATAR_INDEX, 0).coerceAtLeast(0)
        val personaTraits = if (prefs.contains(KEY_PERSONA_TRAITS_JSON)) {
            decodeStringSet(prefs.getString(KEY_PERSONA_TRAITS_JSON, null), RonovaServerState.DEFAULT_PERSONA_TRAITS)
        } else {
            RonovaServerState.DEFAULT_PERSONA_TRAITS
        }
        val pinnedIds = decodeStringSet(prefs.getString(KEY_PINNED_CONVERSATIONS_JSON, null), emptySet())
        val temperature = prefs.getFloat(KEY_GENERATION_TEMPERATURE, 0.7f).coerceIn(0.0f, 2.0f)
        val autoTierReasoning = prefs.getBoolean(KEY_AUTO_TIER_REASONING, true)
        val storedReasoningCode = prefs.getString(KEY_DEFAULT_REASONING_MODE, null)
        val defaultReasoningMode = if (storedReasoningCode != null) {
            ReasoningMode.fromCode(storedReasoningCode)
        } else if (autoTierReasoning) {
            ReasoningMode.AUTO
        } else {
            ReasoningMode.OFF
        }
        val rawWindowTurns = prefs.getInt(KEY_CONTEXT_WINDOW_TURNS, RonovaServerState.DEFAULT_CONTEXT_WINDOW_TURNS)
        val contextWindowTurns = if (rawWindowTurns in RonovaServerState.CONTEXT_WINDOW_TURN_OPTIONS) {
            rawWindowTurns
        } else {
            RonovaServerState.DEFAULT_CONTEXT_WINDOW_TURNS
        }
        val miyoEnabled = prefs.getBoolean(KEY_MIYO_ENABLED, true)
        val chatMemorySettings = decodeChatMemorySettings(prefs.getString(KEY_CHAT_MEMORY_SETTINGS_JSON, null))
        val telemetry = decodeUsageTelemetry(
            prefs.getString(KEY_USAGE_TELEMETRY_JSON, null),
            fallbackContextLimit = catalog?.contextSize ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
        )
        val perModelTelemetry = decodePerModelTelemetry(
            prefs.getString(KEY_PER_MODEL_TELEMETRY_JSON, null),
            catalog = catalog
        )
        val lastActiveModelName = prefs.getString(KEY_LAST_ACTIVE_MODEL, "") ?: ""
        val messageToolEvents = decodeMessageToolEvents(prefs.getString(KEY_MESSAGE_TOOL_EVENTS_JSON, null))
        val messageTimelines = decodeMessageTimelines(prefs.getString(KEY_MESSAGE_TIMELINES_JSON, null))
        val messageSegments = decodeMessageSegments(prefs.getString(KEY_MESSAGE_SEGMENTS_JSON, null))
        val messageCollamProposals = decodeMessageCollamProposals(prefs.getString(KEY_MESSAGE_COLLAM_PROPOSALS_JSON, null))
        val messageCollamResults = decodeMessageCollamResults(prefs.getString(KEY_MESSAGE_COLLAM_RESULTS_JSON, null))
        val messageWebImages = decodeMessageWebImages(prefs.getString(KEY_MESSAGE_WEB_IMAGES_JSON, null))
        val messageMozartProposals = decodeMessageMozartProposals(prefs.getString(KEY_MESSAGE_MOZART_PROPOSALS_JSON, null))
        val messageMozartTracks = decodeMessageMozartTracks(prefs.getString(KEY_MESSAGE_MOZART_TRACKS_JSON, null))
        val mozartLibraryTracks = decodeMozartLibraryTracks(prefs.getString(KEY_MOZART_LIBRARY_TRACKS_JSON, null))
        val messagePerformanceMetrics = decodeMessagePerformanceMetrics(
            prefs.getString(KEY_MESSAGE_PERFORMANCE_METRICS_JSON, null)
        )
        val selection = RonovaUserSelection(
            flash = prefs.getString(KEY_SEL_FLASH, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            think = prefs.getString(KEY_SEL_THINK, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            astra = prefs.getString(KEY_SEL_ASTRA, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            image = prefs.getString(KEY_SEL_IMAGE, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            lora = prefs.getString(KEY_SEL_LORA, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            tts = prefs.getString(KEY_SEL_TTS, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            stt = prefs.getString(KEY_SEL_STT, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            music = prefs.getString(KEY_SEL_MUSIC, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO
        )
        val safetyMode = SafetyMode.fromRaw(prefs.getString(KEY_SAFETY_MODE, SafetyMode.STANDARD.wireValue))
        val hasSafetyPin = prefs.getBoolean(KEY_SAFETY_HAS_PIN, false)
        val selfSafetyActive = prefs.getBoolean(KEY_SAFETY_SELF_SAFETY, true)
        val activeWorkspaceId = prefs.getString(KEY_ACTIVE_WORKSPACE_ID, "") ?: ""
        val workspaceMetadataById = decodeWorkspaceMetadataMap(prefs.getString(KEY_WORKSPACE_METADATA_JSON, null))
        val workspaceSourcesById = decodeWorkspaceSourcesMap(prefs.getString(KEY_WORKSPACE_SOURCES_JSON, null))
        val workspaceMapsById = decodeWorkspaceMapsMap(prefs.getString(KEY_WORKSPACE_MAPS_JSON, null))
        val pendingDeletes = decodePendingDeletes(prefs.getString(KEY_PENDING_DELETES_JSON, null))
        val audioCatalog = prefs.getString(KEY_AUDIO_CATALOG_JSON, null)?.let { AudioCatalogResponse.fromJsonString(it) }
        val activeVoiceId = (prefs.getString(KEY_ACTIVE_VOICE_ID, null)
            ?: audioCatalog?.activeVoiceId
            ?: selection.tts.takeIf { !it.equals("Auto", ignoreCase = true) }
            ?: "").trim()
        val activeSttModel = (prefs.getString(KEY_ACTIVE_STT_MODEL, null)
            ?: audioCatalog?.activeSttModel
            ?: selection.stt.takeIf { !it.equals("Auto", ignoreCase = true) }
            ?: "").trim()
        val ttsSpeed = prefs.getFloat(
            KEY_TTS_SPEED,
            audioCatalog?.ttsSpeed ?: AudioCatalogResponse.DEFAULT_TTS_SPEED
        ).coerceIn(AudioCatalogResponse.MIN_TTS_SPEED, AudioCatalogResponse.MAX_TTS_SPEED)
        return RonovaServerState(
            serverBaseUrl = baseUrl,
            isConnected = isConnected,
            catalog = catalog,
            selection = selection,
            isOnboarded = isOnboarded,
            username = username,
            pin = pin,
            age = age,
            email = email,
            avatarIndex = avatarIndex,
            personaTraits = personaTraits,
            pinnedConversationIds = pinnedIds,
            generationTemperature = temperature,
            autoTierReasoningDefaults = autoTierReasoning,
            defaultReasoningMode = defaultReasoningMode,
            contextWindowTurns = contextWindowTurns,
            miyoEnabled = miyoEnabled,
            chatMemorySettings = chatMemorySettings,
            usageTelemetry = telemetry,
            perModelTelemetry = perModelTelemetry,
            lastActiveModelName = lastActiveModelName,
            messageToolEvents = messageToolEvents,
            messageTimelines = messageTimelines,
            messageSegments = messageSegments,
            messageCollamProposals = messageCollamProposals,
            messageCollamResults = messageCollamResults,
            messageWebImages = messageWebImages,
            messageMozartProposals = messageMozartProposals,
            messageMozartTracks = messageMozartTracks,
            mozartLibraryTracks = mozartLibraryTracks,
            messagePerformanceMetrics = messagePerformanceMetrics,
            endpointProfileId = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            lastSyncedAtMs = lastSyncedAtMs,
            safetyMode = safetyMode,
            hasSafetyPin = hasSafetyPin,
            selfSafetyActive = selfSafetyActive,
            isSafetySynced = false,
            activeWorkspaceId = activeWorkspaceId,
            workspaceMetadataById = workspaceMetadataById,
            workspaceSourcesById = workspaceSourcesById,
            workspaceMapsById = workspaceMapsById,
            pendingDeletes = pendingDeletes,
            audioCatalog = audioCatalog,
            activeVoiceId = activeVoiceId,
            activeSttModel = activeSttModel,
            ttsSpeed = ttsSpeed,
            localServerUrl = localServerUrl,
            remoteServerUrl = remoteServerUrl,
            savedServerPresets = savedServerPresets,
            hasSavedPasswordForActiveUrl = baseUrl.isNotBlank() && matchesStoredPasswordKey(baseUrl, savedPwdKeys),
            savedPasswordUrls = savedPwdKeys
        )
    }

    fun saveServerBaseUrl(baseUrl: String) {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val pwdKeys = synchronized(encryptedPasswordsByUrl) { encryptedPasswordsByUrl.keys.toSet() }
        prefs.edit().putString(KEY_SERVER_BASE_URL, normalized).apply()
        _state.value = _state.value.copy(
            serverBaseUrl = normalized,
            hasSavedPasswordForActiveUrl = normalized.isNotBlank() && matchesStoredPasswordKey(normalized, pwdKeys),
            savedPasswordUrls = pwdKeys
        )
    }

    fun saveServerSlotUrl(slot: ServerUrlSlot, url: String): String {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(url)
        val editor = prefs.edit()
        val updatedState = when (slot) {
            ServerUrlSlot.LOCAL -> {
                editor.putString(KEY_LOCAL_SERVER_URL, normalized)
                _state.value.copy(localServerUrl = normalized)
            }
            ServerUrlSlot.REMOTE -> {
                editor.putString(KEY_REMOTE_SERVER_URL, normalized)
                _state.value.copy(remoteServerUrl = normalized)
            }
        }
        editor.apply()
        _state.value = updatedState
        return normalized
    }

    fun switchActiveServerUrl(
        url: String,
        slotHint: ServerUrlSlot? = null,
        markDisconnectedIfChanged: Boolean = true
    ): String {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(url)
        if (normalized.isBlank()) return ""
        val current = _state.value
        val previousNormalized = RonovaServerClient.normalizeServerBaseUrl(current.serverBaseUrl)
        val targetSlot = slotHint ?: when {
            normalized.equals(RonovaServerClient.normalizeServerBaseUrl(current.localServerUrl), ignoreCase = true) ->
                ServerUrlSlot.LOCAL
            normalized.equals(RonovaServerClient.normalizeServerBaseUrl(current.remoteServerUrl), ignoreCase = true) ->
                ServerUrlSlot.REMOTE
            else -> RonovaServerClient.classifyServerUrlSlot(normalized)
        }
        val nextLocal = if (targetSlot == ServerUrlSlot.LOCAL) normalized else current.localServerUrl
        val nextRemote = if (targetSlot == ServerUrlSlot.REMOTE) normalized else current.remoteServerUrl
        val changed = !normalized.equals(previousNormalized, ignoreCase = true)
        val nextConnected = if (markDisconnectedIfChanged && changed) false else current.isConnected
        val pwdKeys = synchronized(encryptedPasswordsByUrl) { encryptedPasswordsByUrl.keys.toSet() }

        prefs.edit()
            .putString(KEY_SERVER_BASE_URL, normalized)
            .putString(KEY_LOCAL_SERVER_URL, nextLocal)
            .putString(KEY_REMOTE_SERVER_URL, nextRemote)
            .putBoolean(KEY_IS_CONNECTED, nextConnected)
            .apply()

        resetAuthChallengeSuppression(normalized)
        _state.value = current.copy(
            serverBaseUrl = normalized,
            localServerUrl = nextLocal,
            remoteServerUrl = nextRemote,
            isConnected = nextConnected,
            isSafetySynced = if (changed) false else current.isSafetySynced,
            hasSavedPasswordForActiveUrl = matchesStoredPasswordKey(normalized, pwdKeys),
            savedPasswordUrls = pwdKeys
        )
        return normalized
    }

    fun saveServerPreset(
        label: String,
        url: String,
        slot: ServerUrlSlot? = null
    ): ServerEndpointPreset? {
        val normalizedUrl = RonovaServerClient.normalizeServerBaseUrl(url)
        if (normalizedUrl.isBlank()) return null
        val targetSlot = slot ?: RonovaServerClient.classifyServerUrlSlot(normalizedUrl)
        val cleanLabel = label.trim().ifBlank {
            "${targetSlot.label} Server"
        }.take(48)
        val existing = _state.value.savedServerPresets
        val existingMatch = existing.firstOrNull {
            it.url.equals(normalizedUrl, ignoreCase = true)
        }
        val entry = ServerEndpointPreset(
            id = existingMatch?.id ?: "preset_${System.currentTimeMillis()}_${existing.size}",
            label = cleanLabel,
            url = normalizedUrl,
            slot = targetSlot
        )
        val updated = (existing.filterNot {
            it.id == entry.id || it.url.equals(normalizedUrl, ignoreCase = true)
        } + entry)
        prefs.edit()
            .putString(KEY_SAVED_SERVER_PRESETS_JSON, encodeServerPresets(updated))
            .apply()
        _state.value = _state.value.copy(savedServerPresets = updated)
        return entry
    }

    fun deleteServerPreset(presetId: String) {
        if (presetId.isBlank()) return
        val updated = _state.value.savedServerPresets.filterNot { it.id == presetId }
        if (updated.size == _state.value.savedServerPresets.size) return
        prefs.edit()
            .putString(KEY_SAVED_SERVER_PRESETS_JSON, encodeServerPresets(updated))
            .apply()
        _state.value = _state.value.copy(savedServerPresets = updated)
    }

    fun savePasswordForUrl(url: String, password: String) {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(url)
        if (normalized.isBlank()) return
        val cleanPassword = password.trim()
        if (cleanPassword.isEmpty()) {
            clearPasswordForUrl(normalized)
            return
        }
        val origin = RonovaServerClient.extractServerOrigin(normalized)
        val encrypted = KeystoreSecurityHelper.encrypt(cleanPassword)?.takeIf { it.isNotBlank() }
            ?: return
        val pwdKeys = synchronized(encryptedPasswordsByUrl) {
            encryptedPasswordsByUrl[normalized] = encrypted
            if (origin.isNotBlank() && !origin.equals(normalized, ignoreCase = true)) {
                encryptedPasswordsByUrl[origin] = encrypted
            }
            prefs.edit()
                .putString(KEY_SERVER_PASSWORDS_JSON, encodeEncryptedPasswordsMap(encryptedPasswordsByUrl))
                .apply()
            encryptedPasswordsByUrl.keys.toSet()
        }
        resetAuthChallengeSuppression(normalized)
        val activeChallenge = _authChallenge.value
        if (activeChallenge != null && urlsShareOrigin(activeChallenge.normalizedServerUrl, normalized)) {
            _authChallenge.value = null
        }
        val activeUrl = RonovaServerClient.normalizeServerBaseUrl(_state.value.serverBaseUrl)
        _state.value = _state.value.copy(
            hasSavedPasswordForActiveUrl = activeUrl.isNotBlank() && matchesStoredPasswordKey(activeUrl, pwdKeys),
            savedPasswordUrls = pwdKeys
        )
    }

    fun getPasswordForUrl(url: String): String? {
        return getPasswordForRequestUrl(url)
    }

    fun getPasswordForRequestUrl(requestUrl: String): String? {
        if (requestUrl.isBlank()) return null
        val normalized = RonovaServerClient.normalizeServerBaseUrl(requestUrl)
        val origin = RonovaServerClient.extractServerOrigin(requestUrl)
        val encrypted = synchronized(encryptedPasswordsByUrl) {
            encryptedPasswordsByUrl.entries.firstOrNull {
                normalized.isNotBlank() && it.key.equals(normalized, ignoreCase = true)
            }?.value
                ?: encryptedPasswordsByUrl.entries.firstOrNull {
                    origin.isNotBlank() && it.key.equals(origin, ignoreCase = true)
                }?.value
                ?: encryptedPasswordsByUrl.entries.firstOrNull {
                    origin.isNotBlank() && RonovaServerClient.extractServerOrigin(it.key).equals(origin, ignoreCase = true)
                }?.value
        } ?: return null
        return KeystoreSecurityHelper.decrypt(encrypted)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun clearPasswordForUrl(url: String) {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(url)
        val origin = RonovaServerClient.extractServerOrigin(url)
        if (normalized.isBlank() && origin.isBlank()) return
        val pwdKeys = synchronized(encryptedPasswordsByUrl) {
            val iterator = encryptedPasswordsByUrl.entries.iterator()
            var removed = false
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val entryOrigin = RonovaServerClient.extractServerOrigin(entry.key)
                if ((normalized.isNotBlank() && entry.key.equals(normalized, ignoreCase = true)) ||
                    (origin.isNotBlank() && (entry.key.equals(origin, ignoreCase = true) || entryOrigin.equals(origin, ignoreCase = true)))
                ) {
                    iterator.remove()
                    removed = true
                }
            }
            if (removed) {
                prefs.edit()
                    .putString(KEY_SERVER_PASSWORDS_JSON, encodeEncryptedPasswordsMap(encryptedPasswordsByUrl))
                    .apply()
            }
            encryptedPasswordsByUrl.keys.toSet()
        }
        val activeUrl = RonovaServerClient.normalizeServerBaseUrl(_state.value.serverBaseUrl)
        _state.value = _state.value.copy(
            hasSavedPasswordForActiveUrl = activeUrl.isNotBlank() && matchesStoredPasswordKey(activeUrl, pwdKeys),
            savedPasswordUrls = pwdKeys
        )
    }

    fun hasPasswordForUrl(url: String): Boolean {
        return getPasswordForRequestUrl(url) != null
    }

    fun isRonovaRequestUrl(requestUrl: String): Boolean {
        val origin = RonovaServerClient.extractServerOrigin(requestUrl)
        if (origin.isBlank()) return false
        val current = _state.value
        val candidates = buildList {
            if (current.serverBaseUrl.isNotBlank()) add(current.serverBaseUrl)
            if (current.localServerUrl.isNotBlank()) add(current.localServerUrl)
            if (current.remoteServerUrl.isNotBlank()) add(current.remoteServerUrl)
            current.savedServerPresets.forEach { add(it.url) }
            addAll(current.savedPasswordUrls)
        }
        return candidates.any { candidate ->
            val candidateOrigin = RonovaServerClient.extractServerOrigin(candidate)
            candidateOrigin.isNotBlank() && candidateOrigin.equals(origin, ignoreCase = true)
        }
    }

    fun reportUnauthorized(
        requestUrl: String,
        requestPath: String = "",
        isStalePassword: Boolean = false
    ) {
        val origin = RonovaServerClient.extractServerOrigin(requestUrl)
            .ifBlank { RonovaServerClient.normalizeServerBaseUrl(_state.value.serverBaseUrl) }
        if (origin.isBlank()) return

        val existing = _authChallenge.value
        if (existing != null && urlsShareOrigin(existing.normalizedServerUrl, origin)) {
            return
        }

        val dismissedAt = dismissedChallengeAtByOrigin[origin.lowercase()] ?: 0L
        if (dismissedAt > 0L && (System.currentTimeMillis() - dismissedAt) < AUTH_CHALLENGE_DISMISS_COOLDOWN_MS) {
            return
        }

        val resolvedServerUrl = resolvePreferredServerUrlForOrigin(origin)
        val reason = if (isStalePassword) {
            "The saved password for this server was rejected (401 Unauthorized). Please enter the updated password."
        } else {
            "This Ronova Server requires a password to connect (401 Unauthorized)."
        }

        _authChallenge.value = RonovaAuthChallenge(
            normalizedServerUrl = resolvedServerUrl,
            requestPath = requestPath,
            reason = reason,
            isStalePassword = isStalePassword
        )
    }

    fun dismissAuthChallenge() {
        val current = _authChallenge.value
        if (current != null) {
            val origin = RonovaServerClient.extractServerOrigin(current.normalizedServerUrl)
                .ifBlank { current.normalizedServerUrl }
            dismissedChallengeAtByOrigin[origin.lowercase()] = System.currentTimeMillis()
        }
        _authChallenge.value = null
    }

    fun resetAuthChallengeSuppression(url: String? = null) {
        if (url.isNullOrBlank()) {
            dismissedChallengeAtByOrigin.clear()
            return
        }
        val origin = RonovaServerClient.extractServerOrigin(url).ifBlank { url }
        dismissedChallengeAtByOrigin.remove(origin.lowercase())
    }

    private fun resolvePreferredServerUrlForOrigin(origin: String): String {
        val current = _state.value
        val candidates = listOf(current.serverBaseUrl, current.localServerUrl, current.remoteServerUrl) +
            current.savedServerPresets.map { it.url }
        return candidates
            .map { RonovaServerClient.normalizeServerBaseUrl(it) }
            .firstOrNull { it.isNotBlank() && urlsShareOrigin(it, origin) }
            ?: origin
    }

    private fun urlsShareOrigin(a: String, b: String): Boolean {
        val originA = RonovaServerClient.extractServerOrigin(a)
        val originB = RonovaServerClient.extractServerOrigin(b)
        return originA.isNotBlank() && originA.equals(originB, ignoreCase = true)
    }

    private fun matchesStoredPasswordKey(url: String, keys: Set<String>): Boolean {
        val norm = RonovaServerClient.normalizeServerBaseUrl(url)
        val origin = RonovaServerClient.extractServerOrigin(url)
        return keys.any { k ->
            (norm.isNotBlank() && k.equals(norm, ignoreCase = true)) ||
                (origin.isNotBlank() && RonovaServerClient.extractServerOrigin(k).equals(origin, ignoreCase = true))
        }
    }

    fun saveUserCredentials(username: String, pin: String) {
        val current = _state.value
        saveUserProfile(
            username = username,
            pin = pin,
            age = current.age,
            email = current.email,
            avatarIndex = current.avatarIndex,
            personaTraits = current.personaTraits,
            markOnboarded = current.isOnboarded
        )
    }

    fun completeOnboarding(
        username: String,
        pin: String,
        age: String = "",
        email: String = "",
        avatarIndex: Int = 0,
        personaTraits: Set<String> = RonovaServerState.DEFAULT_PERSONA_TRAITS
    ) {
        saveUserProfile(
            username = username,
            pin = pin,
            age = age,
            email = email,
            avatarIndex = avatarIndex,
            personaTraits = personaTraits,
            markOnboarded = true
        )
    }

    fun saveUserProfile(
        username: String,
        pin: String,
        age: String,
        email: String,
        avatarIndex: Int,
        personaTraits: Set<String>,
        markOnboarded: Boolean = _state.value.isOnboarded
    ) {
        val sanitizedUser = RonovaServerClient.sanitizeUsername(username)
        val cleanPin = RonovaServerClient.sanitizePin(pin)
        val cleanAge = age.filter { it.isDigit() }.take(3)
        val cleanEmail = email.trim()
        val safeAvatarIndex = avatarIndex.coerceAtLeast(0)
        val cleanTraits = personaTraits.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val encryptedPin = if (cleanPin.isEmpty()) null else KeystoreSecurityHelper.encrypt(cleanPin)

        val editor = prefs.edit()
            .putBoolean(KEY_IS_ONBOARDED, markOnboarded)
            .putString(KEY_USER_NAME, sanitizedUser)
            .putString(KEY_USER_AGE, cleanAge)
            .putString(KEY_USER_EMAIL, cleanEmail)
            .putInt(KEY_USER_AVATAR_INDEX, safeAvatarIndex)
            .putString(KEY_PERSONA_TRAITS_JSON, encodeStringSet(cleanTraits))

        if (encryptedPin == null) {
            editor.remove(KEY_USER_PIN_ENC)
        } else {
            editor.putString(KEY_USER_PIN_ENC, encryptedPin)
        }
        editor.apply()

        _state.value = _state.value.copy(
            isOnboarded = markOnboarded,
            username = sanitizedUser,
            pin = cleanPin,
            age = cleanAge,
            email = cleanEmail,
            avatarIndex = safeAvatarIndex,
            personaTraits = cleanTraits
        )
    }

    fun savePersonaTraits(personaTraits: Set<String>) {
        val cleanTraits = personaTraits.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        prefs.edit().putString(KEY_PERSONA_TRAITS_JSON, encodeStringSet(cleanTraits)).apply()
        _state.value = _state.value.copy(personaTraits = cleanTraits)
    }

    fun togglePinConversation(conversationId: String) {
        val current = _state.value.pinnedConversationIds
        val updated = if (conversationId in current) {
            current - conversationId
        } else {
            current + conversationId
        }
        prefs.edit().putString(KEY_PINNED_CONVERSATIONS_JSON, encodeStringSet(updated)).apply()
        _state.value = _state.value.copy(pinnedConversationIds = updated)
    }

    fun isConversationPinned(conversationId: String): Boolean {
        return conversationId in _state.value.pinnedConversationIds
    }

    fun saveGenerationPreferences(
        temperature: Float,
        autoTierReasoningDefaults: Boolean,
        defaultReasoningMode: ReasoningMode? = null
    ) {
        val clampedTemp = temperature.coerceIn(0.0f, 2.0f)
        val resolvedMode = defaultReasoningMode ?: if (autoTierReasoningDefaults) {
            ReasoningMode.AUTO
        } else {
            ReasoningMode.OFF
        }
        val resolvedAutoTier = if (defaultReasoningMode != null) {
            defaultReasoningMode == ReasoningMode.AUTO
        } else {
            autoTierReasoningDefaults
        }
        prefs.edit()
            .putFloat(KEY_GENERATION_TEMPERATURE, clampedTemp)
            .putBoolean(KEY_AUTO_TIER_REASONING, resolvedAutoTier)
            .putString(KEY_DEFAULT_REASONING_MODE, resolvedMode.code)
            .apply()
        _state.value = _state.value.copy(
            generationTemperature = clampedTemp,
            autoTierReasoningDefaults = resolvedAutoTier,
            defaultReasoningMode = resolvedMode
        )
    }

    fun saveContextWindowTurns(turns: Int) {
        val resolved = if (turns in RonovaServerState.CONTEXT_WINDOW_TURN_OPTIONS) {
            turns
        } else {
            RonovaServerState.DEFAULT_CONTEXT_WINDOW_TURNS
        }
        prefs.edit().putInt(KEY_CONTEXT_WINDOW_TURNS, resolved).apply()
        _state.value = _state.value.copy(contextWindowTurns = resolved)
    }

    fun setMiyoEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_MIYO_ENABLED, enabled).apply()
        _state.value = _state.value.copy(miyoEnabled = enabled)
    }

    fun saveChatMemorySettings(
        conversationId: String,
        excludeFromMemory: Boolean,
        pinnedNote: String
    ) {
        if (conversationId.isBlank()) return
        val cleanNote = pinnedNote.trim()
        val updatedMap = _state.value.chatMemorySettings.toMutableMap().apply {
            if (!excludeFromMemory && cleanNote.isEmpty()) {
                remove(conversationId)
            } else {
                put(
                    conversationId,
                    ChatMemorySettings(
                        excludeFromMemory = excludeFromMemory,
                        pinnedNote = cleanNote
                    )
                )
            }
        }.toMap()
        prefs.edit()
            .putString(KEY_CHAT_MEMORY_SETTINGS_JSON, encodeChatMemorySettings(updatedMap))
            .apply()
        _state.value = _state.value.copy(chatMemorySettings = updatedMap)
    }

    fun memorySettingsForChat(conversationId: String): ChatMemorySettings {
        return _state.value.memorySettingsForChat(conversationId)
    }

    fun saveMessageToolEvents(messageId: String, events: List<RonovaToolEvent>) {
        if (messageId.isBlank() || events.isEmpty()) return
        val updated = LinkedHashMap<String, List<RonovaToolEvent>>(_state.value.messageToolEvents)
        updated.remove(messageId)
        updated[messageId] = events
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_TOOL_EVENTS_JSON, encodeMessageToolEvents(snapshot))
            .apply()
        _state.value = _state.value.copy(messageToolEvents = snapshot)
    }

    fun toolEventsForMessage(messageId: String): List<RonovaToolEvent> {
        return _state.value.toolEventsForMessage(messageId)
    }

    fun saveMessageTimeline(messageId: String, entries: List<RonovaTimelineEntry>) {
        if (messageId.isBlank() || entries.isEmpty()) return
        val updated = LinkedHashMap<String, List<RonovaTimelineEntry>>(_state.value.messageTimelines)
        updated.remove(messageId)
        updated[messageId] = entries
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_TIMELINES_JSON, encodeMessageTimelines(snapshot))
            .apply()
        _state.value = _state.value.copy(messageTimelines = snapshot)
    }

    fun timelineForMessage(messageId: String): List<RonovaTimelineEntry> {
        return _state.value.timelineForMessage(messageId)
    }

    fun saveMessageSegments(
        messageId: String?,
        answerId: String?,
        segments: List<AssistantMessageSegment>
    ) {
        if (segments.isEmpty()) return
        val cleanAnswerId = answerId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanMessageId = messageId?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanAnswerId == null && cleanMessageId == null) return

        val updated = LinkedHashMap<String, List<AssistantMessageSegment>>(_state.value.messageSegments)
        cleanAnswerId?.let { ansId ->
            val key = SegmentStorageKey.answerKey(ansId)
            updated.remove(key)
            updated[key] = segments
        }
        cleanMessageId?.let { msgId ->
            updated.remove(msgId)
            updated[msgId] = segments
        }
        while (updated.size > MAX_PERSISTED_SEGMENTS) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_SEGMENTS_JSON, encodeMessageSegments(snapshot))
            .apply()
        _state.value = _state.value.copy(messageSegments = snapshot)
    }

    fun segmentsForMessage(messageId: String, answerId: String? = null): List<AssistantMessageSegment> {
        return _state.value.segmentsForMessage(messageId = messageId, answerId = answerId)
    }

    fun saveMessageCollamProposal(messageId: String, proposal: CollamProposal) {
        if (messageId.isBlank()) return
        val updated = LinkedHashMap<String, CollamProposal>(_state.value.messageCollamProposals)
        updated.remove(messageId)
        updated[messageId] = proposal
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_COLLAM_PROPOSALS_JSON, encodeMessageCollamProposals(snapshot))
            .apply()
        _state.value = _state.value.copy(messageCollamProposals = snapshot)
    }

    fun appendMessageCollamResults(messageId: String, results: List<StudioImageItem>) {
        if (messageId.isBlank() || results.isEmpty()) return
        val updated = LinkedHashMap<String, List<StudioImageItem>>(_state.value.messageCollamResults)
        val merged = (updated[messageId].orEmpty() + results).distinctBy { it.id }
        updated.remove(messageId)
        updated[messageId] = merged
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_COLLAM_RESULTS_JSON, encodeMessageCollamResults(snapshot))
            .apply()
        _state.value = _state.value.copy(messageCollamResults = snapshot)
    }

    fun removeCollamResultEverywhere(imageId: String) {
        if (imageId.isBlank()) return
        val current = _state.value.messageCollamResults
        if (current.isEmpty()) return
        val updated = current.mapValues { (_, list) ->
            list.filterNot { it.id == imageId }
        }.filterValues { it.isNotEmpty() }
        if (updated.size == current.size && updated.all { (k, v) -> current[k]?.size == v.size }) {
            return
        }
        prefs.edit()
            .putString(KEY_MESSAGE_COLLAM_RESULTS_JSON, encodeMessageCollamResults(updated))
            .apply()
        _state.value = _state.value.copy(messageCollamResults = updated)
    }

    fun saveMessageWebImages(messageId: String, images: List<WebImageResult>) {
        if (messageId.isBlank() || images.isEmpty()) return
        val updated = LinkedHashMap<String, List<WebImageResult>>(_state.value.messageWebImages)
        val merged = (updated[messageId].orEmpty() + images)
            .distinctBy { "${it.effectiveFullImageUrl}|${it.sourceUrl}" }
        updated.remove(messageId)
        updated[messageId] = merged
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_WEB_IMAGES_JSON, encodeMessageWebImages(snapshot))
            .apply()
        _state.value = _state.value.copy(messageWebImages = snapshot)
    }

    fun saveMessageMozartProposal(messageId: String, proposal: MozartProposal) {
        if (messageId.isBlank()) return
        val updated = LinkedHashMap<String, MozartProposal>(_state.value.messageMozartProposals).apply {
            remove(messageId)
            put(messageId, proposal)
        }
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_MOZART_PROPOSALS_JSON, encodeMessageMozartProposals(snapshot))
            .apply()
        _state.value = _state.value.copy(messageMozartProposals = snapshot)
    }

    fun saveMessageMozartTrack(messageId: String, track: MozartTrackItem) {
        if (messageId.isBlank()) return
        val updated = LinkedHashMap<String, MozartTrackItem>(_state.value.messageMozartTracks).apply {
            remove(messageId)
            put(messageId, track)
        }
        while (updated.size > MAX_PERSISTED_TOOL_EVENT_MESSAGES) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_MOZART_TRACKS_JSON, encodeMessageMozartTracks(snapshot))
            .apply()
        _state.value = _state.value.copy(messageMozartTracks = snapshot)
    }

    fun saveMozartLibraryTracks(tracks: List<MozartTrackItem>) {
        val cleaned = tracks.distinctBy { it.id }.sortedByDescending { it.timestampMs }
        prefs.edit()
            .putString(KEY_MOZART_LIBRARY_TRACKS_JSON, encodeMozartLibraryTracks(cleaned))
            .apply()
        _state.value = _state.value.copy(mozartLibraryTracks = cleaned)
    }

    fun upsertMozartLibraryTrack(track: MozartTrackItem) {
        val merged = (listOf(track) + _state.value.mozartLibraryTracks)
            .distinctBy { it.id }
            .sortedByDescending { it.timestampMs }
        saveMozartLibraryTracks(merged)
    }

    fun removeMozartLibraryTrack(trackId: String) {
        if (trackId.isBlank()) return
        val updatedLibrary = _state.value.mozartLibraryTracks.filterNot { it.id == trackId }
        val updatedMsgTracks = _state.value.messageMozartTracks.filterValues { it.id != trackId }
        prefs.edit()
            .putString(KEY_MOZART_LIBRARY_TRACKS_JSON, encodeMozartLibraryTracks(updatedLibrary))
            .putString(KEY_MESSAGE_MOZART_TRACKS_JSON, encodeMessageMozartTracks(updatedMsgTracks))
            .apply()
        _state.value = _state.value.copy(
            mozartLibraryTracks = updatedLibrary,
            messageMozartTracks = updatedMsgTracks
        )
    }

    fun saveMozartEngineStatus(status: MozartEngineStatus?) {
        _state.value = _state.value.copy(mozartEngineStatus = status)
    }

    fun saveMessagePerformanceMetrics(
        messageId: String?,
        answerId: String?,
        metrics: MessagePerformanceMetrics
    ) {
        if (!metrics.hasDisplayableMetric() && metrics.modelName.isNullOrBlank()) return
        val updated = LinkedHashMap<String, MessagePerformanceMetrics>(_state.value.messagePerformanceMetrics)
        val answerKey = answerId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            PerformanceMetricsCalculator.answerStorageKey(it)
        }
        val msgKey = messageId?.trim()?.takeIf { it.isNotEmpty() }
        if (answerKey == null && msgKey == null) return
        answerKey?.let { key ->
            updated.remove(key)
            updated[key] = metrics
        }
        msgKey?.let { key ->
            updated.remove(key)
            updated[key] = metrics
        }
        while (updated.size > MAX_PERSISTED_PERFORMANCE_METRICS) {
            val oldestKey = updated.keys.firstOrNull() ?: break
            updated.remove(oldestKey)
        }
        val snapshot = updated.toMap()
        prefs.edit()
            .putString(KEY_MESSAGE_PERFORMANCE_METRICS_JSON, encodeMessagePerformanceMetrics(snapshot))
            .apply()
        _state.value = _state.value.copy(messagePerformanceMetrics = snapshot)
    }

    fun updateMessageTokensPerSecond(
        messageId: String?,
        answerId: String?,
        tokensPerSecond: Double
    ) {
        if (tokensPerSecond.isNaN() || tokensPerSecond.isInfinite() || tokensPerSecond <= 0.0) return
        val current = _state.value.messagePerformanceMetrics
        val answerKey = answerId?.trim()?.takeIf { it.isNotEmpty() }?.let {
            PerformanceMetricsCalculator.answerStorageKey(it)
        }
        val msgKey = messageId?.trim()?.takeIf { it.isNotEmpty() }
        if (answerKey == null && msgKey == null) return
        val existing = answerKey?.let { current[it] } ?: msgKey?.let { current[it] } ?: return
        val updatedMetrics = existing.copy(tokensPerSecond = tokensPerSecond)
        saveMessagePerformanceMetrics(
            messageId = msgKey,
            answerId = answerId,
            metrics = updatedMetrics
        )
    }

    fun saveActiveWorkspaceId(workspaceId: String) {
        val clean = workspaceId.trim()
        prefs.edit().putString(KEY_ACTIVE_WORKSPACE_ID, clean).apply()
        _state.value = _state.value.copy(activeWorkspaceId = clean)
    }

    fun saveWorkspaceMetadata(metadata: WorkspaceMetadata) {
        if (metadata.localWorkspaceId.isBlank()) return
        val updated = _state.value.workspaceMetadataById.toMutableMap().apply {
            put(metadata.localWorkspaceId, metadata)
        }.toMap()
        prefs.edit()
            .putString(KEY_WORKSPACE_METADATA_JSON, encodeWorkspaceMetadataMap(updated))
            .apply()
        _state.value = _state.value.copy(workspaceMetadataById = updated)
    }

    fun removeWorkspaceMetadataAndSources(workspaceId: String) {
        if (workspaceId.isBlank()) return
        val updatedMeta = _state.value.workspaceMetadataById - workspaceId
        val updatedSources = _state.value.workspaceSourcesById - workspaceId
        val updatedMaps = _state.value.workspaceMapsById - workspaceId
        val nextActive = if (_state.value.activeWorkspaceId == workspaceId) "" else _state.value.activeWorkspaceId
        prefs.edit()
            .putString(KEY_WORKSPACE_METADATA_JSON, encodeWorkspaceMetadataMap(updatedMeta))
            .putString(KEY_WORKSPACE_SOURCES_JSON, encodeWorkspaceSourcesMap(updatedSources))
            .putString(KEY_WORKSPACE_MAPS_JSON, encodeWorkspaceMapsMap(updatedMaps))
            .putString(KEY_ACTIVE_WORKSPACE_ID, nextActive)
            .apply()
        _state.value = _state.value.copy(
            workspaceMetadataById = updatedMeta,
            workspaceSourcesById = updatedSources,
            workspaceMapsById = updatedMaps,
            activeWorkspaceId = nextActive
        )
    }

    fun saveWorkspaceSources(workspaceId: String, sources: List<WorkspaceSourceItem>) {
        if (workspaceId.isBlank()) return
        val updated = _state.value.workspaceSourcesById.toMutableMap().apply {
            if (sources.isEmpty()) {
                remove(workspaceId)
            } else {
                put(workspaceId, sources)
            }
        }.toMap()
        prefs.edit()
            .putString(KEY_WORKSPACE_SOURCES_JSON, encodeWorkspaceSourcesMap(updated))
            .apply()
        _state.value = _state.value.copy(workspaceSourcesById = updated)
    }

    fun saveWorkspaceMap(workspaceId: String, entries: List<WorkspaceMapEntry>) {
        if (workspaceId.isBlank()) return
        val updated = _state.value.workspaceMapsById.toMutableMap().apply {
            if (entries.isEmpty()) {
                remove(workspaceId)
            } else {
                put(workspaceId, entries)
            }
        }.toMap()
        prefs.edit()
            .putString(KEY_WORKSPACE_MAPS_JSON, encodeWorkspaceMapsMap(updated))
            .apply()
        _state.value = _state.value.copy(workspaceMapsById = updated)
    }

    fun migrateWorkspaceData(
        oldWorkspaceId: String,
        newWorkspaceId: String,
        updatedMetadata: WorkspaceMetadata? = null
    ) {
        val cleanOld = oldWorkspaceId.trim()
        val cleanNew = newWorkspaceId.trim()
        if (cleanNew.isEmpty()) return

        val current = _state.value
        val updatedMeta = current.workspaceMetadataById.toMutableMap()
        val existingOldMeta = if (cleanOld.isNotEmpty() && cleanOld != cleanNew) {
            updatedMeta.remove(cleanOld)
        } else {
            updatedMeta[cleanNew]
        }
        val finalMeta = (updatedMetadata ?: existingOldMeta)?.copy(localWorkspaceId = cleanNew)
        if (finalMeta != null) {
            updatedMeta[cleanNew] = finalMeta
        }

        val updatedSources = current.workspaceSourcesById.toMutableMap()
        if (cleanOld.isNotEmpty() && cleanOld != cleanNew) {
            val oldSources = updatedSources.remove(cleanOld).orEmpty()
            if (oldSources.isNotEmpty()) {
                val merged = (oldSources.map { it.copy(workspaceId = cleanNew) } + updatedSources[cleanNew].orEmpty())
                    .distinctBy { it.id }
                updatedSources[cleanNew] = merged
            }
        }

        val updatedMaps = current.workspaceMapsById.toMutableMap()
        if (cleanOld.isNotEmpty() && cleanOld != cleanNew) {
            val oldEntries = updatedMaps.remove(cleanOld).orEmpty()
            if (oldEntries.isNotEmpty()) {
                updatedMaps[cleanNew] = (oldEntries + updatedMaps[cleanNew].orEmpty())
                    .distinctBy { "${it.sourceId}:${it.archiveName}:${it.path}:${it.filename}" }
            }
        }

        val nextActive = if (cleanOld.isNotEmpty() && current.activeWorkspaceId == cleanOld) {
            cleanNew
        } else {
            current.activeWorkspaceId
        }

        prefs.edit()
            .putString(KEY_WORKSPACE_METADATA_JSON, encodeWorkspaceMetadataMap(updatedMeta))
            .putString(KEY_WORKSPACE_SOURCES_JSON, encodeWorkspaceSourcesMap(updatedSources))
            .putString(KEY_WORKSPACE_MAPS_JSON, encodeWorkspaceMapsMap(updatedMaps))
            .putString(KEY_ACTIVE_WORKSPACE_ID, nextActive)
            .apply()
        _state.value = current.copy(
            workspaceMetadataById = updatedMeta.toMap(),
            workspaceSourcesById = updatedSources.toMap(),
            workspaceMapsById = updatedMaps.toMap(),
            activeWorkspaceId = nextActive
        )
    }

    fun recordTurnUsage(
        metrics: StreamUsageMetrics,
        catalogContextSize: Int? = null,
        modelName: String? = null
    ) {
        val current = _state.value
        val resolvedModel = modelName?.trim()?.takeIf { it.isNotEmpty() }
            ?: current.lastActiveModelName.takeIf { it.isNotBlank() }
            ?: current.catalog?.llmModels?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MODEL_TELEMETRY_KEY

        val canonicalModelKey = current.perModelTelemetry.keys.firstOrNull {
            it.equals(resolvedModel, ignoreCase = true)
        } ?: resolvedModel

        val existingModelTelemetry = current.perModelTelemetry[canonicalModelKey]
            ?: RonovaUsageTelemetry(
                contextSizeLimit = current.catalog?.contextSizeForModel(canonicalModelKey)
                    ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
            )

        val maxContext = (catalogContextSize?.takeIf { it > 0 }
            ?: current.catalog?.contextSizeForModel(canonicalModelKey)?.takeIf { it > 0 }
            ?: existingModelTelemetry.contextSizeLimit)
            .coerceAtLeast(1)

        val promptTok = metrics.promptTokens.coerceAtLeast(0)
        val completionTok = metrics.completionTokens.coerceAtLeast(0)
        val totalTok = if (metrics.totalTokens > 0) metrics.totalTokens else (promptTok + completionTok)
        val predSpeed = metrics.predictedPerSecond?.takeIf { it > 0.0 }
            ?: existingModelTelemetry.lastPredictedTokensPerSecond
        val promptSpeed = metrics.promptPerSecond?.takeIf { it > 0.0 }
            ?: existingModelTelemetry.lastPromptTokensPerSecond

        val now = System.currentTimeMillis()
        val updatedModelTelemetry = existingModelTelemetry.copy(
            contextSizeLimit = maxContext,
            lastPromptTokens = promptTok,
            lastCompletionTokens = completionTok,
            lastTotalTokens = totalTok,
            lastPredictedTokensPerSecond = predSpeed,
            lastPromptTokensPerSecond = promptSpeed,
            cumulativePromptTokens = existingModelTelemetry.cumulativePromptTokens + promptTok.toLong(),
            cumulativeCompletionTokens = existingModelTelemetry.cumulativeCompletionTokens + completionTok.toLong(),
            totalTurnsRecorded = existingModelTelemetry.totalTurnsRecorded + 1,
            lastUpdatedMs = now
        )

        val updatedPerModelMap = current.perModelTelemetry.toMutableMap().apply {
            put(canonicalModelKey, updatedModelTelemetry)
        }.toMap()

        prefs.edit()
            .putString(KEY_USAGE_TELEMETRY_JSON, encodeUsageTelemetry(updatedModelTelemetry))
            .putString(KEY_PER_MODEL_TELEMETRY_JSON, encodePerModelTelemetry(updatedPerModelMap))
            .putString(KEY_LAST_ACTIVE_MODEL, canonicalModelKey)
            .apply()

        _state.value = current.copy(
            usageTelemetry = updatedModelTelemetry,
            perModelTelemetry = updatedPerModelMap,
            lastActiveModelName = canonicalModelKey
        )
    }

    fun resetSessionUsage(modelName: String? = null) {
        val current = _state.value
        val cleanModel = modelName?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanModel == null) {
            val maxContext = current.catalog?.contextSize?.takeIf { it > 0 }
                ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
            val reset = RonovaUsageTelemetry(contextSizeLimit = maxContext)
            prefs.edit()
                .putString(KEY_USAGE_TELEMETRY_JSON, encodeUsageTelemetry(reset))
                .putString(KEY_PER_MODEL_TELEMETRY_JSON, "{}")
                .apply()
            _state.value = current.copy(
                usageTelemetry = reset,
                perModelTelemetry = emptyMap()
            )
            return
        }

        val matchingKey = current.perModelTelemetry.keys.firstOrNull {
            it.equals(cleanModel, ignoreCase = true)
        } ?: cleanModel
        val maxContext = current.catalog?.contextSizeForModel(matchingKey)
            ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
        val resetEntry = RonovaUsageTelemetry(contextSizeLimit = maxContext)
        val updatedMap = current.perModelTelemetry.toMutableMap().apply {
            remove(matchingKey)
        }.toMap()
        val shouldResetPrimary = current.lastActiveModelName.equals(matchingKey, ignoreCase = true) ||
            updatedMap.isEmpty()
        val updatedPrimary = if (shouldResetPrimary) resetEntry else current.usageTelemetry

        prefs.edit()
            .putString(KEY_USAGE_TELEMETRY_JSON, encodeUsageTelemetry(updatedPrimary))
            .putString(KEY_PER_MODEL_TELEMETRY_JSON, encodePerModelTelemetry(updatedMap))
            .apply()

        _state.value = current.copy(
            usageTelemetry = updatedPrimary,
            perModelTelemetry = updatedMap
        )
    }

    fun saveConnection(
        serverBaseUrl: String,
        isConnected: Boolean,
        catalog: RonovaServerCatalog?
    ) {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(serverBaseUrl)
        val now = if (isConnected) System.currentTimeMillis() else _state.value.lastSyncedAtMs
        val current = _state.value
        val slot = if (normalized.isNotBlank()) RonovaServerClient.classifyServerUrlSlot(normalized) else null
        val nextLocal = when {
            normalized.isBlank() -> current.localServerUrl
            normalized.equals(RonovaServerClient.normalizeServerBaseUrl(current.remoteServerUrl), ignoreCase = true) ->
                current.localServerUrl
            slot == ServerUrlSlot.LOCAL -> normalized
            else -> current.localServerUrl
        }
        val nextRemote = when {
            normalized.isBlank() -> current.remoteServerUrl
            normalized.equals(RonovaServerClient.normalizeServerBaseUrl(current.localServerUrl), ignoreCase = true) ->
                current.remoteServerUrl
            slot == ServerUrlSlot.REMOTE -> normalized
            else -> current.remoteServerUrl
        }
        val pwdKeys = synchronized(encryptedPasswordsByUrl) { encryptedPasswordsByUrl.keys.toSet() }

        val editor = prefs.edit()
            .putString(KEY_SERVER_BASE_URL, normalized)
            .putString(KEY_LOCAL_SERVER_URL, nextLocal)
            .putString(KEY_REMOTE_SERVER_URL, nextRemote)
            .putBoolean(KEY_IS_CONNECTED, isConnected)
            .putLong(KEY_LAST_SYNCED_AT, now)
        if (catalog != null) {
            editor.putString(KEY_CATALOG_JSON, encodeCatalog(catalog))
        }
        val updatedCatalog = catalog ?: current.catalog
        val updatedPerModel = if (catalog != null && current.perModelTelemetry.isNotEmpty()) {
            val mapped = current.perModelTelemetry.mapValues { (modelKey, value) ->
                value.copy(contextSizeLimit = catalog.contextSizeForModel(modelKey))
            }
            editor.putString(KEY_PER_MODEL_TELEMETRY_JSON, encodePerModelTelemetry(mapped))
            mapped
        } else {
            current.perModelTelemetry
        }
        val updatedTelemetry = if (catalog != null && catalog.contextSize > 0) {
            val activeModel = current.lastActiveModelName
            val syncedLimit = if (activeModel.isNotBlank()) {
                catalog.contextSizeForModel(activeModel)
            } else {
                catalog.contextSize
            }
            val synced = current.usageTelemetry.copy(contextSizeLimit = syncedLimit)
            editor.putString(KEY_USAGE_TELEMETRY_JSON, encodeUsageTelemetry(synced))
            synced
        } else {
            current.usageTelemetry
        }
        editor.apply()
        _state.value = current.copy(
            serverBaseUrl = normalized,
            localServerUrl = nextLocal,
            remoteServerUrl = nextRemote,
            isConnected = isConnected,
            catalog = updatedCatalog,
            usageTelemetry = updatedTelemetry,
            perModelTelemetry = updatedPerModel,
            lastSyncedAtMs = now,
            hasSavedPasswordForActiveUrl = normalized.isNotBlank() && matchesStoredPasswordKey(normalized, pwdKeys),
            savedPasswordUrls = pwdKeys
        )
    }

    fun markDisconnected(serverBaseUrl: String? = null) {
        val normalized = serverBaseUrl?.let { RonovaServerClient.normalizeServerBaseUrl(it) }
            ?: _state.value.serverBaseUrl
        val pwdKeys = synchronized(encryptedPasswordsByUrl) { encryptedPasswordsByUrl.keys.toSet() }
        prefs.edit()
            .putString(KEY_SERVER_BASE_URL, normalized)
            .putBoolean(KEY_IS_CONNECTED, false)
            .apply()
        _state.value = _state.value.copy(
            serverBaseUrl = normalized,
            isConnected = false,
            isSafetySynced = false,
            hasSavedPasswordForActiveUrl = normalized.isNotBlank() && matchesStoredPasswordKey(normalized, pwdKeys),
            savedPasswordUrls = pwdKeys
        )
    }

    fun saveSafetyStatus(status: SafetyStatusResponse) {
        prefs.edit()
            .putString(KEY_SAFETY_MODE, status.mode.wireValue)
            .putBoolean(KEY_SAFETY_HAS_PIN, status.hasPin)
            .putBoolean(KEY_SAFETY_SELF_SAFETY, status.selfSafety)
            .apply()
        _state.value = _state.value.copy(
            safetyMode = status.mode,
            hasSafetyPin = status.hasPin,
            selfSafetyActive = status.selfSafety,
            isSafetySynced = true
        )
    }

    fun saveIndexingStatus(status: IndexingStatusResponse?) {
        _state.value = _state.value.copy(indexingStatus = status)
    }

    @Synchronized
    fun enqueuePendingDelete(action: PendingDeleteAction) {
        if (action.targetId.isBlank()) return
        val current = _state.value.pendingDeletes
        val pruned = current.filterNot { existing ->
            val sameTarget = existing.type == action.type &&
                existing.targetId == action.targetId &&
                existing.parentWorkspaceId == action.parentWorkspaceId
            val redundantChildSource = action.type == PendingDeleteType.WORKSPACE &&
                existing.type == PendingDeleteType.SOURCE &&
                existing.parentWorkspaceId == action.targetId
            sameTarget || redundantChildSource
        }
        val updated = pruned + action
        prefs.edit()
            .putString(KEY_PENDING_DELETES_JSON, encodePendingDeletes(updated))
            .apply()
        _state.value = _state.value.copy(pendingDeletes = updated)
    }

    @Synchronized
    fun removePendingDelete(actionId: String) {
        if (actionId.isBlank()) return
        val current = _state.value.pendingDeletes
        val updated = current.filterNot { it.id == actionId }
        if (updated.size == current.size) return
        prefs.edit()
            .putString(KEY_PENDING_DELETES_JSON, encodePendingDeletes(updated))
            .apply()
        _state.value = _state.value.copy(pendingDeletes = updated)
    }

    fun saveSelection(selection: RonovaUserSelection) {
        prefs.edit()
            .putString(KEY_SEL_FLASH, selection.flash)
            .putString(KEY_SEL_THINK, selection.think)
            .putString(KEY_SEL_ASTRA, selection.astra)
            .putString(KEY_SEL_IMAGE, selection.image)
            .putString(KEY_SEL_LORA, selection.lora)
            .putString(KEY_SEL_TTS, selection.tts)
            .putString(KEY_SEL_STT, selection.stt)
            .putString(KEY_SEL_MUSIC, selection.music)
            .apply()
        _state.value = _state.value.copy(selection = selection)
    }

    fun saveAudioCatalog(catalog: AudioCatalogResponse) {
        val current = _state.value
        val resolvedVoiceId = current.activeVoiceId.takeIf { existing ->
            existing.isNotBlank() && catalog.ttsVoices.any { it.id.equals(existing, ignoreCase = true) }
        } ?: catalog.activeVoiceId.ifBlank { catalog.ttsVoices.firstOrNull()?.id.orEmpty() }
        val resolvedSttModel = current.activeSttModel.takeIf { existing ->
            existing.isNotBlank() && (catalog.sttModels.isEmpty() || catalog.sttModels.any { it.id.equals(existing, ignoreCase = true) })
        } ?: catalog.activeSttModel.ifBlank { catalog.sttModels.firstOrNull()?.id.orEmpty() }
        val resolvedSpeed = if (prefs.contains(KEY_TTS_SPEED)) {
            current.ttsSpeed
        } else {
            catalog.ttsSpeed
        }.coerceIn(AudioCatalogResponse.MIN_TTS_SPEED, AudioCatalogResponse.MAX_TTS_SPEED)

        val normalizedCatalog = catalog.copy(
            activeVoiceId = resolvedVoiceId,
            activeSttModel = resolvedSttModel,
            ttsSpeed = resolvedSpeed
        )
        prefs.edit()
            .putString(KEY_AUDIO_CATALOG_JSON, normalizedCatalog.toJsonObject().toString())
            .putString(KEY_ACTIVE_VOICE_ID, resolvedVoiceId)
            .putString(KEY_ACTIVE_STT_MODEL, resolvedSttModel)
            .putFloat(KEY_TTS_SPEED, resolvedSpeed)
            .apply()

        _state.value = current.copy(
            audioCatalog = normalizedCatalog,
            activeVoiceId = resolvedVoiceId,
            activeSttModel = resolvedSttModel,
            ttsSpeed = resolvedSpeed
        )
    }

    fun saveActiveVoice(voiceId: String) {
        val cleanId = voiceId.trim()
        val updatedCatalog = _state.value.audioCatalog?.copy(activeVoiceId = cleanId)
        val editor = prefs.edit()
            .putString(KEY_ACTIVE_VOICE_ID, cleanId)
            .putString(KEY_SEL_TTS, cleanId.ifBlank { RonovaUserSelection.AUTO })
        if (updatedCatalog != null) {
            editor.putString(KEY_AUDIO_CATALOG_JSON, updatedCatalog.toJsonObject().toString())
        }
        editor.apply()
        _state.value = _state.value.copy(
            activeVoiceId = cleanId,
            audioCatalog = updatedCatalog,
            selection = _state.value.selection.copy(tts = cleanId.ifBlank { RonovaUserSelection.AUTO })
        )
    }

    fun saveActiveSttModel(sttModelId: String) {
        val cleanId = sttModelId.trim()
        val updatedCatalog = _state.value.audioCatalog?.copy(activeSttModel = cleanId)
        val editor = prefs.edit()
            .putString(KEY_ACTIVE_STT_MODEL, cleanId)
            .putString(KEY_SEL_STT, cleanId.ifBlank { RonovaUserSelection.AUTO })
        if (updatedCatalog != null) {
            editor.putString(KEY_AUDIO_CATALOG_JSON, updatedCatalog.toJsonObject().toString())
        }
        editor.apply()
        _state.value = _state.value.copy(
            activeSttModel = cleanId,
            audioCatalog = updatedCatalog,
            selection = _state.value.selection.copy(stt = cleanId.ifBlank { RonovaUserSelection.AUTO })
        )
    }

    fun saveTtsSpeed(speed: Float) {
        val clamped = speed.coerceIn(AudioCatalogResponse.MIN_TTS_SPEED, AudioCatalogResponse.MAX_TTS_SPEED)
        val updatedCatalog = _state.value.audioCatalog?.copy(ttsSpeed = clamped)
        val editor = prefs.edit().putFloat(KEY_TTS_SPEED, clamped)
        if (updatedCatalog != null) {
            editor.putString(KEY_AUDIO_CATALOG_JSON, updatedCatalog.toJsonObject().toString())
        }
        editor.apply()
        _state.value = _state.value.copy(
            ttsSpeed = clamped,
            audioCatalog = updatedCatalog
        )
    }

    fun isRonovaServerProfile(profile: EndpointProfile?): Boolean {
        if (profile == null) return false
        val current = _state.value
        if (profile.id == current.endpointProfileId ||
            profile.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
        ) {
            return true
        }
        val profileOpenAiUrl = profile.baseUrl.trim().trimEnd('/')
        val knownRoots = buildList {
            if (current.serverBaseUrl.isNotBlank()) add(current.serverBaseUrl)
            if (current.localServerUrl.isNotBlank()) add(current.localServerUrl)
            if (current.remoteServerUrl.isNotBlank()) add(current.remoteServerUrl)
            current.savedServerPresets.forEach { add(it.url) }
            addAll(current.savedPasswordUrls)
        }
        return knownRoots.any { root ->
            val expectedOpenAiUrl = RonovaServerClient.buildOpenAiBaseUrl(root)
            expectedOpenAiUrl.isNotEmpty() && profileOpenAiUrl.equals(expectedOpenAiUrl, ignoreCase = true)
        }
    }

    private fun encodeCatalog(catalog: RonovaServerCatalog): String {
        fun List<CatalogEntry>.toJsonArray(): JSONArray {
            val arr = JSONArray()
            for (entry in this) {
                arr.put(
                    JSONObject().apply {
                        put("name", entry.name)
                        put("path", entry.path)
                    }
                )
            }
            return arr
        }

        return JSONObject().apply {
            put("controller_port", catalog.controllerPort)
            put("port_model", catalog.portModel)
            put("context_size", catalog.contextSize)
            val ctxMapObj = JSONObject()
            catalog.modelContextSizes.forEach { (model, limit) ->
                ctxMapObj.put(model, limit)
            }
            put("model_context_sizes", ctxMapObj)
            put("llm_engines", catalog.llmEngines.toJsonArray())
            put("llm_models", catalog.llmModels.toJsonArray())
            put("image_engines", catalog.imageEngines.toJsonArray())
            put("image_models", catalog.imageModels.toJsonArray())
            put("lora_models", catalog.loraModels.toJsonArray())
            put("tts_engines", catalog.ttsEngines.toJsonArray())
            put("tts_models", catalog.ttsModels.toJsonArray())
            put("stt_engines", catalog.sttEngines.toJsonArray())
            put("stt_models", catalog.sttModels.toJsonArray())
            put("music_engines", catalog.musicEngines.toJsonArray())
            put("music_models", catalog.musicModels.toJsonArray())
        }.toString()
    }

    private fun decodeCatalog(jsonString: String): RonovaServerCatalog? {
        fun JSONObject.readEntries(key: String): List<CatalogEntry> {
            val arr = optJSONArray(key) ?: return emptyList()
            val list = ArrayList<CatalogEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "")
                val path = obj.optString("path", "")
                if (name.isNotBlank()) {
                    list.add(CatalogEntry(name = name, path = path))
                }
            }
            return list
        }

        return runCatching {
            val obj = JSONObject(jsonString)
            val ctxMapObj = obj.optJSONObject("model_context_sizes")
            val modelContextSizes = buildMap {
                if (ctxMapObj != null) {
                    val keys = ctxMapObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = ctxMapObj.optInt(k, 0)
                        if (k.isNotBlank() && v > 0) {
                            put(k, v)
                        }
                    }
                }
            }
            RonovaServerCatalog(
                controllerPort = obj.optInt("controller_port", 0),
                portModel = obj.optInt("port_model", 0),
                contextSize = obj.optInt("context_size", RonovaServerCatalog.DEFAULT_CONTEXT_SIZE)
                    .takeIf { it > 0 } ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE,
                modelContextSizes = modelContextSizes,
                llmEngines = obj.readEntries("llm_engines"),
                llmModels = obj.readEntries("llm_models"),
                imageEngines = obj.readEntries("image_engines"),
                imageModels = obj.readEntries("image_models"),
                loraModels = obj.readEntries("lora_models"),
                ttsEngines = obj.readEntries("tts_engines"),
                ttsModels = obj.readEntries("tts_models"),
                sttEngines = obj.readEntries("stt_engines"),
                sttModels = obj.readEntries("stt_models"),
                musicEngines = obj.readEntries("music_engines"),
                musicModels = obj.readEntries("music_models")
            )
        }.getOrNull()
    }

    private fun encodeStringSet(values: Set<String>): String {
        val arr = JSONArray()
        values.forEach { arr.put(it) }
        return arr.toString()
    }

    private fun decodeStringSet(jsonString: String?, fallback: Set<String>): Set<String> {
        if (jsonString.isNullOrBlank()) return emptySet()
        return runCatching {
            val arr = JSONArray(jsonString)
            buildSet {
                for (i in 0 until arr.length()) {
                    val value = arr.optString(i, "").trim()
                    if (value.isNotEmpty()) add(value)
                }
            }
        }.getOrDefault(fallback)
    }

    private fun encodeUsageTelemetryJson(telemetry: RonovaUsageTelemetry): JSONObject {
        return JSONObject().apply {
            put("context_size_limit", telemetry.contextSizeLimit)
            put("last_prompt_tokens", telemetry.lastPromptTokens)
            put("last_completion_tokens", telemetry.lastCompletionTokens)
            put("last_total_tokens", telemetry.lastTotalTokens)
            put("last_predicted_tps", telemetry.lastPredictedTokensPerSecond)
            put("last_prompt_tps", telemetry.lastPromptTokensPerSecond)
            put("cumulative_prompt_tokens", telemetry.cumulativePromptTokens)
            put("cumulative_completion_tokens", telemetry.cumulativeCompletionTokens)
            put("total_turns_recorded", telemetry.totalTurnsRecorded)
            put("last_updated_ms", telemetry.lastUpdatedMs)
        }
    }

    private fun encodeUsageTelemetry(telemetry: RonovaUsageTelemetry): String {
        return encodeUsageTelemetryJson(telemetry).toString()
    }

    private fun encodePerModelTelemetry(map: Map<String, RonovaUsageTelemetry>): String {
        return JSONObject().apply {
            map.forEach { (model, telemetry) ->
                put(model, encodeUsageTelemetryJson(telemetry))
            }
        }.toString()
    }

    private fun decodePerModelTelemetry(
        jsonString: String?,
        catalog: RonovaServerCatalog?
    ): Map<String, RonovaUsageTelemetry> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val modelName = keys.next()
                    val obj = root.optJSONObject(modelName) ?: continue
                    val fallbackLimit = catalog?.contextSizeForModel(modelName)
                        ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
                    put(modelName, decodeUsageTelemetryObject(obj, fallbackLimit))
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun decodeUsageTelemetry(
        jsonString: String?,
        fallbackContextLimit: Int
    ): RonovaUsageTelemetry {
        val safeFallbackLimit = fallbackContextLimit.takeIf { it > 0 }
            ?: RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
        if (jsonString.isNullOrBlank()) {
            return RonovaUsageTelemetry(contextSizeLimit = safeFallbackLimit)
        }
        return runCatching {
            decodeUsageTelemetryObject(JSONObject(jsonString), safeFallbackLimit)
        }.getOrDefault(RonovaUsageTelemetry(contextSizeLimit = safeFallbackLimit))
    }

    private fun decodeUsageTelemetryObject(
        obj: JSONObject,
        safeFallbackLimit: Int
    ): RonovaUsageTelemetry {
        return RonovaUsageTelemetry(
            contextSizeLimit = obj.optInt("context_size_limit", safeFallbackLimit)
                .takeIf { it > 0 } ?: safeFallbackLimit,
            lastPromptTokens = obj.optInt("last_prompt_tokens", 0).coerceAtLeast(0),
            lastCompletionTokens = obj.optInt("last_completion_tokens", 0).coerceAtLeast(0),
            lastTotalTokens = obj.optInt("last_total_tokens", 0).coerceAtLeast(0),
            lastPredictedTokensPerSecond = obj.optDouble("last_predicted_tps", 0.0)
                .takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0,
            lastPromptTokensPerSecond = obj.optDouble("last_prompt_tps", 0.0)
                .takeIf { !it.isNaN() && it >= 0.0 } ?: 0.0,
            cumulativePromptTokens = obj.optLong("cumulative_prompt_tokens", 0L).coerceAtLeast(0L),
            cumulativeCompletionTokens = obj.optLong("cumulative_completion_tokens", 0L).coerceAtLeast(0L),
            totalTurnsRecorded = obj.optInt("total_turns_recorded", 0).coerceAtLeast(0),
            lastUpdatedMs = obj.optLong("last_updated_ms", 0L).coerceAtLeast(0L)
        )
    }

    private fun encodeChatMemorySettings(map: Map<String, ChatMemorySettings>): String {
        return JSONObject().apply {
            map.forEach { (chatId, settings) ->
                put(
                    chatId,
                    JSONObject().apply {
                        put("exclude_from_memory", settings.excludeFromMemory)
                        put("pinned_note", settings.pinnedNote)
                    }
                )
            }
        }.toString()
    }

    private fun decodeChatMemorySettings(jsonString: String?): Map<String, ChatMemorySettings> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val chatId = keys.next()
                    val obj = root.optJSONObject(chatId) ?: continue
                    val exclude = obj.optBoolean("exclude_from_memory", false)
                    val note = obj.optString("pinned_note", "").trim()
                    if (chatId.isNotBlank() && (exclude || note.isNotEmpty())) {
                        put(chatId, ChatMemorySettings(excludeFromMemory = exclude, pinnedNote = note))
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageToolEvents(map: Map<String, List<RonovaToolEvent>>): String {
        return JSONObject().apply {
            map.forEach { (messageId, events) ->
                val arr = JSONArray()
                events.forEach { arr.put(it.toJsonObject()) }
                put(messageId, arr)
            }
        }.toString()
    }

    private fun decodeMessageToolEvents(jsonString: String?): Map<String, List<RonovaToolEvent>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, List<RonovaToolEvent>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val arr = root.optJSONArray(messageId) ?: continue
                val events = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        RonovaToolParser.parseJsonObject(obj)?.let { add(it) }
                    }
                }
                if (messageId.isNotBlank() && events.isNotEmpty()) {
                    map[messageId] = events
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageTimelines(map: Map<String, List<RonovaTimelineEntry>>): String {
        return JSONObject().apply {
            map.forEach { (messageId, entries) ->
                val arr = JSONArray()
                entries.forEach { arr.put(it.toJsonObject()) }
                put(messageId, arr)
            }
        }.toString()
    }

    private fun decodeMessageTimelines(jsonString: String?): Map<String, List<RonovaTimelineEntry>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, List<RonovaTimelineEntry>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val arr = root.optJSONArray(messageId) ?: continue
                val entries = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        RonovaTimelineEntry.fromJsonObject(obj)?.let { add(it) }
                    }
                }
                if (messageId.isNotBlank() && entries.isNotEmpty()) {
                    map[messageId] = entries
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageSegments(map: Map<String, List<AssistantMessageSegment>>): String {
        return JSONObject().apply {
            map.forEach { (key, segments) ->
                put(key, AssistantMessageSegment.encodeList(segments))
            }
        }.toString()
    }

    private fun decodeMessageSegments(jsonString: String?): Map<String, List<AssistantMessageSegment>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, List<AssistantMessageSegment>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val arr = root.optJSONArray(key) ?: continue
                val segments = AssistantMessageSegment.decodeList(arr)
                if (key.isNotBlank() && segments.isNotEmpty()) {
                    map[key] = segments
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageCollamProposals(map: Map<String, CollamProposal>): String {
        return JSONObject().apply {
            map.forEach { (messageId, proposal) ->
                put(messageId, proposal.toJsonObject())
            }
        }.toString()
    }

    private fun decodeMessageCollamProposals(jsonString: String?): Map<String, CollamProposal> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, CollamProposal>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val obj = root.optJSONObject(messageId) ?: continue
                CollamJsonParser.parseProposalObject(obj)?.let { proposal ->
                    if (messageId.isNotBlank()) map[messageId] = proposal
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageCollamResults(map: Map<String, List<StudioImageItem>>): String {
        return JSONObject().apply {
            map.forEach { (messageId, list) ->
                val arr = JSONArray()
                list.forEach { arr.put(it.toJsonObject()) }
                put(messageId, arr)
            }
        }.toString()
    }

    private fun decodeMessageCollamResults(jsonString: String?): Map<String, List<StudioImageItem>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, List<StudioImageItem>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val arr = root.optJSONArray(messageId) ?: continue
                val items = buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        CollamJsonParser.parseStudioImageObject(obj)?.let { add(it) }
                    }
                }
                if (messageId.isNotBlank() && items.isNotEmpty()) {
                    map[messageId] = items
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageMozartProposals(map: Map<String, MozartProposal>): String {
        return JSONObject().apply {
            map.forEach { (messageId, proposal) ->
                put(messageId, proposal.toJsonObject())
            }
        }.toString()
    }

    private fun decodeMessageMozartProposals(jsonString: String?): Map<String, MozartProposal> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, MozartProposal>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val obj = root.optJSONObject(messageId) ?: continue
                MozartJsonParser.parseProposalObject(obj)?.let { proposal ->
                    if (messageId.isNotBlank()) map[messageId] = proposal
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageWebImages(map: Map<String, List<WebImageResult>>): String {
        return JSONObject().apply {
            map.forEach { (messageId, images) ->
                val arr = JSONArray()
                images.forEach { arr.put(it.toJsonObject()) }
                put(messageId, arr)
            }
        }.toString()
    }

    private fun decodeMessageWebImages(jsonString: String?): Map<String, List<WebImageResult>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, List<WebImageResult>>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val arr = root.optJSONArray(messageId) ?: continue
                val items = WebImagesParser.parseJsonArray(arr)
                if (messageId.isNotBlank() && items.isNotEmpty()) {
                    map[messageId] = items
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMessageMozartTracks(map: Map<String, MozartTrackItem>): String {
        return JSONObject().apply {
            map.forEach { (messageId, track) ->
                put(messageId, track.toJsonObject())
            }
        }.toString()
    }

    private fun decodeMessageMozartTracks(jsonString: String?): Map<String, MozartTrackItem> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, MozartTrackItem>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val messageId = keys.next()
                val obj = root.optJSONObject(messageId) ?: continue
                MozartJsonParser.parseTrackObject(obj)?.let { track ->
                    if (messageId.isNotBlank()) map[messageId] = track
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeMozartLibraryTracks(tracks: List<MozartTrackItem>): String {
        val arr = JSONArray()
        tracks.forEach { arr.put(it.toJsonObject()) }
        return arr.toString()
    }

    private fun decodeMozartLibraryTracks(jsonString: String?): List<MozartTrackItem> {
        if (jsonString.isNullOrBlank()) return emptyList()
        return MozartJsonParser.parseTracksList(jsonString)
    }

    private fun encodeMessagePerformanceMetrics(map: Map<String, MessagePerformanceMetrics>): String {
        return JSONObject().apply {
            map.forEach { (key, metrics) ->
                put(key, metrics.toJsonObject())
            }
        }.toString()
    }

    private fun decodeMessagePerformanceMetrics(jsonString: String?): Map<String, MessagePerformanceMetrics> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            val map = LinkedHashMap<String, MessagePerformanceMetrics>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.optJSONObject(key) ?: continue
                MessagePerformanceMetrics.fromJsonObject(obj)?.let { metrics ->
                    if (key.isNotBlank()) map[key] = metrics
                }
            }
            map.toMap()
        }.getOrDefault(emptyMap())
    }

    private fun encodeWorkspaceMetadataMap(map: Map<String, WorkspaceMetadata>): String {
        return JSONObject().apply {
            map.forEach { (wsId, meta) ->
                put(wsId, meta.toJsonObject())
            }
        }.toString()
    }

    private fun decodeWorkspaceMetadataMap(jsonString: String?): Map<String, WorkspaceMetadata> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val wsId = keys.next()
                    val obj = root.optJSONObject(wsId) ?: continue
                    WorkspaceMetadata.fromJsonObject(obj, fallbackLocalId = wsId)?.let { meta ->
                        put(wsId, meta)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeWorkspaceSourcesMap(map: Map<String, List<WorkspaceSourceItem>>): String {
        return JSONObject().apply {
            map.forEach { (wsId, items) ->
                val arr = JSONArray()
                items.forEach { arr.put(it.toJsonObject()) }
                put(wsId, arr)
            }
        }.toString()
    }

    private fun decodeWorkspaceSourcesMap(jsonString: String?): Map<String, List<WorkspaceSourceItem>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val wsId = keys.next()
                    val arr = root.optJSONArray(wsId) ?: continue
                    val items = buildList {
                        for (i in 0 until arr.length()) {
                            val obj = arr.optJSONObject(i) ?: continue
                            WorkspaceJsonParser.parseSourceObject(obj, fallbackWorkspaceId = wsId)?.let { add(it) }
                        }
                    }
                    if (items.isNotEmpty()) {
                        put(wsId, items)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodeWorkspaceMapsMap(map: Map<String, List<WorkspaceMapEntry>>): String {
        return JSONObject().apply {
            map.forEach { (wsId, items) ->
                val arr = JSONArray()
                items.forEach { arr.put(it.toJsonObject()) }
                put(wsId, arr)
            }
        }.toString()
    }

    private fun decodeWorkspaceMapsMap(jsonString: String?): Map<String, List<WorkspaceMapEntry>> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val root = JSONObject(jsonString)
            buildMap {
                val keys = root.keys()
                while (keys.hasNext()) {
                    val wsId = keys.next()
                    val arr = root.optJSONArray(wsId) ?: continue
                    val items = WorkspaceJsonParser.parseWorkspaceMap(arr.toString())
                    if (items.isNotEmpty()) {
                        put(wsId, items)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    private fun encodePendingDeletes(actions: List<PendingDeleteAction>): String {
        val arr = JSONArray()
        actions.forEach { arr.put(it.toJsonObject()) }
        return arr.toString()
    }

    private fun decodePendingDeletes(jsonString: String?): List<PendingDeleteAction> {
        if (jsonString.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonString)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    PendingDeleteAction.fromJsonObject(obj)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeServerPresets(presets: List<ServerEndpointPreset>): String {
        val arr = JSONArray()
        presets.forEach { preset ->
            arr.put(
                JSONObject().apply {
                    put("id", preset.id)
                    put("label", preset.label)
                    put("url", preset.url)
                    put("slot", preset.slot.wireValue)
                }
            )
        }
        return arr.toString()
    }

    private fun decodeServerPresets(jsonString: String?): List<ServerEndpointPreset> {
        if (jsonString.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(jsonString)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    val url = RonovaServerClient.normalizeServerBaseUrl(obj.optString("url", ""))
                    if (id.isNotEmpty() && url.isNotEmpty()) {
                        val slot = ServerUrlSlot.fromRaw(obj.optString("slot", ""))
                        val label = obj.optString("label", "").trim().ifBlank { "${slot.label} Server" }
                        add(ServerEndpointPreset(id = id, label = label, url = url, slot = slot))
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeEncryptedPasswordsMap(map: Map<String, String>): String {
        return JSONObject().apply {
            map.forEach { (urlKey, encVal) ->
                if (urlKey.isNotBlank() && encVal.isNotBlank()) {
                    put(urlKey, encVal)
                }
            }
        }.toString()
    }

    private fun decodeEncryptedPasswordsMap(jsonString: String?): Map<String, String> {
        if (jsonString.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JSONObject(jsonString)
            buildMap {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val rawKey = keys.next()
                    val key = RonovaServerClient.normalizeServerBaseUrl(rawKey)
                    val value = obj.optString(rawKey, "").trim()
                    if (key.isNotBlank() && value.isNotBlank()) {
                        put(key, value)
                    }
                }
            }
        }.getOrDefault(emptyMap())
    }

    companion object {
        private const val PREFS_NAME = "ronova_server_prefs"
        private const val KEY_SERVER_BASE_URL = "server_base_url"
        private const val KEY_LOCAL_SERVER_URL = "local_server_url"
        private const val KEY_REMOTE_SERVER_URL = "remote_server_url"
        private const val KEY_SAVED_SERVER_PRESETS_JSON = "saved_server_presets_json"
        private const val KEY_SERVER_PASSWORDS_JSON = "server_passwords_enc_json"
        private const val AUTH_CHALLENGE_DISMISS_COOLDOWN_MS = 2_000L
        private const val KEY_IS_CONNECTED = "is_connected"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at_ms"
        private const val KEY_CATALOG_JSON = "catalog_json"
        private const val KEY_IS_ONBOARDED = "is_onboarded"
        private const val KEY_USER_NAME = "user_profile_name"
        private const val KEY_USER_PIN_ENC = "user_profile_pin_enc"
        private const val KEY_USER_AGE = "user_profile_age"
        private const val KEY_USER_EMAIL = "user_profile_email"
        private const val KEY_USER_AVATAR_INDEX = "user_profile_avatar_index"
        private const val KEY_PERSONA_TRAITS_JSON = "user_profile_persona_traits_json"
        private const val KEY_PINNED_CONVERSATIONS_JSON = "pinned_conversations_json"
        private const val KEY_GENERATION_TEMPERATURE = "generation_temperature"
        private const val KEY_AUTO_TIER_REASONING = "auto_tier_reasoning_defaults"
        private const val KEY_DEFAULT_REASONING_MODE = "default_reasoning_mode"
        private const val KEY_CONTEXT_WINDOW_TURNS = "context_window_turns"
        private const val KEY_MIYO_ENABLED = "ronova_miyo_enabled"
        private const val KEY_CHAT_MEMORY_SETTINGS_JSON = "chat_memory_settings_json"
        private const val KEY_USAGE_TELEMETRY_JSON = "usage_telemetry_json"
        private const val KEY_PER_MODEL_TELEMETRY_JSON = "per_model_telemetry_json"
        private const val KEY_LAST_ACTIVE_MODEL = "last_active_model_name"
        private const val KEY_MESSAGE_TOOL_EVENTS_JSON = "message_tool_events_json"
        private const val KEY_MESSAGE_TIMELINES_JSON = "message_process_timelines_json"
        private const val KEY_MESSAGE_SEGMENTS_JSON = "message_segments_json"
        private const val KEY_MESSAGE_COLLAM_PROPOSALS_JSON = "message_collam_proposals_json"
        private const val KEY_MESSAGE_COLLAM_RESULTS_JSON = "message_collam_results_json"
        private const val KEY_MESSAGE_WEB_IMAGES_JSON = "message_web_images_json"
        private const val KEY_MESSAGE_MOZART_PROPOSALS_JSON = "message_mozart_proposals_json"
        private const val KEY_MESSAGE_MOZART_TRACKS_JSON = "message_mozart_tracks_json"
        private const val KEY_MOZART_LIBRARY_TRACKS_JSON = "mozart_library_tracks_json"
        private const val KEY_MESSAGE_PERFORMANCE_METRICS_JSON = "message_performance_metrics_json"
        private const val MAX_PERSISTED_TOOL_EVENT_MESSAGES = 200
        private const val MAX_PERSISTED_SEGMENTS = 500
        private const val MAX_PERSISTED_PERFORMANCE_METRICS = 2000
        private const val DEFAULT_MODEL_TELEMETRY_KEY = "default"
        private const val KEY_SEL_FLASH = "sel_flash"
        private const val KEY_SEL_THINK = "sel_think"
        private const val KEY_SEL_ASTRA = "sel_astra"
        private const val KEY_SEL_IMAGE = "sel_image"
        private const val KEY_SEL_LORA = "sel_lora"
        private const val KEY_SEL_TTS = "sel_tts"
        private const val KEY_SEL_STT = "sel_stt"
        private const val KEY_SEL_MUSIC = "sel_music"
        private const val KEY_SAFETY_MODE = "ronova_safety_mode"
        private const val KEY_SAFETY_HAS_PIN = "ronova_safety_has_pin"
        private const val KEY_SAFETY_SELF_SAFETY = "ronova_safety_self_safety"
        private const val KEY_ACTIVE_WORKSPACE_ID = "active_workspace_id"
        private const val KEY_WORKSPACE_METADATA_JSON = "workspace_metadata_json"
        private const val KEY_WORKSPACE_SOURCES_JSON = "workspace_sources_json"
        private const val KEY_WORKSPACE_MAPS_JSON = "workspace_maps_json"
        private const val KEY_PENDING_DELETES_JSON = "pending_deletes_json"
        private const val KEY_AUDIO_CATALOG_JSON = "audio_catalog_json"
        private const val KEY_ACTIVE_VOICE_ID = "active_voice_id"
        private const val KEY_ACTIVE_STT_MODEL = "active_stt_model"
        private const val KEY_TTS_SPEED = "tts_speed"

        @Volatile
        private var instance: RonovaServerStore? = null

        fun getInstance(context: Context): RonovaServerStore {
            return instance ?: synchronized(this) {
                instance ?: RonovaServerStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
        }
    }
}
