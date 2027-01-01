package com.example.domain.overlay

import androidx.annotation.DrawableRes
import com.example.data.model.ReasoningMode
import com.example.domain.ronova.RonovaUserSelection
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Controls how the floating assistant renders when active over other apps.
 */
enum class FloatingOverlayMode(
    val wireValue: String,
    val displayName: String,
    val subtitle: String
) {
    CRIMSON_ORB(
        wireValue = "crimson_orb",
        displayName = "Crimson Orb",
        subtitle = "Minimal glowing crimson & obsidian sphere"
    ),
    CHIBI_COMPANION(
        wireValue = "chibi_companion",
        displayName = "Chibi Companion",
        subtitle = "Expressive Chibi avatar with state & speaking slots"
    );

    companion object {
        fun fromWire(raw: String?): FloatingOverlayMode {
            return entries.firstOrNull {
                it.wireValue.equals(raw?.trim(), ignoreCase = true) ||
                    it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: CRIMSON_ORB
        }
    }
}

/**
 * Quick Chat thinking intensity options exposed in Settings for Orb 1.
 */
enum class QuickChatThinkingLevel(
    val wireValue: String,
    val displayName: String,
    val reasoningMode: ReasoningMode
) {
    LOW("low", "Low", ReasoningMode.LOW),
    MEDIUM("medium", "Medium", ReasoningMode.MEDIUM),
    HIGH("high", "High", ReasoningMode.HIGH);

    companion object {
        fun fromWire(raw: String?): QuickChatThinkingLevel {
            return entries.firstOrNull {
                it.wireValue.equals(raw?.trim(), ignoreCase = true) ||
                    it.name.equals(raw?.trim(), ignoreCase = true)
            } ?: MEDIUM
        }
    }
}

/**
 * Modular Chibi-ready companion finite state machine.
 */
enum class CompanionState {
    IDLE,
    PLAYFUL,
    THINKING,
    SPEAKING,
    ACTION,
    SUCCESS,
    EDGE_PERCH
}

/**
 * Modular sprite/frame slot descriptor for a [CompanionState].
 * Custom Chibi drawables and mouth/hand speaking animation frames can be plugged into
 * [ChibiSpriteRegistry] without changing overlay or state-machine code.
 */
data class ChibiStateSlot(
    val state: CompanionState,
    @DrawableRes val baseDrawableRes: Int? = null,
    val mouthFrames: List<Int> = emptyList(),
    val handFrames: List<Int> = emptyList(),
    val accentTintArgb: Int,
    val haloAlpha: Float,
    val badgeText: String? = null
)

object ChibiSpriteRegistry {
    private val customSlots = HashMap<CompanionState, ChibiStateSlot>()

    fun registerSlot(slot: ChibiStateSlot) {
        customSlots[slot.state] = slot
    }

    fun clearCustomSlots() {
        customSlots.clear()
    }

    fun slotFor(state: CompanionState): ChibiStateSlot {
        customSlots[state]?.let { return it }
        return when (state) {
            CompanionState.IDLE -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFFDC143C.toInt(),
                haloAlpha = 0.65f
            )
            CompanionState.PLAYFUL -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFFEF4444.toInt(),
                haloAlpha = 0.85f
            )
            CompanionState.THINKING -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFFF59E0B.toInt(),
                haloAlpha = 0.90f,
                badgeText = "···"
            )
            CompanionState.SPEAKING -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFFDC143C.toInt(),
                haloAlpha = 1.0f,
                badgeText = "♪"
            )
            CompanionState.ACTION -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFFDC2626.toInt(),
                haloAlpha = 1.0f,
                badgeText = "⚡"
            )
            CompanionState.SUCCESS -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFF10B981.toInt(),
                haloAlpha = 0.92f,
                badgeText = "✓"
            )
            CompanionState.EDGE_PERCH -> ChibiStateSlot(
                state = state,
                accentTintArgb = 0xFFDC143C.toInt(),
                haloAlpha = 0.45f
            )
        }
    }
}

