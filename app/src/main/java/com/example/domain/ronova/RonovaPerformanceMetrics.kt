package com.example.domain.ronova

import com.example.data.model.Message
import org.json.JSONObject
import java.util.Locale

data class MessagePerformanceMetrics(
    val totalDurationMs: Long? = null,
    val tokensPerSecond: Double? = null,
    val modelName: String? = null
) {
    fun hasDisplayableMetric(): Boolean {
        val hasDuration = totalDurationMs != null && totalDurationMs >= 0L
        val hasTps = tokensPerSecond != null && !tokensPerSecond.isNaN() && !tokensPerSecond.isInfinite() && tokensPerSecond > 0.0
        return hasDuration || hasTps
    }

    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            totalDurationMs?.let { put("total_duration_ms", it) }
            tokensPerSecond?.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }?.let {
                put("tokens_per_second", it)
            }
            modelName?.trim()?.takeIf { it.isNotEmpty() }?.let {
                put("model_name", it)
            }
        }
    }

    companion object {
        fun fromJsonObject(obj: JSONObject?): MessagePerformanceMetrics? {
            if (obj == null) return null
            val duration = if (obj.has("total_duration_ms") && !obj.isNull("total_duration_ms")) {
                obj.optLong("total_duration_ms", -1L).takeIf { it >= 0L }
            } else {
                null
            }
            val tps = if (obj.has("tokens_per_second") && !obj.isNull("tokens_per_second")) {
                obj.optDouble("tokens_per_second", -1.0)
                    .takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }
            } else {
                null
            }
            val model = obj.optString("model_name", "")
                .trim()
                .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
            if (duration == null && tps == null && model == null) return null
            return MessagePerformanceMetrics(
                totalDurationMs = duration,
                tokensPerSecond = tps,
                modelName = model
            )
        }
    }
}

object PerformanceMetricsCalculator {
    private const val ANSWER_KEY_PREFIX = "answer:"

    fun answerStorageKey(answerId: String): String = "$ANSWER_KEY_PREFIX$answerId"

    fun computeTokensPerSecond(
        serverPredictedPerSecond: Double?,
        charCount: Int,
        firstTokenTimeMs: Long?,
        endTimeMs: Long,
        streamStartTimeMs: Long? = null
    ): Double? {
        val serverTps = serverPredictedPerSecond?.takeIf {
            !it.isNaN() && !it.isInfinite() && it > 0.0
        }
        if (serverTps != null) return serverTps

        if (firstTokenTimeMs == null || charCount <= 0) return null
        val elapsedMs = if (endTimeMs > firstTokenTimeMs) {
            endTimeMs - firstTokenTimeMs
        } else {
            (streamStartTimeMs?.let { endTimeMs - it } ?: 1L).coerceAtLeast(1L)
        }
        val estimatedTokens = charCount / 4.0
        val tps = estimatedTokens / (elapsedMs / 1000.0)
        return tps.takeIf { !it.isNaN() && !it.isInfinite() && it > 0.0 }
    }

    fun formatElapsedSeconds(totalDurationMs: Long?): String? {
        if (totalDurationMs == null || totalDurationMs < 0L) return null
        return String.format(Locale.US, "%.1fs", totalDurationMs / 1000.0)
    }

    fun formatTokensPerSecond(tokensPerSecond: Double?): String? {
        if (tokensPerSecond == null || tokensPerSecond.isNaN() || tokensPerSecond.isInfinite() || tokensPerSecond <= 0.0) {
            return null
        }
        return String.format(Locale.US, "%.1f t/s", tokensPerSecond)
    }

    fun resolveForAssistantMessage(
        metricsByKey: Map<String, MessagePerformanceMetrics>,
        message: Message
    ): MessagePerformanceMetrics? {
        if (metricsByKey.isEmpty() || message.role != "assistant") return null
        val answers = message.effectiveAnswerHistory
        val activeAnswer = answers.getOrNull(message.clampedActiveAnswerIndex)
        if (activeAnswer != null) {
            metricsByKey[answerStorageKey(activeAnswer.answerId)]?.let { return it }
        }
        if (answers.size <= 1) {
            metricsByKey[message.id]?.let { return it }
        }
        return null
    }
}
