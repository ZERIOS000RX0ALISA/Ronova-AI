package com.example.domain.collam

import android.util.Log
import com.example.diagnostics.LogCategory
import com.example.diagnostics.LogLevel
import com.example.diagnostics.RonovaLogManager
import com.example.domain.safety.SafetyEvent
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID
import kotlin.math.roundToInt

enum class CollamMode(val wireValue: String, val label: String) {
    T2I("t2i", "T2I"),
    I2I("i2i", "I2I");

    companion object {
        fun fromRaw(raw: String?): CollamMode {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return if (clean == "i2i" || clean == "img2img" || clean == "image_to_image" || clean == "edit") {
                I2I
            } else {
                T2I
            }
        }
    }
}

data class CollamUploadResult(
    val refId: String,
    val url: String? = null,
    val width: Int? = null,
    val height: Int? = null
)

data class CollamProposal(
    val proposalId: String = UUID.randomUUID().toString(),
    val mode: CollamMode = CollamMode.T2I,
    val model: String = "Auto",
    val modelId: String? = null,
    val loras: List<String> = emptyList(),
    val prompt: String = "",
    val negativePrompt: String = "",
    val strength: Float = 0.55f,
    val width: Int = 576,
    val height: Int = 768,
    val steps: Int = 20,
    val cfgScale: Float? = null,
    val seed: Long? = null,
    val sampling: String = "euler_a",
    val filename: String = "collam_output.png",
    val refImageId: String? = null,
    val sourceImageUrl: String? = null
) {
    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("proposal_id", proposalId)
            put("mode", mode.wireValue)
            put("model", model)
            modelId?.takeIf { it.isNotBlank() }?.let { put("model_id", it) }
            if (loras.isNotEmpty()) {
                val arr = JSONArray()
                loras.forEach { arr.put(it) }
                put("loras", arr)
            }
            put("prompt", prompt)
            put("negative_prompt", negativePrompt)
            put("strength", strength.toDouble())
            put("width", width)
            put("height", height)
            put("steps", steps)
            cfgScale?.let { put("cfg_scale", it.toDouble()) }
            seed?.let { put("seed", it) }
            put("sampling", sampling)
            put("filename", filename)
            refImageId?.takeIf { it.isNotBlank() }?.let {
                put("init_img_id", it)
                put("ref_id", it)
            }
            sourceImageUrl?.let { put("source_image_url", it) }
        }
    }
}

data class ExtractedCollamProposal(
    val proposal: CollamProposal,
    val cleanedDisplayText: String
)

data class CollamProgress(
    val stage: String = "Generating...",
    val percent: Int = 0,
    val jobIndex: Int? = null,
    val jobTotal: Int? = null,
    val step: Int? = null,
    val totalSteps: Int? = null,
    val jobId: String? = null
)

private val PARENTHESIZED_STEP_REGEX = Regex("\\(\\s*(\\d{1,4})\\s*/\\s*(\\d{1,4})\\s*\\)")
private val INLINE_STEP_REGEX = Regex("\\b(\\d{1,4})\\s*/\\s*(\\d{1,4})\\b")

internal fun extractCollamStepPair(stage: String?): Pair<Int, Int>? {
    if (stage.isNullOrBlank()) return null
    val lower = stage.lowercase()
    if (lower.contains("queuing image") || lower.contains("job ")) {
        val parensOnly = PARENTHESIZED_STEP_REGEX.find(stage) ?: return null
        val step = parensOnly.groupValues[1].toIntOrNull() ?: return null
        val total = parensOnly.groupValues[2].toIntOrNull() ?: return null
        return if (step > 0 && total > 0 && step <= total) step to total else null
    }
    val parenMatch = PARENTHESIZED_STEP_REGEX.find(stage)
    if (parenMatch != null) {
        val step = parenMatch.groupValues[1].toIntOrNull()
        val total = parenMatch.groupValues[2].toIntOrNull()
        if (step != null && total != null && step > 0 && total > 0 && step <= total) {
            return step to total
        }
    }
    val hasSamplingHint = lower.contains("sampl") ||
        lower.contains("step") ||
        lower.contains("denois") ||
        lower.contains("generat") ||
        lower.contains("render") ||
        lower.contains("draw") ||
        stage.contains("رسم")
    if (hasSamplingHint) {
        val inlineMatch = INLINE_STEP_REGEX.find(stage)
        if (inlineMatch != null) {
            val step = inlineMatch.groupValues[1].toIntOrNull()
            val total = inlineMatch.groupValues[2].toIntOrNull()
            if (step != null && total != null && step > 0 && total > 0 && step <= total) {
                return step to total
            }
        }
    }
    return null
}