data class FloatingOverlaySettings(
    val overlayEnabled: Boolean = false,
    val floatingMode: FloatingOverlayMode = FloatingOverlayMode.CRIMSON_ORB,
    val quickChatModel: String = RonovaUserSelection.AUTO,
    val quickChatThinkingLevel: QuickChatThinkingLevel = QuickChatThinkingLevel.MEDIUM,
    val autoDimDelayMs: Long = DEFAULT_AUTO_DIM_DELAY_MS,
    val dimmedAlpha: Float = DEFAULT_DIMMED_ALPHA,
    val lastDockLeft: Boolean = true,
    val lastOrbYFraction: Float = 0.42f,
    val translateTargetArabic: Boolean = true
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("overlay_enabled", overlayEnabled)
        put("floating_mode", floatingMode.wireValue)
        put("quick_chat_model", quickChatModel)
        put("quick_chat_thinking_level", quickChatThinkingLevel.wireValue)
        put("auto_dim_delay_ms", autoDimDelayMs)
        put("dimmed_alpha", dimmedAlpha.toDouble())
        put("last_dock_left", lastDockLeft)
        put("last_orb_y_fraction", lastOrbYFraction.toDouble())
        put("translate_target_arabic", translateTargetArabic)
    }

    companion object {
        const val DEFAULT_AUTO_DIM_DELAY_MS = 10_000L
        const val DEFAULT_DIMMED_ALPHA = 0.35f

        fun fromJsonString(raw: String?): FloatingOverlaySettings {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || !trimmed.startsWith("{")) return FloatingOverlaySettings()
            return runCatching {
                val obj = JSONObject(trimmed)
                FloatingOverlaySettings(
                    overlayEnabled = obj.optBoolean("overlay_enabled", false),
                    floatingMode = FloatingOverlayMode.fromWire(obj.optString("floating_mode")),
                    quickChatModel = obj.optString("quick_chat_model", RonovaUserSelection.AUTO)
                        .trim()
                        .ifEmpty { RonovaUserSelection.AUTO },
                    quickChatThinkingLevel = QuickChatThinkingLevel.fromWire(
                        obj.optString("quick_chat_thinking_level")
                    ),
                    autoDimDelayMs = obj.optLong("auto_dim_delay_ms", DEFAULT_AUTO_DIM_DELAY_MS)
                        .coerceIn(3_000L, 60_000L),
                    dimmedAlpha = obj.optDouble("dimmed_alpha", DEFAULT_DIMMED_ALPHA.toDouble())
                        .toFloat()
                        .coerceIn(0.15f, 0.90f),
                    lastDockLeft = obj.optBoolean("last_dock_left", true),
                    lastOrbYFraction = obj.optDouble("last_orb_y_fraction", 0.42)
                        .toFloat()
                        .coerceIn(0.08f, 0.88f),
                    translateTargetArabic = obj.optBoolean("translate_target_arabic", true)
                )
            }.getOrDefault(FloatingOverlaySettings())
        }
    }
}

/**
 * Scheduled Agent task stored in the Orb 3 floating notepad and triggered by exact AlarmManager alarms.
 */
