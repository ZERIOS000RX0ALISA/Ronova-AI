package com.example.agent

import android.content.Context
import android.util.Log
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.agent.AgentAction
import com.example.domain.agent.AgentApiClient
import com.example.domain.agent.AgentPermissionsHelper
import com.example.domain.agent.AgentSafetyMode
import com.example.domain.agent.AgentSessionUiState
import com.example.domain.agent.AgentStartResponse
import com.example.domain.agent.AgentStepLogEntry
import com.example.domain.agent.AgentStepStatus
import com.example.domain.agent.CompressedNodeCapture
import com.example.domain.agent.CompressedUiResult
import com.example.domain.agent.InstalledAppInfo
import com.example.domain.agent.UiTreeCompressor
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.rotevia.ApproveResult
import com.example.domain.rotevia.AuditLogEntry
import com.example.domain.rotevia.AuditOutcome
import com.example.domain.rotevia.BlacklistedByServerException
import com.example.domain.rotevia.HybridOcrEngine
import com.example.domain.rotevia.RoTeViaApiClient
import com.example.domain.rotevia.RoTeViaConstants
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.RoTeViaNativeHandlers
import com.example.domain.rotevia.RoTeViaReadMode
import com.example.domain.rotevia.RoTeViaResult
import com.example.domain.rotevia.ShizukuBridge
import org.json.JSONObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class AgentScreenSnapshot(
    val compressed: CompressedUiResult,
    val screenWidth: Int,
    val screenHeight: Int
)

interface AgentDeviceDriver {
    fun isAccessibilityReady(): Boolean
    fun collectInstalledApps(): List<InstalledAppInfo>
    fun captureScreen(): AgentScreenSnapshot?
    suspend fun captureVisionFallbackScreenshot(): String?
    suspend fun executeAction(
        action: AgentAction,
        capturesById: Map<Int, CompressedNodeCapture>,
        screenWidth: Int,
        screenHeight: Int
    ): ActionExecutionOutcome

    fun startForegroundService(statusText: String)
    fun updateForegroundService(statusText: String)
    fun stopForegroundService()

    fun setOverlayCallbacks(onStop: () -> Unit, onApprove: () -> Unit, onDeny: () -> Unit)
    fun showOverlayPill(statusText: String)
    fun showOverlayApproval(actionLabel: String, reason: String)
    fun hideOverlay()
}