internal fun isNonSamplingCollamStage(stage: String?): Boolean {
    if (stage.isNullOrBlank()) return false
    val lower = stage.lowercase()
    return lower.contains("vae") ||
        lower.contains("decod") ||
        lower.contains("ram") ||
        lower.contains("free") ||
        lower.contains("unload") ||
        lower.contains("load") ||
        lower.contains("model") ||
        lower.contains("prepar") ||
        lower.contains("connect") ||
        lower.contains("queu") ||
        lower.contains("upscal") ||
        lower.contains("complete") ||
        lower.contains("saving") ||
        stage.contains("فك الضغط") ||
        stage.contains("تجهيز") ||
        stage.contains("تحضير") ||
        stage.contains("تحميل") ||
        stage.contains("تفريغ")
}

internal fun cleanCollamStageLabel(stage: String?): String {
    val raw = stage?.trim().orEmpty()
    if (raw.isEmpty()) return "Generating..."
    val normalized = when {
        raw.contains("VAE", ignoreCase = true) || raw.contains("فك الضغط") || raw.contains("تجميل") ->
            "Decoding image (VAE)..."
        raw.contains("رسم") || raw.contains("توليد") -> "Sampling..."
        raw.contains("تجهيز") || raw.contains("تحضير") -> "Preparing..."
        raw.contains("تحميل") -> "Loading model..."
        raw.contains("تفريغ") || raw.contains("ذاكرة") -> "Freeing RAM..."
        else -> raw
    }
    var cleaned = PARENTHESIZED_STEP_REGEX.replace(normalized, " ")
    val hasSamplingHint = cleaned.contains("sampl", ignoreCase = true) ||
        cleaned.contains("step", ignoreCase = true) ||
        cleaned.contains("denois", ignoreCase = true) ||
        cleaned.contains("generat", ignoreCase = true)
    if (hasSamplingHint) {
        cleaned = INLINE_STEP_REGEX.replace(cleaned, " ")
    }
    cleaned = cleaned
        .replace(Regex("\\s+\\.\\.\\."), "...")
        .replace(Regex("\\.{4,}"), "...")
        .replace(Regex("\\s{2,}"), " ")
        .trim()
        .trimEnd('-', ':')
        .trim()
    return cleaned.ifBlank { "Generating..." }
}

internal fun formatCollamProgressBadge(
    stage: String,
    percent: Int,
    step: Int?,
    totalSteps: Int?
): String {
    if (step != null && totalSteps != null && step > 0 && totalSteps > 0) {
        return "$step/$totalSteps"
    }
    val clampedPercent = percent.coerceIn(0, 100)
    if (clampedPercent > 0) {
        return "$clampedPercent%"
    }
    val lower = stage.lowercase()
    return when {
        lower.contains("vae") || lower.contains("decod") -> "VAE"
        lower.contains("ram") || lower.contains("free") || lower.contains("unload") -> "RAM"
        lower.contains("load") || lower.contains("model") -> "Load"
        lower.contains("upscal") -> "4x"
        else -> "Init"
    }
}

enum class StudioImageCategory(val filterQuery: String?, val label: String) {
    ALL(null, "All"),
    GENERATED("generated", "Generated"),
    UPSCALED("upscaled", "Upscaled"),
    AUDIO("audio", "Audio")
}

data class StudioImageItem(
    val id: String,
    val imageUrl: String,
    val thumbnailUrl: String? = null,
    val type: String = "generated",
    val mode: String = "T2I",
    val prompt: String = "",
    val negativePrompt: String = "",
    val model: String = "",
    val loras: List<String> = emptyList(),
    val strength: Float? = null,
    val seed: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val scaleFactor: String? = null,
    val refImageId: String? = null,
    val sourceImageId: String? = null,
    val sourceImageUrl: String? = null,
    val createdAt: String? = null,
    val timestampMs: Long = System.currentTimeMillis()
) {
    val isI2I: Boolean
        get() = mode.equals("I2I", ignoreCase = true) ||
            mode.equals("img2img", ignoreCase = true) ||
            !refImageId.isNullOrBlank() ||
            !sourceImageId.isNullOrBlank() ||
            !sourceImageUrl.isNullOrBlank()

    val isUpscaled: Boolean
        get() = type.equals("upscaled", ignoreCase = true) ||
            type.contains("upscale", ignoreCase = true) ||
            !scaleFactor.isNullOrBlank()

    fun formattedDimensions(): String? {
        val w = width ?: return null
        val h = height ?: return null
        if (w <= 0 || h <= 0) return null
        return "$w × $h"
    }

    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("image_url", imageUrl)
            thumbnailUrl?.let { put("thumbnail_url", it) }
            put("type", type)
            put("mode", mode)
            put("prompt", prompt)
            put("negative_prompt", negativePrompt)
            put("model", model)
            if (loras.isNotEmpty()) {
                val arr = JSONArray()
                loras.forEach { arr.put(it) }
                put("loras", arr)
            }
            strength?.let { put("strength", it.toDouble()) }
            seed?.let { put("seed", it) }
            width?.let { put("width", it) }
            height?.let { put("height", it) }
            scaleFactor?.let { put("scale", it) }
            refImageId?.let { put("ref_id", it) }
            sourceImageId?.let { put("source_image_id", it) }
            sourceImageUrl?.let { put("source_image_url", it) }
            createdAt?.let { put("created_at", it) }
            put("timestamp_ms", timestampMs)
        }
    }
}