data class FloatingScheduledTask(
    val id: String = "task_${UUID.randomUUID().toString().take(8)}",
    val timeHhMm: String,
    val prompt: String,
    val enabled: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis(),
    val lastRunAtMs: Long? = null,
    val lastRunStatus: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("time_hh_mm", timeHhMm)
        put("prompt", prompt)
        put("enabled", enabled)
        put("created_at_ms", createdAtMs)
        if (lastRunAtMs != null) put("last_run_at_ms", lastRunAtMs)
        if (!lastRunStatus.isNullOrBlank()) put("last_run_status", lastRunStatus)
    }

    companion object {
        fun normalizeTimeHhMm(raw: String): String? {
            val cleaned = raw.trim()
                .replace('٠', '0').replace('١', '1').replace('٢', '2')
                .replace('٣', '3').replace('٤', '4').replace('٥', '5')
                .replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')
            val parts = cleaned.split(':')
            if (parts.size != 2) return null
            val h = parts[0].trim().toIntOrNull()?.takeIf { it in 0..23 } ?: return null
            val m = parts[1].trim().toIntOrNull()?.takeIf { it in 0..59 } ?: return null
            return String.format(java.util.Locale.US, "%02d:%02d", h, m)
        }

        fun fromJsonObject(obj: JSONObject): FloatingScheduledTask? {
            val id = obj.optString("id", "").trim()
            val time = normalizeTimeHhMm(obj.optString("time_hh_mm", "")) ?: return null
            val prompt = obj.optString("prompt", "").trim()
            if (id.isEmpty() || prompt.isEmpty()) return null
            return FloatingScheduledTask(
                id = id,
                timeHhMm = time,
                prompt = prompt,
                enabled = obj.optBoolean("enabled", true),
                createdAtMs = obj.optLong("created_at_ms", System.currentTimeMillis()),
                lastRunAtMs = if (obj.has("last_run_at_ms") && !obj.isNull("last_run_at_ms")) {
                    obj.optLong("last_run_at_ms")
                } else null,
                lastRunStatus = obj.optString("last_run_status", "").trim().takeIf { it.isNotEmpty() }
            )
        }

        fun parseList(raw: String?): List<FloatingScheduledTask> {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || !trimmed.startsWith("[")) return emptyList()
            return runCatching {
                val arr = JSONArray(trimmed)
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { fromJsonObject(it) }?.let { add(it) }
                    }
                }
            }.getOrDefault(emptyList())
        }

        fun toJsonArrayString(items: List<FloatingScheduledTask>): String {
            return JSONArray().apply {
                items.forEach { put(it.toJsonObject()) }
            }.toString()
        }
    }
}

enum class ArcOrbId(val label: String) {
    QUICK_CHAT("Quick Chat"),
    SCREEN_INFO("Screen Info"),
    SCHEDULED_TASKS("Auto Tasks"),
    LIVE_AGENT("Live Agent"),
    QUICK_HUB("Quick Hub")
}

enum class ScreenInfoMiniOrbId(val label: String) {
    FULL_TRANSLATE("Full Screen"),
    REGION_TRANSLATE("Region"),
    PIN_BOX("Pin Box")
}

enum class QuickHubMiniOrbId(val label: String) {
    LIVE_VOICE("Live Voice"),
    CLIPBOARD_MEMORY("Memory"),
    STATUS_PERCH("Status / Perch")
}

data class ArcOrbPosition(
    val index: Int,
    val centerX: Int,
    val centerY: Int,
    val angleDegrees: Float
)

data class EdgeSnapResult(
    val snappedX: Int,
    val isDockedLeft: Boolean
)

/**
 * Pure geometry helpers for the Dynamic Radial Arc (5 main orbs + 3-orb sub-arcs),
 * screen-edge snapping, and compact Quick Chat response card width (< 50% of screen width).
 */
object RadialArcLayoutCalculator {

    /** Semi-transparent dark backdrop rgba(0, 0, 0, 0.55) behind expanded radial arc menu */
    const val ARC_BACKDROP_ARGB: Int = 0x8C000000.toInt()
    const val DEFAULT_MAIN_ARC_RADIUS_DP: Float = 138f
    const val DEFAULT_SUB_ARC_RADIUS_DP: Float = 114f

    fun visibleMainOrbIds(expandedSubArc: ArcOrbId?): Set<ArcOrbId> {
        return if (expandedSubArc == null) {
            ArcOrbId.entries.toSet()
        } else {
            setOf(expandedSubArc)
        }
    }

    fun snapToEdge(
        orbLeftX: Int,
        orbSizePx: Int,
        screenWidthPx: Int,
        edgeMarginPx: Int = 0
    ): EdgeSnapResult {
        val safeWidth = screenWidthPx.coerceAtLeast(orbSizePx + 1)
        val orbCenterX = orbLeftX + orbSizePx / 2
        val isLeft = orbCenterX <= safeWidth / 2
        val snappedX = if (isLeft) {
            edgeMarginPx.coerceAtLeast(0)
        } else {
            (safeWidth - orbSizePx - edgeMarginPx).coerceAtLeast(0)
        }
        return EdgeSnapResult(snappedX = snappedX, isDockedLeft = isLeft)
    }

