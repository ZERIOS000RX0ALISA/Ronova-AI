package com.example.domain.ronova

import org.json.JSONArray
import org.json.JSONObject

enum class RonovaToolState(val code: String) {
    RUNNING("running"),
    ESCALATED("escalated"),
    SUCCESS("success"),
    FAILED("failed"),
    FROZEN("frozen");

    val isNonTerminal: Boolean
        get() = this == RUNNING || this == ESCALATED

    val isTerminal: Boolean
        get() = this == SUCCESS || this == FAILED || this == FROZEN

    companion object {
        fun fromCode(raw: String?): RonovaToolState? {
            val normalized = raw?.trim()?.lowercase() ?: return null
            return when (normalized) {
                "running", "searching", "in_progress", "started" -> RUNNING
                "escalated", "expanding", "fallback_escalated" -> ESCALATED
                "success", "succeeded", "ok", "done", "completed" -> SUCCESS
                "failed", "failure", "error" -> FAILED
                "frozen", "freeze", "stalled", "intervened" -> FROZEN
                else -> entries.firstOrNull { it.code == normalized }
            }
        }
    }
}

data class RonovaToolEvent(
    val tool: String = "silverplace_search",
    val state: RonovaToolState,
    val backend: String? = null,
    val scope: String? = null,
    val query: String? = null,
    val hits: Int? = null,
    val sources: List<String> = emptyList(),
    val reason: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val id: String? = null
) {
    fun displayToolName(): String = formatToolName(tool)

    fun formatSummaryLine(): String {
        val toolLabel = formatToolName(tool)
        val isMozart = tool.trim().lowercase().startsWith("mozart")
        return when (state) {
            RonovaToolState.RUNNING -> {
                if (isMozart) {
                    "Preparing music proposal…"
                } else {
                    val target = formatScopeLabel(scope)
                    if (target != null) "Searching $target…" else "Searching memory…"
                }
            }
            RonovaToolState.ESCALATED -> {
                val target = formatScopeLabel(scope) ?: "archive"
                "Expanding to $target…"
            }
            RonovaToolState.SUCCESS -> {
                if (isMozart) {
                    "Music proposal ready"
                } else {
                    val hitPart = when (hits) {
                        null -> "Complete"
                        0 -> "0 hits"
                        1 -> "1 hit"
                        else -> "$hits hits"
                    }
                    val sourcePart = sources
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .take(3)
                        .joinToString(", ")
                    if (sourcePart.isNotEmpty()) {
                        "$hitPart • $sourcePart"
                    } else {
                        val target = formatScopeLabel(scope)
                        if (target != null) "$hitPart • $target" else hitPart
                    }
                }
            }
            RonovaToolState.FAILED -> {
                val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanReason != null) {
                    "$toolLabel failed: $cleanReason"
                } else {
                    "$toolLabel failed"
                }
            }
            RonovaToolState.FROZEN -> {
                val cleanReason = reason?.trim()?.takeIf { it.isNotEmpty() }
                if (cleanReason != null) {
                    "Archiver freeze detected — controller intervened ($cleanReason)"
                } else {
                    "Archiver freeze detected — controller intervened"
                }
            }
        }
    }

    fun formatDetailMeta(): String? {
        val parts = buildList {
            backend?.trim()?.takeIf { it.isNotEmpty() }?.let { add(it) }
            if (state == RonovaToolState.RUNNING || state == RonovaToolState.ESCALATED) {
                query?.trim()?.takeIf { it.isNotEmpty() }?.let { q ->
                    val clipped = if (q.length > 42) q.take(39).trimEnd() + "…" else q
                    add("\"$clipped\"")
                }
            } else if (state == RonovaToolState.SUCCESS) {
                formatScopeLabel(scope)?.let { add(it) }
                if (sources.size > 3) {
                    add("+${sources.size - 3} more")
                }
            } else if (state == RonovaToolState.FAILED || state == RonovaToolState.FROZEN) {
                formatScopeLabel(scope)?.let { add(it) }
            }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }

    fun formatExportTraceLine(): String {
        val fields = buildList {
            add("tool=$tool")
            add("state=${state.code}")
            backend?.trim()?.takeIf { it.isNotEmpty() }?.let { add("backend=$it") }
            scope?.trim()?.takeIf { it.isNotEmpty() }?.let { add("scope=$it") }
            query?.trim()?.takeIf { it.isNotEmpty() }?.let { add("query=\"$it\"") }
            hits?.let { add("hits=$it") }
            if (sources.isNotEmpty()) {
                add("sources=[${sources.joinToString(", ")}]")
            }
            reason?.trim()?.takeIf { it.isNotEmpty() }?.let { add("reason=\"$it\"") }
        }
        return "[ronova_tool] ${fields.joinToString(" ")}"
    }

    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("tool", tool)
            put("state", state.code)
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
            put("timestamp_ms", timestampMs)
            id?.let { put("id", it) }
        }
    }

    companion object {
        fun formatToolName(rawTool: String): String {
            return when (rawTool.trim().lowercase()) {
                "silverplace_search", "miyo_search" -> "SilverPlace Search"
                "silverplace_map", "zip_map", "archive_map" -> "SilverPlace Map"
                "silverplace_read", "read_file", "archive_read" -> "SilverPlace Read"
                "silverplace", "silverplace_archiver", "miyo", "miyo_archiver", "archiver" -> "SilverPlace"
                "mozart_prepare", "mozart", "mozart_generate" -> "Mozart"
                "get_ui_spec" -> "UI Spec"
                else -> rawTool.trim().ifEmpty { "Tool" }
            }
        }

        private fun formatScopeLabel(rawScope: String?): String? {
            val clean = rawScope?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            return when (clean) {
                "current_chat", "current", "chat", "session" -> "current chat"
                "archive", "archived", "long_term" -> "archive"
                "workspace" -> "workspace"
                "global", "all" -> "all chats"
                else -> rawScope.trim().replace('_', ' ')
            }
        }
    }
}

