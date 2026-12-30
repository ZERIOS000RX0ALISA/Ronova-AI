package com.example.domain.agent

import android.graphics.Rect
import kotlin.math.roundToInt

data class RawUiNode(
    val packageName: String,
    val className: String,
    val text: String,
    val contentDescription: String,
    val viewIdResourceName: String = "",
    val clickable: Boolean,
    val editable: Boolean,
    val checkable: Boolean = false,
    val scrollable: Boolean = false,
    val visibleToUser: Boolean,
    val bounds: Rect,
    val nativeRef: Any? = null,
    val children: List<RawUiNode> = emptyList()
)

data class CompressedNodeCapture(
    val compressed: CompressedUiNode,
    val pixelBounds: Rect,
    val nativeRef: Any?
)

data class CompressedUiResult(
    val currentPackage: String,
    val nodes: List<CompressedUiNode>,
    val capturesById: Map<Int, CompressedNodeCapture>,
    val actionableCount: Int,
    val isBlankScreen: Boolean,
    val blockedByBlacklist: Boolean = false
)

object UiTreeCompressor {
    const val MAX_NODES = 50
    const val MIN_ACTIONABLE_FOR_NO_VISION = 3

    fun compress(
        roots: List<RawUiNode>,
        ownPackageName: String,
        screenWidth: Int,
        screenHeight: Int,
        fallbackPackageName: String = "",
        blacklistPackages: Set<String> = emptySet()
    ): CompressedUiResult {
        val safeW = screenWidth.coerceAtLeast(1)
        val safeH = screenHeight.coerceAtLeast(1)
        val normalizedBlacklist = blacklistPackages.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()

        if (fallbackPackageName.trim().lowercase() in normalizedBlacklist) {
            return CompressedUiResult(
                currentPackage = fallbackPackageName.trim(),
                nodes = emptyList(),
                capturesById = emptyMap(),
                actionableCount = 0,
                isBlankScreen = false,
                blockedByBlacklist = true
            )
        }

        val candidates = mutableListOf<CandidateNode>()
        var detectedPackage = ""
        var sawAnyNonSelfVisibleNode = false
        var hitBlacklistPackage: String? = null

        fun traverse(node: RawUiNode) {
            if (hitBlacklistPackage != null) return
            val pkg = node.packageName.trim()
            if (pkg.isNotEmpty() && pkg == ownPackageName) {
                // Anti-self-tap filter: strictly ignore Ronova AI's own Floating Pill & UI subtree
                return
            }
            if (pkg.isNotEmpty() && pkg.lowercase() in normalizedBlacklist) {
                hitBlacklistPackage = pkg
                return
            }
            if (!node.visibleToUser) {
                return
            }
            if (detectedPackage.isEmpty() && pkg.isNotEmpty()) {
                detectedPackage = pkg
            }
            sawAnyNonSelfVisibleNode = true

            val rect = Rect(
                node.bounds.left.coerceIn(0, safeW),
                node.bounds.top.coerceIn(0, safeH),
                node.bounds.right.coerceIn(0, safeW),
                node.bounds.bottom.coerceIn(0, safeH)
            )
            val hasValidBounds = rect.width() > 0 && rect.height() > 0
            val cleanText = node.text.trim().replace(Regex("\\s+"), " ").take(120)
            val cleanDesc = node.contentDescription.trim().replace(Regex("\\s+"), " ").take(120)
            val hasLabel = cleanText.isNotEmpty() || cleanDesc.isNotEmpty()
            val isInteractive = node.clickable || node.editable || node.checkable

            if (hasValidBounds && (isInteractive || hasLabel)) {
                val role = mapClassNameToRole(node.className, node.clickable, node.editable, node.scrollable, node.checkable)
                val priorityScore = computePriority(
                    clickable = node.clickable,
                    editable = node.editable,
                    checkable = node.checkable,
                    hasText = cleanText.isNotEmpty(),
                    hasDesc = cleanDesc.isNotEmpty(),
                    area = rect.width().toLong() * rect.height().toLong(),
                    screenArea = safeW.toLong() * safeH.toLong()
                )
                candidates.add(
                    CandidateNode(
                        role = role,
                        text = cleanText,
                        desc = cleanDesc,
                        clickable = node.clickable || node.checkable,
                        editable = node.editable,
                        pixelBounds = rect,
                        nativeRef = node.nativeRef,
                        resourceId = node.viewIdResourceName.trim(),
                        priority = priorityScore
                    )
                )
            }

            for (child in node.children) {
                traverse(child)
            }
        }

        roots.forEach { traverse(it) }

        hitBlacklistPackage?.let { blockedPkg ->
            return CompressedUiResult(
                currentPackage = blockedPkg,
                nodes = emptyList(),
                capturesById = emptyMap(),
                actionableCount = 0,
                isBlankScreen = false,
                blockedByBlacklist = true
            )
        }

        val resolvedPackage = detectedPackage.ifBlank {
            fallbackPackageName.takeIf { it != ownPackageName }.orEmpty()
        }

        // Deduplicate nodes with identical bounds, role, text, and desc
        val deduped = candidates.distinctBy { c ->
            "${c.pixelBounds.left},${c.pixelBounds.top},${c.pixelBounds.right},${c.pixelBounds.bottom}|${c.role}|${c.text}|${c.desc}|${c.clickable}|${c.editable}"
        }

        // Select top 50 most relevant visible nodes, then order cleanly top-to-bottom, left-to-right
        val topSelected = deduped
            .sortedByDescending { it.priority }
            .take(MAX_NODES)
            .sortedWith(compareBy<CandidateNode>({ it.pixelBounds.top }, { it.pixelBounds.left }))

        val nodes = ArrayList<CompressedUiNode>(topSelected.size)
        val captures = LinkedHashMap<Int, CompressedNodeCapture>(topSelected.size)
        var actionableCount = 0

        topSelected.forEachIndexed { idx, candidate ->
            val seqId = idx + 1
            if (candidate.clickable || candidate.editable) {
                actionableCount++
            }
            val normalizedBounds = listOf(
                ((candidate.pixelBounds.left * 1000f) / safeW).roundToInt().coerceIn(0, 1000),
                ((candidate.pixelBounds.top * 1000f) / safeH).roundToInt().coerceIn(0, 1000),
                ((candidate.pixelBounds.right * 1000f) / safeW).roundToInt().coerceIn(0, 1000),
                ((candidate.pixelBounds.bottom * 1000f) / safeH).roundToInt().coerceIn(0, 1000)
            )
            val compressed = CompressedUiNode(
                id = seqId,
                role = candidate.role,
                text = candidate.text,
                desc = candidate.desc,
                clickable = candidate.clickable,
                editable = candidate.editable,
                bounds = normalizedBounds,
                resourceId = candidate.resourceId
            )
            nodes.add(compressed)
            captures[seqId] = CompressedNodeCapture(
                compressed = compressed,
                pixelBounds = candidate.pixelBounds,
                nativeRef = candidate.nativeRef
            )
        }

        val isBlankScreen = !sawAnyNonSelfVisibleNode && resolvedPackage.isEmpty()
        return CompressedUiResult(
            currentPackage = resolvedPackage,
            nodes = nodes,
            capturesById = captures,
            actionableCount = actionableCount,
            isBlankScreen = isBlankScreen
        )
    }

