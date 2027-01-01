package com.example.domain.mozart

import com.example.domain.ronova.RonovaServerClient
import com.example.domain.safety.SafetyEvent
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import kotlin.math.roundToInt

data class MozartProposal(
    val proposalId: String = UUID.randomUUID().toString(),
    val model: String = "acestep-v1.5-xl-turbo",
    val modelId: String? = null,
    val prompt: String = "",
    val lyrics: String = "",
    val tags: String = "",
    val durationSeconds: Int = 60,
    val bpm: Int? = 64,
    val instrumental: Boolean = true,
    val steps: Int? = null,
    val cfgScale: Float? = null,
    val seed: Long? = null,
    val filename: String = "mozart_track.wav"
) {
    fun displayModelName(): String {
        return model.takeIf { it.isNotBlank() }
            ?: modelId?.takeIf { it.isNotBlank() }
            ?: "acestep-v1.5-xl-turbo"
    }

    fun isEffectivelyInstrumental(): Boolean {
        return instrumental || isInstrumentalLyricsMarker(lyrics)
    }

    fun metadataSummaryChip(): String {
        val parts = buildList {
            if (durationSeconds > 0) add("${durationSeconds}s")
            bpm?.takeIf { it > 0 }?.let { add("$it BPM") }
            add(if (isEffectivelyInstrumental()) "Instrumental" else "Vocals")
        }
        return parts.joinToString(" • ")
    }

    fun toJsonObject(): JSONObject {
        val resolvedModel = displayModelName()
        return JSONObject().apply {
            put("proposal_id", proposalId)
            put("model", resolvedModel)
            modelId?.takeIf { it.isNotBlank() }?.let { put("model_id", it) }
            put("prompt", prompt)
            if (!isInstrumentalLyricsMarker(lyrics)) {
                put("lyrics", lyrics)
            }
            if (tags.isNotBlank()) put("tags", tags)
            put("duration_sec", durationSeconds)
            put("duration", durationSeconds)
            put("duration_seconds", durationSeconds)
            bpm?.let { put("bpm", it) }
            put("instrumental", isEffectivelyInstrumental())
            steps?.let { put("steps", it) }
            cfgScale?.let { put("cfg_scale", it.toDouble()) }
            seed?.let { put("seed", it) }
            put("filename", filename)
        }
    }
}

internal fun isInstrumentalLyricsMarker(lyrics: String?): Boolean {
    val clean = lyrics?.trim().orEmpty()
    return clean.isEmpty() ||
        clean.equals("[Instrumental]", ignoreCase = true) ||
        clean.equals("instrumental", ignoreCase = true)
}

data class ExtractedMozartProposal(
    val proposal: MozartProposal,
    val cleanedDisplayText: String
)

data class MozartProgress(
    val stage: String = "Composing...",
    val percent: Int = 0,
    val step: Int? = null,
    val totalSteps: Int? = null,
    val jobId: String? = null
)

enum class MozartServerJobStatus {
    RUNNING,
    COMPLETED,
    CANCELLED,
    FAILED,
    IDLE
}