enum class CollamServerJobStatus {
    RUNNING,
    COMPLETED,
    CANCELLED,
    FAILED,
    IDLE
}

data class CollamActiveJobStatus(
    val jobId: String? = null,
    val status: CollamServerJobStatus = CollamServerJobStatus.IDLE,
    val chatId: String? = null,
    val stage: String? = null,
    val percent: Int = 0,
    val step: Int? = null,
    val totalSteps: Int? = null,
    val jobIndex: Int? = null,
    val jobTotal: Int? = null,
    val results: List<StudioImageItem> = emptyList(),
    val errorMessage: String? = null
) {
    fun toCollamProgress(): CollamProgress? {
        val hasProgress = !stage.isNullOrBlank() || percent > 0 || (step ?: 0) > 0
        if (!hasProgress) return null
        return CollamProgress(
            stage = stage?.takeIf { it.isNotBlank() } ?: "Generating...",
            percent = percent,
            jobIndex = jobIndex,
            jobTotal = jobTotal,
            step = step,
            totalSteps = totalSteps,
            jobId = jobId
        )
    }
}

sealed interface CollamStreamEvent {
    data object Heartbeat : CollamStreamEvent
    data class Progress(val progress: CollamProgress) : CollamStreamEvent
    data class Result(val image: StudioImageItem) : CollamStreamEvent
    data class Safety(val event: SafetyEvent) : CollamStreamEvent
    data class Cancelled(val message: String? = null) : CollamStreamEvent
    data class Error(val message: String) : CollamStreamEvent
    data object Done : CollamStreamEvent
}

enum class CollamExecutionKind {
    GENERATE,
    UPSCALE
}

data class CollamJobState(
    val jobId: String,
    val serverJobId: String? = null,
    val conversationId: String? = null,
    val anchorMessageId: String? = null,
    val kind: CollamExecutionKind = CollamExecutionKind.GENERATE,
    val isRunning: Boolean = false,
    val isCancelled: Boolean = false,
    val startedAtMs: Long? = null,
    val progress: CollamProgress = CollamProgress(stage = "Preparing...", percent = 0),
    val results: List<StudioImageItem> = emptyList(),
    val errorMessage: String? = null,
    val safetyEvent: SafetyEvent? = null,
    val sanitizedNotice: String? = null,
    val sourceProposal: CollamProposal? = null,
    val sourceImage: StudioImageItem? = null
)

object CollamUrlHelper {
    fun resolveImageUrl(serverBaseUrl: String, imageIdOrUrl: String?): String {
        val cleanInput = imageIdOrUrl?.trim().orEmpty()
        if (cleanInput.isEmpty()) return ""
        if (cleanInput.startsWith("http://", ignoreCase = true) ||
            cleanInput.startsWith("https://", ignoreCase = true) ||
            cleanInput.startsWith("data:", ignoreCase = true)
        ) {
            return cleanInput
        }
        val base = com.example.domain.ronova.RonovaServerClient.normalizeServerBaseUrl(serverBaseUrl)
        if (base.isEmpty()) return ""
        return if (cleanInput.startsWith("/")) {
            "$base$cleanInput"
        } else {
            "$base/api/studio/images/$cleanInput"
        }
    }

    fun resolveStudioImageUrl(serverBaseUrl: String, item: StudioImageItem): String {
        val raw = item.imageUrl.takeIf { it.isNotBlank() } ?: "/api/studio/images/${item.id}"
        return resolveImageUrl(serverBaseUrl, raw)
    }

    fun resolveStudioThumbnailUrl(serverBaseUrl: String, item: StudioImageItem): String {
        val raw = item.thumbnailUrl?.takeIf { it.isNotBlank() }
            ?: item.imageUrl.takeIf { it.isNotBlank() }
            ?: "/api/studio/images/${item.id}"
        return resolveImageUrl(serverBaseUrl, raw)
    }

    fun resolveSourceRefUrl(serverBaseUrl: String, item: StudioImageItem): String? {
        val explicit = item.sourceImageUrl?.takeIf { it.isNotBlank() }
        if (explicit != null) return resolveImageUrl(serverBaseUrl, explicit).takeIf { it.isNotBlank() }
        val sourceId = item.sourceImageId?.takeIf { it.isNotBlank() }
        if (sourceId != null) return resolveImageUrl(serverBaseUrl, "/api/studio/images/$sourceId").takeIf { it.isNotBlank() }
        val refId = item.refImageId?.takeIf { it.isNotBlank() } ?: return null
        val base = com.example.domain.ronova.RonovaServerClient.normalizeServerBaseUrl(serverBaseUrl)
        return if (base.isEmpty()) null else "$base/api/collam/uploads/$refId"
    }
}

