package com.example.domain.mozart

import android.content.Context
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.notifications.CompletionTaskKind
import com.example.domain.notifications.GenerationCompletionNotifier
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.safety.SAFETY_DEFAULT_SANITIZED_NOTICE
import com.example.domain.safety.SafetyEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

data class MozartLibraryState(
    val tracks: List<MozartTrackItem> = emptyList(),
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
)

class MozartExecutionManager(
    private val mozartClient: MozartClient = MozartClient(),
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val appContext: Context? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _activeJobsByMessageId = MutableStateFlow<Map<String, MozartJobState>>(emptyMap())
    val activeJobsByMessageId: StateFlow<Map<String, MozartJobState>> = _activeJobsByMessageId.asStateFlow()

    private val _persistedTracksByMessageId = MutableStateFlow<Map<String, MozartTrackItem>>(emptyMap())
    val persistedTracksByMessageId: StateFlow<Map<String, MozartTrackItem>> =
        _persistedTracksByMessageId.asStateFlow()

    private val _libraryState = MutableStateFlow(MozartLibraryState())
    val libraryState: StateFlow<MozartLibraryState> = _libraryState.asStateFlow()

    private val runningJobs = mutableMapOf<String, Job>()
    private val activeRunTokens = mutableMapOf<String, String>()

    @Volatile
    private var latestServerStore: RonovaServerStore? = null

    private class MozartServerException(message: String) : Exception(message)
    private class MozartSafetyException(val safetyEvent: SafetyEvent) : Exception(safetyEvent.effectiveMessage)

    fun executeProposal(
        conversationId: String?,
        anchorMessageId: String,
        proposal: MozartProposal,
        serverStore: RonovaServerStore?,
        checkActiveFirst: Boolean = false
    ) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val effectiveStore = serverStore ?: latestServerStore
        val state = effectiveStore?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        if (baseUrl.isBlank()) {
            _activeJobsByMessageId.update { current ->
                current + (
                    anchorMessageId to MozartJobState(
                        jobId = UUID.randomUUID().toString(),
                        conversationId = conversationId,
                        anchorMessageId = anchorMessageId,
                        isRunning = false,
                        isCancelled = false,
                        errorMessage = "Ronova Server is not connected.",
                        sourceProposal = proposal
                    )
                )
            }
            return
        }

        val previousJob = _activeJobsByMessageId.value[anchorMessageId]
        val previousServerJobId = previousJob?.serverJobId
        val runToken = UUID.randomUUID().toString()
        activeRunTokens[anchorMessageId] = runToken
        runningJobs.remove(anchorMessageId)?.cancel()

        val localJobId = UUID.randomUUID().toString()
        val jobStartMs = System.currentTimeMillis()
        _activeJobsByMessageId.update { current ->
            current + (
                anchorMessageId to MozartJobState(
                    jobId = localJobId,
                    serverJobId = if (checkActiveFirst) previousServerJobId else null,
                    conversationId = conversationId,
                    anchorMessageId = anchorMessageId,
                    isRunning = true,
                    isCancelled = false,
                    startedAtMs = jobStartMs,
                    errorMessage = null,
                    safetyEvent = null,
                    sanitizedNotice = null,
                    progress = MozartProgress(stage = "Composing...", percent = 0),
                    sourceProposal = proposal
                )
            )
        }

        val username = state?.username.orEmpty()
        val pin = state?.pin.orEmpty()

        val job = scope.launch {
            var currentServerJobId: String? = if (checkActiveFirst) previousServerJobId else null
            try {
                if (checkActiveFirst && !currentServerJobId.isNullOrBlank()) {
                    val active = mozartClient.fetchJobStatus(
                        baseUrl = baseUrl,
                        jobId = currentServerJobId,
                        username = username,
                        pin = pin
                    ).getOrNull()
                    if (active != null) {
                        when (active.status) {
                            MozartServerJobStatus.COMPLETED -> {
                                val track = active.track?.let { enrichTrack(it, proposal) }
                                if (track != null) {
                                    finalizeTrackSuccess(anchorMessageId, track, effectiveStore)
                                    return@launch
                                }
                            }
                            MozartServerJobStatus.CANCELLED -> {
                                markCancelled(anchorMessageId)
                                return@launch
                            }
                            MozartServerJobStatus.FAILED -> {
                                if (active.safetyEvent != null) {
                                    throw MozartSafetyException(active.safetyEvent)
                                }
                                throw MozartServerException(active.errorMessage ?: "Music generation failed.")
                            }
                            MozartServerJobStatus.RUNNING -> {
                                pollUntilTerminal(
                                    anchorMessageId = anchorMessageId,
                                    runToken = runToken,
                                    baseUrl = baseUrl,
                                    serverJobId = currentServerJobId,
                                    proposal = proposal,
                                    username = username,
                                    pin = pin,
                                    serverStore = effectiveStore
                                )
                                return@launch
                            }
                            MozartServerJobStatus.IDLE -> Unit
                        }
                    }
                }

                var completedTrack: MozartTrackItem? = null
                var sawCancelled = false
                var streamError: Throwable? = null

                try {
                    mozartClient.streamExecute(
                        baseUrl = baseUrl,
                        proposal = proposal,
                        chatId = conversationId,
                        selectedModelOverride = state?.selection?.music,
                        username = username,
                        pin = pin
                    ).collect { event ->
                        if (activeRunTokens[anchorMessageId] != runToken) {
                            throw CancellationException()
                        }
                        when (event) {
                            MozartStreamEvent.Heartbeat -> Unit
                            is MozartStreamEvent.Progress -> {
                                val reportedJobId = event.progress.jobId?.takeIf { it.isNotBlank() }
                                if (reportedJobId != null) {
                                    currentServerJobId = reportedJobId
                                }
                                _activeJobsByMessageId.update { current ->
                                    val prev = current[anchorMessageId] ?: return@update current
                                    current + (
                                        anchorMessageId to prev.copy(
                                            serverJobId = reportedJobId ?: prev.serverJobId,
                                            isRunning = true,
                                            isCancelled = false,
                                            errorMessage = null,
                                            progress = mergeProgress(prev.progress, event.progress)
                                        )
                                    )
                                }
                            }
                            is MozartStreamEvent.Result -> {
                                completedTrack = enrichTrack(event.track, proposal)
                            }
                            is MozartStreamEvent.Safety -> {
                                if (event.event.isSanitizeCollam) {
                                    val notice = event.event.effectiveMessage.ifBlank { SAFETY_DEFAULT_SANITIZED_NOTICE }
                                    _activeJobsByMessageId.update { current ->
                                        val prev = current[anchorMessageId] ?: return@update current
                                        current + (
                                            anchorMessageId to prev.copy(
                                                sanitizedNotice = notice,
                                                safetyEvent = event.event
                                            )
                                        )
                                    }
                                } else {
                                    throw MozartSafetyException(event.event)
                                }
                            }
                            is MozartStreamEvent.Cancelled -> {
                                sawCancelled = true
                            }
                            is MozartStreamEvent.Error -> {
                                throw MozartServerException(event.message)
                            }
                            MozartStreamEvent.Done -> Unit
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (se: MozartSafetyException) {
                    throw se
                } catch (srv: MozartServerException) {
                    throw srv
                } catch (io: IOException) {
                    streamError = io
                }

                if (sawCancelled) {
                    markCancelled(anchorMessageId)
                    return@launch
                }

                val trackReady = completedTrack
                if (trackReady != null) {
                    finalizeTrackSuccess(anchorMessageId, trackReady, effectiveStore)
                    return@launch
                }

                val jobIdToPoll = currentServerJobId ?: _activeJobsByMessageId.value[anchorMessageId]?.serverJobId
                if (!jobIdToPoll.isNullOrBlank()) {
                    RonovaLogManager.getInstance().log(
                        level = LogLevel.INFO,
                        category = LogCategory.NETWORK,
                        eventName = "MOZART_POLL_ATTACH",
                        message = "Attaching status polling for Mozart jobId=$jobIdToPoll",
                        component = "MozartExecutionManager"
                    )
                    pollUntilTerminal(
                        anchorMessageId = anchorMessageId,
                        runToken = runToken,
                        baseUrl = baseUrl,
                        serverJobId = jobIdToPoll,
                        proposal = proposal,
                        username = username,
                        pin = pin,
                        serverStore = effectiveStore
                    )
                    return@launch
                }

                if (streamError != null) {
                    throw streamError
                }
                throw MozartServerException("Music generation ended without returning audio.")
            } catch (ce: CancellationException) {
                throw ce
            } catch (se: MozartSafetyException) {
                if (activeRunTokens[anchorMessageId] != runToken) return@launch
                _activeJobsByMessageId.update { current ->
                    val prev = current[anchorMessageId]
                    current + (
                        anchorMessageId to (prev ?: MozartJobState(localJobId, conversationId = conversationId, anchorMessageId = anchorMessageId)).copy(
                            isRunning = false,
                            isCancelled = false,
                            errorMessage = null,
                            safetyEvent = se.safetyEvent
                        )
                    )
                }
            } catch (e: Exception) {
                if (activeRunTokens[anchorMessageId] != runToken) return@launch
                _activeJobsByMessageId.update { current ->
                    val prev = current[anchorMessageId]
                    current + (
                        anchorMessageId to (prev ?: MozartJobState(localJobId, conversationId = conversationId, anchorMessageId = anchorMessageId)).copy(
                            isRunning = false,
                            isCancelled = false,
                            errorMessage = e.localizedMessage ?: "Music generation failed."
                        )
                    )
                }
            } finally {
                if (activeRunTokens[anchorMessageId] == runToken) {
                    activeRunTokens.remove(anchorMessageId)
                    runningJobs.remove(anchorMessageId)
                }
            }
        }
        runningJobs[anchorMessageId] = job
    }

    private suspend fun pollUntilTerminal(
        anchorMessageId: String,
        runToken: String,
        baseUrl: String,
        serverJobId: String,
        proposal: MozartProposal,
        username: String,
        pin: String,
        serverStore: RonovaServerStore?
    ) {
        var transientErrors = 0
        repeat(MAX_POLL_CYCLES) {
            if (!currentCoroutineContext().isActive || activeRunTokens[anchorMessageId] != runToken) {
                throw CancellationException()
            }
            val result = mozartClient.fetchJobStatus(
                baseUrl = baseUrl,
                jobId = serverJobId,
                username = username,
                pin = pin
            )
            val status = result.getOrNull()
            if (status == null) {
                transientErrors += 1
                if (transientErrors >= MAX_POLL_TRANSIENT_ERRORS) {
                    throw result.exceptionOrNull() ?: MozartServerException("Lost connection to Mozart job $serverJobId.")
                }
                delay(POLL_INTERVAL_MS)
                return@repeat
            }
            transientErrors = 0
            when (status.status) {
                MozartServerJobStatus.COMPLETED -> {
                    val rawTrack = status.track ?: MozartTrackItem(
                        id = serverJobId,
                        jobId = serverJobId,
                        audioUrl = "$baseUrl/api/mozart/audio/$serverJobId"
                    )
                    val track = enrichTrack(rawTrack, proposal).withResolvedUrl(baseUrl)
                    finalizeTrackSuccess(anchorMessageId, track, serverStore)
                    return
                }
                MozartServerJobStatus.CANCELLED -> {
                    markCancelled(anchorMessageId)
                    return
                }
                MozartServerJobStatus.FAILED -> {
                    if (status.safetyEvent != null) {
                        throw MozartSafetyException(status.safetyEvent)
                    }
                    throw MozartServerException(status.errorMessage ?: "Music generation failed.")
                }
                MozartServerJobStatus.RUNNING -> {
                    val nextProgress = status.toMozartProgress() ?: MozartProgress(stage = "Synthesizing...", jobId = serverJobId)
                    _activeJobsByMessageId.update { current ->
                        val prev = current[anchorMessageId] ?: return@update current
                        current + (
                            anchorMessageId to prev.copy(
                                serverJobId = serverJobId,
                                isRunning = true,
                                isCancelled = false,
                                errorMessage = null,
                                progress = mergeProgress(prev.progress, nextProgress)
                            )
                        )
                    }
                }
                MozartServerJobStatus.IDLE -> {
                    delay(POLL_INTERVAL_MS)
                    return@repeat
                }
            }
            delay(POLL_INTERVAL_MS)
        }
        throw MozartServerException("Music generation timed out.")
    }

    fun cancelJob(
        anchorMessageId: String,
        serverStore: RonovaServerStore?
    ) {
        val current = _activeJobsByMessageId.value[anchorMessageId]
        activeRunTokens.remove(anchorMessageId)
        runningJobs.remove(anchorMessageId)?.cancel()
        markCancelled(anchorMessageId)

        val state = (serverStore ?: latestServerStore)?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        if (baseUrl.isNotBlank()) {
            scope.launch {
                mozartClient.cancelJob(
                    baseUrl = baseUrl,
                    jobId = current?.serverJobId,
                    chatId = current?.conversationId,
                    username = state?.username.orEmpty(),
                    pin = state?.pin.orEmpty()
                )
            }
        }
    }

    fun reattachActiveJobsIfNeeded(serverStore: RonovaServerStore? = null) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val effectiveStore = serverStore ?: latestServerStore ?: return
        val state = effectiveStore.state.value
        val baseUrl = state.serverBaseUrl
        if (baseUrl.isBlank()) return

        val candidates = _activeJobsByMessageId.value.values.filter { job ->
            job.track == null && !job.isCancelled && !job.serverJobId.isNullOrBlank() &&
                (job.isRunning || job.errorMessage != null)
        }
        candidates.forEach { candidate ->
            val anchorId = candidate.anchorMessageId ?: return@forEach
            val existingHandle = runningJobs[anchorId]
            if (candidate.isRunning && existingHandle != null && existingHandle.isActive) return@forEach
            val proposal = candidate.sourceProposal ?: MozartProposal()
            executeProposal(
                conversationId = candidate.conversationId,
                anchorMessageId = anchorId,
                proposal = proposal,
                serverStore = effectiveStore,
                checkActiveFirst = true
            )
        }
    }

    fun clearJobSafetyEvent(anchorMessageId: String) {
        _activeJobsByMessageId.update { current ->
            val existing = current[anchorMessageId] ?: return@update current
            current + (anchorMessageId to existing.copy(safetyEvent = null, errorMessage = null))
        }
    }

    fun refreshLibraryTracks(
        serverStore: RonovaServerStore,
        isPullToRefresh: Boolean = false
    ) {
        latestServerStore = serverStore
        val serverState = serverStore.state.value
        val baseUrl = serverState.serverBaseUrl
        val localTracks = serverState.mozartLibraryTracks
        _libraryState.update {
            it.copy(
                tracks = mergeTracks(it.tracks, localTracks, emptyList()),
                isLoading = !isPullToRefresh && it.tracks.isEmpty() && localTracks.isEmpty(),
                isRefreshing = isPullToRefresh,
                errorMessage = null
            )
        }
        if (baseUrl.isBlank()) {
            _libraryState.update {
                it.copy(
                    tracks = localTracks,
                    isLoading = false,
                    isRefreshing = false
                )
            }
            return
        }

        scope.launch {
            mozartClient.fetchTracks(
                baseUrl = baseUrl,
                username = serverState.username,
                pin = serverState.pin
            ).onSuccess { remoteTracks ->
                val merged = mergeTracks(remoteTracks, serverStore.state.value.mozartLibraryTracks, emptyList())
                serverStore.saveMozartLibraryTracks(merged)
                _libraryState.update {
                    it.copy(
                        tracks = merged,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _libraryState.update {
                    it.copy(
                        tracks = serverStore.state.value.mozartLibraryTracks,
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = if (localTracks.isEmpty()) err.localizedMessage else null
                    )
                }
            }
        }
    }

    suspend fun deleteTrack(
        trackId: String,
        serverStore: RonovaServerStore
    ): Result<Unit> {
        val state = serverStore.state.value
        val baseUrl = state.serverBaseUrl
        serverStore.removeMozartLibraryTrack(trackId)
        _libraryState.update { current ->
            current.copy(tracks = current.tracks.filterNot { it.id == trackId })
        }
        if (baseUrl.isBlank()) return Result.success(Unit)
        return mozartClient.deleteTrack(
            baseUrl = baseUrl,
            trackId = trackId,
            username = state.username,
            pin = state.pin
        )
    }

    fun refreshEngineStatus(serverStore: RonovaServerStore) {
        latestServerStore = serverStore
        val state = serverStore.state.value
        val baseUrl = state.serverBaseUrl
        if (!state.isConnected || baseUrl.isBlank()) return
        scope.launch {
            mozartClient.fetchEngineStatus(
                baseUrl = baseUrl,
                username = state.username,
                pin = state.pin
            ).onSuccess { engineStatus ->
                if (engineStatus != null) {
                    serverStore.saveMozartEngineStatus(engineStatus)
                }
            }
        }
    }

    private fun finalizeTrackSuccess(
        anchorMessageId: String,
        track: MozartTrackItem,
        serverStore: RonovaServerStore?
    ) {
        serverStore?.saveMessageMozartTrack(anchorMessageId, track)
        serverStore?.upsertMozartLibraryTrack(track)
        _persistedTracksByMessageId.update { current ->
            current + (anchorMessageId to track)
        }
        _libraryState.update { current ->
            current.copy(tracks = mergeTracks(listOf(track), current.tracks, emptyList()))
        }
        var startedAtMs: Long? = null
        _activeJobsByMessageId.update { current ->
            val prev = current[anchorMessageId]
            startedAtMs = prev?.startedAtMs
            current + (
                anchorMessageId to (prev ?: MozartJobState(UUID.randomUUID().toString(), anchorMessageId = anchorMessageId)).copy(
                    isRunning = false,
                    isCancelled = false,
                    errorMessage = null,
                    track = track,
                    progress = MozartProgress(stage = "Ready", percent = 100, jobId = track.jobId ?: prev?.serverJobId)
                )
            )
        }
        startedAtMs?.let { start ->
            GenerationCompletionNotifier.notifyIfEligible(
                context = appContext,
                taskKind = CompletionTaskKind.MUSIC_GENERATION,
                elapsedMs = System.currentTimeMillis() - start
            )
        }
    }

    private fun markCancelled(anchorMessageId: String) {
        _activeJobsByMessageId.update { current ->
            val existing = current[anchorMessageId] ?: return@update current
            current + (
                anchorMessageId to existing.copy(
                    isRunning = false,
                    isCancelled = true,
                    errorMessage = null
                )
            )
        }
    }

    private fun enrichTrack(
        track: MozartTrackItem,
        proposal: MozartProposal
    ): MozartTrackItem {
        return track.copy(
            prompt = track.prompt.ifBlank { proposal.prompt },
            model = track.model.ifBlank { proposal.displayModelName() },
            durationSeconds = if (track.durationSeconds > 0) track.durationSeconds else proposal.durationSeconds,
            bpm = track.bpm ?: proposal.bpm,
            instrumental = track.instrumental,
            lyrics = track.lyrics.ifBlank { proposal.lyrics },
            seed = track.seed ?: proposal.seed
        )
    }

    private fun mergeProgress(previous: MozartProgress, incoming: MozartProgress): MozartProgress {
        val monotonicPercent = maxOf(previous.percent, incoming.percent).coerceIn(0, 100)
        return incoming.copy(
            percent = monotonicPercent,
            jobId = incoming.jobId ?: previous.jobId
        )
    }

    private fun mergeTracks(
        primary: List<MozartTrackItem>,
        secondary: List<MozartTrackItem>,
        tertiary: List<MozartTrackItem>
    ): List<MozartTrackItem> {
        return (primary + secondary + tertiary)
            .distinctBy { it.id }
            .sortedByDescending { it.timestampMs }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 1_200L
        private const val MAX_POLL_CYCLES = 300
        private const val MAX_POLL_TRANSIENT_ERRORS = 4
    }
}
