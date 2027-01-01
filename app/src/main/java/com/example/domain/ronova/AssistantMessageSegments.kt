package com.example.domain.ronova

import com.example.data.model.Message
import org.json.JSONArray
import org.json.JSONObject

enum class SegmentToolState(val wireValue: String) {
    RUNNING("running"),
    SUCCESS("success"),
    ERROR("error");

    val isRunning: Boolean
        get() = this == RUNNING

    fun toRonovaToolState(): RonovaToolState = when (this) {
        RUNNING -> RonovaToolState.RUNNING
        SUCCESS -> RonovaToolState.SUCCESS
        ERROR -> RonovaToolState.FAILED
    }

    companion object {
        fun fromRonovaToolState(state: RonovaToolState): SegmentToolState = when (state) {
            RonovaToolState.RUNNING, RonovaToolState.ESCALATED -> RUNNING
            RonovaToolState.SUCCESS -> SUCCESS
            RonovaToolState.FAILED, RonovaToolState.FROZEN -> ERROR
        }

        fun fromWire(raw: String?): SegmentToolState {
            return when (raw?.trim()?.lowercase()) {
                "running", "escalated", "searching", "in_progress", "started" -> RUNNING
                "success", "succeeded", "ok", "done", "completed" -> SUCCESS
                "error", "failed", "failure", "frozen", "freeze", "stalled" -> ERROR
                else -> RUNNING
            }
        }
    }
}

sealed interface AssistantMessageSegment {
    val type: String

    fun toJsonObject(): JSONObject

    data class Thinking(
        val content: String,
        val durationMs: Long? = null,
        val isOpen: Boolean = false,
        val startedAtMs: Long? = null
    ) : AssistantMessageSegment {
        override val type: String = TYPE_THINKING

        override fun toJsonObject(): JSONObject = JSONObject().apply {
            put("type", TYPE_THINKING)
            put("content", content)
            durationMs?.let { put("durationMs", it) }
            put("isOpen", isOpen)
        }
    }

    data class Text(
        val content: String
    ) : AssistantMessageSegment {
        override val type: String = TYPE_TEXT

        override fun toJsonObject(): JSONObject = JSONObject().apply {
            put("type", TYPE_TEXT)
            put("content", content)
        }
    }

    data class Tool(
        val id: String,
        val tool: String,
        val state: SegmentToolState,
        val backend: String? = null,
        val scope: String? = null,
        val query: String? = null,
        val hits: Int? = null,
        val sources: List<String> = emptyList(),
        val reason: String? = null,
        val rawState: RonovaToolState? = null
    ) : AssistantMessageSegment {
        override val type: String = TYPE_TOOL

        fun toRonovaToolEvent(): RonovaToolEvent {
            val resolvedRawState = rawState ?: state.toRonovaToolState()
            return RonovaToolEvent(
                tool = tool,
                state = resolvedRawState,
                backend = backend,
                scope = scope,
                query = query,
                hits = hits,
                sources = sources,
                reason = reason,
                id = id
            )
        }

        override fun toJsonObject(): JSONObject = JSONObject().apply {
            put("type", TYPE_TOOL)
            put("id", id)
            put("tool", tool)
            put("state", state.wireValue)
            backend?.let { put("backend", it) }
            scope?.let { put("scope", it) }
            query?.let { put("query", it) }
            hits?.let { put("hits", it) }
            if (sources.isNotEmpty()) {
                val arr = JSONArray()
                sources.forEach { arr.put(it) }
                put("sources", arr)
            }
            reason?.let { put("reason", it) }
            rawState?.let { put("rawState", it.code) }
        }
    }

    companion object {
        const val TYPE_THINKING = "thinking"
        const val TYPE_TEXT = "text"
        const val TYPE_TOOL = "tool"

        fun fromJsonObject(obj: JSONObject?): AssistantMessageSegment? {
            if (obj == null) return null
            val rawType = obj.optString("type", "").trim().lowercase()
            return when (rawType) {
                TYPE_THINKING -> {
                    val content = obj.optString("content", "")
                    val durationMs = if (obj.has("durationMs") && !obj.isNull("durationMs")) {
                        obj.optLong("durationMs", -1L).takeIf { it >= 0L }
                    } else null
                    val isOpen = obj.optBoolean("isOpen", false)
                    Thinking(content = content, durationMs = durationMs, isOpen = isOpen)
                }
                TYPE_TEXT -> {
                    val content = obj.optString("content", "")
                    if (content.isEmpty()) null else Text(content = content)
                }
                TYPE_TOOL -> {
                    val tool = obj.optString("tool", "").trim().ifEmpty { "silverplace_search" }
                    val id = obj.optString("id", "").trim().ifEmpty { "${tool}_${System.nanoTime()}" }
                    val state = SegmentToolState.fromWire(obj.optString("state", "running"))
                    val rawState = obj.optString("rawState", "")
                        .trim()
                        .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                        ?.let { RonovaToolState.fromCode(it) }
                        ?: state.toRonovaToolState()
                    val backend = readOptionalString(obj, "backend")
                    val scope = readOptionalString(obj, "scope")
                    val query = readOptionalString(obj, "query")
                    val hits = if (obj.has("hits") && !obj.isNull("hits")) {
                        obj.optInt("hits", -1).takeIf { it >= 0 }
                    } else null
                    val sourcesArr = obj.optJSONArray("sources")
                    val sources = buildList {
                        if (sourcesArr != null) {
                            for (i in 0 until sourcesArr.length()) {
                                sourcesArr.optString(i, "")
                                    .trim()
                                    .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                                    ?.let(::add)
                            }
                        }
                    }
                    val reason = readOptionalString(obj, "reason")
                    Tool(
                        id = id,
                        tool = tool,
                        state = state,
                        backend = backend,
                        scope = scope,
                        query = query,
                        hits = hits,
                        sources = sources,
                        reason = reason,
                        rawState = rawState
                    )
                }
                else -> null
            }
        }

        fun encodeList(segments: List<AssistantMessageSegment>): JSONArray {
            return JSONArray().apply {
                segments.forEach { put(it.toJsonObject()) }
            }
        }

        fun decodeList(arr: JSONArray?): List<AssistantMessageSegment> {
            if (arr == null || arr.length() == 0) return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    fromJsonObject(arr.optJSONObject(i))?.let(::add)
                }
            }
        }

        private fun readOptionalString(obj: JSONObject, key: String): String? {
            if (!obj.has(key) || obj.isNull(key)) return null
            return obj.optString(key, "")
                .trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
        }
    }
}