object CollamJsonParser {
    fun parseUploadResult(jsonString: String): CollamUploadResult? {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            val refId = readString(obj, "ref_id", "refId", "id", "image_id") ?: return@runCatching null
            CollamUploadResult(
                refId = refId,
                url = readString(obj, "url", "image_url", "imageUrl"),
                width = readInt(obj, "width"),
                height = readInt(obj, "height")
            )
        }.getOrNull()
    }

    fun parseProposal(dataPayload: String): CollamProposal? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty()) return null
        val jsonCandidate = if (trimmed.startsWith("\"")) {
            runCatching { JSONTokener(trimmed).nextValue()?.toString()?.trim() }.getOrNull().orEmpty()
        } else {
            trimmed
        }
        if (!jsonCandidate.startsWith("{")) {
            logProposalParseError("Non-JSON collam_proposal payload: ${trimmed.take(120)}")
            return null
        }
        return try {
            parseProposalObject(JSONObject(jsonCandidate)).also { parsed ->
                if (parsed == null) {
                    logProposalParseError("Empty or unrecognized collam_proposal object: ${jsonCandidate.take(160)}")
                }
            }
        } catch (e: Exception) {
            logProposalParseError("Failed to parse collam_proposal JSON: ${e.message}", e)
            null
        }
    }

    fun parseProposalObject(root: JSONObject): CollamProposal? {
        val unwrappedCollam = root.optJSONObject("collam_proposal")
            ?: root.optString("collam_proposal", "").trim().takeIf { it.startsWith("{") }?.let { raw ->
                runCatching { JSONObject(raw) }.onFailure { err ->
                    logProposalParseError("Failed to parse stringified collam_proposal: ${err.message}", err)
                }.getOrNull()
            }
        val dataObj = root.optJSONObject("data")
        val unwrappedDataCollam = dataObj?.optJSONObject("collam_proposal")
            ?: dataObj?.optJSONObject("proposal")
        val obj = unwrappedCollam
            ?: root.optJSONObject("proposal")
            ?: unwrappedDataCollam
            ?: dataObj
            ?: root
        val wasWrapped = unwrappedCollam != null ||
            root.has("proposal") ||
            unwrappedDataCollam != null

        val prompt = readString(obj, "prompt", "positive_prompt", "positivePrompt", "positive") ?: ""
        val modelId = readString(obj, "model_id", "modelId", "checkpoint_id")
        val explicitModelName = readString(obj, "model", "checkpoint", "model_name", "modelName")
        val model = explicitModelName ?: modelId ?: "Auto"
        val resolvedModelId = modelId ?: explicitModelName?.takeIf { !it.equals("Auto", ignoreCase = true) }
        val rawMode = readString(obj, "mode", "generation_mode", "type")
        val refId = readString(
            obj,
            "init_img_id",
            "initImgId",
            "ref_image_id",
            "refImageId",
            "ref_id",
            "refId",
            "source_ref_id",
            "image_ref"
        )
        val sourceImageUrl = readString(obj, "source_image_url", "sourceImageUrl", "init_image_url", "init_img_url")
        val mode = if (rawMode != null) {
            CollamMode.fromRaw(rawMode)
        } else if (!refId.isNullOrBlank() || !sourceImageUrl.isNullOrBlank()) {
            CollamMode.I2I
        } else {
            CollamMode.T2I
        }
        if (!wasWrapped && prompt.isBlank() && model == "Auto" && rawMode == null) {
            return null
        }
        val proposalId = readString(obj, "proposal_id", "proposalId", "id") ?: UUID.randomUUID().toString()
        val negativePrompt = readString(obj, "negative_prompt", "negativePrompt", "neg_prompt", "negative") ?: ""
        val loras = parseStringList(obj.opt("loras") ?: obj.opt("lora"))
        val strength = (readFloat(obj, "strength", "denoise", "denoising_strength", "init_strength") ?: 0.55f)
            .coerceIn(0.20f, 0.95f)
        val width = readInt(obj, "width", "w")?.takeIf { it > 0 } ?: 576
        val height = readInt(obj, "height", "h")?.takeIf { it > 0 } ?: 768
        val steps = readInt(obj, "steps", "num_steps")?.takeIf { it > 0 } ?: 20
        val cfgScale = readFloat(obj, "cfg_scale", "cfgScale", "cfg", "guidance_scale")
        val sampling = readString(obj, "sampling", "sampler", "sampler_name", "scheduler") ?: "euler_a"
        val filename = readString(obj, "filename", "file_name", "output_name") ?: "collam_output.png"
        return CollamProposal(
            proposalId = proposalId,
            mode = mode,
            model = model,
            modelId = resolvedModelId,
            loras = loras,
            prompt = prompt,
            negativePrompt = negativePrompt,
            strength = strength,
            width = width,
            height = height,
            steps = steps,
            cfgScale = cfgScale,
            seed = readLong(obj, "seed"),
            sampling = sampling,
            filename = filename,
            refImageId = refId,
            sourceImageUrl = sourceImageUrl
        )
    }

    fun extractCollamProposal(messageContent: String): CollamProposal? {
        return extractAndStripCollamProposal(messageContent)?.proposal
    }

    fun extractAndStripCollamProposal(
        messageContent: String,
        stripIncompleteStreamingBlock: Boolean = false
    ): ExtractedCollamProposal? {
        if (messageContent.isBlank()) return null

        // 1. Check fenced markdown code blocks (```json ... ``` or ``` ... ```)
        val fenceRegex = Regex("```[ \\t]*([a-zA-Z0-9_-]*)[ \\t]*\\r?\\n([\\s\\S]*?)```")
        for (match in fenceRegex.findAll(messageContent)) {
            val lang = match.groupValues[1].trim().lowercase()
            if (lang.isNotEmpty() && lang != "json" && lang != "json5" && lang != "javascript") {
                continue
            }
            val inner = match.groupValues[2]
            val jsonRanges = findBalancedJsonObjectRanges(inner)
            for (range in jsonRanges) {
                val slice = inner.substring(range.first, range.last + 1)
                val obj = runCatching { JSONObject(slice) }.getOrNull() ?: continue
                if (!isCollamProposalJson(obj)) continue
                val parsed = parseProposalObject(obj) ?: continue
                val cleaned = removeSpanAndNormalize(messageContent, match.range.first, match.range.last)
                return ExtractedCollamProposal(proposal = parsed, cleanedDisplayText = cleaned)
            }
        }

        // 2. Fallback: raw standalone/inline JSON object in message text
        if (messageContent.contains("collam_proposal", ignoreCase = true) ||
            (messageContent.contains("\"mode\"") &&
                (messageContent.contains("\"model_id\"") || messageContent.contains("\"prompt\"")))
        ) {
            for (range in findBalancedJsonObjectRanges(messageContent)) {
                val slice = messageContent.substring(range.first, range.last + 1)
                val obj = runCatching { JSONObject(slice) }.getOrNull() ?: continue
                if (!isCollamProposalJson(obj)) continue
                val parsed = parseProposalObject(obj) ?: continue
                val cleaned = removeSpanAndNormalize(messageContent, range.first, range.last)
                return ExtractedCollamProposal(proposal = parsed, cleanedDisplayText = cleaned)
            }
        }

        // 3. Optional live streaming guard: hide unclosed ```json {"collam_proposal": ... fence while tokens arrive
        if (stripIncompleteStreamingBlock) {
            val unclosedFenceStart = findUnclosedCollamFenceStart(messageContent)
            if (unclosedFenceStart >= 0) {
                val trimmed = messageContent.substring(0, unclosedFenceStart).replace(Regex("\\n{3,}"), "\n\n").trim()
                if (trimmed != messageContent) {
                    // Return null proposal because JSON isn't complete yet; caller uses stripCollamProposalBlock for display text
                    return null
                }
            }
        }

        return null
    }

    fun stripCollamProposalBlock(
        messageContent: String,
        stripIncompleteStreamingBlock: Boolean = false
    ): String {
        val extracted = extractAndStripCollamProposal(
            messageContent = messageContent,
            stripIncompleteStreamingBlock = stripIncompleteStreamingBlock
        )
        if (extracted != null) return extracted.cleanedDisplayText
        if (stripIncompleteStreamingBlock) {
            val unclosedFenceStart = findUnclosedCollamFenceStart(messageContent)
            if (unclosedFenceStart >= 0) {
                return messageContent.substring(0, unclosedFenceStart)
                    .replace(Regex("\\n{3,}"), "\n\n")
                    .trim()
            }
        }
        return messageContent
    }

    private fun isCollamProposalJson(root: JSONObject): Boolean {
        if (root.has("collam_proposal") || root.has("proposal")) return true
        val candidate = root.optJSONObject("data") ?: root
        if (candidate.has("collam_proposal") || candidate.has("proposal")) return true
        val modeRaw = readString(candidate, "mode", "generation_mode")
        val hasCollamMode = modeRaw != null && (
            modeRaw.equals("t2i", ignoreCase = true) ||
                modeRaw.equals("i2i", ignoreCase = true) ||
                modeRaw.equals("txt2img", ignoreCase = true) ||
                modeRaw.equals("img2img", ignoreCase = true)
            )
        val hasCollamFields = candidate.has("model_id") ||
            candidate.has("prompt") ||
            candidate.has("negative_prompt") ||
            candidate.has("init_img_id") ||
            candidate.has("sampling")
        return hasCollamMode && hasCollamFields
    }

    private fun findBalancedJsonObjectRanges(input: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var i = 0
        while (i < input.length) {
            if (input[i] == '{') {
                val end = findMatchingClosingBrace(input, i)
                if (end > i) {
                    ranges.add(i..end)
                    i = end + 1
                    continue
                }
            }
            i++
        }
        return ranges
    }

    private fun findMatchingClosingBrace(input: String, openIndex: Int): Int {
        var depth = 0
        var inString = false
        var escapeNext = false
        for (i in openIndex until input.length) {
            val ch = input[i]
            if (escapeNext) {
                escapeNext = false
                continue
            }
            if (ch == '\\' && inString) {
                escapeNext = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') {
                    depth++
                } else if (ch == '}') {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return -1
    }

    private fun findUnclosedCollamFenceStart(text: String): Int {
        val openFenceRegex = Regex("```[ \\t]*(?:json|json5|javascript)?[ \\t]*\\r?\\n", RegexOption.IGNORE_CASE)
        val matches = openFenceRegex.findAll(text).toList()
        if (matches.isEmpty()) return -1
        val lastOpen = matches.last()
        val afterOpen = text.substring(lastOpen.range.last + 1)
        if (afterOpen.contains("```")) return -1
        val hasCollamHint = afterOpen.contains("collam_proposal", ignoreCase = true) ||
            (afterOpen.contains("\"mode\"") && afterOpen.contains("\"model_id\""))
        return if (hasCollamHint) lastOpen.range.first else -1
    }

    private fun removeSpanAndNormalize(source: String, startInclusive: Int, endInclusive: Int): String {
        val before = source.substring(0, startInclusive)
        val after = if (endInclusive + 1 < source.length) source.substring(endInclusive + 1) else ""
        return (before + after)
            .replace(Regex("[ \\t]+\\r?\\n"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun logProposalParseError(message: String, throwable: Throwable? = null) {
        runCatching {
            if (throwable != null) {
                Log.w("CollamJsonParser", message, throwable)
            } else {
                Log.w("CollamJsonParser", message)
            }
        }
        runCatching {
            RonovaLogManager.getInstance().log(
                level = LogLevel.WARN,
                category = LogCategory.NETWORK,
                eventName = "COLLAM_PROPOSAL_PARSE_FAILED",
                message = message,
                component = "CollamJsonParser"
            )
        }
    }

    fun parseProgress(dataPayload: String): CollamProgress? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            val stage = readString(obj, "stage", "status", "phase", "message", "label") ?: "Generating..."
            val rawPercent = readFloat(obj, "percent", "progress", "pct")
            val percent = when {
                rawPercent == null -> 0
                rawPercent in 0.0f..1.0f && !obj.has("percent") -> (rawPercent * 100f).roundToInt()
                rawPercent in 0.0f..1.0f && obj.opt("percent") is Double && rawPercent <= 1.0f && !stage.contains("1%") -> {
                    val d = obj.optDouble("percent", 0.0)
                    if (d > 0.0 && d < 1.0) (d * 100.0).roundToInt() else d.roundToInt()
                }
                else -> rawPercent.roundToInt()
            }.coerceIn(0, 100)
            val jsonStep = readInt(obj, "step", "current_step")
            val jsonTotalSteps = readInt(obj, "total_steps", "max_steps")
                ?: if (jsonStep != null) readInt(obj, "steps") else null
            val extractedPair = if (jsonStep == null || jsonTotalSteps == null || jsonStep <= 0 || jsonTotalSteps <= 0) {
                extractCollamStepPair(stage)
            } else {
                null
            }
            val step = jsonStep?.takeIf { it > 0 } ?: extractedPair?.first ?: jsonStep
            val totalSteps = jsonTotalSteps?.takeIf { it > 0 } ?: extractedPair?.second ?: jsonTotalSteps
            val resolvedPercent = if (percent == 0 && step != null && totalSteps != null && step > 0 && totalSteps > 0) {
                ((step.toFloat() / totalSteps.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
            } else {
                percent
            }
            val jobId = readString(obj, "job_id", "jobId", "task_id")
            CollamProgress(
                stage = stage,
                percent = resolvedPercent,
                jobIndex = readInt(obj, "job_index", "jobIndex", "current_job", "index"),
                jobTotal = readInt(obj, "job_total", "jobTotal", "total_jobs", "count"),
                step = step,
                totalSteps = totalSteps,
                jobId = jobId
            )
        }.getOrNull()
    }

    fun parseActiveJobStatus(
        jsonString: String,
        targetJobId: String? = null,
        targetChatId: String? = null
    ): CollamActiveJobStatus? {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val jobsArray = root.optJSONArray("jobs") ?: root.optJSONArray("active_jobs")
            if (jobsArray != null) {
                val parsedList = buildList {
                    for (i in 0 until jobsArray.length()) {
                        val entry = jobsArray.optJSONObject(i) ?: continue
                        parseSingleActiveJobObject(entry)?.let { add(it) }
                    }
                }
                if (parsedList.isEmpty()) {
                    return@runCatching CollamActiveJobStatus(status = CollamServerJobStatus.IDLE)
                }
                val matchById = targetJobId?.takeIf { it.isNotBlank() }?.let { wanted ->
                    parsedList.firstOrNull { it.jobId == wanted }
                }
                val matchByChat = targetChatId?.takeIf { it.isNotBlank() }?.let { wantedChat ->
                    parsedList.lastOrNull { it.chatId == wantedChat && it.status != CollamServerJobStatus.IDLE }
                }
                return@runCatching matchById
                    ?: matchByChat
                    ?: parsedList.firstOrNull { it.status == CollamServerJobStatus.RUNNING }
                    ?: parsedList.last()
            }

            if (root.has("active") && !root.optBoolean("active", false) &&
                !root.has("job") && !root.has("results") && !root.has("result") && !root.has("image")
            ) {
                val explicitStatus = readString(root, "status", "state")
                if (explicitStatus == null || explicitStatus.equals("idle", ignoreCase = true)) {
                    return@runCatching CollamActiveJobStatus(status = CollamServerJobStatus.IDLE)
                }
            }

            val obj = root.optJSONObject("job")
                ?: root.optJSONObject("active_job")
                ?: root.optJSONObject("data")
                ?: root
            parseSingleActiveJobObject(obj) ?: CollamActiveJobStatus(status = CollamServerJobStatus.IDLE)
        }.getOrNull()
    }

    private fun parseSingleActiveJobObject(obj: JSONObject): CollamActiveJobStatus? {
        val jobId = readString(obj, "job_id", "jobId", "task_id", "id")
        val chatId = readString(obj, "chat_id", "chatId", "conversation_id")
        val stage = readString(obj, "stage", "phase", "message", "label")
        val rawPercent = readFloat(obj, "percent", "progress", "pct")
        val percent = when {
            rawPercent == null -> 0
            rawPercent in 0.0f..1.0f && !obj.has("percent") -> (rawPercent * 100f).roundToInt()
            rawPercent in 0.0f..1.0f && obj.opt("percent") is Double && rawPercent <= 1.0f && !(stage?.contains("1%") == true) -> {
                val d = obj.optDouble("percent", 0.0)
                if (d > 0.0 && d < 1.0) (d * 100.0).roundToInt() else d.roundToInt()
            }
            else -> rawPercent.roundToInt()
        }.coerceIn(0, 100)

        val jsonStep = readInt(obj, "step", "current_step")
        val jsonTotalSteps = readInt(obj, "total_steps", "max_steps")
            ?: if (jsonStep != null) readInt(obj, "steps") else null
        val extractedPair = if (jsonStep == null || jsonTotalSteps == null || jsonStep <= 0 || jsonTotalSteps <= 0) {
            extractCollamStepPair(stage)
        } else {
            null
        }
        val step = jsonStep?.takeIf { it > 0 } ?: extractedPair?.first ?: jsonStep
        val totalSteps = jsonTotalSteps?.takeIf { it > 0 } ?: extractedPair?.second ?: jsonTotalSteps
        val resolvedPercent = if (percent == 0 && step != null && totalSteps != null && step > 0 && totalSteps > 0) {
            ((step.toFloat() / totalSteps.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
        } else {
            percent
        }

        val parsedResults = buildList {
            val arr = obj.optJSONArray("results") ?: obj.optJSONArray("images")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val itemObj = arr.optJSONObject(i) ?: continue
                    parseStudioImageObject(itemObj)?.let { add(it) }
                }
            }
            val single = obj.optJSONObject("result") ?: obj.optJSONObject("image")
            if (single != null) {
                parseStudioImageObject(single)?.let { add(it) }
            }
            if (isEmpty() && (obj.has("image_url") || obj.has("imageUrl") || obj.has("url"))) {
                parseStudioImageObject(obj)?.let { add(it) }
            }
        }.distinctBy { it.id }

        val rawStatus = readString(obj, "status", "state")?.lowercase()
        val status = when {
            rawStatus in setOf("running", "queued", "pending", "processing", "in_progress", "sampling", "started", "active") ->
                CollamServerJobStatus.RUNNING
            rawStatus in setOf("completed", "complete", "done", "finished", "succeeded", "success") ->
                CollamServerJobStatus.COMPLETED
            rawStatus in setOf("cancelled", "canceled", "aborted", "stopped") ->
                CollamServerJobStatus.CANCELLED
            rawStatus in setOf("failed", "error") ->
                CollamServerJobStatus.FAILED
            rawStatus in setOf("idle", "none") ->
                CollamServerJobStatus.IDLE
            obj.optBoolean("cancelled", false) || obj.optBoolean("canceled", false) ->
                CollamServerJobStatus.CANCELLED
            obj.optBoolean("completed", false) || parsedResults.isNotEmpty() ->
                CollamServerJobStatus.COMPLETED
            obj.optBoolean("running", false) || obj.optBoolean("active", false) ->
                CollamServerJobStatus.RUNNING
            else -> CollamServerJobStatus.IDLE
        }

        val errorMsg = readString(obj, "error", "error_message", "detail")
            ?: if (status == CollamServerJobStatus.FAILED) readString(obj, "message") else null

        return CollamActiveJobStatus(
            jobId = jobId,
            status = status,
            chatId = chatId,
            stage = stage,
            percent = resolvedPercent,
            step = step,
            totalSteps = totalSteps,
            jobIndex = readInt(obj, "job_index", "jobIndex", "current_job", "index"),
            jobTotal = readInt(obj, "job_total", "jobTotal", "total_jobs", "count"),
            results = parsedResults,
            errorMessage = errorMsg
        )
    }

    fun parseStudioImageItem(dataPayload: String): StudioImageItem? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            parseStudioImageObject(JSONObject(trimmed))
        }.getOrNull()
    }

    fun parseStudioImageObject(root: JSONObject): StudioImageItem? {
        val obj = root.optJSONObject("image")
            ?: root.optJSONObject("result")
            ?: root.optJSONObject("data")
            ?: root
        val explicitId = readString(obj, "id", "image_id", "imageId")
        val explicitUrl = readString(obj, "image_url", "imageUrl", "url", "path")
        val id = explicitId ?: explicitUrl?.substringAfterLast('/')?.substringBefore('?')?.takeIf { it.isNotBlank() }
            ?: return null
        val imageUrl = explicitUrl ?: "/api/studio/images/$id"
        val metaObj = obj.optJSONObject("metadata") ?: obj.optJSONObject("meta") ?: obj
        val type = readString(obj, "type", "category", "kind")
            ?: readString(metaObj, "type", "category", "kind")
            ?: if (readString(metaObj, "scale", "upscaler") != null) "upscaled" else "generated"
        val mode = readString(obj, "mode")
            ?: readString(metaObj, "mode")
            ?: if (readString(metaObj, "ref_id", "refId", "source_image_id", "source_image_url") != null) "I2I" else "T2I"

        return StudioImageItem(
            id = id,
            imageUrl = imageUrl,
            thumbnailUrl = readString(obj, "thumbnail_url", "thumbnailUrl", "thumb_url"),
            type = type,
            mode = mode.uppercase(),
            prompt = readString(obj, "prompt") ?: readString(metaObj, "prompt") ?: "",
            negativePrompt = readString(obj, "negative_prompt", "negativePrompt")
                ?: readString(metaObj, "negative_prompt", "negativePrompt") ?: "",
            model = readString(obj, "model") ?: readString(metaObj, "model") ?: "",
            loras = parseStringList(obj.opt("loras") ?: metaObj.opt("loras")),
            strength = readFloat(obj, "strength", "denoise")
                ?: readFloat(metaObj, "strength", "denoise"),
            seed = readLong(obj, "seed") ?: readLong(metaObj, "seed"),
            width = readInt(obj, "width") ?: readInt(metaObj, "width"),
            height = readInt(obj, "height") ?: readInt(metaObj, "height"),
            scaleFactor = readString(obj, "scale", "upscaler", "scale_factor")
                ?: readString(metaObj, "scale", "upscaler", "scale_factor"),
            refImageId = readString(obj, "ref_id", "refId") ?: readString(metaObj, "ref_id", "refId"),
            sourceImageId = readString(obj, "source_image_id", "sourceImageId")
                ?: readString(metaObj, "source_image_id", "sourceImageId"),
            sourceImageUrl = readString(obj, "source_image_url", "sourceImageUrl")
                ?: readString(metaObj, "source_image_url", "sourceImageUrl"),
            createdAt = readString(obj, "created_at", "createdAt"),
            timestampMs = readLong(obj, "timestamp_ms", "timestampMs") ?: System.currentTimeMillis()
        )
    }

    fun parseStudioImagesList(jsonString: String): List<StudioImageItem> {
        val trimmed = jsonString.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val array = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                val root = JSONObject(trimmed)
                root.optJSONArray("images")
                    ?: root.optJSONArray("items")
                    ?: root.optJSONArray("data")
                    ?: JSONArray()
            }
            buildList {
                for (i in 0 until array.length()) {
                    val itemObj = array.optJSONObject(i) ?: continue
                    parseStudioImageObject(itemObj)?.let { add(it) }
                }
            }
        }.getOrDefault(emptyList())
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
                is String -> raw.trim().toIntOrNull()?.let { return it }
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

    private fun parseStringList(raw: Any?): List<String> {
        if (raw == null || raw == JSONObject.NULL) return emptyList()
        return when (raw) {
            is JSONArray -> buildList {
                for (i in 0 until raw.length()) {
                    when (val item = raw.opt(i)) {
                        is String -> item.trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }?.let { add(it) }
                        is JSONObject -> readString(item, "name", "id", "title", "lora", "lora_id", "model_id")?.let { add(it) }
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

fun extractCollamProposal(messageContent: String): CollamProposal? =
    CollamJsonParser.extractCollamProposal(messageContent)

fun extractAndStripCollamProposal(
    messageContent: String,
    stripIncompleteStreamingBlock: Boolean = false
): ExtractedCollamProposal? =
    CollamJsonParser.extractAndStripCollamProposal(
        messageContent = messageContent,
        stripIncompleteStreamingBlock = stripIncompleteStreamingBlock
    )

fun stripCollamProposalBlock(
    messageContent: String,
    stripIncompleteStreamingBlock: Boolean = false
): String =
    CollamJsonParser.stripCollamProposalBlock(
        messageContent = messageContent,
        stripIncompleteStreamingBlock = stripIncompleteStreamingBlock
    )