    /**
     * Computes 5 positions along a vertical semi-circular arc spanning from above (-72 deg)
     * to below (+72 deg) the anchor orb, curving inward toward the screen center.
     */
    fun computeMainArcPositions(
        isDockedLeft: Boolean,
        anchorCenterX: Int,
        anchorCenterY: Int,
        radiusPx: Float,
        count: Int = 5
    ): List<ArcOrbPosition> {
        if (count <= 0) return emptyList()
        val startDeg = -72f
        val endDeg = 72f
        val span = if (count == 1) 0f else (endDeg - startDeg) / (count - 1).toFloat()
        val xSign = if (isDockedLeft) 1f else -1f

        return (0 until count).map { idx ->
            val deg = if (count == 1) 0f else startDeg + span * idx
            val rad = deg * (PI.toFloat() / 180f)
            val dx = xSign * radiusPx * cos(rad)
            val dy = radiusPx * sin(rad)
            ArcOrbPosition(
                index = idx,
                centerX = (anchorCenterX + dx).roundToInt(),
                centerY = (anchorCenterY + dy).roundToInt(),
                angleDegrees = deg
            )
        }
    }

    /**
     * Computes 3 mini sub-orb positions fanning further inward from a parent arc orb.
     */
    fun computeSubArcPositions(
        isDockedLeft: Boolean,
        parentCenterX: Int,
        parentCenterY: Int,
        radiusPx: Float,
        count: Int = 3,
        startDeg: Float = -52f,
        endDeg: Float = 52f
    ): List<ArcOrbPosition> {
        if (count <= 0) return emptyList()
        val span = if (count == 1) 0f else (endDeg - startDeg) / (count - 1).toFloat()
        val xSign = if (isDockedLeft) 1f else -1f

        return (0 until count).map { idx ->
            val deg = if (count == 1) 0f else startDeg + span * idx
            val rad = deg * (PI.toFloat() / 180f)
            val dx = xSign * radiusPx * cos(rad)
            val dy = radiusPx * sin(rad)
            ArcOrbPosition(
                index = idx,
                centerX = (parentCenterX + dx).roundToInt(),
                centerY = (parentCenterY + dy).roundToInt(),
                angleDegrees = deg
            )
        }
    }

    /**
     * Strictly guarantees Quick Chat top response card width is less than 50% of screen width.
     */
    fun computeQuickChatCardWidthPx(screenWidthPx: Int): Int {
        val safeW = screenWidthPx.coerceAtLeast(320)
        val strictlyUnderHalf = (safeW / 2) - 4
        return (safeW * 0.46f).roundToInt()
            .coerceAtMost(strictlyUnderHalf)
            .coerceAtLeast(140)
    }
}

data class PinnedBoxBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int
)

data class PinnedNormalizedCrop(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float
)

/**
 * Pure geometry and OCR deduplication helpers for Orb 2 Pin Box (persistent game/dialogue translation frame).
 */
object PinnedBoxGeometryCalculator {

    private val WHITESPACE_REGEX = Regex("\\s+")

    fun clampFrameBounds(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        minWidthPx: Int,
        minHeightPx: Int,
        marginPx: Int = 8
    ): PinnedBoxBounds {
        val safeScreenW = screenWidthPx.coerceAtLeast(minWidthPx + marginPx * 2)
        val safeScreenH = screenHeightPx.coerceAtLeast(minHeightPx + marginPx * 2)
        val maxW = (safeScreenW - marginPx * 2).coerceAtLeast(minWidthPx)
        val maxH = (safeScreenH - marginPx * 2).coerceAtLeast(minHeightPx)
        val clampedW = width.coerceIn(minWidthPx, maxW)
        val clampedH = height.coerceIn(minHeightPx, maxH)
        val clampedX = x.coerceIn(marginPx, (safeScreenW - clampedW - marginPx).coerceAtLeast(marginPx))
        val clampedY = y.coerceIn(marginPx, (safeScreenH - clampedH - marginPx).coerceAtLeast(marginPx))
        return PinnedBoxBounds(
            x = clampedX,
            y = clampedY,
            width = clampedW,
            height = clampedH
        )
    }