object SegmentStorageKey {
    private const val ANSWER_KEY_PREFIX = "answer:"

    fun answerKey(answerId: String): String = "$ANSWER_KEY_PREFIX$answerId"

    fun resolveExplicitForAssistantMessage(
        segmentsByKey: Map<String, List<AssistantMessageSegment>>,
        message: Message
    ): List<AssistantMessageSegment> {
        if (message.role != "assistant") return emptyList()
        val answers = message.effectiveAnswerHistory
        val activeAnswer = answers.getOrNull(message.clampedActiveAnswerIndex)
        if (activeAnswer != null) {
            if (activeAnswer.segments.isNotEmpty()) return activeAnswer.segments
            segmentsByKey[answerKey(activeAnswer.answerId)]
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        if (message.segments.isNotEmpty()) return message.segments
        if (answers.size <= 1) {
            segmentsByKey[message.id]
                ?.takeIf { it.isNotEmpty() }
                ?.let { return it }
        }
        return emptyList()
    }
}

object AssistantSegmentAccumulator {

    fun appendThinking(
        segments: List<AssistantMessageSegment>,
        delta: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<AssistantMessageSegment> {
        if (delta.isEmpty() || delta == "null") return segments
        val mutable = segments.toMutableList()
        val last = mutable.lastOrNull()
        if (last is AssistantMessageSegment.Thinking) {
            mutable[mutable.lastIndex] = last.copy(
                content = last.content + delta,
                isOpen = true,
                durationMs = null,
                startedAtMs = last.startedAtMs ?: nowMs
            )
        } else {
            mutable.add(
                AssistantMessageSegment.Thinking(
                    content = delta,
                    durationMs = null,
                    isOpen = true,
                    startedAtMs = nowMs
                )
            )
        }
        return mutable.toList()
    }

    fun collapsePrecedingThinking(
        segments: List<AssistantMessageSegment>,
        nowMs: Long = System.currentTimeMillis()
    ): List<AssistantMessageSegment> {
        var changed = false
        val updated = segments.map { seg ->
            if (seg is AssistantMessageSegment.Thinking && (seg.isOpen || seg.durationMs == null)) {
                changed = true
                val elapsed = seg.durationMs ?: seg.startedAtMs?.let { (nowMs - it).coerceAtLeast(1L) }
                seg.copy(
                    isOpen = false,
                    durationMs = elapsed
                )
            } else {
                seg
            }
        }
        return if (changed) updated else segments
    }

    fun appendText(
        segments: List<AssistantMessageSegment>,
        delta: String,
        forceNewSegment: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): List<AssistantMessageSegment> {
        if (delta.isEmpty() || delta == "null") return segments
        val collapsed = collapsePrecedingThinking(segments, nowMs).toMutableList()
        val last = collapsed.lastOrNull()
        if (!forceNewSegment && last is AssistantMessageSegment.Text) {
            collapsed[collapsed.lastIndex] = last.copy(content = last.content + delta)
        } else {
            collapsed.add(AssistantMessageSegment.Text(content = delta))
        }
        return collapsed.toList()
    }

    fun applyToolEvent(
        segments: List<AssistantMessageSegment>,
        event: RonovaToolEvent,
        fallbackId: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<AssistantMessageSegment> {
        val collapsed = collapsePrecedingThinking(segments, nowMs).toMutableList()
        val explicitId = event.id?.trim()?.takeIf { it.isNotEmpty() }
        val mappedState = SegmentToolState.fromRonovaToolState(event.state)

        val matchIndex = when {
            explicitId != null -> {
                collapsed.indexOfLast { seg ->
                    seg is AssistantMessageSegment.Tool &&
                        seg.id == explicitId &&
                        seg.state.isRunning
                }.takeIf { it >= 0 }
                    ?: if (event.state != RonovaToolState.RUNNING) {
                        collapsed.indexOfLast { seg ->
                            seg is AssistantMessageSegment.Tool && seg.id == explicitId
                        }
                    } else -1
            }
            event.state == RonovaToolState.ESCALATED || event.state.isTerminal -> {
                collapsed.indexOfLast { seg ->
                    seg is AssistantMessageSegment.Tool &&
                        seg.state.isRunning &&
                        seg.tool.equals(event.tool, ignoreCase = true)
                }
            }
            else -> -1
        }

        if (matchIndex >= 0) {
            val existing = collapsed[matchIndex] as AssistantMessageSegment.Tool
            collapsed[matchIndex] = existing.copy(
                tool = event.tool.ifBlank { existing.tool },
                state = mappedState,
                backend = event.backend ?: existing.backend,
                scope = event.scope ?: existing.scope,
                query = event.query ?: existing.query,
                hits = event.hits ?: existing.hits,
                sources = if (event.sources.isNotEmpty()) event.sources else existing.sources,
                reason = event.reason ?: existing.reason,
                rawState = event.state
            )
        } else {
            collapsed.add(
                AssistantMessageSegment.Tool(
                    id = explicitId ?: fallbackId,
                    tool = event.tool,
                    state = mappedState,
                    backend = event.backend,
                    scope = event.scope,
                    query = event.query,
                    hits = event.hits,
                    sources = event.sources,
                    reason = event.reason,
                    rawState = event.state
                )
            )
        }
        return collapsed.toList()
    }

    fun finalizeSegments(
        segments: List<AssistantMessageSegment>,
        nowMs: Long = System.currentTimeMillis()
    ): List<AssistantMessageSegment> {
        return collapsePrecedingThinking(segments, nowMs)
    }

    fun synthesizeLegacySegments(
        reasoningContent: String?,
        thoughtDurationSeconds: Int? = null,
        toolEvents: List<RonovaToolEvent> = emptyList(),
        timelineEntries: List<RonovaTimelineEntry> = emptyList(),
        content: String
    ): List<AssistantMessageSegment> {
        val result = mutableListOf<AssistantMessageSegment>()
        if (!reasoningContent.isNullOrBlank() && reasoningContent != "null") {
            result.add(
                AssistantMessageSegment.Thinking(
                    content = reasoningContent,
                    durationMs = thoughtDurationSeconds?.takeIf { it > 0 }?.let { it * 1000L },
                    isOpen = false
                )
            )
        }
        val displayItems = RonovaTimelineOrganizer.buildDisplayItems(
            timelineEntries = timelineEntries,
            fallbackToolEvents = toolEvents
        )
        displayItems.forEachIndexed { idx, item ->
            when (item) {
                is RonovaTimelineDisplayItem.StepNoteItem -> {
                    if (item.note.text.isNotBlank()) {
                        result.add(AssistantMessageSegment.Text(item.note.text))
                    }
                }
                is RonovaTimelineDisplayItem.ToolCardItem -> {
                    val ev = item.latestEvent
                    result.add(
                        AssistantMessageSegment.Tool(
                            id = ev.id ?: "legacy_tool_$idx",
                            tool = ev.tool,
                            state = SegmentToolState.fromRonovaToolState(ev.state),
                            backend = ev.backend,
                            scope = ev.scope,
                            query = ev.query,
                            hits = ev.hits,
                            sources = ev.sources,
                            reason = ev.reason,
                            rawState = ev.state
                        )
                    )
                }
            }
        }
        if (content.isNotEmpty() && content != "null") {
            result.add(AssistantMessageSegment.Text(content = content))
        }
        return result
    }

    fun resolveForRender(
        explicitSegments: List<AssistantMessageSegment>,
        reasoningContent: String?,
        thoughtDurationSeconds: Int? = null,
        toolEvents: List<RonovaToolEvent> = emptyList(),
        timelineEntries: List<RonovaTimelineEntry> = emptyList(),
        content: String
    ): List<AssistantMessageSegment> {
        if (explicitSegments.isNotEmpty()) return explicitSegments
        return synthesizeLegacySegments(
            reasoningContent = reasoningContent,
            thoughtDurationSeconds = thoughtDurationSeconds,
            toolEvents = toolEvents,
            timelineEntries = timelineEntries,
            content = content
        )
    }

    fun formatThinkingLabel(
        segment: AssistantMessageSegment.Thinking,
        isActiveSegment: Boolean,
        fallbackDurationSeconds: Int? = null
    ): String {
        if (isActiveSegment && segment.durationMs == null) {
            return "Thinking..."
        }
        val resolvedMs = segment.durationMs ?: fallbackDurationSeconds?.takeIf { it > 0 }?.let { it * 1000L }
        return if (resolvedMs != null && resolvedMs > 0L) {
            val seconds = ((resolvedMs + 500L) / 1000L).coerceAtLeast(1L)
            "Thought for ${seconds}s"
        } else {
            "Thinking process"
        }
    }
}
