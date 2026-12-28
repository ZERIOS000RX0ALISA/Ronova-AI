package com.example.domain.safety

import org.json.JSONObject

enum class SafetyMode(
    val wireValue: String,
    val displayLabel: String,
    val description: String
) {
    KIDS(
        wireValue = "kids",
        displayLabel = "Kids Mode",
        description = "Strict family-safe filtering across Chat and Collam. PIN required to exit."
    ),
    STANDARD(
        wireValue = "standard",
        displayLabel = "Standard",
        description = "Balanced safety filtering for everyday Chat and Studio image generation."
    ),
    NSFW(
        wireValue = "nsfw",
        displayLabel = "NSFW (18+)",
        description = "Unlocks mature creative generation. Protected by your Safety PIN."
    );

    companion object {
        fun fromRaw(raw: String?): SafetyMode {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return when (clean) {
                "kids", "kid", "child", "children" -> KIDS
                "nsfw", "adult", "18+", "unrestricted" -> NSFW
                "standard", "normal", "default" -> STANDARD
                else -> STANDARD
            }
        }
    }
}

enum class SafetyAction {
    BLOCK,
    SANITIZE_COLLAM,
    UNKNOWN;

    companion object {
        fun fromRaw(raw: String?): SafetyAction {
            val normalized = raw?.trim()
                ?.replace("-", "")
                ?.replace("_", "")
                ?.lowercase()
                .orEmpty()
            return when {
                normalized == "block" || normalized == "blocked" -> BLOCK
                normalized == "sanitizecollam" || normalized == "sanitize" -> SANITIZE_COLLAM
                else -> UNKNOWN
            }
        }
    }
}

data class SafetyStatusResponse(
    val mode: SafetyMode = SafetyMode.STANDARD,
    val hasPin: Boolean = false,
    val selfSafety: Boolean = true
)

data class SafetyEvent(
    val actionRaw: String,
    val action: SafetyAction,
    val reason: String = "",
    val title: String = "",
    val message: String = "",
    val canUnlockWithPin: Boolean = false,
    val showSupportResources: Boolean = false,
    val sanitizedPrompt: String? = null
) {
    val isBlock: Boolean
        get() = action == SafetyAction.BLOCK || (action == SafetyAction.UNKNOWN && (showSupportResources || canUnlockWithPin))

    val isSanitizeCollam: Boolean
        get() = action == SafetyAction.SANITIZE_COLLAM

    val effectiveTitle: String
        get() = title.trim().ifEmpty {
            when {
                showSupportResources -> "You Are Not Alone — Support Is Available"
                isSanitizeCollam -> "Prompt Adjusted for Safety"
                else -> "Request Blocked by Safety Policy"
            }
        }

    val effectiveMessage: String
        get() = message.trim().ifEmpty {
            when {
                showSupportResources ->
                    "If you are going through a difficult moment or feeling overwhelmed, confidential help and support services are available."
                isSanitizeCollam -> SAFETY_DEFAULT_SANITIZED_NOTICE
                else -> "This request cannot be completed under the current safety settings."
            }
        }
}

const val SAFETY_DEFAULT_SANITIZED_NOTICE =
    "Prompt automatically adjusted to avoid graphic violence"

object SafetyJsonParser {

