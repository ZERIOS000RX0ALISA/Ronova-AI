package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.example.domain.agent.AgentAction
import com.example.domain.agent.AgentPermissionsHelper
import com.example.domain.agent.CompressedNodeCapture
import com.example.domain.agent.CompressedUiResult
import com.example.domain.agent.RawUiNode
import com.example.domain.agent.UiTreeCompressor
import com.example.domain.rotevia.RoTeViaConstants
import com.example.domain.rotevia.RoTeViaLocalStore
import com.example.domain.rotevia.RoTeViaReadMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.math.roundToInt

data class ActionExecutionOutcome(
    val succeeded: Boolean,
    val detail: String
)

data class CalibratedNodeHit(
    val packageName: String,
    val resourceId: String,
    val bounds: Rect
)

/**
 * Layer 2 (rotevia_read) + RoTeVia UI (rotevia_ui) Accessibility Service.
 * Caches compressed UI nodes by ID on each scan and supports click, type, swipe, and global ops
 * with hard on-device App Blacklist and anti-self-tap enforcement.
 */
class RonovaAgentAccessibilityService : AccessibilityService() {

    private val cachedNodesById = ConcurrentHashMap<Int, CompressedNodeCapture>()

    override fun onServiceConnected() {
        super.onServiceConnected()
        activeInstance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // On-demand inspection and action execution
    }

    override fun onInterrupt() {
        // No continuous feedback streams
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (activeInstance === this) {
            activeInstance = null
        }
        cachedNodesById.clear()
        _isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        cachedNodesById.clear()
        _isConnected.value = false
        super.onDestroy()
    }