object RonovaToolParser {

    fun parseJson(dataPayload: String): RonovaToolEvent? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            parseJsonObject(JSONObject(trimmed))
        }.getOrNull()
    }

    fun parseJsonObject(obj: JSONObject): RonovaToolEvent? {
        val rawState = readOptionalString(obj, "state") ?: return null
        val parsedState = RonovaToolState.fromCode(rawState) ?: return null
        val tool = readOptionalString(obj, "tool") ?: "silverplace_search"
        val backend = readOptionalString(obj, "backend")
        val scope = readOptionalString(obj, "scope")
        val query = readOptionalString(obj, "query")
        val hits = if (obj.has("hits") && !obj.isNull("hits")) {
            when (val rawHits = obj.opt("hits")) {
                is Number -> rawHits.toInt().coerceAtLeast(0)
                is String -> rawHits.trim().toIntOrNull()?.coerceAtLeast(0)
                else -> null
            }
        } else {
            null
        }
        val sources = parseSources(obj.opt("sources"))
        val reason = readOptionalString(obj, "reason")
        val id = listOf("id", "call_id", "tool_call_id")
            .firstNotNullOfOrNull { key -> readOptionalString(obj, key) }
        val timestampMs = obj.optLong("timestamp_ms", 0L).takeIf { it > 0L }
            ?: System.currentTimeMillis()

        return RonovaToolEvent(
            tool = tool,
            state = parsedState,
            backend = backend,
            scope = scope,
            query = query,
            hits = hits,
            sources = sources,
            reason = reason,
            timestampMs = timestampMs,
            id = id
        )
    }

    private fun readOptionalString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key, "")
            .trim()
            .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }

    private fun parseSources(raw: Any?): List<String> {
        if (raw == null || raw == JSONObject.NULL) return emptyList()
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    when (val item = raw.opt(i)) {
                        is String -> item.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }?.let { add(it) }
                        is JSONObject -> {
                            val label = listOf("title", "name", "source", "label", "chat_title", "id")
                                .firstNotNullOfOrNull { key -> readOptionalString(item, key) }
                            if (label != null) add(label)
                        }
                    }
                }
            }.distinct()
            is String -> raw
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                .distinct()
            else -> emptyList()
        }
    }
}