    fun parseStatusResponse(rawJson: String): SafetyStatusResponse? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            val inner = obj.optJSONObject("status") ?: obj.optJSONObject("safety") ?: obj
            val modeRaw = inner.optString("mode", "").ifBlank {
                inner.optString("safety_mode", "")
            }
            val hasPin = when {
                inner.has("has_pin") -> inner.optBoolean("has_pin", false)
                inner.has("hasPin") -> inner.optBoolean("hasPin", false)
                else -> false
            }
            val selfSafety = when {
                inner.has("self_safety") -> inner.optBoolean("self_safety", true)
                inner.has("selfSafety") -> inner.optBoolean("selfSafety", true)
                else -> true
            }
            SafetyStatusResponse(
                mode = SafetyMode.fromRaw(modeRaw),
                hasPin = hasPin,
                selfSafety = selfSafety
            )
        }.getOrNull()
    }

    fun parseSafetyEvent(rawJson: String): SafetyEvent? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val obj = JSONObject(trimmed)
            parseSafetyEventObject(obj)
        }.getOrNull()
    }

    fun parseSafetyEventObject(obj: JSONObject): SafetyEvent? {
        val nested = obj.optJSONObject("safety_event")
            ?: obj.optJSONObject("safetyEvent")
            ?: obj.optJSONObject("detail")?.takeIf { looksLikeSafetyObject(it) }
            ?: obj.optJSONObject("error")?.takeIf { looksLikeSafetyObject(it) }
        val target = nested ?: obj

        val hasExplicitWrapper = nested != null ||
            obj.optString("event", "").equals("safety_event", ignoreCase = true) ||
            obj.optString("type", "").equals("safety_event", ignoreCase = true)

        if (!hasExplicitWrapper && !looksLikeSafetyObject(target)) {
            return null
        }

        val actionRaw = target.optString("action", "").trim().ifBlank {
            obj.optString("action", "").trim()
        }
        val action = SafetyAction.fromRaw(actionRaw)
        val reason = target.optString("reason", "").trim()
        val title = target.optString("title", "").trim()
        val message = target.optString("message", "").trim().ifBlank {
            target.optString("detail", "").trim()
        }
        val rawShowSupport = when {
            target.has("show_support_resources") -> target.optBoolean("show_support_resources", false)
            target.has("showSupportResources") -> target.optBoolean("showSupportResources", false)
            else -> false
        }
        val isCrisisReason = reason.equals("self_safety_crisis", ignoreCase = true) ||
            reason.contains("self_safety", ignoreCase = true) ||
            reason.contains("self_harm", ignoreCase = true) ||
            reason.contains("crisis", ignoreCase = true)
        val showSupportResources = rawShowSupport || isCrisisReason
        // Safety invariant: never offer PIN unlock when crisis/support resources are triggered
        val rawCanUnlock = when {
            target.has("can_unlock_with_pin") -> target.optBoolean("can_unlock_with_pin", false)
            target.has("canUnlockWithPin") -> target.optBoolean("canUnlockWithPin", false)
            else -> false
        }
        val canUnlockWithPin = rawCanUnlock && !showSupportResources
        val sanitizedPrompt = target.optString("sanitized_prompt", "").trim()
            .ifBlank { target.optString("sanitizedPrompt", "").trim() }
            .takeIf { it.isNotEmpty() }

        if (action == SafetyAction.UNKNOWN && title.isEmpty() && message.isEmpty() && reason.isEmpty()) {
            return null
        }

        val resolvedAction = if (action == SafetyAction.UNKNOWN && showSupportResources) {
            SafetyAction.BLOCK
        } else {
            action
        }

        return SafetyEvent(
            actionRaw = actionRaw.ifBlank { resolvedAction.name },
            action = resolvedAction,
            reason = reason,
            title = title,
            message = message,
            canUnlockWithPin = canUnlockWithPin,
            showSupportResources = showSupportResources,
            sanitizedPrompt = sanitizedPrompt
        )
    }

    fun parseErrorDetail(rawBody: String?): String? {
        val trimmed = rawBody?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        if (!trimmed.startsWith("{")) return trimmed
        return runCatching {
            val obj = JSONObject(trimmed)
            val detailObj = obj.optJSONObject("detail")
            val errorObj = obj.optJSONObject("error")
            listOf(
                obj.optString("message", ""),
                obj.optString("detail", "").takeIf { detailObj == null }.orEmpty(),
                detailObj?.optString("message", "").orEmpty(),
                errorObj?.optString("message", "").orEmpty(),
                obj.optString("error", "").takeIf { errorObj == null }.orEmpty()
            ).firstOrNull { it.isNotBlank() }?.trim()
        }.getOrNull()
    }

    fun sanitizeUserSafetyError(rawDetail: String?, fallback: String): String {
        val clean = rawDetail?.trim().orEmpty()
        if (clean.isEmpty()) return fallback
        val lower = clean.lowercase()
        return if (
            lower.contains("/api/safety/pin") ||
            lower.contains("must be configured") ||
            lower.contains("no safety pin") ||
            lower.contains("pin is not set") ||
            lower.contains("pin not configured") ||
            lower.contains("no pin configured")
        ) {
            "Please set a 4–6 digit Safety PIN first in Set / Change Safety PIN."
        } else {
            clean
        }
    }

    private fun looksLikeSafetyObject(obj: JSONObject): Boolean {
        if (obj.has("action")) {
            val action = SafetyAction.fromRaw(obj.optString("action", ""))
            if (action != SafetyAction.UNKNOWN) return true
        }
        val reason = obj.optString("reason", "")
        if (reason.equals("self_safety_crisis", ignoreCase = true) ||
            reason.contains("self_safety", ignoreCase = true) ||
            reason.contains("self_harm", ignoreCase = true)
        ) {
            return true
        }
        return obj.has("can_unlock_with_pin") ||
            obj.has("canUnlockWithPin") ||
            obj.has("show_support_resources") ||
            obj.has("showSupportResources") ||
            (obj.has("action") && (obj.has("title") || obj.has("message") || obj.has("reason")))
    }
}