class AndroidAgentDeviceDriver(
    context: Context
) : AgentDeviceDriver {
    private val appContext = context.applicationContext
    private val overlayManager = RonovaAgentOverlayManager(appContext)
    private val localStore = RoTeViaLocalStore.getInstance(appContext)
    private val nativeHandlers = RoTeViaNativeHandlers(appContext, localStore)
    private val shizukuBridge = ShizukuBridge.getInstance(appContext)
    private val ocrEngine = HybridOcrEngine()

    override fun isAccessibilityReady(): Boolean {
        return AgentPermissionsHelper.isAccessibilityServiceEnabled(appContext) &&
            RonovaAgentAccessibilityService.isServiceConnected()
    }

    override fun collectInstalledApps(): List<InstalledAppInfo> {
        return AgentPermissionsHelper.collectInstalledLauncherApps(appContext)
    }

    override fun captureScreen(): AgentScreenSnapshot? {
        val service = RonovaAgentAccessibilityService.getInstanceOrNull() ?: return null
        val (compressed, dims) = service.captureCompressedScreen(
            readMode = RoTeViaReadMode.BOTH,
            blacklistOverride = localStore.appBlacklist
        )
        return AgentScreenSnapshot(
            compressed = compressed,
            screenWidth = dims.first,
            screenHeight = dims.second
        )
    }

    override suspend fun captureVisionFallbackScreenshot(): String? {
        val service = RonovaAgentAccessibilityService.getInstanceOrNull() ?: return null
        return service.captureScreenshotBase64(maxHeightPx = 640, jpegQuality = 70)
    }

    override suspend fun executeAction(
        action: AgentAction,
        capturesById: Map<Int, CompressedNodeCapture>,
        screenWidth: Int,
        screenHeight: Int
    ): ActionExecutionOutcome {
        return when (action) {
            is AgentAction.RoTeViaNative -> {
                val args = runCatching { JSONObject(action.argsJson) }.getOrDefault(JSONObject())
                when (val res = nativeHandlers.execute(action.action, args)) {
                    is RoTeViaResult.Success -> ActionExecutionOutcome(true, res.data.toString())
                    is RoTeViaResult.BlockedBlacklist -> ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
                    is RoTeViaResult.LayerDisabled -> ActionExecutionOutcome(false, RoTeViaConstants.LAYER_DISABLED)
                    is RoTeViaResult.Error -> {
                        if (res.message.contains("Unsupported", ignoreCase = true)) {
                            runCatching { Log.d("RonovaAgent", "Unrecognized rotevia_native action='${action.action}' args=${action.argsJson}") }
                        }
                        ActionExecutionOutcome(false, res.message)
                    }
                }
            }
            is AgentAction.RoTeViaRead -> {
                if (!localStore.settings.value.rotevia.readLayerEnabled) {
                    return ActionExecutionOutcome(false, RoTeViaConstants.LAYER_DISABLED)
                }
                val service = RonovaAgentAccessibilityService.getInstanceOrNull()
                    ?: return ActionExecutionOutcome(false, "Accessibility Service disconnected")
                val fgPkg = service.getForegroundPackageName()
                if (localStore.isPackageBlacklisted(fgPkg)) {
                    return ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
                }
                val ocrText = if (action.mode == RoTeViaReadMode.OCR || action.mode == RoTeViaReadMode.BOTH) {
                    val bmp = service.captureScreenshotBitmap(localStore.appBlacklist)
                    if (bmp != null) {
                        val ocr = ocrEngine.recognize(
                            bitmap = bmp,
                            preferCjk = action.preferCjk,
                            targetArabic = action.targetArabic
                        )
                        bmp.recycle()
                        if (ocr.requiresServerFallback) "OCR_SERVER_FALLBACK:${ocr.fallbackReason}" else ocr.text
                    } else ""
                } else ""
                val treeCount = if (action.mode == RoTeViaReadMode.ACCESSIBILITY_TREE || action.mode == RoTeViaReadMode.BOTH) {
                    service.captureCompressedScreen(action.mode, localStore.appBlacklist).first.nodes.size
                } else 0
                ActionExecutionOutcome(true, "read(nodes=$treeCount, ocr=${ocrText.take(240)})")
            }
            is AgentAction.RoTeViaShell -> {
                val res = shizukuBridge.executeShellCommand(
                    command = action.command,
                    targetPackage = action.targetPackage
                )
                ActionExecutionOutcome(
                    succeeded = res.isSuccess,
                    detail = res.blockedReason ?: if (res.isSuccess) res.stdout.ifBlank { "ok" } else res.stderr
                )
            }
            is AgentAction.RoTeViaUi -> {
                val service = RonovaAgentAccessibilityService.getInstanceOrNull()
                    ?: return ActionExecutionOutcome(false, "Accessibility Service disconnected")
                service.executeRoTeViaUi(action, fallbackCapturesById = capturesById)
            }
            else -> {
                val service = RonovaAgentAccessibilityService.getInstanceOrNull()
                    ?: return ActionExecutionOutcome(false, "Accessibility Service disconnected")
                service.executeReadOnlySafeAction(action)
            }
        }
    }

    override fun startForegroundService(statusText: String) {
        RonovaAgentForegroundService.startOrUpdate(appContext, statusText)
    }

    override fun updateForegroundService(statusText: String) {
        RonovaAgentForegroundService.startOrUpdate(appContext, statusText)
    }

    override fun stopForegroundService() {
        RonovaAgentForegroundService.stop(appContext)
    }

    override fun setOverlayCallbacks(onStop: () -> Unit, onApprove: () -> Unit, onDeny: () -> Unit) {
        overlayManager.setCallbacks(onStop = onStop, onApprove = onApprove, onDeny = onDeny)
    }

    override fun showOverlayPill(statusText: String) {
        overlayManager.showOrUpdatePill(statusText)
    }

    override fun showOverlayApproval(actionLabel: String, reason: String) {
        overlayManager.showApprovalCard(actionLabel, reason)
    }

    override fun hideOverlay() {
        overlayManager.hide()
    }
}