data class RonovaStepNote(
    val text: String,
    val stepIndex: Int? = null,
    val timestampMs: Long = System.currentTimeMillis()
) {
    fun formatExportTraceLine(): String {
        val prefix = if (stepIndex != null) "[ronova_step_note #$stepIndex]" else "[ronova_step_note]"
        return "$prefix $text"
    }

    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("text", text)
            stepIndex?.let { put("step_index", it) }
            put("timestamp_ms", timestampMs)
        }
    }
}

object RonovaStepNoteParser {

    fun parsePayload(dataPayload: String): RonovaStepNote? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || trimmed.equals("null", ignoreCase = true) || trimmed == "[DONE]") {
            return null
        }
        if (trimmed.startsWith("{")) {
            return runCatching {
                parseJsonObject(JSONObject(trimmed))
            }.getOrNull()
        }
        val unwrapped = if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            runCatching { JSONObject("{\"v\":$trimmed}").optString("v", "") }.getOrDefault(trimmed)
        } else {
            trimmed
        }.trim()
        if (unwrapped.isEmpty() || unwrapped.equals("null", ignoreCase = true)) return null
        return RonovaStepNote(text = unwrapped)
    }

    fun parseJsonObject(obj: JSONObject): RonovaStepNote? {
        val rawText = listOf("text", "note", "step_note", "message", "content", "label", "summary")
            .firstNotNullOfOrNull { key -> readOptionalString(obj, key) }
            ?: return null
        val stepIndex = listOf("step_index", "step", "index")
            .firstNotNullOfOrNull { key ->
                if (!obj.has(key) || obj.isNull(key)) null
                else when (val v = obj.opt(key)) {
                    is Number -> v.toInt()
                    is String -> v.trim().toIntOrNull()
                    else -> null
                }
            }
        val timestampMs = obj.optLong("timestamp_ms", 0L).takeIf { it > 0L }
            ?: System.currentTimeMillis()
        return RonovaStepNote(
            text = rawText,
            stepIndex = stepIndex,
            timestampMs = timestampMs
        )
    }

    fun parseInlineJsonObject(obj: JSONObject): RonovaStepNote? {
        val type = readOptionalString(obj, "type")?.lowercase()
        val eventName = readOptionalString(obj, "event")?.lowercase()
        if (type == "ronova_step_note" || type == "step_note" ||
            eventName == "ronova_step_note" || eventName == "step_note"
        ) {
            return parseJsonObject(obj)
        }
        if (obj.has("step_note") && !obj.isNull("step_note")) {
            val nested = obj.optJSONObject("step_note")
            if (nested != null) return parseJsonObject(nested)
            val str = readOptionalString(obj, "step_note")
            if (str != null) return RonovaStepNote(text = str)
        }
        return null
    }

    private fun readOptionalString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        return obj.optString(key, "")
            .trim()
            .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
    }
}

sealed interface RonovaTimelineEntry {
    val timestampMs: Long
    fun toJsonObject(): JSONObject

    data class StepNote(
        val note: RonovaStepNote,
        override val timestampMs: Long = note.timestampMs
    ) : RonovaTimelineEntry {
        override fun toJsonObject(): JSONObject = JSONObject().apply {
            put("kind", KIND_STEP_NOTE)
            put("note", note.toJsonObject())
            put("timestamp_ms", timestampMs)
        }
    }

    data class ToolEvent(
        val event: RonovaToolEvent,
        override val timestampMs: Long = event.timestampMs
    ) : RonovaTimelineEntry {
        override fun toJsonObject(): JSONObject = JSONObject().apply {
            put("kind", KIND_TOOL_EVENT)
            put("event", event.toJsonObject())
            put("timestamp_ms", timestampMs)
        }
    }