data class MozartTrackItem(
    val id: String,
    val jobId: String? = null,
    val audioUrl: String = "",
    val prompt: String = "",
    val model: String = "",
    val durationSeconds: Int = 60,
    val bpm: Int? = null,
    val instrumental: Boolean = true,
    val lyrics: String = "",
    val seed: Long? = null,
    val createdAt: String? = null,
    val timestampMs: Long = System.currentTimeMillis(),
    val waveformPeaks: List<Float> = emptyList()
) {
    fun displayTitle(): String {
        return prompt.trim().ifBlank {
            model.trim().ifBlank { "Mozart Track" }
        }
    }

    fun filenameOrDefault(): String {
        val cleanUrl = audioUrl.substringBefore('?').lowercase()
        val ext = when {
            cleanUrl.endsWith(".mp3") -> "mp3"
            cleanUrl.endsWith(".flac") -> "flac"
            cleanUrl.endsWith(".ogg") -> "ogg"
            cleanUrl.endsWith(".m4a") -> "m4a"
            else -> "wav"
        }
        val slug = (jobId ?: id).ifBlank { "mozart_track" }.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return "mozart_$slug.$ext"
    }

    fun mimeTypeOrDefault(): String {
        val cleanUrl = audioUrl.substringBefore('?').lowercase()
        return when {
            cleanUrl.endsWith(".mp3") -> "audio/mpeg"
            cleanUrl.endsWith(".flac") -> "audio/flac"
            cleanUrl.endsWith(".ogg") -> "audio/ogg"
            cleanUrl.endsWith(".m4a") -> "audio/mp4"
            else -> "audio/wav"
        }
    }

    fun metadataSummary(): String {
        val isInst = instrumental || isInstrumentalLyricsMarker(lyrics)
        val parts = buildList {
            if (durationSeconds > 0) add("${durationSeconds}s")
            bpm?.takeIf { it > 0 }?.let { add("$it BPM") }
            add(if (isInst) "Instrumental" else "Vocals")
        }
        return parts.joinToString(" • ")
    }

    fun withResolvedUrl(serverRoot: String): MozartTrackItem {
        val resolved = MozartUrlHelper.resolveAudioUrl(serverRoot, this).ifBlank { audioUrl }
        return copy(audioUrl = resolved)
    }

    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            jobId?.takeIf { it.isNotBlank() }?.let { put("job_id", it) }
            put("audio_url", audioUrl)
            put("prompt", prompt)
            put("model", model)
            put("duration", durationSeconds)
            bpm?.let { put("bpm", it) }
            put("instrumental", instrumental)
            if (lyrics.isNotBlank()) put("lyrics", lyrics)
            seed?.let { put("seed", it) }
            createdAt?.let { put("created_at", it) }
            put("timestamp_ms", timestampMs)
            if (waveformPeaks.isNotEmpty()) {
                val arr = JSONArray()
                waveformPeaks.forEach { arr.put(it.toDouble()) }
                put("waveform", arr)
            }
        }
    }
}

data class MozartActiveJobStatus(
    val jobId: String? = null,
    val status: MozartServerJobStatus = MozartServerJobStatus.IDLE,
    val stage: String? = null,
    val percent: Int = 0,
    val step: Int? = null,
    val totalSteps: Int? = null,
    val track: MozartTrackItem? = null,
    val errorMessage: String? = null,
    val safetyEvent: SafetyEvent? = null
) {
    fun toMozartProgress(): MozartProgress? {
        if (status != MozartServerJobStatus.RUNNING && stage.isNullOrBlank() && percent <= 0) {
            return null
        }
        return MozartProgress(
            stage = normalizeMozartStageLabel(stage),
            percent = percent.coerceIn(0, 100),
            step = step,
            totalSteps = totalSteps,
            jobId = jobId
        )
    }
}

data class MozartJobState(
    val jobId: String,
    val serverJobId: String? = null,
    val conversationId: String? = null,
    val anchorMessageId: String? = null,
    val isRunning: Boolean = false,
    val isCancelled: Boolean = false,
    val startedAtMs: Long? = null,
    val errorMessage: String? = null,
    val safetyEvent: SafetyEvent? = null,
    val sanitizedNotice: String? = null,
    val progress: MozartProgress = MozartProgress(),
    val track: MozartTrackItem? = null,
    val sourceProposal: MozartProposal? = null
)

data class MozartEngineStatus(
    val isReady: Boolean = false,
    val device: String = "Auto",
    val modelsDir: String = "",
    val activeModel: String = "",
    val availableModels: List<String> = emptyList(),
    val engineName: String = "Mozart"
)

sealed interface MozartStreamEvent {
    data object Heartbeat : MozartStreamEvent
    data class Progress(val progress: MozartProgress) : MozartStreamEvent
    data class Result(val track: MozartTrackItem) : MozartStreamEvent
    data class Cancelled(val message: String? = null) : MozartStreamEvent
    data class Safety(val event: SafetyEvent) : MozartStreamEvent
    data class Error(val message: String) : MozartStreamEvent
    data object Done : MozartStreamEvent
}