    fun resizeFromBottomCorner(
        startX: Int,
        startY: Int,
        startWidth: Int,
        startHeight: Int,
        deltaX: Int,
        deltaY: Int,
        isBottomLeftCorner: Boolean,
        screenWidthPx: Int,
        screenHeightPx: Int,
        minWidthPx: Int,
        minHeightPx: Int,
        marginPx: Int = 8
    ): PinnedBoxBounds {
        val nextX: Int
        val nextW: Int
        if (isBottomLeftCorner) {
            val rightEdge = startX + startWidth
            val maxRightShift = (rightEdge - minWidthPx).coerceAtLeast(marginPx)
            nextX = (startX + deltaX).coerceIn(marginPx, maxRightShift)
            nextW = (rightEdge - nextX).coerceAtLeast(minWidthPx)
        } else {
            nextX = startX
            nextW = startWidth + deltaX
        }
        val nextH = startHeight + deltaY
        return clampFrameBounds(
            x = nextX,
            y = startY,
            width = nextW,
            height = nextH,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            minWidthPx = minWidthPx,
            minHeightPx = minHeightPx,
            marginPx = marginPx
        )
    }

    fun toNormalizedCrop(
        captureLeftPx: Int,
        captureTopPx: Int,
        captureRightPx: Int,
        captureBottomPx: Int,
        screenWidthPx: Int,
        screenHeightPx: Int
    ): PinnedNormalizedCrop? {
        if (screenWidthPx <= 0 || screenHeightPx <= 0) return null
        val left = (captureLeftPx.toFloat() / screenWidthPx.toFloat()).coerceIn(0f, 0.96f)
        val top = (captureTopPx.toFloat() / screenHeightPx.toFloat()).coerceIn(0f, 0.96f)
        val right = (captureRightPx.toFloat() / screenWidthPx.toFloat()).coerceIn(left + 0.03f, 1f)
        val bottom = (captureBottomPx.toFloat() / screenHeightPx.toFloat()).coerceIn(top + 0.03f, 1f)
        return PinnedNormalizedCrop(left = left, top = top, right = right, bottom = bottom)
    }

    fun computeOcrFingerprint(text: String): String {
        return text.trim()
            .replace(WHITESPACE_REGEX, " ")
            .lowercase(java.util.Locale.US)
    }
}

/**
 * Computes bottom margin offset for floating overlay bottom input bars (Quick Chat / Live Agent)
 * combining WindowInsetsCompat IME measurements and View.getWindowVisibleDisplayFrame metrics.
 */
object OverlayKeyboardCalculator {

    fun computeBottomPanelOffsetPx(
        screenHeightPx: Int,
        visibleFrameBottomPx: Int,
        imeInsetBottomPx: Int,
        navInsetBottomPx: Int,
        baseMarginPx: Int,
        panelHeightPx: Int = 0,
        topSafeMarginPx: Int = 0
    ): Int {
        val visibleKeyboardPx = if (visibleFrameBottomPx in 1 until screenHeightPx) {
            (screenHeightPx - visibleFrameBottomPx).coerceAtLeast(0)
        } else {
            0
        }
        val effectiveInset = maxOf(
            imeInsetBottomPx.coerceAtLeast(0),
            visibleKeyboardPx,
            navInsetBottomPx.coerceAtLeast(0)
        )
        val rawOffset = baseMarginPx.coerceAtLeast(0) + effectiveInset
        if (screenHeightPx > 0 && panelHeightPx > 0) {
            val maxOffset = (screenHeightPx - panelHeightPx - topSafeMarginPx.coerceAtLeast(0))
                .coerceAtLeast(baseMarginPx.coerceAtLeast(0))
            return rawOffset.coerceAtMost(maxOffset)
        }
        return rawOffset
    }
}