    fun getScreenMetrics(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            if (bounds.width() > 0 && bounds.height() > 0) {
                return bounds.width() to bounds.height()
            }
        }
        val dm = getSystemService(DisplayManager::class.java)
        val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
        if (display != null) {
            val pt = Point()
            @Suppress("DEPRECATION")
            display.getRealSize(pt)
            if (pt.x > 0 && pt.y > 0) {
                return pt.x to pt.y
            }
        }
        val res = resources.displayMetrics
        return res.widthPixels.coerceAtLeast(1080) to res.heightPixels.coerceAtLeast(1920)
    }

    fun getForegroundPackageName(): String {
        val ownPkg = packageName
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = activeRoot?.packageName?.toString()?.trim().orEmpty()
        if (activePkg.isNotEmpty() && activePkg != ownPkg) return activePkg
        val windowList = runCatching { windows }.getOrNull().orEmpty()
        val topWindow = windowList
            .filter { win ->
                val pkg = runCatching { win.root?.packageName?.toString()?.trim().orEmpty() }.getOrDefault("")
                pkg.isNotEmpty() &&
                    pkg != ownPkg &&
                    win.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
            }
            .maxByOrNull { it.layer }
        return runCatching { topWindow?.root?.packageName?.toString()?.trim().orEmpty() }.getOrDefault("")
    }

    fun isSoftKeyboardVisible(): Boolean {
        val windowList = runCatching { windows }.getOrNull().orEmpty()
        return windowList.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    }

    fun captureCompressedScreen(
        readMode: RoTeViaReadMode = RoTeViaReadMode.BOTH,
        blacklistOverride: Set<String>? = null
    ): Pair<CompressedUiResult, Pair<Int, Int>> {
        val ownPkg = packageName
        val (screenW, screenH) = getScreenMetrics()
        val blacklist = blacklistOverride ?: RoTeViaLocalStore.getInstance(applicationContext).appBlacklist
        val foregroundPkg = getForegroundPackageName()

        // Hard on-device blacklist check BEFORE extracting any node content
        if (foregroundPkg.isNotEmpty() && blacklist.any { it.equals(foregroundPkg, ignoreCase = true) }) {
            cachedNodesById.clear()
            return CompressedUiResult(
                currentPackage = foregroundPkg,
                nodes = emptyList(),
                capturesById = emptyMap(),
                actionableCount = 0,
                isBlankScreen = false,
                blockedByBlacklist = true
            ) to (screenW to screenH)
        }

        if (readMode == RoTeViaReadMode.OCR) {
            cachedNodesById.clear()
            return CompressedUiResult(
                currentPackage = foregroundPkg,
                nodes = emptyList(),
                capturesById = emptyMap(),
                actionableCount = 0,
                isBlankScreen = false
            ) to (screenW to screenH)
        }

        val rootsToInspect = collectNonSelfRoots(ownPkg)
        val rawNodes = rootsToInspect.mapNotNull { root ->
            convertToRawUiNode(root, ownPkg, blacklist, depth = 0)
        }
        val fallbackPkg = rootsToInspect.firstOrNull()?.packageName?.toString()?.trim().orEmpty()
            .ifBlank { foregroundPkg }
        val compressed = UiTreeCompressor.compress(
            roots = rawNodes,
            ownPackageName = ownPkg,
            screenWidth = screenW,
            screenHeight = screenH,
            fallbackPackageName = fallbackPkg,
            blacklistPackages = blacklist
        )
        cachedNodesById.clear()
        if (!compressed.blockedByBlacklist) {
            cachedNodesById.putAll(compressed.capturesById)
        }
        return compressed to (screenW to screenH)
    }

    /**
     * Used exclusively by the One-Time Send-Button Calibration tool to inspect the
     * resource_id and bounds under the user's crosshair position (read-only).
     */
    fun findNodeByNormalizedPoint(relX: Float, relY: Float): CalibratedNodeHit? {
        val (screenW, screenH) = getScreenMetrics()
        val targetX = (relX.coerceIn(0f, 1f) * screenW).roundToInt()
        val targetY = (relY.coerceIn(0f, 1f) * screenH).roundToInt()
        val ownPkg = packageName
        val blacklist = RoTeViaLocalStore.getInstance(applicationContext).appBlacklist
        val roots = collectNonSelfRoots(ownPkg)

        var bestHit: CalibratedNodeHit? = null
        var bestArea = Long.MAX_VALUE

        fun visit(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > MAX_TREE_DEPTH) return
            val pkg = node.packageName?.toString()?.trim().orEmpty()
            if (pkg == ownPkg || blacklist.any { it.equals(pkg, ignoreCase = true) }) return
            if (!runCatching { node.isVisibleToUser }.getOrDefault(true)) return

            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.contains(targetX, targetY) && bounds.width() > 0 && bounds.height() > 0) {
                val resId = node.viewIdResourceName?.toString()?.trim().orEmpty()
                val area = bounds.width().toLong() * bounds.height().toLong()
                if (resId.isNotEmpty() && area <= bestArea) {
                    bestArea = area
                    bestHit = CalibratedNodeHit(packageName = pkg, resourceId = resId, bounds = bounds)
                } else if (bestHit == null) {
                    bestHit = CalibratedNodeHit(packageName = pkg, resourceId = resId, bounds = bounds)
                }
            }
            val count = node.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
            for (i in 0 until count) {
                visit(runCatching { node.getChild(i) }.getOrNull(), depth + 1)
            }
        }

        roots.forEach { visit(it, 0) }
        return bestHit
    }

    /**
     * Resolves live pixel bounds for a calibrated `resource_id` (read-only).
     */
    fun findNodeBoundsByResourceId(targetPackage: String, resourceId: String): Rect? {
        if (resourceId.isBlank()) return null
        val blacklist = RoTeViaLocalStore.getInstance(applicationContext).appBlacklist
        if (blacklist.any { it.equals(targetPackage, ignoreCase = true) }) return null
        val roots = collectNonSelfRoots(packageName)
        for (root in roots) {
            val pkg = root.packageName?.toString()?.trim().orEmpty()
            if (targetPackage.isNotBlank() && pkg.isNotEmpty() && !pkg.equals(targetPackage, ignoreCase = true)) {
                continue
            }
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(resourceId) }.getOrNull().orEmpty()
            for (node in matches) {
                if (runCatching { node.isVisibleToUser }.getOrDefault(false)) {
                    val rect = Rect()
                    node.getBoundsInScreen(rect)
                    if (rect.width() > 0 && rect.height() > 0) return rect
                }
            }
        }
        return null
    }

    private fun collectNonSelfRoots(ownPkg: String): List<AccessibilityNodeInfo> {
        val rootsToInspect = mutableListOf<AccessibilityNodeInfo>()
        val activeRoot = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = activeRoot?.packageName?.toString()?.trim().orEmpty()
        if (activeRoot != null && activePkg != ownPkg) {
            rootsToInspect.add(activeRoot)
        } else {
            val windowList = runCatching { windows }.getOrNull().orEmpty()
            val candidateWindow = windowList
                .filter { win ->
                    val root = runCatching { win.root }.getOrNull()
                    val pkg = root?.packageName?.toString()?.trim().orEmpty()
                    pkg.isNotEmpty() &&
                        pkg != ownPkg &&
                        win.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                }
                .maxByOrNull { it.layer }
            candidateWindow?.root?.let { rootsToInspect.add(it) }
        }
        return rootsToInspect
    }

    private fun convertToRawUiNode(
        node: AccessibilityNodeInfo?,
        ownPkg: String,
        blacklist: Set<String>,
        depth: Int
    ): RawUiNode? {
        if (node == null || depth > MAX_TREE_DEPTH) return null
        val pkg = node.packageName?.toString()?.trim().orEmpty()
        if (pkg == ownPkg) return null
        if (pkg.isNotEmpty() && blacklist.any { it.equals(pkg, ignoreCase = true) }) {
            return null
        }
        val visible = runCatching { node.isVisibleToUser }.getOrDefault(true)
        if (!visible) return null

        val bounds = Rect()
        node.getBoundsInScreen(bounds)

        val children = mutableListOf<RawUiNode>()
        val childCount = node.childCount.coerceAtMost(MAX_CHILDREN_PER_NODE)
        for (i in 0 until childCount) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            convertToRawUiNode(child, ownPkg, blacklist, depth + 1)?.let { children.add(it) }
        }

        return RawUiNode(
            packageName = pkg,
            className = node.className?.toString().orEmpty(),
            text = node.text?.toString().orEmpty(),
            contentDescription = node.contentDescription?.toString().orEmpty(),
            viewIdResourceName = node.viewIdResourceName?.toString().orEmpty(),
            clickable = node.isClickable,
            editable = node.isEditable,
            checkable = node.isCheckable,
            scrollable = node.isScrollable,
            visibleToUser = visible,
            bounds = bounds,
            nativeRef = node,
            children = children
        )
    }

    suspend fun captureScreenshotBitmap(blacklistOverride: Set<String>? = null): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val blacklist = blacklistOverride ?: RoTeViaLocalStore.getInstance(applicationContext).appBlacklist
        val fgPkg = getForegroundPackageName()
        if (fgPkg.isNotEmpty() && blacklist.any { it.equals(fgPkg, ignoreCase = true) }) {
            return null
        }
        return suspendCancellableCoroutine { cont ->
            runCatching {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            val bmp = runCatching {
                                val hwBuffer = screenshot.hardwareBuffer
                                val colorSpace = screenshot.colorSpace
                                val hwBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                                hwBuffer.close()
                                if (hwBitmap == null) return@runCatching null
                                val soft = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                hwBitmap.recycle()
                                soft
                            }.getOrNull()
                            if (cont.isActive) cont.resume(bmp)
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            }.onFailure {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    suspend fun captureScreenshotBase64(
        maxHeightPx: Int = 640,
        jpegQuality: Int = 70
    ): String? {
        val softBitmap = captureScreenshotBitmap() ?: return null
        return runCatching {
            val finalBitmap = if (softBitmap.height > maxHeightPx && softBitmap.height > 0) {
                val scale = maxHeightPx.toFloat() / softBitmap.height.toFloat()
                val targetW = (softBitmap.width * scale).roundToInt().coerceAtLeast(1)
                val scaled = Bitmap.createScaledBitmap(softBitmap, targetW, maxHeightPx, true)
                if (scaled !== softBitmap) softBitmap.recycle()
                scaled
            } else {
                softBitmap
            }
            val out = ByteArrayOutputStream()
            finalBitmap.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(30, 95), out)
            finalBitmap.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        }.getOrNull()
    }

    suspend fun executeRoTeViaUi(
        action: AgentAction.RoTeViaUi,
        fallbackCapturesById: Map<Int, CompressedNodeCapture> = emptyMap()
    ): ActionExecutionOutcome {
        val localStore = RoTeViaLocalStore.getInstance(applicationContext)
        val fgPkg = getForegroundPackageName()
        if (fgPkg.isNotEmpty() && localStore.isPackageBlacklisted(fgPkg)) {
            return ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
        }

        val op = action.op.trim().lowercase()
        return when (op) {
            "click" -> executeUiClick(action.id, fallbackCapturesById, localStore)
            "type" -> executeUiType(action.id, action.text.orEmpty(), fallbackCapturesById, localStore)
            "swipe" -> executeUiSwipe(action.direction.orEmpty())
            "global" -> executeUiGlobal(action.action.orEmpty())
            else -> ActionExecutionOutcome(
                false,
                uiErrorJson(op.ifBlank { "unknown" }, "Unsupported rotevia_ui op: $op")
            )
        }
    }

    private suspend fun executeUiClick(
        targetId: Int?,
        fallbackCapturesById: Map<Int, CompressedNodeCapture>,
        localStore: RoTeViaLocalStore
    ): ActionExecutionOutcome {
        if (targetId == null) {
            return ActionExecutionOutcome(false, uiErrorJson("click", "Missing node id"))
        }
        val capture = cachedNodesById[targetId] ?: fallbackCapturesById[targetId]
            ?: return ActionExecutionOutcome(false, uiErrorJson("click", "Node #$targetId not found in UI cache"))

        val node = capture.nativeRef as? AccessibilityNodeInfo
        val nodePkg = node?.packageName?.toString()?.trim().orEmpty()
        if (nodePkg == packageName) {
            return ActionExecutionOutcome(false, uiErrorJson("click", "Refused self-tap on own package"))
        }
        if (nodePkg.isNotEmpty() && localStore.isPackageBlacklisted(nodePkg)) {
            return ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
        }

        // 1) Try AccessibilityNodeInfo.ACTION_CLICK on target or nearest clickable ancestor
        if (node != null && tryClickNodeOrAncestor(node, localStore)) {
            val okJson = JSONObject().apply {
                put("status", "ok")
                put("op", "click")
                put("id", targetId)
            }.toString()
            return ActionExecutionOutcome(true, okJson)
        }

        // 2) Fallback to dispatchGesture tap at cached Rect center
        val rect = capture.pixelBounds
        if (rect.width() <= 0 || rect.height() <= 0) {
            return ActionExecutionOutcome(false, uiErrorJson("click", "Node #$targetId has invalid bounds"))
        }
        val cx = rect.centerX().toFloat().coerceAtLeast(1f)
        val cy = rect.centerY().toFloat().coerceAtLeast(1f)
        val tapPath = Path().apply { moveTo(cx, cy) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(tapPath, 0L, 60L))
            .build()
        val dispatched = dispatchGestureSuspend(gesture)
        return if (dispatched) {
            val okJson = JSONObject().apply {
                put("status", "ok")
                put("op", "click")
                put("id", targetId)
            }.toString()
            ActionExecutionOutcome(true, okJson)
        } else {
            ActionExecutionOutcome(false, uiErrorJson("click", "Click gesture failed on node #$targetId"))
        }
    }

    private fun tryClickNodeOrAncestor(
        startNode: AccessibilityNodeInfo,
        localStore: RoTeViaLocalStore
    ): Boolean {
        var current: AccessibilityNodeInfo? = startNode
        var hops = 0
        while (current != null && hops <= 8) {
            runCatching { current.refresh() }
            val pkg = current.packageName?.toString()?.trim().orEmpty()
            if (pkg == packageName || (pkg.isNotEmpty() && localStore.isPackageBlacklisted(pkg))) {
                return false
            }
            if (current.isClickable || hops == 0) {
                val clicked = runCatching { current.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                    .getOrDefault(false)
                if (clicked) return true
            }
            current = runCatching { current.parent }.getOrNull()
            hops++
        }
        return false
    }

    private fun executeUiType(
        targetId: Int?,
        text: String,
        fallbackCapturesById: Map<Int, CompressedNodeCapture>,
        localStore: RoTeViaLocalStore
    ): ActionExecutionOutcome {
        if (targetId == null) {
            return ActionExecutionOutcome(false, uiErrorJson("type", "Missing node id"))
        }
        val capture = cachedNodesById[targetId] ?: fallbackCapturesById[targetId]
            ?: return ActionExecutionOutcome(false, uiErrorJson("type", "Node #$targetId not found in UI cache"))

        val rawNode = capture.nativeRef as? AccessibilityNodeInfo
            ?: return ActionExecutionOutcome(false, uiErrorJson("type", "Node #$targetId reference is unavailable"))
        val pkg = rawNode.packageName?.toString()?.trim().orEmpty()
        if (pkg == packageName) {
            return ActionExecutionOutcome(false, uiErrorJson("type", "Refused self-input on own package"))
        }
        if (pkg.isNotEmpty() && localStore.isPackageBlacklisted(pkg)) {
            return ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
        }

        val editableNode = findEditableTarget(rawNode) ?: rawNode
        runCatching { editableNode.refresh() }
        runCatching { editableNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        runCatching { editableNode.performAction(AccessibilityNodeInfo.ACTION_CLICK) }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = runCatching {
            editableNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)

        return if (setOk) {
            val okJson = JSONObject().apply {
                put("status", "ok")
                put("op", "type")
                put("id", targetId)
            }.toString()
            ActionExecutionOutcome(true, okJson)
        } else {
            ActionExecutionOutcome(false, uiErrorJson("type", "ACTION_SET_TEXT failed on node #$targetId"))
        }
    }

    private fun findEditableTarget(node: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        runCatching { node.refresh() }
        if (node.isEditable) return node
        if (depth >= 2) return null
        val count = node.childCount.coerceAtMost(12)
        for (i in 0 until count) {
            val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
            findEditableTarget(child, depth + 1)?.let { return it }
        }
        return null
    }

    private suspend fun executeUiSwipe(directionRaw: String): ActionExecutionOutcome {
        val dir = directionRaw.trim().lowercase().ifBlank { "up" }
        val (w, h) = getScreenMetrics()
        val coords = computeSwipeCoordinates(dir, w, h)
            ?: return ActionExecutionOutcome(false, uiErrorJson("swipe", "Unsupported swipe direction: $dir"))
        val (start, end) = coords
        val swipePath = Path().apply {
            moveTo(start.first, start.second)
            lineTo(end.first, end.second)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(swipePath, 0L, 300L))
            .build()
        val dispatched = dispatchGestureSuspend(gesture)
        return if (dispatched) {
            val okJson = JSONObject().apply {
                put("status", "ok")
                put("op", "swipe")
                put("direction", dir)
            }.toString()
            ActionExecutionOutcome(true, okJson)
        } else {
            ActionExecutionOutcome(false, uiErrorJson("swipe", "Swipe gesture failed for direction '$dir'"))
        }
    }

    private fun executeUiGlobal(actionRaw: String): ActionExecutionOutcome {
        val cleanAction = actionRaw.trim().lowercase()
        val globalId = resolveGlobalActionId(cleanAction)
            ?: return ActionExecutionOutcome(false, uiErrorJson("global", "Unsupported global action: $cleanAction"))
        val ok = runCatching { performGlobalAction(globalId) }.getOrDefault(false)
        return if (ok) {
            val okJson = JSONObject().apply {
                put("status", "ok")
                put("op", "global")
                put("action", cleanAction)
            }.toString()
            ActionExecutionOutcome(true, okJson)
        } else {
            ActionExecutionOutcome(false, uiErrorJson("global", "performGlobalAction('$cleanAction') failed"))
        }
    }

    private suspend fun dispatchGestureSuspend(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val accepted = runCatching {
                dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
            }.getOrDefault(false)
            if (!accepted && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    private fun uiErrorJson(op: String, message: String): String {
        return JSONObject().apply {
            put("status", "error")
            put("op", op)
            put("error", message)
        }.toString()
    }

    /**
     * Executes safe read-only / Android Intent actions and RoTeVia UI commands.
     */
    suspend fun executeReadOnlySafeAction(action: AgentAction): ActionExecutionOutcome {
        return when (action) {
            is AgentAction.OpenApp -> executeOpenApp(action)
            is AgentAction.NativeIntent -> executeNativeIntent(action)
            is AgentAction.RoTeViaUi -> executeRoTeViaUi(action)
            is AgentAction.Wait -> {
                delay(action.ms.coerceIn(100L, 10_000L))
                ActionExecutionOutcome(true, "Waited ${action.ms}ms")
            }
            is AgentAction.Done -> ActionExecutionOutcome(true, action.summary ?: "Task completed")
            is AgentAction.TapNode,
            is AgentAction.TapXy,
            is AgentAction.TypeText,
            is AgentAction.Scroll -> ActionExecutionOutcome(
                false,
                "Blocked: legacy tap/swipe/type actions disabled; use rotevia_ui."
            )
            is AgentAction.Nav -> ActionExecutionOutcome(
                false,
                "Blocked: legacy nav actions disabled; use rotevia_ui global."
            )
            is AgentAction.RoTeViaNative,
            is AgentAction.RoTeViaRead,
            is AgentAction.RoTeViaShell -> ActionExecutionOutcome(
                false,
                "Dispatch ${action.displayLabel()} via RonovaAgentManager RoTeVia layer."
            )
            is AgentAction.Unknown -> ActionExecutionOutcome(false, "Unsupported action: ${action.rawType}")
        }
    }

    private fun executeOpenApp(action: AgentAction.OpenApp): ActionExecutionOutcome {
        val rawPkg = action.packageName.trim()
        val localStore = RoTeViaLocalStore.getInstance(applicationContext)
        if (rawPkg.isNotEmpty() && localStore.isPackageBlacklisted(rawPkg)) {
            return ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
        }
        val pm = packageManager
        val directIntent = if (rawPkg.isNotEmpty()) pm.getLaunchIntentForPackage(rawPkg) else null
        val resolvedIntent = directIntent ?: run {
            val installed = AgentPermissionsHelper.collectInstalledLauncherApps(this)
            val query = rawPkg.ifBlank { action.appName.orEmpty() }.trim()
            val matched = installed.firstOrNull {
                it.packageName.equals(query, ignoreCase = true) ||
                    it.name.equals(query, ignoreCase = true) ||
                    (query.length >= 3 && it.name.contains(query, ignoreCase = true))
            }
            if (matched != null && localStore.isPackageBlacklisted(matched.packageName)) {
                return ActionExecutionOutcome(false, RoTeViaConstants.BLOCKED_BLACKLIST)
            }
            matched?.let { pm.getLaunchIntentForPackage(it.packageName) }
        }
        if (resolvedIntent == null) {
            return ActionExecutionOutcome(false, "App not found: ${rawPkg.ifBlank { action.appName.orEmpty() }}")
        }
        resolvedIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching {
            startActivity(resolvedIntent)
            ActionExecutionOutcome(true, "Launched ${rawPkg.ifBlank { action.appName.orEmpty() }}")
        }.getOrElse { err ->
            ActionExecutionOutcome(false, err.localizedMessage ?: "Unable to launch app")
        }
    }

    private fun executeNativeIntent(action: AgentAction.NativeIntent): ActionExecutionOutcome {
        return when (action.kind.lowercase()) {
            "url", "browser", "web" -> {
                val rawUrl = action.url?.trim().orEmpty()
                if (rawUrl.isEmpty()) return ActionExecutionOutcome(false, "Missing URL for intent")
                val normalized = if (rawUrl.contains("://")) rawUrl else "https://$rawUrl"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    startActivity(intent)
                    ActionExecutionOutcome(true, "Opened URL")
                }.getOrElse { err ->
                    ActionExecutionOutcome(false, err.localizedMessage ?: "Unable to open URL")
                }
            }
            "alarm" -> {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    action.hour?.let { putExtra(AlarmClock.EXTRA_HOUR, it.coerceIn(0, 23)) }
                    action.minute?.let { putExtra(AlarmClock.EXTRA_MINUTES, it.coerceIn(0, 59)) }
                    action.label?.takeIf { it.isNotBlank() }?.let { putExtra(AlarmClock.EXTRA_MESSAGE, it) }
                    putExtra(AlarmClock.EXTRA_SKIP_UI, false)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    startActivity(intent)
                    ActionExecutionOutcome(true, "Opened alarm setup")
                }.getOrElse { err ->
                    ActionExecutionOutcome(false, err.localizedMessage ?: "Unable to open alarm")
                }
            }
            "dial", "phone", "call" -> {
                val phone = action.phone?.trim().orEmpty()
                val uri = if (phone.isNotEmpty()) Uri.parse("tel:$phone") else Uri.parse("tel:")
                val intent = Intent(Intent.ACTION_DIAL, uri).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching {
                    startActivity(intent)
                    ActionExecutionOutcome(true, "Opened dialer")
                }.getOrElse { err ->
                    ActionExecutionOutcome(false, err.localizedMessage ?: "Unable to open dialer")
                }
            }
            else -> {
                val settingsAction = when (action.settingsTarget?.trim()?.lowercase().orEmpty()) {
                    "wifi", "wi-fi" -> Settings.ACTION_WIFI_SETTINGS
                    "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
                    "display", "brightness" -> Settings.ACTION_DISPLAY_SETTINGS
                    "sound", "volume" -> Settings.ACTION_SOUND_SETTINGS
                    "battery" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
                    "apps", "applications" -> Settings.ACTION_APPLICATION_SETTINGS
                    "accessibility" -> Settings.ACTION_ACCESSIBILITY_SETTINGS
                    "location" -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
                    "network", "wireless" -> Settings.ACTION_WIRELESS_SETTINGS
                    "notifications" -> Settings.ACTION_APP_NOTIFICATION_SETTINGS
                    else -> Settings.ACTION_SETTINGS
                }
                runCatching {
                    startActivity(Intent(settingsAction).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    ActionExecutionOutcome(true, "Opened settings")
                }.getOrElse { err ->
                    ActionExecutionOutcome(false, err.localizedMessage ?: "Unable to open settings")
                }
            }
        }
    }

    companion object {
        private const val MAX_TREE_DEPTH = 40
        private const val MAX_CHILDREN_PER_NODE = 60

        @Volatile
        private var activeInstance: RonovaAgentAccessibilityService? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isServiceConnected(): Boolean = activeInstance != null

        fun getInstanceOrNull(): RonovaAgentAccessibilityService? = activeInstance

        fun computeSwipeCoordinates(
            direction: String,
            screenWidth: Int,
            screenHeight: Int
        ): Pair<Pair<Float, Float>, Pair<Float, Float>>? {
            val w = screenWidth.coerceAtLeast(100).toFloat()
            val h = screenHeight.coerceAtLeast(100).toFloat()
            return when (direction.trim().lowercase()) {
                "up" -> (w * 0.50f to h * 0.78f) to (w * 0.50f to h * 0.22f)
                "down" -> (w * 0.50f to h * 0.22f) to (w * 0.50f to h * 0.78f)
                "left" -> (w * 0.80f to h * 0.50f) to (w * 0.20f to h * 0.50f)
                "right" -> (w * 0.20f to h * 0.50f) to (w * 0.80f to h * 0.50f)
                else -> null
            }
        }

        fun resolveGlobalActionId(action: String): Int? {
            return when (action.trim().lowercase()) {
                "back" -> GLOBAL_ACTION_BACK
                "home" -> GLOBAL_ACTION_HOME
                "recents" -> GLOBAL_ACTION_RECENTS
                else -> null
            }
        }
    }
}