fun normalizeMozartStageLabel(stage: String?): String {
    val raw = stage?.trim().orEmpty()
    if (raw.isEmpty()) return "Composing..."
    val lower = raw.lowercase()
    return when {
        lower.contains("final") || lower.contains("sav") || lower.contains("encod") || lower.contains("master") || lower.contains("export") ->
            "Finalizing..."
        lower.contains("synth") || lower.contains("sampl") || lower.contains("generat") || lower.contains("diffus") || lower.contains("infer") || lower.contains("decod") ->
            "Synthesizing..."
        lower.contains("compos") || lower.contains("prepar") || lower.contains("queu") || lower.contains("load") || lower.contains("init") || lower.contains("connect") ->
            "Composing..."
        else -> if (raw.endsWith("...")) raw else "$raw..."
    }
}

fun formatAudioDurationSeconds(totalSeconds: Int): String {
    val clamped = totalSeconds.coerceAtLeast(0)
    val mins = clamped / 60
    val secs = clamped % 60
    return String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
}

fun formatAudioDurationMs(durationMs: Long): String {
    return formatAudioDurationSeconds((durationMs.coerceAtLeast(0L) / 1000L).toInt())
}

object MozartUrlHelper {
    fun resolveAudioUrl(serverRoot: String, track: MozartTrackItem): String {
        val raw = track.audioUrl.trim()
        if (raw.isNotEmpty()) {
            return resolvePathOrUrl(serverRoot, raw)
        }
        val cleanRoot = RonovaServerClient.normalizeServerBaseUrl(serverRoot)
        val effectiveJobId = track.jobId?.takeIf { it.isNotBlank() } ?: track.id
        if (cleanRoot.isBlank() || effectiveJobId.isBlank()) return ""
        return "$cleanRoot/api/mozart/audio/${effectiveJobId.trim()}"
    }

    fun resolvePathOrUrl(serverRoot: String, rawPathOrUrl: String): String {
        val cleanRaw = rawPathOrUrl.trim()
        if (cleanRaw.isEmpty()) return ""
        if (cleanRaw.startsWith("http://", ignoreCase = true) ||
            cleanRaw.startsWith("https://", ignoreCase = true)
        ) {
            return cleanRaw
        }
        val cleanRoot = RonovaServerClient.normalizeServerBaseUrl(serverRoot)
        if (cleanRoot.isBlank()) return cleanRaw
        val normalizedPath = if (cleanRaw.startsWith("/")) cleanRaw else "/$cleanRaw"
        return "$cleanRoot$normalizedPath"
    }
}

object MozartJsonParser {