    companion object {
        const val KIND_STEP_NOTE = "step_note"
        const val KIND_TOOL_EVENT = "tool_event"

        fun fromJsonObject(obj: JSONObject): RonovaTimelineEntry? {
            val kind = obj.optString("kind", "").trim().lowercase()
            return when (kind) {
                KIND_STEP_NOTE -> {
                    val noteObj = obj.optJSONObject("note") ?: obj
                    val note = RonovaStepNoteParser.parseJsonObject(noteObj) ?: return null
                    StepNote(note = note, timestampMs = obj.optLong("timestamp_ms", note.timestampMs))
                }
                KIND_TOOL_EVENT -> {
                    val eventObj = obj.optJSONObject("event") ?: obj
                    val ev = RonovaToolParser.parseJsonObject(eventObj) ?: return null
                    ToolEvent(event = ev, timestampMs = obj.optLong("timestamp_ms", ev.timestampMs))
                }
                else -> null
            }
        }
    }
}

sealed interface RonovaTimelineDisplayItem {
    data class StepNoteItem(val note: RonovaStepNote) : RonovaTimelineDisplayItem
    data class ToolCardItem(
        val latestEvent: RonovaToolEvent,
        val historyForCard: List<RonovaToolEvent>
    ) : RonovaTimelineDisplayItem
}

object RonovaTimelineOrganizer {

    fun buildDisplayItems(
        timelineEntries: List<RonovaTimelineEntry>,
        fallbackToolEvents: List<RonovaToolEvent> = emptyList()
    ): List<RonovaTimelineDisplayItem> {
        val sourceEntries = if (timelineEntries.isNotEmpty()) {
            timelineEntries
        } else {
            fallbackToolEvents.map { RonovaTimelineEntry.ToolEvent(it) }
        }
        if (sourceEntries.isEmpty()) return emptyList()

        val result = mutableListOf<RonovaTimelineDisplayItem>()
        for (entry in sourceEntries) {
            when (entry) {
                is RonovaTimelineEntry.StepNote -> {
                    val trimmedText = entry.note.text.trim()
                    if (trimmedText.isNotEmpty()) {
                        result.add(RonovaTimelineDisplayItem.StepNoteItem(entry.note.copy(text = trimmedText)))
                    }
                }
                is RonovaTimelineEntry.ToolEvent -> {
                    val ev = entry.event
                    val prev = result.lastOrNull() as? RonovaTimelineDisplayItem.ToolCardItem
                    val canMergeIntoPrevCard = prev != null &&
                        prev.latestEvent.tool.equals(ev.tool, ignoreCase = true) &&
                        (
                            prev.latestEvent.state.isNonTerminal ||
                                (
                                    (prev.latestEvent.state == RonovaToolState.FAILED ||
                                        prev.latestEvent.state == RonovaToolState.FROZEN) &&
                                        (ev.state == RonovaToolState.RUNNING ||
                                            ev.state == RonovaToolState.ESCALATED ||
                                            ev.state == RonovaToolState.SUCCESS)
                                    )
                            )
                    if (canMergeIntoPrevCard && prev != null) {
                        result[result.lastIndex] = RonovaTimelineDisplayItem.ToolCardItem(
                            latestEvent = ev,
                            historyForCard = prev.historyForCard + ev
                        )
                    } else {
                        result.add(
                            RonovaTimelineDisplayItem.ToolCardItem(
                                latestEvent = ev,
                                historyForCard = listOf(ev)
                            )
                        )
                    }
                }
            }
        }
        return result
    }

    /**
     * Pairs adjacent StepNote -> ToolCard items into single logical steps while still
     * counting standalone step notes and standalone tool cards individually.
     */
    fun countLogicalSteps(displayItems: List<RonovaTimelineDisplayItem>): Int {
        if (displayItems.isEmpty()) return 0
        var count = 0
        var idx = 0
        while (idx < displayItems.size) {
            val current = displayItems[idx]
            val next = displayItems.getOrNull(idx + 1)
            if (current is RonovaTimelineDisplayItem.StepNoteItem &&
                next is RonovaTimelineDisplayItem.ToolCardItem
            ) {
                count++
                idx += 2
            } else {
                count++
                idx += 1
            }
        }
        return count
    }
}