    fun shouldTriggerVisionFallback(
        result: CompressedUiResult,
        visionAvailable: Boolean
    ): Boolean {
        return visionAvailable && !result.isBlankScreen && result.actionableCount < MIN_ACTIONABLE_FOR_NO_VISION
    }

    internal fun mapClassNameToRole(
        className: String,
        clickable: Boolean,
        editable: Boolean,
        scrollable: Boolean,
        checkable: Boolean
    ): String {
        val simple = className.substringAfterLast('.').lowercase()
        return when {
            editable || simple.contains("edittext") || simple.contains("textfield") -> "input"
            simple.contains("switch") -> "switch"
            simple.contains("checkbox") -> "checkbox"
            simple.contains("radiobutton") -> "radio"
            simple.contains("imagebutton") -> "button"
            simple.contains("button") -> "button"
            simple.contains("imageview") -> if (clickable) "button" else "image"
            simple.contains("webview") -> "webview"
            simple.contains("recyclerview") || simple.contains("listview") || simple.contains("scrollview") -> "list"
            scrollable && clickable -> "list"
            checkable -> "toggle"
            clickable -> "button"
            simple.contains("textview") -> "text"
            simple.isNotBlank() -> simple
            else -> "view"
        }
    }

    private fun computePriority(
        clickable: Boolean,
        editable: Boolean,
        checkable: Boolean,
        hasText: Boolean,
        hasDesc: Boolean,
        area: Long,
        screenArea: Long
    ): Int {
        var score = 0
        if (editable) score += 100
        if (clickable) score += 80
        if (checkable) score += 60
        if (hasText) score += 40
        if (hasDesc) score += 30
        // Slightly deprioritize giant full-screen clickable containers behind actual buttons
        if (screenArea > 0 && area > (screenArea * 0.75)) {
            score -= 25
        }
        return score
    }

    private data class CandidateNode(
        val role: String,
        val text: String,
        val desc: String,
        val clickable: Boolean,
        val editable: Boolean,
        val pixelBounds: Rect,
        val nativeRef: Any?,
        val resourceId: String,
        val priority: Int
    )
}