    fun parseProposal(dataPayload: String): MozartProposal? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty()) return null
        val jsonCandidate = if (trimmed.startsWith("\"")) {
            runCatching { JSONTokener(trimmed).nextValue()?.toString()?.trim() }.getOrNull().orEmpty()
        } else {
            trimmed
        }
        if (!jsonCandidate.startsWith("{")) return null
        return runCatching {
            parseProposalObject(JSONObject(jsonCandidate))
        }.getOrNull()
    }

    fun parseProposalObject(root: JSONObject): MozartProposal? {
        val unwrappedMozart = root.optJSONObject("mozart_proposal")
            ?: root.optString("mozart_proposal", "").trim().takeIf { it.startsWith("{") }?.let { raw ->
                runCatching { JSONObject(raw) }.getOrNull()
            }
        val dataObj = root.optJSONObject("data")
        val unwrappedData = dataObj?.optJSONObject("mozart_proposal")
            ?: dataObj?.optJSONObject("proposal")
        val obj = unwrappedMozart
            ?: root.optJSONObject("proposal")
            ?: unwrappedData
            ?: dataObj
            ?: root
        val wasWrapped = unwrappedMozart != null ||
            unwrappedData != null ||
            (root.has("proposal") && isMozartProposalJson(obj))

        val prompt = readString(obj, "prompt", "description", "music_prompt", "caption") ?: ""
        val lyrics = readString(obj, "lyrics", "lyric", "vocals_lyrics") ?: ""
        val tags = readString(obj, "tags", "style", "genre", "styles") ?: ""
        val modelId = readString(obj, "model_id", "modelId", "music_model_id")
        val explicitModelName = readString(obj, "model", "music_model", "model_name", "modelName")
        val model = explicitModelName ?: modelId ?: "acestep-v1.5-xl-turbo"
        val resolvedModelId = modelId ?: explicitModelName?.takeIf { !it.equals("Auto", ignoreCase = true) }

        val durationSeconds = readInt(
            obj,
            "duration_sec",
            "duration",
            "duration_seconds",
            "durationSeconds",
            "durationSec",
            "length_seconds",
            "audio_duration"
        )?.takeIf { it > 0 } ?: 60
        val bpm = readInt(obj, "bpm", "tempo")?.takeIf { it > 0 }
        val instrumental = if (isInstrumentalLyricsMarker(lyrics)) {
            true
        } else {
            when {
                obj.has("instrumental") && !obj.isNull("instrumental") -> obj.optBoolean("instrumental", false)
                obj.has("vocals") && !obj.isNull("vocals") -> !obj.optBoolean("vocals", true)
                obj.has("has_vocals") && !obj.isNull("has_vocals") -> !obj.optBoolean("has_vocals", true)
                else -> false
            }
        }
        val hasMusicMarkers = obj.has("bpm") ||
            obj.has("duration_sec") ||
            obj.has("duration") ||
            obj.has("duration_seconds") ||
            obj.has("instrumental") ||
            obj.has("lyrics") ||
            readString(obj, "mode", "type", "tool").equals("music", ignoreCase = true) ||
            readString(obj, "tool").equals("mozart_prepare", ignoreCase = true)
        val hasContentFields = prompt.isNotBlank() || lyrics.isNotBlank() || tags.isNotBlank()
        if (!wasWrapped && (!hasMusicMarkers || !hasContentFields)) {
            return null
        }

        return MozartProposal(
            proposalId = readString(obj, "proposal_id", "proposalId", "id") ?: UUID.randomUUID().toString(),
            model = model,
            modelId = resolvedModelId,
            prompt = prompt,
            lyrics = lyrics,
            tags = tags,
            durationSeconds = durationSeconds,
            bpm = bpm,
            instrumental = instrumental,
            steps = readInt(obj, "steps", "infer_step", "num_steps")?.takeIf { it > 0 },
            cfgScale = readFloat(obj, "cfg_scale", "cfgScale", "guidance_scale", "cfg"),
            seed = readLong(obj, "seed"),
            filename = readString(obj, "filename", "file_name", "output_name") ?: "mozart_track.wav"
        )
    }

    fun extractMozartProposal(messageContent: String): MozartProposal? {
        return extractAndStripMozartProposal(messageContent)?.proposal
    }

    fun extractAndStripMozartProposal(
        messageContent: String,
        stripIncompleteStreamingBlock: Boolean = false
    ): ExtractedMozartProposal? {
        if (messageContent.isBlank()) return null

        val fenceRegex = Regex("```[ \\t]*([a-zA-Z0-9_-]*)[ \\t]*\\r?\\n([\\s\\S]*?)```")
        for (match in fenceRegex.findAll(messageContent)) {
            val lang = match.groupValues[1].trim().lowercase()
            if (lang.isNotEmpty() && lang != "json" && lang != "json5" && lang != "javascript") {
                continue
            }
            val inner = match.groupValues[2]
            for (range in findBalancedJsonObjectRanges(inner)) {
                val slice = inner.substring(range.first, range.last + 1)
                val obj = runCatching { JSONObject(slice) }.getOrNull() ?: continue
                if (!isMozartProposalJson(obj)) continue
                val parsed = parseProposalObject(obj) ?: continue
                val cleaned = removeSpanAndNormalize(messageContent, match.range.first, match.range.last)
                return ExtractedMozartProposal(proposal = parsed, cleanedDisplayText = cleaned)
            }
        }

        if (messageContent.contains("mozart_proposal", ignoreCase = true) ||
            messageContent.contains("mozart_prepare", ignoreCase = true) ||
            ((messageContent.contains("\"bpm\"") ||
                messageContent.contains("\"duration_sec\"") ||
                messageContent.contains("\"instrumental\"")) &&
                messageContent.contains("\"prompt\""))
        ) {
            for (range in findBalancedJsonObjectRanges(messageContent)) {
                val slice = messageContent.substring(range.first, range.last + 1)
                val obj = runCatching { JSONObject(slice) }.getOrNull() ?: continue
                if (!isMozartProposalJson(obj)) continue
                val parsed = parseProposalObject(obj) ?: continue
                val cleaned = removeSpanAndNormalize(messageContent, range.first, range.last)
                return ExtractedMozartProposal(proposal = parsed, cleanedDisplayText = cleaned)
            }
        }

        if (stripIncompleteStreamingBlock) {
            val unclosedFenceStart = findUnclosedMozartFenceStart(messageContent)
            if (unclosedFenceStart >= 0) {
                return null
            }
        }

        return null
    }

    fun stripMozartProposalBlock(
        messageContent: String,
        stripIncompleteStreamingBlock: Boolean = false
    ): String {
        val extracted = extractAndStripMozartProposal(
            messageContent = messageContent,
            stripIncompleteStreamingBlock = stripIncompleteStreamingBlock
        )
        if (extracted != null) return extracted.cleanedDisplayText
        if (stripIncompleteStreamingBlock) {
            val unclosedFenceStart = findUnclosedMozartFenceStart(messageContent)
            if (unclosedFenceStart >= 0) {
                return messageContent.substring(0, unclosedFenceStart)
                    .replace(Regex("\\n{3,}"), "\n\n")
                    .trim()
            }
        }
        return messageContent
    }

    private fun isMozartProposalJson(root: JSONObject): Boolean {
        if (root.has("mozart_proposal")) return true
        val candidate = root.optJSONObject("data")
            ?: root.optJSONObject("proposal")
            ?: root
        if (candidate.has("mozart_proposal")) return true
        val toolName = readString(candidate, "tool", "name")
        if (toolName.equals("mozart_prepare", ignoreCase = true)) return true
        val mode = readString(candidate, "mode", "type", "kind")
        if (mode.equals("music", ignoreCase = true) || mode.equals("mozart", ignoreCase = true)) {
            return true
        }
        val hasMusicFields = candidate.has("bpm") ||
            candidate.has("duration_sec") ||
            candidate.has("duration") ||
            candidate.has("duration_seconds") ||
            candidate.has("instrumental") ||
            candidate.has("lyrics")
        val hasPromptOrModel = candidate.has("prompt") || candidate.has("model") || candidate.has("model_id")
        return hasMusicFields && hasPromptOrModel
    }

    fun parseProgress(dataPayload: String): MozartProgress? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val obj = root.optJSONObject("progress") ?: root.optJSONObject("data") ?: root
            val jobId = readString(root, "job_id", "jobId", "task_id", "id")
                ?: readString(obj, "job_id", "jobId", "task_id", "id")
            val stageRaw = readString(obj, "stage", "phase", "message", "label", "status")
            val rawPercent = readFloat(obj, "percent", "progress", "pct")
            val percent = when {
                rawPercent == null -> 0
                rawPercent in 0.0f..1.0f && !obj.has("percent") -> (rawPercent * 100f).roundToInt()
                else -> rawPercent.roundToInt()
            }.coerceIn(0, 100)
            val step = readInt(obj, "step", "current_step")?.takeIf { it > 0 }
            val totalSteps = readInt(obj, "total_steps", "max_steps")?.takeIf { it > 0 }
            if (stageRaw == null && rawPercent == null && step == null && jobId == null) {
                return@runCatching null
            }
            MozartProgress(
                stage = normalizeMozartStageLabel(stageRaw),
                percent = percent,
                step = step,
                totalSteps = totalSteps,
                jobId = jobId
            )
        }.getOrNull()
    }

    fun parseJobStatus(jsonString: String): MozartActiveJobStatus? {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            parseJobStatusObject(JSONObject(trimmed))
        }.getOrNull()
    }

    fun parseJobStatusObject(root: JSONObject): MozartActiveJobStatus {
        val obj = root.optJSONObject("job") ?: root.optJSONObject("data") ?: root
        val jobId = readString(obj, "job_id", "jobId", "task_id", "id")
            ?: readString(root, "job_id", "jobId", "task_id")
        val stage = readString(obj, "stage", "phase", "message", "label")
        val rawPercent = readFloat(obj, "percent", "progress", "pct")
        val percent = when {
            rawPercent == null -> 0
            rawPercent in 0.0f..1.0f && !obj.has("percent") -> (rawPercent * 100f).roundToInt()
            else -> rawPercent.roundToInt()
        }.coerceIn(0, 100)
        val step = readInt(obj, "step", "current_step")?.takeIf { it > 0 }
        val totalSteps = readInt(obj, "total_steps", "max_steps")?.takeIf { it > 0 }

        val parsedTrack = obj.optJSONObject("result")?.let { parseTrackObject(it) }
            ?: obj.optJSONObject("track")?.let { parseTrackObject(it) }
            ?: obj.optJSONObject("audio")?.let { parseTrackObject(it) }
            ?: if (obj.has("audio_url") || obj.has("audioUrl") || obj.has("file_url")) {
                parseTrackObject(obj)
            } else {
                null
            }

        val rawStatus = readString(obj, "status", "state")?.lowercase()
        val status = when {
            rawStatus in setOf("running", "queued", "pending", "processing", "in_progress", "composing", "synthesizing", "finalizing", "started", "active") ->
                MozartServerJobStatus.RUNNING
            rawStatus in setOf("completed", "complete", "done", "finished", "succeeded", "success", "ready") ->
                MozartServerJobStatus.COMPLETED
            rawStatus in setOf("cancelled", "canceled", "aborted", "stopped") ->
                MozartServerJobStatus.CANCELLED
            rawStatus in setOf("failed", "error") ->
                MozartServerJobStatus.FAILED
            rawStatus in setOf("idle", "none") ->
                MozartServerJobStatus.IDLE
            obj.optBoolean("cancelled", false) || obj.optBoolean("canceled", false) ->
                MozartServerJobStatus.CANCELLED
            obj.optBoolean("completed", false) || parsedTrack != null ->
                MozartServerJobStatus.COMPLETED
            obj.optBoolean("running", false) || obj.optBoolean("active", false) || !jobId.isNullOrBlank() ->
                MozartServerJobStatus.RUNNING
            else -> MozartServerJobStatus.IDLE
        }

        val resolvedTrack = if (status == MozartServerJobStatus.COMPLETED && parsedTrack == null && !jobId.isNullOrBlank()) {
            val statusLyrics = readString(obj, "lyrics") ?: ""
            val statusInst = if (isInstrumentalLyricsMarker(statusLyrics)) {
                true
            } else if (obj.has("instrumental") && !obj.isNull("instrumental")) {
                obj.optBoolean("instrumental", true)
            } else {
                false
            }
            MozartTrackItem(
                id = jobId,
                jobId = jobId,
                audioUrl = "/api/mozart/audio/$jobId",
                prompt = readString(obj, "prompt") ?: "",
                model = readString(obj, "model") ?: "",
                durationSeconds = readInt(obj, "duration_sec", "duration", "duration_seconds", "durationSeconds") ?: 60,
                bpm = readInt(obj, "bpm"),
                instrumental = statusInst,
                lyrics = statusLyrics
            )
        } else {
            parsedTrack?.let { tr ->
                if (tr.jobId.isNullOrBlank() && !jobId.isNullOrBlank()) tr.copy(jobId = jobId) else tr
            }
        }

        val errMsg = readString(obj, "error", "error_message", "detail")
            ?: if (status == MozartServerJobStatus.FAILED) readString(obj, "message") else null

        return MozartActiveJobStatus(
            jobId = jobId,
            status = status,
            stage = stage,
            percent = percent,
            step = step,
            totalSteps = totalSteps,
            track = resolvedTrack,
            errorMessage = errMsg
        )
    }

    fun parseTrackItem(dataPayload: String): MozartTrackItem? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            parseTrackObject(JSONObject(trimmed))
        }.getOrNull()
    }

    fun parseTrackObject(root: JSONObject): MozartTrackItem? {
        val obj = root.optJSONObject("track")
            ?: root.optJSONObject("audio")
            ?: root.optJSONObject("result")
            ?: root.optJSONObject("data")
            ?: root
        val jobId = readString(obj, "job_id", "jobId", "task_id") ?: readString(root, "job_id", "jobId")
        val explicitId = readString(obj, "id", "track_id", "trackId") ?: jobId
        val explicitUrl = readString(obj, "audio_url", "audioUrl", "file_url", "url", "path")
        val id = explicitId ?: explicitUrl?.substringAfterLast('/')?.substringBefore('?')?.takeIf { it.isNotBlank() }
            ?: return null
        val audioUrl = explicitUrl ?: "/api/mozart/audio/${jobId ?: id}"
        val metaObj = obj.optJSONObject("metadata") ?: obj.optJSONObject("meta") ?: obj
        val lyrics = readString(obj, "lyrics") ?: readString(metaObj, "lyrics") ?: ""
        val instrumental = if (isInstrumentalLyricsMarker(lyrics)) {
            true
        } else {
            when {
                obj.has("instrumental") && !obj.isNull("instrumental") -> obj.optBoolean("instrumental", false)
                metaObj.has("instrumental") && !metaObj.isNull("instrumental") -> metaObj.optBoolean("instrumental", false)
                else -> false
            }
        }
        val peaks = parseFloatList(obj.opt("waveform") ?: obj.opt("peaks") ?: metaObj.opt("waveform"))

        return MozartTrackItem(
            id = id,
            jobId = jobId ?: id,
            audioUrl = audioUrl,
            prompt = readString(obj, "prompt", "title") ?: readString(metaObj, "prompt", "title") ?: "",
            model = readString(obj, "model") ?: readString(metaObj, "model") ?: "",
            durationSeconds = readInt(obj, "duration_sec", "duration", "duration_seconds", "durationSeconds")
                ?: readInt(metaObj, "duration_sec", "duration", "duration_seconds", "durationSeconds") ?: 60,
            bpm = readInt(obj, "bpm") ?: readInt(metaObj, "bpm"),
            instrumental = instrumental,
            lyrics = lyrics,
            seed = readLong(obj, "seed") ?: readLong(metaObj, "seed"),
            createdAt = readString(obj, "created_at", "createdAt"),
            timestampMs = readLong(obj, "timestamp_ms", "timestampMs") ?: System.currentTimeMillis(),
            waveformPeaks = peaks
        )
    }

    fun parseTracksList(jsonString: String): List<MozartTrackItem> {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("tracks")
                    ?: root.optJSONArray("audio")
                    ?: root.optJSONArray("items")
                    ?: root.optJSONArray("data")
                    ?: JSONArray()
            }
            buildList {
                for (i in 0 until array.length()) {
                    val itemObj = array.optJSONObject(i) ?: continue
                    parseTrackObject(itemObj)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseEngineStatus(jsonString: String): MozartEngineStatus? {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val obj = root.optJSONObject("mozart")
                ?: root.optJSONObject("engine")
                ?: root.optJSONObject("data")
                ?: root
            val available = parseStringList(obj.opt("models") ?: obj.opt("available_models"))
            val activeModel = readString(obj, "active_model", "activeModel", "model", "default_model")
                ?: available.firstOrNull().orEmpty()
            val modelsDir = readString(obj, "models_dir", "modelsDir", "model_dir", "path") ?: ""
            val device = readString(obj, "device", "compute_device", "accelerator") ?: "Auto"
            val readyFlag = when {
                obj.has("ready") && !obj.isNull("ready") -> obj.optBoolean("ready", false)
                obj.has("is_ready") && !obj.isNull("is_ready") -> obj.optBoolean("is_ready", false)
                obj.has("available") && !obj.isNull("available") -> obj.optBoolean("available", false)
                else -> readString(obj, "status", "state")?.lowercase() in setOf("ready", "ok", "online", "running", "available", "idle")
            }
            val engineName = readString(obj, "engine", "engine_name", "name") ?: "Mozart"
            MozartEngineStatus(
                isReady = readyFlag || activeModel.isNotBlank() || modelsDir.isNotBlank(),
                device = device,
                modelsDir = modelsDir,
                activeModel = activeModel,
                availableModels = available,
                engineName = engineName
            )
        }.getOrNull()
    }

    private fun findBalancedJsonObjectRanges(input: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var idx = 0
        while (idx < input.length) {
            if (input[idx] == '{') {
                var depth = 0
                var inString = false
                var escaped = false
                var endIdx = -1
                var j = idx
                while (j < input.length) {
                    val ch = input[j]
                    if (inString) {
                        if (escaped) {
                            escaped = false
                        } else if (ch == '\\') {
                            escaped = true
                        } else if (ch == '"') {
                            inString = false
                        }
                    } else {
                        when (ch) {
                            '"' -> inString = true
                            '{' -> depth += 1
                            '}' -> {
                                depth -= 1
                                if (depth == 0) {
                                    endIdx = j
                                    break
                                }
                            }
                        }
                    }
                    j++
                }
                if (endIdx != -1) {
                    ranges.add(idx..endIdx)
                    idx = endIdx + 1
                    continue
                }
            }
            idx++
        }
        return ranges
    }

    private fun removeSpanAndNormalize(source: String, startInclusive: Int, endInclusive: Int): String {
        val before = source.substring(0, startInclusive.coerceIn(0, source.length))
        val after = source.substring((endInclusive + 1).coerceIn(0, source.length))
        return (before + "\n" + after)
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun findUnclosedMozartFenceStart(text: String): Int {
        val lastOpen = text.lastIndexOf("```")
        if (lastOpen < 0) return -1
        val tail = text.substring(lastOpen)
        val hasClosing = tail.indexOf("```", startIndex = 3) >= 0
        if (hasClosing) return -1
        val looksLikeMozart = tail.contains("mozart_proposal", ignoreCase = true) ||
            tail.contains("mozart_prepare", ignoreCase = true) ||
            tail.contains("\"bpm\"") ||
            tail.contains("\"duration_sec\"") ||
            tail.contains("\"instrumental\"")
        return if (looksLikeMozart) lastOpen else -1
    }

    private fun readString(obj: JSONObject, vararg keys: String): String? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.optString(key, "").trim()
                if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                    return value
                }
            }
        }
        return null
    }

    private fun readInt(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            when (val raw = obj.opt(key)) {
                is Number -> return raw.toInt()
                is String -> {
                    val trimmed = raw.trim()
                    val intVal = trimmed.toIntOrNull() ?: trimmed.toDoubleOrNull()?.toInt()
                    if (intVal != null) return intVal
                }
            }
        }
        return null
    }

    private fun readLong(obj: JSONObject, vararg keys: String): Long? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            when (val raw = obj.opt(key)) {
                is Number -> return raw.toLong()
                is String -> raw.trim().toLongOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun readFloat(obj: JSONObject, vararg keys: String): Float? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            when (val raw = obj.opt(key)) {
                is Number -> return raw.toFloat()
                is String -> raw.trim().toFloatOrNull()?.let { return it }
            }
        }
        return null
    }

    private fun parseFloatList(raw: Any?): List<Float> {
        if (raw !is JSONArray) return emptyList()
        return buildList {
            for (i in 0 until raw.length()) {
                when (val v = raw.opt(i)) {
                    is Number -> add(v.toFloat().coerceIn(0.05f, 1.0f))
                    is String -> v.trim().toFloatOrNull()?.let { add(it.coerceIn(0.05f, 1.0f)) }
                }
            }
        }
    }

    private fun parseStringList(raw: Any?): List<String> {
        if (raw == null || raw == JSONObject.NULL) return emptyList()
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    when (val item = raw.opt(i)) {
                        is String -> item.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }?.let { add(it) }
                        is JSONObject -> readString(item, "name", "id", "title", "model_id")?.let { add(it) }
                    }
                }
            }.distinct()
            is String -> raw.split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                .distinct()
            else -> emptyList()
        }
    }
}

fun extractMozartProposal(messageContent: String): MozartProposal? =
    MozartJsonParser.extractMozartProposal(messageContent)

fun extractAndStripMozartProposal(
    messageContent: String,
    stripIncompleteStreamingBlock: Boolean = false
): ExtractedMozartProposal? =
    MozartJsonParser.extractAndStripMozartProposal(
        messageContent = messageContent,
        stripIncompleteStreamingBlock = stripIncompleteStreamingBlock
    )

fun stripMozartProposalBlock(
    messageContent: String,
    stripIncompleteStreamingBlock: Boolean = false
): String =
    MozartJsonParser.stripMozartProposalBlock(
        messageContent = messageContent,
        stripIncompleteStreamingBlock = stripIncompleteStreamingBlock
    )