class RonovaAgentManager(
    private val ronovaServerStore: RonovaServerStore,
    private val agentApiClient: AgentApiClient = AgentApiClient(),
    private val roteviaApiClient: RoTeViaApiClient = RoTeViaApiClient(),
    private val deviceDriver: AgentDeviceDriver,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    private val settleDelayMs: Long = DEFAULT_SETTLE_DELAY_MS,
    private val minimizeLeadDelayMs: Long = DEFAULT_MINIMIZE_LEAD_DELAY_MS,
    private val agentTimeoutSecsProvider: () -> Int = { RoTeViaConstants.DEFAULT_AGENT_TIMEOUT_SECS }
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _uiState = MutableStateFlow(AgentSessionUiState())
    val uiState: StateFlow<AgentSessionUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null
    private var pendingApprovalDeferred: CompletableDeferred<Boolean>? = null

    @Volatile
    private var stopRequested = false

    init {
        deviceDriver.setOverlayCallbacks(
            onStop = { stopFromUser("overlay_kill_switch") },
            onApprove = { approvePendingAction() },
            onDeny = { denyAndStop() }
        )
    }

    fun updateGoal(goal: String) {
        _uiState.value = _uiState.value.copy(goal = goal, errorMessage = null)
    }

    fun setSafetyMode(mode: AgentSafetyMode) {
        if (_uiState.value.isRunning) return
        _uiState.value = _uiState.value.copy(safetyMode = mode)
    }

    fun clearError() {
        _uiState.value = _uiState.value.copy(errorMessage = null)
    }

    fun startTask(
        goalOverride: String? = null,
        onMinimizeApp: () -> Unit = {}
    ) {
        val current = _uiState.value
        val goal = (goalOverride ?: current.goal).trim()
        if (goal.isEmpty()) {
            _uiState.value = current.copy(errorMessage = "Enter a goal for Ronova Agent first.")
            return
        }
        val server = ronovaServerStore.state.value
        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
            _uiState.value = current.copy(errorMessage = "Connect to Ronova Server before running the Agent.")
            return
        }
        if (!deviceDriver.isAccessibilityReady()) {
            _uiState.value = current.copy(
                errorMessage = "Enable Ronova Agent Service in Accessibility Settings first."
            )
            return
        }

        // Cancel any previous leftover job
        activeJob?.cancel()
        pendingApprovalDeferred?.cancel()
        pendingApprovalDeferred = null
        stopRequested = false

        val safetyMode = current.safetyMode
        _uiState.value = AgentSessionUiState(
            goal = goal,
            safetyMode = safetyMode,
            isRunning = true,
            currentStep = 0,
            maxSteps = AgentStartResponse.DEFAULT_MAX_STEPS,
            currentThought = "Collecting installed apps & starting session...",
            statusMessage = "Starting Ronova Agent...",
            logs = emptyList()
        )

        activeJob = scope.launch {
            runSessionLoop(
                goal = goal,
                safetyMode = safetyMode,
                baseUrl = server.serverBaseUrl,
                username = server.username,
                pin = server.pin,
                workspaceId = server.activeWorkspaceId.takeIf { it.isNotBlank() },
                onMinimizeApp = onMinimizeApp
            )
        }
    }

    fun approvePendingAction() {
        pendingApprovalDeferred?.complete(true)
    }

    fun denyAndStop() {
        pendingApprovalDeferred?.complete(false)
        stopFromUser("red_list_denied")
    }

    fun stopFromUser(reason: String = "user_stopped") {
        stopRequested = true
        pendingApprovalDeferred?.complete(false)
        pendingApprovalDeferred = null

        val current = _uiState.value
        val sessionId = current.sessionId
        val server = ronovaServerStore.state.value

        activeJob?.cancel()
        activeJob = null

        deviceDriver.hideOverlay()
        deviceDriver.stopForegroundService()

        _uiState.value = current.copy(
            isRunning = false,
            isWaitingApproval = false,
            isStopping = false,
            pendingApprovalActionLabel = null,
            pendingApprovalReason = null,
            statusMessage = "Agent stopped by user"
        )

        if (!sessionId.isNullOrBlank() && server.serverBaseUrl.isNotBlank()) {
            scope.launch(Dispatchers.IO) {
                agentApiClient.stopAgent(
                    baseUrl = server.serverBaseUrl,
                    sessionId = sessionId,
                    reason = reason,
                    username = server.username,
                    pin = server.pin
                )
            }
        }
    }

    private suspend fun runSessionLoop(
        goal: String,
        safetyMode: AgentSafetyMode,
        baseUrl: String,
        username: String,
        pin: String,
        workspaceId: String?,
        onMinimizeApp: () -> Unit
    ) {
        var sessionId: String? = null
        try {
            val installedApps = deviceDriver.collectInstalledApps()
            val startResult = agentApiClient.startAgent(
                baseUrl = baseUrl,
                goal = goal,
                safetyMode = safetyMode,
                installedApps = installedApps,
                workspaceId = workspaceId,
                username = username,
                pin = pin,
                timeoutSecs = agentTimeoutSecsProvider().coerceAtLeast(0)
            )
            val startResp = startResult.getOrElse { err ->
                _uiState.value = _uiState.value.copy(
                    isRunning = false,
                    errorMessage = err.localizedMessage ?: "Failed to start Ronova Agent.",
                    statusMessage = "Start failed"
                )
                return
            }

            sessionId = startResp.sessionId
            var visionAvailable = startResp.visionAvailable
            val maxSteps = startResp.maxSteps.coerceAtLeast(1)

            _uiState.value = _uiState.value.copy(
                sessionId = sessionId,
                maxSteps = maxSteps,
                visionAvailable = visionAvailable,
                currentThought = startResp.thought ?: "Minimizing app & inspecting screen...",
                statusMessage = "Step 0/$maxSteps • Active"
            )

            val initialPillText = "Step 0/$maxSteps • Starting..."
            deviceDriver.startForegroundService(initialPillText)
            deviceDriver.showOverlayPill(initialPillText)
            onMinimizeApp()

            if (minimizeLeadDelayMs > 0L) {
                delay(minimizeLeadDelayMs)
            }

            var stepId = 0
            var lastActionResult: String? = null
            var lastActionApproved: Boolean? = null

            while (scope.isActive && !stopRequested && stepId < maxSteps) {
                stepId += 1

                val screenSnapshot = deviceDriver.captureScreen()
                    ?: throw IllegalStateException("Accessibility Service is no longer active.")
                val compressed = screenSnapshot.compressed

                // Hard on-device blacklist check BEFORE any screen data leaves the device
                if (compressed.blockedByBlacklist) {
                    appendOrUpdateLog(
                        AgentStepLogEntry(
                            stepId = stepId,
                            thought = "Blocked blacklisted app (${compressed.currentPackage})",
                            actionLabel = RoTeViaConstants.BLOCKED_BLACKLIST,
                            status = AgentStepStatus.DENIED,
                            detail = "No screen text or screenshot sent to server."
                        )
                    )
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = "${RoTeViaConstants.BLOCKED_BLACKLIST}: ${compressed.currentPackage}",
                        statusMessage = "Blocked by App Blacklist"
                    )
                    break
                }

                val useVision = UiTreeCompressor.shouldTriggerVisionFallback(compressed, visionAvailable)
                val screenshotB64 = if (useVision) {
                    deviceDriver.captureVisionFallbackScreenshot()
                } else {
                    null
                }

                val thinkingLabel = "Step $stepId/$maxSteps • Analyzing screen..."
                _uiState.value = _uiState.value.copy(
                    currentStep = stepId,
                    statusMessage = thinkingLabel
                )
                deviceDriver.showOverlayPill(thinkingLabel)
                deviceDriver.updateForegroundService(thinkingLabel)

                val stepResp = agentApiClient.stepAgent(
                    baseUrl = baseUrl,
                    sessionId = sessionId,
                    stepId = stepId,
                    currentPackage = compressed.currentPackage,
                    uiTree = compressed.nodes,
                    screenWidth = screenSnapshot.screenWidth,
                    screenHeight = screenSnapshot.screenHeight,
                    screenshotB64 = screenshotB64,
                    lastActionResult = lastActionResult,
                    approved = lastActionApproved,
                    username = username,
                    pin = pin,
                    timeoutSecs = agentTimeoutSecsProvider().coerceAtLeast(0)
                ).getOrElse { err ->
                    if (err is BlacklistedByServerException) {
                        _uiState.value = _uiState.value.copy(
                            isRunning = false,
                            errorMessage = RoTeViaConstants.BLOCKED_BLACKLIST,
                            statusMessage = "Blocked by App Blacklist"
                        )
                        return
                    }
                    throw err
                }

                lastActionApproved = null
                stepResp.visionAvailable?.let { visionAvailable = it }

                val thought = stepResp.thought.ifBlank { "Executing step $stepId..." }
                val stepMax = stepResp.maxSteps.takeIf { it > 0 } ?: maxSteps

                if (!stepResp.error.isNullOrBlank()) {
                    appendOrUpdateLog(
                        AgentStepLogEntry(
                            stepId = stepId,
                            thought = thought,
                            actionLabel = stepResp.action?.displayLabel() ?: "Error",
                            status = AgentStepStatus.FAILED,
                            detail = stepResp.error,
                            usedVisionFallback = screenshotB64 != null
                        )
                    )
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        errorMessage = stepResp.error,
                        statusMessage = "Failed at step $stepId"
                    )
                    break
                }

                if (stepResp.done) {
                    val summary = stepResp.finalMessage ?: thought
                    appendOrUpdateLog(
                        AgentStepLogEntry(
                            stepId = stepId,
                            thought = thought,
                            actionLabel = "Complete",
                            status = AgentStepStatus.COMPLETED,
                            detail = summary,
                            usedVisionFallback = screenshotB64 != null
                        )
                    )
                    _uiState.value = _uiState.value.copy(
                        isRunning = false,
                        currentStep = stepId,
                        maxSteps = stepMax,
                        currentThought = thought,
                        finalResult = summary,
                        statusMessage = "Completed in $stepId step${if (stepId == 1) "" else "s"}"
                    )
                    break
                }

                val action = stepResp.action
                if (action == null) {
                    delay(settleDelayMs)
                    lastActionResult = "no_action_received"
                    continue
                }

                val waitingPayload = stepResp.waitingApproval
                val actionLabel = waitingPayload?.command?.takeIf { it.isNotBlank() } ?: action.displayLabel()
                val isAutoAllowedAction = safetyMode == AgentSafetyMode.AUTO &&
                    !stepResp.isExplicitlyDangerous &&
                    (
                        action is AgentAction.RoTeViaNative ||
                            action is AgentAction.RoTeViaUi ||
                            action is AgentAction.RoTeViaRead ||
                            action is AgentAction.OpenApp ||
                            action is AgentAction.NativeIntent
                        )
                val shouldPromptApproval = (stepResp.requiresApproval || waitingPayload != null || stepResp.isExplicitlyDangerous) &&
                    !isAutoAllowedAction

                if (shouldPromptApproval) {
                    val reason = waitingPayload?.reason?.takeIf { it.isNotBlank() }
                        ?: stepResp.approvalReason
                        ?: if (stepResp.isExplicitlyDangerous) {
                            "Server flagged this command as dangerous/destructive."
                        } else {
                            "Confirm before executing this action."
                        }
                    val deferred = CompletableDeferred<Boolean>()
                    pendingApprovalDeferred = deferred

                    appendOrUpdateLog(
                        AgentStepLogEntry(
                            stepId = stepId,
                            thought = thought,
                            actionLabel = actionLabel,
                            status = AgentStepStatus.WAITING_APPROVAL,
                            detail = reason,
                            usedVisionFallback = screenshotB64 != null
                        )
                    )
                    _uiState.value = _uiState.value.copy(
                        currentStep = stepId,
                        maxSteps = stepMax,
                        currentThought = thought,
                        isWaitingApproval = true,
                        pendingApprovalActionLabel = actionLabel,
                        pendingApprovalReason = reason,
                        pendingWaitingApproval = waitingPayload,
                        statusMessage = "Step $stepId/$stepMax • Waiting for approval"
                    )
                    deviceDriver.showOverlayApproval(actionLabel = actionLabel, reason = reason)
                    deviceDriver.updateForegroundService("Step $stepId/$stepMax • Approval required")

                    val approved = try {
                        deferred.await()
                    } finally {
                        pendingApprovalDeferred = null
                    }

                    // Submit Phase 2A WaitingApproval handshake to POST /api/rotevia/approve
                    if (waitingPayload != null) {
                        val approveResp = roteviaApiClient.submitApproval(
                            baseUrl = baseUrl,
                            approvalId = waitingPayload.approvalId,
                            approved = approved && !stopRequested,
                            username = username,
                            pin = pin
                        )
                        if (approveResp is ApproveResult.CancelledByKillSwitch) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isWaitingApproval = false,
                                pendingApprovalActionLabel = null,
                                pendingApprovalReason = null,
                                pendingWaitingApproval = null,
                                statusMessage = RoTeViaConstants.CANCELLED_BY_KILL_SWITCH
                            )
                            break
                        }
                    }

                    if (!approved || stopRequested) {
                        appendOrUpdateLog(
                            AgentStepLogEntry(
                                stepId = stepId,
                                thought = thought,
                                actionLabel = actionLabel,
                                status = AgentStepStatus.DENIED,
                                detail = "Denied by user",
                                usedVisionFallback = screenshotB64 != null
                            )
                        )
                        _uiState.value = _uiState.value.copy(
                            isRunning = false,
                            isWaitingApproval = false,
                            pendingApprovalActionLabel = null,
                            pendingApprovalReason = null,
                            pendingWaitingApproval = null,
                            statusMessage = "Stopped: approval denied"
                        )
                        break
                    }

                    lastActionApproved = true
                    _uiState.value = _uiState.value.copy(
                        isWaitingApproval = false,
                        pendingApprovalActionLabel = null,
                        pendingApprovalReason = null,
                        pendingWaitingApproval = null
                    )
                } else if (isAutoAllowedAction && (stepResp.requiresApproval || waitingPayload != null)) {
                    // Respect Auto mode: silently acknowledge handshake and execute immediately without popup
                    if (waitingPayload != null) {
                        val approveResp = roteviaApiClient.submitApproval(
                            baseUrl = baseUrl,
                            approvalId = waitingPayload.approvalId,
                            approved = !stopRequested,
                            username = username,
                            pin = pin
                        )
                        if (approveResp is ApproveResult.CancelledByKillSwitch) {
                            _uiState.value = _uiState.value.copy(
                                isRunning = false,
                                isWaitingApproval = false,
                                pendingApprovalActionLabel = null,
                                pendingApprovalReason = null,
                                pendingWaitingApproval = null,
                                statusMessage = RoTeViaConstants.CANCELLED_BY_KILL_SWITCH
                            )
                            break
                        }
                    }
                    lastActionApproved = true
                }

                val pillText = "Step $stepId/$stepMax • ${thought.take(42)}"
                _uiState.value = _uiState.value.copy(
                    currentStep = stepId,
                    maxSteps = stepMax,
                    currentThought = thought,
                    statusMessage = pillText
                )
                deviceDriver.showOverlayPill(pillText)
                deviceDriver.updateForegroundService(pillText)

                appendOrUpdateLog(
                    AgentStepLogEntry(
                        stepId = stepId,
                        thought = thought,
                        actionLabel = actionLabel,
                        status = AgentStepStatus.RUNNING,
                        usedVisionFallback = screenshotB64 != null
                    )
                )

                val execOutcome = deviceDriver.executeAction(
                    action = action,
                    capturesById = compressed.capturesById,
                    screenWidth = screenSnapshot.screenWidth,
                    screenHeight = screenSnapshot.screenHeight
                )
                if (action is AgentAction.Unknown ||
                    (action is AgentAction.RoTeViaNative && action.action.isBlank()) ||
                    (!execOutcome.succeeded && execOutcome.detail.contains("Unsupported", ignoreCase = true))
                ) {
                    val debugMsg = "Unrecognized agent step $stepId action=${action.displayLabel()} detail=${execOutcome.detail} rawStepJson=${stepResp.rawStepJson.orEmpty()}"
                    runCatching { Log.d("RonovaAgent", debugMsg) }
                    runCatching {
                        RonovaLogManager.getInstance().log(
                            level = LogLevel.DEBUG,
                            category = LogCategory.DIAGNOSTIC,
                            eventName = "AgentStepUnrecognizedAction",
                            message = debugMsg,
                            component = "RonovaAgentManager"
                        )
                    }
                }
                lastActionResult = if (execOutcome.succeeded) {
                    "ok:${execOutcome.detail}"
                } else {
                    "error:${execOutcome.detail}"
                }

                appendOrUpdateLog(
                    AgentStepLogEntry(
                        stepId = stepId,
                        thought = thought,
                        actionLabel = actionLabel,
                        status = if (execOutcome.succeeded) AgentStepStatus.SUCCEEDED else AgentStepStatus.FAILED,
                        detail = execOutcome.detail,
                        usedVisionFallback = screenshotB64 != null
                    )
                )

                if (action.isUiMutating && !stopRequested && settleDelayMs > 0L) {
                    delay(settleDelayMs)
                }
            }

            if (stepId >= maxSteps && _uiState.value.isRunning && !stopRequested) {
                _uiState.value = _uiState.value.copy(
                    isRunning = false,
                    statusMessage = "Reached max steps ($maxSteps)"
                )
            }
        } catch (_: CancellationException) {
            // Cancelled via Kill Switch or task replacement
        } catch (e: Exception) {
            if (!stopRequested) {
                _uiState.value = _uiState.value.copy(
                    isRunning = false,
                    isWaitingApproval = false,
                    errorMessage = e.localizedMessage ?: "Agent execution interrupted.",
                    statusMessage = "Agent error"
                )
            }
        } finally {
            deviceDriver.hideOverlay()
            deviceDriver.stopForegroundService()
        }
    }

    private fun appendOrUpdateLog(entry: AgentStepLogEntry) {
        val currentLogs = _uiState.value.logs
        val idx = currentLogs.indexOfFirst { it.stepId == entry.stepId }
        val updated = if (idx >= 0) {
            currentLogs.toMutableList().apply { set(idx, entry) }
        } else {
            currentLogs + entry
        }
        _uiState.value = _uiState.value.copy(logs = updated)
    }

    companion object {
        const val DEFAULT_SETTLE_DELAY_MS = 1_000L
        const val DEFAULT_MINIMIZE_LEAD_DELAY_MS = 450L

        @Volatile
        private var sharedInstance: RonovaAgentManager? = null

        fun getInstance(
            context: Context,
            ronovaServerStore: RonovaServerStore
        ): RonovaAgentManager {
            return sharedInstance ?: synchronized(this) {
                sharedInstance ?: run {
                    val appCtx = context.applicationContext
                    val roteviaStore = RoTeViaLocalStore.getInstance(appCtx)
                    RonovaAgentManager(
                        ronovaServerStore = ronovaServerStore,
                        agentApiClient = AgentApiClient(),
                        deviceDriver = AndroidAgentDeviceDriver(appCtx),
                        agentTimeoutSecsProvider = { roteviaStore.settings.value.rotevia.agentTimeoutSecs }
                    )
                }.also { sharedInstance = it }
            }
        }

        fun getInstanceOrNull(): RonovaAgentManager? = sharedInstance
    }
}
