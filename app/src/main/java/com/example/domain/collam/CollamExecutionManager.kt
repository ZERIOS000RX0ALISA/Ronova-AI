package com.example.domain.collam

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.UUID

data class PendingCollamEditIntent(
    val sourceImage: StudioImageItem,
    val instruction: String,
    val strength: Float,
    val refImageId: String? = null,
    val comparisonResultImage: StudioImageItem? = null,
    val markedImageBytes: ByteArray? = null
)

data class StudioGalleryState(
    val images: List<StudioImageItem> = emptyList(),
    val selectedCategory: StudioImageCategory = StudioImageCategory.ALL,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val errorMessage: String? = null
)

class CollamExecutionManager(
    private val collamClient: CollamClient = CollamClient(),
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val appContext: Context? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    private val _activeJobsByMessageId = MutableStateFlow<Map<String, CollamJobState>>(emptyMap())
    val activeJobsByMessageId: StateFlow<Map<String, CollamJobState>> = _activeJobsByMessageId.asStateFlow()

    private val _persistedResultsByMessageId = MutableStateFlow<Map<String, List<StudioImageItem>>>(emptyMap())
    val persistedResultsByMessageId: StateFlow<Map<String, List<StudioImageItem>>> =
        _persistedResultsByMessageId.asStateFlow()

    private val _viewerActiveUpscaleJob = MutableStateFlow<CollamJobState?>(null)
    val viewerActiveUpscaleJob: StateFlow<CollamJobState?> = _viewerActiveUpscaleJob.asStateFlow()

    private val _studioState = MutableStateFlow(StudioGalleryState())
    val studioState: StateFlow<StudioGalleryState> = _studioState.asStateFlow()

    private val _pendingChatEditIntent = MutableStateFlow<PendingCollamEditIntent?>(null)
    val pendingChatEditIntent: StateFlow<PendingCollamEditIntent?> = _pendingChatEditIntent.asStateFlow()

    private val runningJobs = mutableMapOf<String, Job>()
    private val activeRunTokens = mutableMapOf<String, String>()

    @Volatile
    private var latestServerStore: RonovaServerStore? = null

    private class CollamServerException(message: String) : Exception(message)
    private class CollamSafetyException(val safetyEvent: SafetyEvent) : Exception(safetyEvent.effectiveMessage)

    private enum class StreamOutcome {
        COMPLETED,
        CANCELLED
    }

    fun executeProposal(
        conversationId: String?,
        anchorMessageId: String,
        proposal: CollamProposal,
        count: Int = 1,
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
                    anchorMessageId to CollamJobState(
                        jobId = UUID.randomUUID().toString(),
                        conversationId = conversationId,
                        anchorMessageId = anchorMessageId,
                        kind = CollamExecutionKind.GENERATE,
                        isRunning = false,
                        isCancelled = false,
                        errorMessage = "Ronova Server is not connected."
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
        val totalJobs = count.coerceAtLeast(1)
        val initialProgress = if (checkActiveFirst && previousJob != null && previousJob.progress.percent > 0) {
            previousJob.progress.copy(stage = "Checking active job...")
        } else {
            CollamProgress(
                stage = if (checkActiveFirst) "Checking active job..." else "Preparing generation...",
                percent = 0,
                jobIndex = if (totalJobs > 1) 1 else null,
                jobTotal = if (totalJobs > 1) totalJobs else null,
                step = 0,
                totalSteps = 0
            )
        }

        val jobStartMs = System.currentTimeMillis()
        _activeJobsByMessageId.update { current ->
            current + (
                anchorMessageId to CollamJobState(
                    jobId = localJobId,
                    serverJobId = previousServerJobId,
                    conversationId = conversationId,
                    anchorMessageId = anchorMessageId,
                    kind = CollamExecutionKind.GENERATE,
                    isRunning = true,
                    isCancelled = false,
                    startedAtMs = jobStartMs,
                    errorMessage = null,
                    safetyEvent = null,
                    sanitizedNotice = null,
                    progress = initialProgress,
                    sourceProposal = proposal
                )
            )
        }

        val username = state?.username.orEmpty()
        val pin = state?.pin.orEmpty()

        val job = scope.launch {
            val collectedResults = mutableListOf<StudioImageItem>()
            try {
                if (checkActiveFirst) {
                    val active = fetchActiveJobWithRetry(
                        baseUrl = baseUrl,
                        targetJobId = previousServerJobId,
                        targetChatId = conversationId,
                        username = username,
                        pin = pin
                    )
                    if (active != null) {
                        when (active.status) {
                            CollamServerJobStatus.COMPLETED -> {
                                val enrichedList = active.results.map { enrichGeneratedResult(it, proposal) }
                                if (enrichedList.isNotEmpty()) {
                                    finalizeGenerationSuccess(
                                        anchorMessageId = anchorMessageId,
                                        results = enrichedList,
                                        serverStore = effectiveStore
                                    )
                                    return@launch
                                }
                            }
                            CollamServerJobStatus.RUNNING -> {
                                val activeJobId = active.jobId ?: previousServerJobId
                                if (!activeJobId.isNullOrBlank()) {
                                    _activeJobsByMessageId.update { current ->
                                        val prev = current[anchorMessageId] ?: return@update current
                                        val merged = active.toCollamProgress()?.let { mergeMonotonicProgress(prev.progress, it) }
                                            ?: prev.progress
                                        current + (
                                            anchorMessageId to prev.copy(
                                                serverJobId = activeJobId,
                                                isRunning = true,
                                                isCancelled = false,
                                                errorMessage = null,
                                                progress = merged
                                            )
                                        )
                                    }
                                    val outcome = runGenerationStreamWithReattach(
                                        anchorMessageId = anchorMessageId,
                                        runToken = runToken,
                                        conversationId = conversationId,
                                        baseUrl = baseUrl,
                                        username = username,
                                        pin = pin,
                                        proposal = proposal,
                                        jobIndex = 1,
                                        totalJobs = totalJobs,
                                        initialServerJobId = activeJobId,
                                        collectedResults = collectedResults,
                                        initialStream = {
                                            collamClient.streamJob(
                                                baseUrl = baseUrl,
                                                jobId = activeJobId,
                                                username = username,
                                                pin = pin
                                            )
                                        }
                                    )
                                    if (outcome == StreamOutcome.CANCELLED) return@launch
                                    finalizeGenerationSuccess(
                                        anchorMessageId = anchorMessageId,
                                        results = collectedResults.toList(),
                                        serverStore = effectiveStore
                                    )
                                    return@launch
                                }
                            }
                            CollamServerJobStatus.CANCELLED,
                            CollamServerJobStatus.FAILED,
                            CollamServerJobStatus.IDLE -> Unit
                        }
                    }
                }

                for (index in 1..totalJobs) {
                    val runProposal = if (totalJobs > 1 && proposal.seed != null) {
                        proposal.copy(seed = proposal.seed + (index - 1))
                    } else {
                        proposal
                    }
                    _activeJobsByMessageId.update { current ->
                        val prev = current[anchorMessageId] ?: return@update current
                        current + (
                            anchorMessageId to prev.copy(
                                serverJobId = null,
                                isRunning = true,
                                isCancelled = false,
                                errorMessage = null,
                                progress = CollamProgress(
                                    stage = if (index == 1) "Connecting to Collam..." else "Queuing image $index/$totalJobs...",
                                    percent = 0,
                                    jobIndex = if (totalJobs > 1) index else null,
                                    jobTotal = if (totalJobs > 1) totalJobs else null,
                                    step = 0,
                                    totalSteps = 0
                                )
                            )
                        )
                    }

                    var serverEmittedMultiResults = false
                    val outcome = runGenerationStreamWithReattach(
                        anchorMessageId = anchorMessageId,
                        runToken = runToken,
                        conversationId = conversationId,
                        baseUrl = baseUrl,
                        username = username,
                        pin = pin,
                        proposal = runProposal,
                        jobIndex = index,
                        totalJobs = totalJobs,
                        initialServerJobId = null,
                        collectedResults = collectedResults,
                        onServerMultiResults = { serverEmittedMultiResults = true },
                        initialStream = {
                            collamClient.streamExecute(
                                baseUrl = baseUrl,
                                proposal = runProposal,
                                count = 1,
                                chatId = conversationId,
                                username = username,
                                pin = pin
                            )
                        }
                    )
                    if (outcome == StreamOutcome.CANCELLED) return@launch
                    if (serverEmittedMultiResults) break
                }

                finalizeGenerationSuccess(
                    anchorMessageId = anchorMessageId,
                    results = collectedResults.toList(),
                    serverStore = effectiveStore
                )
            } catch (e: CancellationException) {
                throw e
            } catch (se: CollamSafetyException) {
                if (activeRunTokens[anchorMessageId] != runToken) return@launch
                _activeJobsByMessageId.update { current ->
                    val prev = current[anchorMessageId]
                    current + (
                        anchorMessageId to (prev ?: CollamJobState(localJobId, conversationId, anchorMessageId)).copy(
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
                        anchorMessageId to (prev ?: CollamJobState(localJobId, conversationId, anchorMessageId)).copy(
                            isRunning = false,
                            isCancelled = false,
                            errorMessage = e.localizedMessage ?: "Collam generation failed."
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

    fun retryOrExecuteProposal(
        conversationId: String?,
        anchorMessageId: String,
        proposal: CollamProposal,
        count: Int = 1,
        serverStore: RonovaServerStore?
    ) {
        executeProposal(
            conversationId = conversationId,
            anchorMessageId = anchorMessageId,
            proposal = proposal,
            count = count,
            serverStore = serverStore,
            checkActiveFirst = true
        )
    }

    fun reattachActiveJobsIfNeeded(serverStore: RonovaServerStore? = null) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val effectiveStore = serverStore ?: latestServerStore
        val state = effectiveStore?.state?.value ?: return
        val baseUrl = state.serverBaseUrl
        if (baseUrl.isBlank()) return
        val username = state.username
        val pin = state.pin

        val candidates = _activeJobsByMessageId.value.values.filter { job ->
            job.results.isEmpty() && !job.isCancelled && (job.isRunning || (job.errorMessage != null && !job.serverJobId.isNullOrBlank()))
        }

        candidates.forEach { candidate ->
            val anchorId = candidate.anchorMessageId ?: return@forEach
            scope.launch {
                val active = fetchActiveJobWithRetry(
                    baseUrl = baseUrl,
                    targetJobId = candidate.serverJobId,
                    targetChatId = candidate.conversationId,
                    username = username,
                    pin = pin
                )

                if (active == null) {
                    val runningHandle = runningJobs[anchorId]
                    if (candidate.isRunning && (runningHandle == null || !runningHandle.isActive)) {
                        _activeJobsByMessageId.update { current ->
                            val prev = current[anchorId] ?: return@update current
                            if (prev.results.isNotEmpty() || prev.isCancelled) return@update current
                            current + (
                                anchorId to prev.copy(
                                    isRunning = false,
                                    errorMessage = prev.errorMessage ?: "Connection to Collam server was lost."
                                )
                            )
                        }
                    }
                    return@launch
                }

                when (active.status) {
                    CollamServerJobStatus.COMPLETED -> {
                        val proposal = candidate.sourceProposal
                        val enrichedList = active.results.map { item ->
                            if (proposal != null) enrichGeneratedResult(item, proposal) else item
                        }
                        if (enrichedList.isNotEmpty()) {
                            activeRunTokens.remove(anchorId)
                            runningJobs.remove(anchorId)?.cancel()
                            finalizeGenerationSuccess(
                                anchorMessageId = anchorId,
                                results = enrichedList,
                                serverStore = effectiveStore
                            )
                        }
                    }
                    CollamServerJobStatus.CANCELLED -> {
                        activeRunTokens.remove(anchorId)
                        runningJobs.remove(anchorId)?.cancel()
                        markChatJobCancelled(anchorId)
                    }
                    CollamServerJobStatus.FAILED -> {
                        activeRunTokens.remove(anchorId)
                        runningJobs.remove(anchorId)?.cancel()
                        _activeJobsByMessageId.update { current ->
                            val prev = current[anchorId] ?: return@update current
                            current + (
                                anchorId to prev.copy(
                                    isRunning = false,
                                    isCancelled = false,
                                    errorMessage = active.errorMessage ?: "Collam generation failed."
                                )
                            )
                        }
                    }
                    CollamServerJobStatus.RUNNING -> {
                        val serverJobId = active.jobId ?: candidate.serverJobId
                        if (!serverJobId.isNullOrBlank()) {
                            reattachChatJobStream(
                                candidate = candidate,
                                serverJobId = serverJobId,
                                activeProgress = active.toCollamProgress(),
                                baseUrl = baseUrl,
                                username = username,
                                pin = pin,
                                serverStore = effectiveStore
                            )
                        }
                    }
                    CollamServerJobStatus.IDLE -> {
                        val runningHandle = runningJobs[anchorId]
                        if (candidate.isRunning && (runningHandle == null || !runningHandle.isActive)) {
                            _activeJobsByMessageId.update { current ->
                                val prev = current[anchorId] ?: return@update current
                                if (prev.results.isNotEmpty() || prev.isCancelled) return@update current
                                current + (
                                    anchorId to prev.copy(
                                        isRunning = false,
                                        errorMessage = prev.errorMessage ?: "Collam job is no longer active."
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }

        val viewerCandidate = _viewerActiveUpscaleJob.value
        if (viewerCandidate != null &&
            viewerCandidate.results.isEmpty() &&
            !viewerCandidate.isCancelled &&
            (viewerCandidate.isRunning || (viewerCandidate.errorMessage != null && !viewerCandidate.serverJobId.isNullOrBlank()))
        ) {
            scope.launch {
                val active = fetchActiveJobWithRetry(
                    baseUrl = baseUrl,
                    targetJobId = viewerCandidate.serverJobId,
                    targetChatId = viewerCandidate.conversationId,
                    username = username,
                    pin = pin
                ) ?: return@launch
                when (active.status) {
                    CollamServerJobStatus.COMPLETED -> {
                        val finished = active.results.firstOrNull()?.let { item ->
                            viewerCandidate.sourceImage?.let { src -> enrichUpscaleResult(item, src, null) } ?: item
                        }
                        if (finished != null) {
                            activeRunTokens.remove(VIEWER_UPSCALE_JOB_KEY)
                            runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)?.cancel()
                            upsertStudioImage(finished)
                            _viewerActiveUpscaleJob.update { prev ->
                                prev?.copy(
                                    isRunning = false,
                                    isCancelled = false,
                                    results = listOf(finished),
                                    progress = prev.progress.copy(stage = "Complete", percent = 100),
                                    errorMessage = null
                                )
                            }
                        }
                    }
                    CollamServerJobStatus.CANCELLED -> {
                        activeRunTokens.remove(VIEWER_UPSCALE_JOB_KEY)
                        runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)?.cancel()
                        markViewerJobCancelled()
                    }
                    CollamServerJobStatus.FAILED -> {
                        activeRunTokens.remove(VIEWER_UPSCALE_JOB_KEY)
                        runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)?.cancel()
                        _viewerActiveUpscaleJob.update { prev ->
                            prev?.copy(
                                isRunning = false,
                                isCancelled = false,
                                errorMessage = active.errorMessage ?: "Upscale failed."
                            )
                        }
                    }
                    CollamServerJobStatus.RUNNING -> {
                        val serverJobId = active.jobId ?: viewerCandidate.serverJobId
                        if (!serverJobId.isNullOrBlank()) {
                            reattachViewerUpscaleStream(
                                candidate = viewerCandidate,
                                serverJobId = serverJobId,
                                activeProgress = active.toCollamProgress(),
                                baseUrl = baseUrl,
                                username = username,
                                pin = pin
                            )
                        }
                    }
                    CollamServerJobStatus.IDLE -> Unit
                }
            }
        }
    }

    private fun reattachChatJobStream(
        candidate: CollamJobState,
        serverJobId: String,
        activeProgress: CollamProgress?,
        baseUrl: String,
        username: String,
        pin: String,
        serverStore: RonovaServerStore?
    ) {
        val anchorMessageId = candidate.anchorMessageId ?: return
        val proposal = candidate.sourceProposal ?: CollamProposal()
        val runToken = UUID.randomUUID().toString()
        activeRunTokens[anchorMessageId] = runToken
        runningJobs.remove(anchorMessageId)?.cancel()

        _activeJobsByMessageId.update { current ->
            val prev = current[anchorMessageId] ?: candidate
            val merged = activeProgress?.let { mergeMonotonicProgress(prev.progress, it) } ?: prev.progress
            current + (
                anchorMessageId to prev.copy(
                    serverJobId = serverJobId,
                    isRunning = true,
                    isCancelled = false,
                    errorMessage = null,
                    progress = merged
                )
            )
        }

        val job = scope.launch {
            val collectedResults = mutableListOf<StudioImageItem>()
            try {
                val outcome = runGenerationStreamWithReattach(
                    anchorMessageId = anchorMessageId,
                    runToken = runToken,
                    conversationId = candidate.conversationId,
                    baseUrl = baseUrl,
                    username = username,
                    pin = pin,
                    proposal = proposal,
                    jobIndex = 1,
                    totalJobs = (candidate.progress.jobTotal ?: 1).coerceAtLeast(1),
                    initialServerJobId = serverJobId,
                    collectedResults = collectedResults,
                    initialStream = {
                        collamClient.streamJob(
                            baseUrl = baseUrl,
                            jobId = serverJobId,
                            username = username,
                            pin = pin
                        )
                    }
                )
                if (outcome == StreamOutcome.CANCELLED) return@launch
                finalizeGenerationSuccess(
                    anchorMessageId = anchorMessageId,
                    results = collectedResults.toList(),
                    serverStore = serverStore
                )
            } catch (e: CancellationException) {
                throw e
            } catch (se: CollamSafetyException) {
                if (activeRunTokens[anchorMessageId] != runToken) return@launch
                _activeJobsByMessageId.update { current ->
                    val prev = current[anchorMessageId] ?: candidate
                    current + (
                        anchorMessageId to prev.copy(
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
                    val prev = current[anchorMessageId] ?: candidate
                    current + (
                        anchorMessageId to prev.copy(
                            isRunning = false,
                            isCancelled = false,
                            errorMessage = e.localizedMessage ?: "Collam generation failed."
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

    private suspend fun runGenerationStreamWithReattach(
        anchorMessageId: String,
        runToken: String,
        conversationId: String?,
        baseUrl: String,
        username: String,
        pin: String,
        proposal: CollamProposal,
        jobIndex: Int,
        totalJobs: Int,
        initialServerJobId: String?,
        collectedResults: MutableList<StudioImageItem>,
        onServerMultiResults: () -> Unit = {},
        initialStream: () -> Flow<CollamStreamEvent>
    ): StreamOutcome {
        var currentServerJobId = initialServerJobId
        var nextStreamFactory: (() -> Flow<CollamStreamEvent>)? = initialStream
        var reattachAttempts = 0

        while (true) {
            if (!currentCoroutineContext().isActive || activeRunTokens[anchorMessageId] != runToken) {
                throw CancellationException()
            }

            var sawCancelled = false
            var streamError: Throwable? = null
            val streamFlow = nextStreamFactory?.invoke()
            nextStreamFactory = null

            if (streamFlow != null) {
                try {
                    streamFlow.collect { event ->
                        if (activeRunTokens[anchorMessageId] != runToken) {
                            throw CancellationException()
                        }
                        when (event) {
                            CollamStreamEvent.Heartbeat -> Unit
                            is CollamStreamEvent.Progress -> {
                                val reportedJobId = event.progress.jobId?.takeIf { it.isNotBlank() }
                                if (reportedJobId != null) {
                                    currentServerJobId = reportedJobId
                                }
                                val normalizedProgress = if (totalJobs > 1 && event.progress.jobTotal == null) {
                                    event.progress.copy(jobIndex = jobIndex, jobTotal = totalJobs)
                                } else {
                                    event.progress
                                }
                                if ((event.progress.jobTotal ?: 1) > 1) {
                                    onServerMultiResults()
                                }
                                _activeJobsByMessageId.update { current ->
                                    val prev = current[anchorMessageId] ?: return@update current
                                    current + (
                                        anchorMessageId to prev.copy(
                                            serverJobId = reportedJobId ?: prev.serverJobId,
                                            isRunning = true,
                                            isCancelled = false,
                                            errorMessage = null,
                                            progress = mergeMonotonicProgress(prev.progress, normalizedProgress)
                                        )
                                    )
                                }
                            }
                            is CollamStreamEvent.Result -> {
                                val enriched = enrichGeneratedResult(event.image, proposal)
                                if (collectedResults.none { it.id == enriched.id }) {
                                    collectedResults.add(enriched)
                                }
                                upsertStudioImage(enriched)
                                _activeJobsByMessageId.update { current ->
                                    val prev = current[anchorMessageId] ?: return@update current
                                    current + (
                                        anchorMessageId to prev.copy(
                                            results = collectedResults.toList(),
                                            progress = prev.progress.copy(percent = 100)
                                        )
                                    )
                                }
                            }
                            is CollamStreamEvent.Safety -> {
                                if (event.event.isSanitizeCollam) {
                                    val noticeText = event.event.effectiveMessage.ifBlank {
                                        SAFETY_DEFAULT_SANITIZED_NOTICE
                                    }
                                    _activeJobsByMessageId.update { current ->
                                        val prev = current[anchorMessageId] ?: return@update current
                                        current + (
                                            anchorMessageId to prev.copy(
                                                sanitizedNotice = noticeText,
                                                safetyEvent = event.event
                                            )
                                        )
                                    }
                                } else {
                                    throw CollamSafetyException(event.event)
                                }
                            }
                            is CollamStreamEvent.Cancelled -> {
                                sawCancelled = true
                            }
                            is CollamStreamEvent.Error -> {
                                throw CollamServerException(event.message)
                            }
                            CollamStreamEvent.Done -> Unit
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (se: CollamSafetyException) {
                    throw se
                } catch (serverErr: CollamServerException) {
                    throw serverErr
                } catch (io: IOException) {
                    streamError = io
                } catch (other: Exception) {
                    throw other
                }
            }

            if (sawCancelled) {
                markChatJobCancelled(anchorMessageId)
                return StreamOutcome.CANCELLED
            }

            if (streamError == null && collectedResults.isNotEmpty()) {
                return StreamOutcome.COMPLETED
            }

            // Either stream dropped with IOException OR ended abruptly without Result/Cancelled
            val shouldProbeServer = streamError != null || !currentServerJobId.isNullOrBlank()
            if (!shouldProbeServer) {
                return StreamOutcome.COMPLETED
            }

            if (reattachAttempts >= MAX_REATTACH_ATTEMPTS) {
                if (streamError != null) throw streamError
                return StreamOutcome.COMPLETED
            }

            runCatching {
                RonovaLogManager.getInstance().log(
                    level = LogLevel.INFO,
                    category = LogCategory.NETWORK,
                    eventName = "COLLAM_REATTACH_CHECK",
                    message = "Checking active Collam job (jobId=$currentServerJobId, attempt=${reattachAttempts + 1}) after ${streamError?.message ?: "stream end"}",
                    component = "CollamExecutionManager"
                )
            }

            val active = fetchActiveJobWithRetry(
                baseUrl = baseUrl,
                targetJobId = currentServerJobId,
                targetChatId = conversationId,
                username = username,
                pin = pin
            )

            when (active?.status) {
                CollamServerJobStatus.COMPLETED -> {
                    val enrichedList = active.results.map { enrichGeneratedResult(it, proposal) }
                    enrichedList.forEach { item ->
                        if (collectedResults.none { it.id == item.id }) {
                            collectedResults.add(item)
                        }
                        upsertStudioImage(item)
                    }
                    return StreamOutcome.COMPLETED
                }
                CollamServerJobStatus.CANCELLED -> {
                    markChatJobCancelled(anchorMessageId)
                    return StreamOutcome.CANCELLED
                }
                CollamServerJobStatus.FAILED -> {
                    throw CollamServerException(active.errorMessage ?: "Collam generation failed.")
                }
                CollamServerJobStatus.RUNNING -> {
                    reattachAttempts += 1
                    val resolvedJobId = active.jobId ?: currentServerJobId
                    currentServerJobId = resolvedJobId
                    _activeJobsByMessageId.update { current ->
                        val prev = current[anchorMessageId] ?: return@update current
                        val merged = active.toCollamProgress()?.let { mergeMonotonicProgress(prev.progress, it) }
                            ?: prev.progress.copy(
                                stage = prev.progress.stage.ifBlank { "Reconnecting..." }
                            )
                        current + (
                            anchorMessageId to prev.copy(
                                serverJobId = resolvedJobId ?: prev.serverJobId,
                                isRunning = true,
                                isCancelled = false,
                                errorMessage = null,
                                progress = merged
                            )
                        )
                    }
                    if (!resolvedJobId.isNullOrBlank()) {
                        nextStreamFactory = {
                            collamClient.streamJob(
                                baseUrl = baseUrl,
                                jobId = resolvedJobId,
                                username = username,
                                pin = pin
                            )
                        }
                    } else {
                        delay(POLL_RUNNING_WITHOUT_ID_DELAY_MS)
                        nextStreamFactory = null
                    }
                }
                CollamServerJobStatus.IDLE, null -> {
                    if (streamError != null) {
                        throw streamError
                    }
                    return StreamOutcome.COMPLETED
                }
            }
        }
    }

    private fun finalizeGenerationSuccess(
        anchorMessageId: String,
        results: List<StudioImageItem>,
        serverStore: RonovaServerStore?
    ) {
        if (results.isNotEmpty()) {
            results.forEach { upsertStudioImage(it) }
            serverStore?.appendMessageCollamResults(anchorMessageId, results)
            _persistedResultsByMessageId.update { existing ->
                val merged = (existing[anchorMessageId].orEmpty() + results)
                    .distinctBy { it.id }
                existing + (anchorMessageId to merged)
            }
        }
        var startedAtMs: Long? = null
        _activeJobsByMessageId.update { current ->
            val prev = current[anchorMessageId] ?: return@update current
            startedAtMs = prev.startedAtMs
            current + (
                anchorMessageId to prev.copy(
                    isRunning = false,
                    isCancelled = false,
                    results = results,
                    progress = prev.progress.copy(stage = "Complete", percent = 100),
                    errorMessage = if (results.isEmpty()) "No image returned by Collam server." else null
                )
            )
        }
        if (results.isNotEmpty() && startedAtMs != null) {
            GenerationCompletionNotifier.notifyIfEligible(
                context = appContext,
                taskKind = CompletionTaskKind.IMAGE_GENERATION,
                elapsedMs = System.currentTimeMillis() - startedAtMs!!
            )
        }
    }

    private fun markChatJobCancelled(anchorMessageId: String) {
        _activeJobsByMessageId.update { current ->
            val prev = current[anchorMessageId] ?: return@update current
            current + (
                anchorMessageId to prev.copy(
                    isRunning = false,
                    isCancelled = true,
                    errorMessage = null,
                    progress = prev.progress.copy(stage = "Cancelled")
                )
            )
        }
    }

    private fun markViewerJobCancelled() {
        _viewerActiveUpscaleJob.update { prev ->
            prev?.copy(
                isRunning = false,
                isCancelled = true,
                errorMessage = null,
                progress = prev.progress.copy(stage = "Cancelled")
            )
        }
    }

    private fun enrichGeneratedResult(item: StudioImageItem, proposal: CollamProposal): StudioImageItem {
        return item.copy(
            mode = item.mode.ifBlank { proposal.mode.label },
            prompt = item.prompt.ifBlank { proposal.prompt },
            negativePrompt = item.negativePrompt.ifBlank { proposal.negativePrompt },
            model = item.model.ifBlank { proposal.model },
            loras = item.loras.ifEmpty { proposal.loras },
            strength = item.strength ?: if (proposal.mode == CollamMode.I2I) proposal.strength else null,
            refImageId = item.refImageId ?: proposal.refImageId,
            sourceImageUrl = item.sourceImageUrl ?: proposal.sourceImageUrl
        )
    }

    private fun enrichUpscaleResult(
        item: StudioImageItem,
        sourceImage: StudioImageItem,
        scale: String?
    ): StudioImageItem {
        return item.copy(
            type = "upscaled",
            prompt = item.prompt.ifBlank { sourceImage.prompt },
            negativePrompt = item.negativePrompt.ifBlank { sourceImage.negativePrompt },
            model = item.model.ifBlank { sourceImage.model },
            loras = item.loras.ifEmpty { sourceImage.loras },
            scaleFactor = item.scaleFactor ?: scale,
            sourceImageId = item.sourceImageId ?: sourceImage.id,
            sourceImageUrl = item.sourceImageUrl ?: sourceImage.imageUrl
        )
    }

    private suspend fun fetchActiveJobWithRetry(
        baseUrl: String,
        targetJobId: String?,
        targetChatId: String?,
        username: String,
        pin: String
    ): CollamActiveJobStatus? {
        val backoffDelaysMs = longArrayOf(0L, 450L, 900L)
        for (attemptDelay in backoffDelaysMs) {
            if (attemptDelay > 0L) {
                delay(attemptDelay)
            }
            val result = collamClient.fetchActiveJob(
                baseUrl = baseUrl,
                targetJobId = targetJobId,
                targetChatId = targetChatId,
                username = username,
                pin = pin
            )
            if (result.isSuccess) {
                return result.getOrNull()
            }
        }
        return null
    }

    fun startViewerUpscale(
        sourceImage: StudioImageItem,
        scale: String = "4x AnimeSharp",
        targetSize: Int? = null,
        conversationId: String? = null,
        serverStore: RonovaServerStore?,
        onCompleted: (StudioImageItem) -> Unit = {}
    ) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val effectiveStore = serverStore ?: latestServerStore
        val state = effectiveStore?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        if (baseUrl.isBlank()) {
            _viewerActiveUpscaleJob.value = CollamJobState(
                jobId = UUID.randomUUID().toString(),
                kind = CollamExecutionKind.UPSCALE,
                isRunning = false,
                sourceImage = sourceImage,
                errorMessage = "Ronova Server is not connected."
            )
            return
        }

        val runToken = UUID.randomUUID().toString()
        activeRunTokens[VIEWER_UPSCALE_JOB_KEY] = runToken
        runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)?.cancel()
        val jobId = UUID.randomUUID().toString()
        val upscaleStartMs = System.currentTimeMillis()
        _viewerActiveUpscaleJob.value = CollamJobState(
            jobId = jobId,
            conversationId = conversationId,
            kind = CollamExecutionKind.UPSCALE,
            isRunning = true,
            isCancelled = false,
            startedAtMs = upscaleStartMs,
            progress = CollamProgress(
                stage = "Upscaling $scale...",
                percent = 0,
                step = 0,
                totalSteps = 0
            ),
            sourceImage = sourceImage
        )

        val username = state?.username.orEmpty()
        val pin = state?.pin.orEmpty()

        val job = scope.launch {
            try {
                val finished = runViewerUpscaleStreamWithReattach(
                    runToken = runToken,
                    sourceImage = sourceImage,
                    scale = scale,
                    conversationId = conversationId,
                    baseUrl = baseUrl,
                    username = username,
                    pin = pin,
                    initialServerJobId = null,
                    initialStream = {
                        collamClient.streamUpscale(
                            baseUrl = baseUrl,
                            imageId = sourceImage.id,
                            scale = scale,
                            targetSize = targetSize,
                            chatId = conversationId,
                            username = username,
                            pin = pin
                        )
                    }
                )
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) return@launch
                if (_viewerActiveUpscaleJob.value?.isCancelled == true) return@launch
                _viewerActiveUpscaleJob.update { prev ->
                    prev?.copy(
                        isRunning = false,
                        isCancelled = false,
                        results = listOfNotNull(finished),
                        errorMessage = if (finished == null) "Upscale completed without returning an image." else null
                    )
                }
                if (finished != null) {
                    GenerationCompletionNotifier.notifyIfEligible(
                        context = appContext,
                        taskKind = CompletionTaskKind.IMAGE_GENERATION,
                        elapsedMs = System.currentTimeMillis() - upscaleStartMs
                    )
                    onCompleted(finished)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (se: CollamSafetyException) {
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) return@launch
                _viewerActiveUpscaleJob.update { prev ->
                    prev?.copy(
                        isRunning = false,
                        isCancelled = false,
                        errorMessage = null,
                        safetyEvent = se.safetyEvent
                    )
                }
            } catch (e: Exception) {
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) return@launch
                _viewerActiveUpscaleJob.update { prev ->
                    prev?.copy(
                        isRunning = false,
                        isCancelled = false,
                        errorMessage = e.localizedMessage ?: "Upscale failed."
                    )
                }
            } finally {
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] == runToken) {
                    activeRunTokens.remove(VIEWER_UPSCALE_JOB_KEY)
                    runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)
                }
            }
        }
        runningJobs[VIEWER_UPSCALE_JOB_KEY] = job
    }

    private fun reattachViewerUpscaleStream(
        candidate: CollamJobState,
        serverJobId: String,
        activeProgress: CollamProgress?,
        baseUrl: String,
        username: String,
        pin: String
    ) {
        val sourceImage = candidate.sourceImage ?: return
        val runToken = UUID.randomUUID().toString()
        activeRunTokens[VIEWER_UPSCALE_JOB_KEY] = runToken
        runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)?.cancel()
        _viewerActiveUpscaleJob.update { prev ->
            val current = prev ?: candidate
            val merged = activeProgress?.let { mergeMonotonicProgress(current.progress, it) } ?: current.progress
            current.copy(
                serverJobId = serverJobId,
                isRunning = true,
                isCancelled = false,
                errorMessage = null,
                progress = merged
            )
        }
        val job = scope.launch {
            try {
                val finished = runViewerUpscaleStreamWithReattach(
                    runToken = runToken,
                    sourceImage = sourceImage,
                    scale = null,
                    conversationId = candidate.conversationId,
                    baseUrl = baseUrl,
                    username = username,
                    pin = pin,
                    initialServerJobId = serverJobId,
                    initialStream = {
                        collamClient.streamJob(
                            baseUrl = baseUrl,
                            jobId = serverJobId,
                            username = username,
                            pin = pin
                        )
                    }
                )
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) return@launch
                if (_viewerActiveUpscaleJob.value?.isCancelled == true) return@launch
                _viewerActiveUpscaleJob.update { prev ->
                    prev?.copy(
                        isRunning = false,
                        isCancelled = false,
                        results = listOfNotNull(finished),
                        errorMessage = if (finished == null) "Upscale completed without returning an image." else null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (se: CollamSafetyException) {
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) return@launch
                _viewerActiveUpscaleJob.update { prev ->
                    prev?.copy(
                        isRunning = false,
                        isCancelled = false,
                        errorMessage = null,
                        safetyEvent = se.safetyEvent
                    )
                }
            } catch (e: Exception) {
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) return@launch
                _viewerActiveUpscaleJob.update { prev ->
                    prev?.copy(
                        isRunning = false,
                        isCancelled = false,
                        errorMessage = e.localizedMessage ?: "Upscale failed."
                    )
                }
            } finally {
                if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] == runToken) {
                    activeRunTokens.remove(VIEWER_UPSCALE_JOB_KEY)
                    runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)
                }
            }
        }
        runningJobs[VIEWER_UPSCALE_JOB_KEY] = job
    }

    private suspend fun runViewerUpscaleStreamWithReattach(
        runToken: String,
        sourceImage: StudioImageItem,
        scale: String?,
        conversationId: String?,
        baseUrl: String,
        username: String,
        pin: String,
        initialServerJobId: String?,
        initialStream: () -> Flow<CollamStreamEvent>
    ): StudioImageItem? {
        var latestResult: StudioImageItem? = null
        var currentServerJobId = initialServerJobId
        var nextStreamFactory: (() -> Flow<CollamStreamEvent>)? = initialStream
        var reattachAttempts = 0

        while (true) {
            if (!currentCoroutineContext().isActive || activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) {
                throw CancellationException()
            }
            var sawCancelled = false
            var streamError: Throwable? = null
            val streamFlow = nextStreamFactory?.invoke()
            nextStreamFactory = null

            if (streamFlow != null) {
                try {
                    streamFlow.collect { event ->
                        if (activeRunTokens[VIEWER_UPSCALE_JOB_KEY] != runToken) {
                            throw CancellationException()
                        }
                        when (event) {
                            CollamStreamEvent.Heartbeat -> Unit
                            is CollamStreamEvent.Progress -> {
                                val reportedJobId = event.progress.jobId?.takeIf { it.isNotBlank() }
                                if (reportedJobId != null) {
                                    currentServerJobId = reportedJobId
                                }
                                _viewerActiveUpscaleJob.update { prev ->
                                    prev?.copy(
                                        serverJobId = reportedJobId ?: prev.serverJobId,
                                        progress = mergeMonotonicProgress(prev.progress, event.progress)
                                    )
                                }
                            }
                            is CollamStreamEvent.Result -> {
                                val enriched = enrichUpscaleResult(event.image, sourceImage, scale)
                                latestResult = enriched
                                upsertStudioImage(enriched)
                                _viewerActiveUpscaleJob.update { prev ->
                                    prev?.copy(
                                        results = listOf(enriched),
                                        progress = prev.progress.copy(percent = 100)
                                    )
                                }
                            }
                            is CollamStreamEvent.Safety -> {
                                if (event.event.isSanitizeCollam) {
                                    val noticeText = event.event.effectiveMessage.ifBlank {
                                        SAFETY_DEFAULT_SANITIZED_NOTICE
                                    }
                                    _viewerActiveUpscaleJob.update { prev ->
                                        prev?.copy(
                                            sanitizedNotice = noticeText,
                                            safetyEvent = event.event
                                        )
                                    }
                                } else {
                                    throw CollamSafetyException(event.event)
                                }
                            }
                            is CollamStreamEvent.Cancelled -> {
                                sawCancelled = true
                            }
                            is CollamStreamEvent.Error -> throw CollamServerException(event.message)
                            CollamStreamEvent.Done -> Unit
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (se: CollamSafetyException) {
                    throw se
                } catch (serverErr: CollamServerException) {
                    throw serverErr
                } catch (io: IOException) {
                    streamError = io
                } catch (other: Exception) {
                    throw other
                }
            }

            if (sawCancelled) {
                markViewerJobCancelled()
                return null
            }

            if (streamError == null && latestResult != null) {
                return latestResult
            }

            val shouldProbe = streamError != null || !currentServerJobId.isNullOrBlank()
            if (!shouldProbe || reattachAttempts >= MAX_REATTACH_ATTEMPTS) {
                if (streamError != null) throw streamError
                return latestResult
            }

            val active = fetchActiveJobWithRetry(
                baseUrl = baseUrl,
                targetJobId = currentServerJobId,
                targetChatId = conversationId,
                username = username,
                pin = pin
            )
            when (active?.status) {
                CollamServerJobStatus.COMPLETED -> {
                    val finished = active.results.firstOrNull()?.let { enrichUpscaleResult(it, sourceImage, scale) }
                    if (finished != null) {
                        upsertStudioImage(finished)
                        latestResult = finished
                    }
                    return latestResult
                }
                CollamServerJobStatus.CANCELLED -> {
                    markViewerJobCancelled()
                    return null
                }
                CollamServerJobStatus.FAILED -> {
                    throw CollamServerException(active.errorMessage ?: "Upscale failed.")
                }
                CollamServerJobStatus.RUNNING -> {
                    reattachAttempts += 1
                    val resolvedJobId = active.jobId ?: currentServerJobId
                    currentServerJobId = resolvedJobId
                    _viewerActiveUpscaleJob.update { prev ->
                        prev?.copy(
                            serverJobId = resolvedJobId ?: prev.serverJobId,
                            progress = active.toCollamProgress()?.let { mergeMonotonicProgress(prev.progress, it) }
                                ?: prev.progress
                        )
                    }
                    if (!resolvedJobId.isNullOrBlank()) {
                        nextStreamFactory = {
                            collamClient.streamJob(
                                baseUrl = baseUrl,
                                jobId = resolvedJobId,
                                username = username,
                                pin = pin
                            )
                        }
                    } else {
                        delay(POLL_RUNNING_WITHOUT_ID_DELAY_MS)
                    }
                }
                CollamServerJobStatus.IDLE, null -> {
                    if (streamError != null) throw streamError
                    return latestResult
                }
            }
        }
    }

    fun cancelJob(anchorMessageId: String, serverStore: RonovaServerStore? = null) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val current = _activeJobsByMessageId.value[anchorMessageId]
        activeRunTokens.remove(anchorMessageId)
        runningJobs.remove(anchorMessageId)?.cancel()
        markChatJobCancelled(anchorMessageId)

        val effectiveStore = serverStore ?: latestServerStore
        val state = effectiveStore?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        if (baseUrl.isNotBlank()) {
            val username = state?.username.orEmpty()
            val pin = state?.pin.orEmpty()
            scope.launch {
                val targetJobId = current?.serverJobId ?: run {
                    collamClient.fetchActiveJob(
                        baseUrl = baseUrl,
                        targetChatId = current?.conversationId,
                        username = username,
                        pin = pin
                    ).getOrNull()?.takeIf { it.status == CollamServerJobStatus.RUNNING }?.jobId
                }
                collamClient.cancelJob(
                    baseUrl = baseUrl,
                    jobId = targetJobId,
                    chatId = current?.conversationId,
                    username = username,
                    pin = pin
                )
            }
        }
    }

    fun cancelViewerUpscale(serverStore: RonovaServerStore? = null) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val current = _viewerActiveUpscaleJob.value
        activeRunTokens.remove(VIEWER_UPSCALE_JOB_KEY)
        runningJobs.remove(VIEWER_UPSCALE_JOB_KEY)?.cancel()
        markViewerJobCancelled()

        val effectiveStore = serverStore ?: latestServerStore
        val state = effectiveStore?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        if (baseUrl.isNotBlank()) {
            val username = state?.username.orEmpty()
            val pin = state?.pin.orEmpty()
            scope.launch {
                val targetJobId = current?.serverJobId ?: run {
                    collamClient.fetchActiveJob(
                        baseUrl = baseUrl,
                        targetChatId = current?.conversationId,
                        username = username,
                        pin = pin
                    ).getOrNull()?.takeIf { it.status == CollamServerJobStatus.RUNNING }?.jobId
                }
                collamClient.cancelJob(
                    baseUrl = baseUrl,
                    jobId = targetJobId,
                    chatId = current?.conversationId,
                    username = username,
                    pin = pin
                )
            }
        }
    }

    fun clearViewerUpscaleState() {
        _viewerActiveUpscaleJob.value = null
    }

    fun clearJobSafetyEvent(anchorMessageId: String) {
        _activeJobsByMessageId.update { current ->
            val prev = current[anchorMessageId] ?: return@update current
            current + (anchorMessageId to prev.copy(safetyEvent = null))
        }
    }

    fun clearViewerUpscaleSafetyEvent() {
        _viewerActiveUpscaleJob.update { prev ->
            if (prev == null) null
            else if (prev.results.isEmpty() && !prev.isRunning) null
            else prev.copy(safetyEvent = null)
        }
    }

    fun setStudioCategory(category: StudioImageCategory, serverStore: RonovaServerStore?) {
        _studioState.update { it.copy(selectedCategory = category) }
        refreshStudioImages(serverStore, isPullToRefresh = false, categoryOverride = category)
    }

    fun refreshStudioImages(
        serverStore: RonovaServerStore?,
        isPullToRefresh: Boolean = false,
        categoryOverride: StudioImageCategory? = null
    ) {
        if (serverStore != null) {
            latestServerStore = serverStore
        }
        val state = (serverStore ?: latestServerStore)?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        val category = categoryOverride ?: _studioState.value.selectedCategory
        if (state == null || baseUrl.isBlank() || !state.isConnected) {
            _studioState.update {
                it.copy(
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = if (baseUrl.isBlank()) null else "Connect to Ronova Server to browse Studio."
                )
            }
            return
        }

        _studioState.update {
            it.copy(
                isLoading = !isPullToRefresh && it.images.isEmpty(),
                isRefreshing = isPullToRefresh,
                errorMessage = null
            )
        }

        scope.launch {
            collamClient.fetchStudioImages(
                baseUrl = baseUrl,
                category = category,
                username = state.username,
                pin = state.pin
            ).onSuccess { list ->
                _studioState.update {
                    it.copy(
                        images = list.sortedByDescending { item -> item.timestampMs },
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = null
                    )
                }
            }.onFailure { err ->
                _studioState.update {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        errorMessage = err.localizedMessage ?: "Failed to load Studio images."
                    )
                }
            }
        }
    }

    suspend fun deleteStudioImage(
        imageId: String,
        serverStore: RonovaServerStore?
    ): Result<Unit> {
        val state = (serverStore ?: latestServerStore)?.state?.value
        val baseUrl = state?.serverBaseUrl.orEmpty()
        if (baseUrl.isBlank()) {
            return Result.failure(IllegalStateException("Ronova Server is not connected."))
        }
        val result = collamClient.deleteStudioImage(
            baseUrl = baseUrl,
            imageId = imageId,
            username = state?.username.orEmpty(),
            pin = state?.pin.orEmpty()
        )
        if (result.isSuccess) {
            _studioState.update { gallery ->
                gallery.copy(images = gallery.images.filterNot { it.id == imageId })
            }
            serverStore?.removeCollamResultEverywhere(imageId)
            _persistedResultsByMessageId.update { existing ->
                existing.mapValues { (_, list) -> list.filterNot { it.id == imageId } }
                    .filterValues { it.isNotEmpty() }
            }
            _activeJobsByMessageId.update { existing ->
                existing.mapValues { (_, job) ->
                    job.copy(results = job.results.filterNot { it.id == imageId })
                }
            }
        }
        return result
    }

    fun queuePendingChatEdit(intent: PendingCollamEditIntent) {
        _pendingChatEditIntent.value = intent
    }

    fun consumePendingChatEdit(): PendingCollamEditIntent? {
        val current = _pendingChatEditIntent.value
        _pendingChatEditIntent.value = null
        return current
    }

    private fun upsertStudioImage(item: StudioImageItem) {
        _studioState.update { current ->
            val updated = listOf(item) + current.images.filterNot { it.id == item.id }
            current.copy(images = updated)
        }
    }

    companion object {
        private const val VIEWER_UPSCALE_JOB_KEY = "__viewer_upscale__"
        private const val MAX_REATTACH_ATTEMPTS = 6
        private const val POLL_RUNNING_WITHOUT_ID_DELAY_MS = 1_000L

        @Volatile
        private var instance: CollamExecutionManager? = null

        fun getInstance(context: Context): CollamExecutionManager {
            return instance ?: synchronized(this) {
                val appCtx = context.applicationContext
                instance ?: CollamExecutionManager(appContext = appCtx).also { instance = it }
            }
        }
    }
}

internal fun mergeMonotonicProgress(
    previous: CollamProgress,
    incoming: CollamProgress
): CollamProgress {
    val prevJob = previous.jobIndex ?: 1
    val nextJob = incoming.jobIndex ?: prevJob
    val mergedStage = incoming.stage.takeIf { it.isNotBlank() } ?: previous.stage
    val mergedPercent = if (nextJob > prevJob) {
        incoming.percent.coerceIn(0, 100)
    } else {
        maxOf(previous.percent, incoming.percent).coerceIn(0, 100)
    }
    val incomingHasSteps = (incoming.step ?: 0) > 0 && (incoming.totalSteps ?: 0) > 0
    val resetSteps = nextJob > prevJob || isNonSamplingCollamStage(mergedStage)
    val mergedStep = when {
        incomingHasSteps -> incoming.step
        resetSteps -> null
        else -> incoming.step ?: previous.step
    }
    val mergedTotalSteps = when {
        incomingHasSteps -> incoming.totalSteps
        resetSteps -> null
        else -> incoming.totalSteps ?: previous.totalSteps
    }
    return incoming.copy(
        stage = mergedStage,
        percent = mergedPercent,
        jobIndex = incoming.jobIndex ?: previous.jobIndex,
        jobTotal = incoming.jobTotal ?: previous.jobTotal,
        step = mergedStep,
        totalSteps = mergedTotalSteps
    )
}
