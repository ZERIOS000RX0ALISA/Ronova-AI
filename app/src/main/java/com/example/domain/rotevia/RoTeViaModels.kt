package com.example.domain.rotevia

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

object RoTeViaConstants {
    const val BLOCKED_BLACKLIST = "BLOCKED_BLACKLIST"
    const val LAYER_DISABLED = "LAYER_DISABLED"
    const val CANCELLED_BY_KILL_SWITCH = "Cancelled by Kill Switch"
    const val DEFAULT_CONTEXT_SIZE = 8000
    const val DEFAULT_BUFFER_THRESHOLD_CHARS = 2000
    const val DEFAULT_STARTUP_TIMEOUT_SECS = 120
    const val DEFAULT_COMPACTION_TRIGGER_RATIO = 0.78f
    const val DEFAULT_MAX_HANDOFFS = 4
    const val DEFAULT_AGENT_TIMEOUT_SECS = 0
}

enum class RoTeViaReadMode(val wireValue: String) {
    ACCESSIBILITY_TREE("accessibility_tree"),
    OCR("ocr"),
    BOTH("both");

    companion object {
        fun fromRaw(raw: String?): RoTeViaReadMode {
            return entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: BOTH
        }
    }
}

enum class AuditOutcome(val wireValue: String, val label: String) {
    AUTO_READ("auto_read", "Auto Read"),
    APPROVED("approved", "Approved"),
    REJECTED("rejected", "Rejected"),
    BLOCKED_BLACKLIST("blocked_blacklist", "Blocked (Blacklist)"),
    LAYER_DISABLED("layer_disabled", "Layer Disabled"),
    CANCELLED("cancelled", "Cancelled"),
    FAILED("failed", "Failed");

    companion object {
        fun fromRaw(raw: String?): AuditOutcome {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull { it.wireValue == clean } ?: when {
                clean.contains("blacklist") -> BLOCKED_BLACKLIST
                clean.contains("disabled") -> LAYER_DISABLED
                clean.contains("reject") || clean.contains("denied") -> REJECTED
                clean.contains("approv") -> APPROVED
                clean.contains("cancel") -> CANCELLED
                clean.contains("fail") || clean.contains("error") -> FAILED
                else -> AUTO_READ
            }
        }
    }
}

data class CalibratedSendProfile(
    val packageName: String,
    val appLabel: String = "",
    val resourceId: String = "",
    val relX: Float = 0.90f,
    val relY: Float = 0.92f,
    val kbOpenRelX: Float? = null,
    val kbOpenRelY: Float? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    fun resolveNormalizedPoint(isKeyboardOpen: Boolean): Pair<Float, Float> {
        return if (isKeyboardOpen && kbOpenRelX != null && kbOpenRelY != null) {
            kbOpenRelX.coerceIn(0f, 1f) to kbOpenRelY.coerceIn(0f, 1f)
        } else {
            relX.coerceIn(0f, 1f) to relY.coerceIn(0f, 1f)
        }
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("package_name", packageName)
        put("app_label", appLabel)
        put("resource_id", resourceId)
        put("rel_x", relX.toDouble())
        put("rel_y", relY.toDouble())
        if (kbOpenRelX != null) put("kb_open_rel_x", kbOpenRelX.toDouble())
        if (kbOpenRelY != null) put("kb_open_rel_y", kbOpenRelY.toDouble())
        put("updated_at_ms", updatedAtMs)
    }

    companion object {
        fun fromJsonObject(fallbackPkg: String, obj: JSONObject): CalibratedSendProfile? {
            val pkg = obj.optString("package_name", obj.optString("package", fallbackPkg)).trim()
            if (pkg.isEmpty()) return null
            val kbX = if (obj.has("kb_open_rel_x") && !obj.isNull("kb_open_rel_x")) {
                obj.optDouble("kb_open_rel_x").toFloat().takeIf { it.isFinite() }
            } else null
            val kbY = if (obj.has("kb_open_rel_y") && !obj.isNull("kb_open_rel_y")) {
                obj.optDouble("kb_open_rel_y").toFloat().takeIf { it.isFinite() }
            } else null
            return CalibratedSendProfile(
                packageName = pkg,
                appLabel = obj.optString("app_label", pkg),
                resourceId = obj.optString("resource_id", obj.optString("view_id", "")),
                relX = obj.optDouble("rel_x", 0.90).toFloat().coerceIn(0f, 1f),
                relY = obj.optDouble("rel_y", 0.92).toFloat().coerceIn(0f, 1f),
                kbOpenRelX = kbX?.coerceIn(0f, 1f),
                kbOpenRelY = kbY?.coerceIn(0f, 1f),
                updatedAtMs = obj.optLong("updated_at_ms", System.currentTimeMillis())
            )
        }
    }
}

data class BrainSettings(
    val contextSize: Int = RoTeViaConstants.DEFAULT_CONTEXT_SIZE,
    val cachePrompt: Boolean = true,
    val startupTimeoutSecs: Int = RoTeViaConstants.DEFAULT_STARTUP_TIMEOUT_SECS,
    val autoCompaction: Boolean = true,
    val compactionTriggerRatio: Float = RoTeViaConstants.DEFAULT_COMPACTION_TRIGGER_RATIO,
    val maxHandoffs: Int = RoTeViaConstants.DEFAULT_MAX_HANDOFFS,
    val mmprojPaths: Map<String, String> = emptyMap()
)

data class RoTeViaLayerSettings(
    val nativeLayerEnabled: Boolean = true,
    val readLayerEnabled: Boolean = true,
    val authorityLayerEnabled: Boolean = false,
    val bufferThresholdChars: Int = RoTeViaConstants.DEFAULT_BUFFER_THRESHOLD_CHARS,
    val appBlacklist: Set<String> = emptySet(),
    val calibratedActions: Map<String, CalibratedSendProfile> = emptyMap(),
    val autoUnlockEnabled: Boolean = false,
    val agentTimeoutSecs: Int = RoTeViaConstants.DEFAULT_AGENT_TIMEOUT_SECS
)

data class BridgeSettings(
    val imapReadOnlyEnabled: Boolean = false,
    val webToolsEnabled: Boolean = true,
    val mcpEnabled: Boolean = false
)

data class SafetyLayerSettings(
    val autonomyMode: String = "ask",
    val requireWriteApproval: Boolean = true
)

data class RonovaSettings(
    val brain: BrainSettings = BrainSettings(),
    val rotevia: RoTeViaLayerSettings = RoTeViaLayerSettings(),
    val bridges: BridgeSettings = BridgeSettings(),
    val safety: SafetyLayerSettings = SafetyLayerSettings()
) {
    fun toJsonObject(): JSONObject {
        val mmprojObj = JSONObject().apply {
            brain.mmprojPaths.forEach { (model, path) ->
                if (model.isNotBlank() && path.isNotBlank()) put(model, path)
            }
        }
        val calibratedObj = JSONObject().apply {
            rotevia.calibratedActions.forEach { (pkg, profile) ->
                put(pkg, profile.toJsonObject())
            }
        }
        return JSONObject().apply {
            put(
                "brain",
                JSONObject().apply {
                    put("context_size", brain.contextSize.coerceAtLeast(1024))
                    put("cache_prompt", brain.cachePrompt)
                    put("startup_timeout_secs", brain.startupTimeoutSecs.coerceIn(15, 600))
                    put("auto_compaction", brain.autoCompaction)
                    put("compaction_trigger_ratio", brain.compactionTriggerRatio.coerceIn(0.4f, 0.95f).toDouble())
                    put("max_handoffs", brain.maxHandoffs.coerceIn(1, 20))
                    put("mmproj_paths", mmprojObj)
                }
            )
            put(
                "rotevia",
                JSONObject().apply {
                    put("native_layer_enabled", rotevia.nativeLayerEnabled)
                    put("read_layer_enabled", rotevia.readLayerEnabled)
                    put("authority_layer_enabled", rotevia.authorityLayerEnabled)
                    put("buffer_threshold_chars", rotevia.bufferThresholdChars.coerceIn(250, 50_000))
                    put("app_blacklist", JSONArray(rotevia.appBlacklist.toList().sorted()))
                    put("calibrated_actions", calibratedObj)
                    put("auto_unlock_enabled", rotevia.autoUnlockEnabled)
                    put("agent_timeout_secs", rotevia.agentTimeoutSecs.coerceAtLeast(0))
                }
            )
            put(
                "bridges",
                JSONObject().apply {
                    put("imap_read_only_enabled", bridges.imapReadOnlyEnabled)
                    put("web_tools_enabled", bridges.webToolsEnabled)
                    put("mcp_enabled", bridges.mcpEnabled)
                }
            )
            put(
                "safety",
                JSONObject().apply {
                    put("autonomy_mode", if (safety.autonomyMode.equals("auto", ignoreCase = true)) "auto" else "ask")
                    put("require_write_approval", safety.requireWriteApproval)
                }
            )
        }
    }

    companion object {
        fun fromJson(raw: String): RonovaSettings? {
            return mergeFromJson(raw, RonovaSettings())
        }

        fun mergeFromJson(raw: String, fallback: RonovaSettings = RonovaSettings()): RonovaSettings? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
            return runCatching {
                val root = JSONObject(trimmed)
                mergeFromJsonObject(root, fallback)
            }.getOrNull()
        }

        fun fromJsonObject(root: JSONObject): RonovaSettings {
            return mergeFromJsonObject(root, RonovaSettings()) ?: RonovaSettings()
        }

        fun mergeFromJsonObject(
            root: JSONObject,
            fallback: RonovaSettings = RonovaSettings()
        ): RonovaSettings? {
            val hasSettingsPayload = root.has("ronova") ||
                root.has("settings") ||
                root.has("brain") ||
                root.has("rotevia") ||
                root.has("bridges") ||
                root.has("safety") ||
                root.has("app_blacklist") ||
                root.has("agent_timeout_secs")
            if (!hasSettingsPayload) return null

            val ronova = root.optJSONObject("ronova") ?: root.optJSONObject("settings") ?: root
            val brainObj = ronova.optJSONObject("brain") ?: root.optJSONObject("brain")
            val roteviaObj = ronova.optJSONObject("rotevia") ?: root.optJSONObject("rotevia")
            val bridgesObj = ronova.optJSONObject("bridges") ?: root.optJSONObject("bridges")
            val safetyObj = ronova.optJSONObject("safety") ?: root.optJSONObject("safety")

            val mmprojMap = if (brainObj != null && brainObj.has("mmproj_paths") && !brainObj.isNull("mmproj_paths")) {
                linkedMapOf<String, String>().apply {
                    brainObj.optJSONObject("mmproj_paths")?.let { obj ->
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val value = obj.optString(key, "").trim()
                            if (key.isNotBlank() && value.isNotBlank()) put(key, value)
                        }
                    }
                }
            } else {
                fallback.brain.mmprojPaths
            }

            val blacklistSource: Any? = when {
                roteviaObj != null && roteviaObj.has("app_blacklist") && !roteviaObj.isNull("app_blacklist") ->
                    roteviaObj.opt("app_blacklist")
                ronova.has("app_blacklist") && !ronova.isNull("app_blacklist") ->
                    ronova.opt("app_blacklist")
                root.has("app_blacklist") && !root.isNull("app_blacklist") ->
                    root.opt("app_blacklist")
                else -> null
            }
            val blacklist = if (blacklistSource != null) {
                parseStringSet(blacklistSource)
            } else {
                fallback.rotevia.appBlacklist
            }

            val calibrated = if (roteviaObj != null && roteviaObj.has("calibrated_actions") && !roteviaObj.isNull("calibrated_actions")) {
                linkedMapOf<String, CalibratedSendProfile>().apply {
                    roteviaObj.optJSONObject("calibrated_actions")?.let { obj ->
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            val item = obj.optJSONObject(key) ?: continue
                            CalibratedSendProfile.fromJsonObject(key, item)?.let {
                                put(it.packageName, it)
                            }
                        }
                    }
                }
            } else {
                fallback.rotevia.calibratedActions
            }

            val agentTimeoutSecs = when {
                roteviaObj != null && roteviaObj.has("agent_timeout_secs") && !roteviaObj.isNull("agent_timeout_secs") ->
                    roteviaObj.optInt("agent_timeout_secs", fallback.rotevia.agentTimeoutSecs)
                ronova.has("agent_timeout_secs") && !ronova.isNull("agent_timeout_secs") ->
                    ronova.optInt("agent_timeout_secs", fallback.rotevia.agentTimeoutSecs)
                root.has("agent_timeout_secs") && !root.isNull("agent_timeout_secs") ->
                    root.optInt("agent_timeout_secs", fallback.rotevia.agentTimeoutSecs)
                else -> fallback.rotevia.agentTimeoutSecs
            }.coerceAtLeast(0)

            return RonovaSettings(
                brain = BrainSettings(
                    contextSize = if (brainObj != null && brainObj.has("context_size") && !brainObj.isNull("context_size")) {
                        brainObj.optInt("context_size", fallback.brain.contextSize)
                    } else {
                        fallback.brain.contextSize
                    }.coerceAtLeast(1024),
                    cachePrompt = if (brainObj != null && brainObj.has("cache_prompt") && !brainObj.isNull("cache_prompt")) {
                        brainObj.optBoolean("cache_prompt", fallback.brain.cachePrompt)
                    } else {
                        fallback.brain.cachePrompt
                    },
                    startupTimeoutSecs = if (brainObj != null && brainObj.has("startup_timeout_secs") && !brainObj.isNull("startup_timeout_secs")) {
                        brainObj.optInt("startup_timeout_secs", fallback.brain.startupTimeoutSecs)
                    } else {
                        fallback.brain.startupTimeoutSecs
                    }.coerceIn(15, 600),
                    autoCompaction = if (brainObj != null && brainObj.has("auto_compaction") && !brainObj.isNull("auto_compaction")) {
                        brainObj.optBoolean("auto_compaction", fallback.brain.autoCompaction)
                    } else {
                        fallback.brain.autoCompaction
                    },
                    compactionTriggerRatio = if (brainObj != null && brainObj.has("compaction_trigger_ratio") && !brainObj.isNull("compaction_trigger_ratio")) {
                        brainObj.optDouble("compaction_trigger_ratio", fallback.brain.compactionTriggerRatio.toDouble()).toFloat()
                    } else {
                        fallback.brain.compactionTriggerRatio
                    }.coerceIn(0.4f, 0.95f),
                    maxHandoffs = if (brainObj != null && brainObj.has("max_handoffs") && !brainObj.isNull("max_handoffs")) {
                        brainObj.optInt("max_handoffs", fallback.brain.maxHandoffs)
                    } else {
                        fallback.brain.maxHandoffs
                    }.coerceIn(1, 20),
                    mmprojPaths = mmprojMap
                ),
                rotevia = RoTeViaLayerSettings(
                    nativeLayerEnabled = if (roteviaObj != null && roteviaObj.has("native_layer_enabled") && !roteviaObj.isNull("native_layer_enabled")) {
                        roteviaObj.optBoolean("native_layer_enabled", fallback.rotevia.nativeLayerEnabled)
                    } else {
                        fallback.rotevia.nativeLayerEnabled
                    },
                    readLayerEnabled = if (roteviaObj != null && roteviaObj.has("read_layer_enabled") && !roteviaObj.isNull("read_layer_enabled")) {
                        roteviaObj.optBoolean("read_layer_enabled", fallback.rotevia.readLayerEnabled)
                    } else {
                        fallback.rotevia.readLayerEnabled
                    },
                    authorityLayerEnabled = if (roteviaObj != null && roteviaObj.has("authority_layer_enabled") && !roteviaObj.isNull("authority_layer_enabled")) {
                        roteviaObj.optBoolean("authority_layer_enabled", fallback.rotevia.authorityLayerEnabled)
                    } else {
                        fallback.rotevia.authorityLayerEnabled
                    },
                    bufferThresholdChars = if (roteviaObj != null && roteviaObj.has("buffer_threshold_chars") && !roteviaObj.isNull("buffer_threshold_chars")) {
                        roteviaObj.optInt("buffer_threshold_chars", fallback.rotevia.bufferThresholdChars)
                    } else {
                        fallback.rotevia.bufferThresholdChars
                    }.coerceIn(250, 50_000),
                    appBlacklist = blacklist,
                    calibratedActions = calibrated,
                    autoUnlockEnabled = if (roteviaObj != null && roteviaObj.has("auto_unlock_enabled") && !roteviaObj.isNull("auto_unlock_enabled")) {
                        roteviaObj.optBoolean("auto_unlock_enabled", fallback.rotevia.autoUnlockEnabled)
                    } else {
                        fallback.rotevia.autoUnlockEnabled
                    },
                    agentTimeoutSecs = agentTimeoutSecs
                ),
                bridges = BridgeSettings(
                    imapReadOnlyEnabled = if (bridgesObj != null && bridgesObj.has("imap_read_only_enabled") && !bridgesObj.isNull("imap_read_only_enabled")) {
                        bridgesObj.optBoolean("imap_read_only_enabled", fallback.bridges.imapReadOnlyEnabled)
                    } else {
                        fallback.bridges.imapReadOnlyEnabled
                    },
                    webToolsEnabled = if (bridgesObj != null && bridgesObj.has("web_tools_enabled") && !bridgesObj.isNull("web_tools_enabled")) {
                        bridgesObj.optBoolean("web_tools_enabled", fallback.bridges.webToolsEnabled)
                    } else {
                        fallback.bridges.webToolsEnabled
                    },
                    mcpEnabled = if (bridgesObj != null && bridgesObj.has("mcp_enabled") && !bridgesObj.isNull("mcp_enabled")) {
                        bridgesObj.optBoolean("mcp_enabled", fallback.bridges.mcpEnabled)
                    } else {
                        fallback.bridges.mcpEnabled
                    }
                ),
                safety = SafetyLayerSettings(
                    autonomyMode = if (safetyObj != null && safetyObj.has("autonomy_mode") && !safetyObj.isNull("autonomy_mode")) {
                        if (safetyObj.optString("autonomy_mode", fallback.safety.autonomyMode).equals("auto", ignoreCase = true)) "auto" else "ask"
                    } else {
                        fallback.safety.autonomyMode
                    },
                    requireWriteApproval = if (safetyObj != null && safetyObj.has("require_write_approval") && !safetyObj.isNull("require_write_approval")) {
                        safetyObj.optBoolean("require_write_approval", fallback.safety.requireWriteApproval)
                    } else {
                        fallback.safety.requireWriteApproval
                    }
                )
            )
        }

        private fun parseStringSet(rawValue: Any): Set<String> {
            val out = linkedSetOf<String>()
            when (rawValue) {
                is JSONArray -> {
                    for (i in 0 until rawValue.length()) {
                        val pkg = rawValue.optString(i, "").trim()
                        if (pkg.isNotEmpty() && pkg != "null") out.add(pkg)
                    }
                }
                is String -> {
                    rawValue.split(',', '\n', ';')
                        .map { it.trim() }
                        .filter { it.isNotEmpty() }
                        .forEach { out.add(it) }
                }
            }
            return out
        }
    }
}

data class WaitingApprovalPayload(
    val approvalId: String,
    val layer: String = "rotevia_shell",
    val command: String = "",
    val classification: String = "write",
    val reason: String = ""
) {
    companion object {
        fun fromJsonObject(obj: JSONObject): WaitingApprovalPayload? {
            val id = obj.optString("approval_id", obj.optString("id", "")).trim()
            if (id.isEmpty()) return null
            return WaitingApprovalPayload(
                approvalId = id,
                layer = obj.optString("layer", "rotevia_shell").ifBlank { "rotevia_shell" },
                command = obj.optString("command", obj.optString("command_preview", "")),
                classification = obj.optString("classification", "write").ifBlank { "write" },
                reason = obj.optString("reason", obj.optString("approval_reason", ""))
            )
        }
    }
}

sealed class ApproveResult {
    data class Decided(val approved: Boolean, val status: String = "ok") : ApproveResult()
    data class CancelledByKillSwitch(val message: String = RoTeViaConstants.CANCELLED_BY_KILL_SWITCH) : ApproveResult()
    data class Failed(val message: String) : ApproveResult()
}

data class AuditLogEntry(
    val id: String = UUID.randomUUID().toString(),
    val timestamp: String = "",
    val layer: String = "",
    val action: String = "",
    val commandPreview: String = "",
    val classification: String = "read",
    val outcome: AuditOutcome = AuditOutcome.AUTO_READ,
    val detail: String = ""
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("timestamp", timestamp)
        put("layer", layer)
        put("action", action)
        put("command_preview", commandPreview)
        put("classification", classification)
        put("outcome", outcome.wireValue)
        put("detail", detail)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): AuditLogEntry {
            return AuditLogEntry(
                id = obj.optString("id", UUID.randomUUID().toString()),
                timestamp = obj.optString("timestamp", obj.optString("ts", "")),
                layer = obj.optString("layer", "rotevia"),
                action = obj.optString("action", ""),
                commandPreview = obj.optString("command_preview", obj.optString("command", "")),
                classification = obj.optString("classification", "read"),
                outcome = AuditOutcome.fromRaw(obj.optString("outcome", "auto_read")),
                detail = obj.optString("detail", obj.optString("reason", ""))
            )
        }

        fun parseList(raw: String): List<AuditLogEntry> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            return runCatching {
                val arr = if (trimmed.startsWith("[")) {
                    JSONArray(trimmed)
                } else {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("entries")
                        ?: root.optJSONArray("audit")
                        ?: root.optJSONArray("logs")
                        ?: root.optJSONArray("items")
                        ?: JSONArray()
                }
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { add(fromJsonObject(it)) }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

data class ParsedShorthandNote(
    val hour: Int,
    val minute: Int,
    val goal: String,
    val target: String?,
    val payload: String?,
    val inferredExecutionTarget: String
) {
    val timeHhMm: String
        get() = String.format(java.util.Locale.US, "%02d:%02d", hour, minute)
}

object ScheduledNoteParser {
    private val SHORTHAND_REGEX = Regex("""^\s*([0-9٠-٩]{1,2}):([0-9٠-٩]{2})\s+(.+?)\s*$""")
    private val TARGET_REGEX = Regex("""\$([^$]+)\$""")
    private val PAYLOAD_REGEX = Regex("""#([^#]+)#""")

    private val SERVER_KEYWORDS = listOf(
        "imap", "email", "mail", "summary", "digest", "report",
        "ايميل", "بريد", "ملخص", "تقرير"
    )

    fun normalizeDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            when (ch) {
                in '٠'..'٩' -> sb.append(('0'.code + (ch.code - '٠'.code)).toChar())
                in '۰'..'۹' -> sb.append(('0'.code + (ch.code - '۰'.code)).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun parse(rawNote: String): ParsedShorthandNote? {
        val match = SHORTHAND_REGEX.find(rawNote) ?: return null
        val hour = normalizeDigits(match.groupValues[1]).toIntOrNull() ?: return null
        val minute = normalizeDigits(match.groupValues[2]).toIntOrNull() ?: return null
        if (hour !in 0..23 || minute !in 0..59) return null

        val body = match.groupValues[3]
        val target = TARGET_REGEX.find(body)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        val payload = PAYLOAD_REGEX.find(body)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        val goal = body
            .replace(TARGET_REGEX, "")
            .replace(PAYLOAD_REGEX, "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (goal.isEmpty()) return null

        val lowerBody = body.lowercase()
        val inferred = if (SERVER_KEYWORDS.any { lowerBody.contains(it) }) "server" else "device"

        return ParsedShorthandNote(
            hour = hour,
            minute = minute,
            goal = goal,
            target = target,
            payload = payload,
            inferredExecutionTarget = inferred
        )
    }

    fun inferTargetPackage(note: ScheduledNote): String? {
        val text = "${note.rawNote} ${note.goal} ${note.target.orEmpty()}".lowercase()
        return when {
            text.contains("whatsapp") || text.contains("واتساب") || text.contains("واتس") -> "com.whatsapp"
            text.contains("telegram") || text.contains("تيليجرام") || text.contains("تليجرام") -> "org.telegram.messenger"
            text.contains("instagram") || text.contains("انستقرام") || text.contains("انستغرام") -> "com.instagram.android"
            text.contains("sms") || text.contains("رسالة نصية") -> "com.google.android.apps.messaging"
            else -> null
        }
    }
}

data class ScheduledNote(
    val id: String = UUID.randomUUID().toString(),
    val rawNote: String,
    val timeHhMm: String = "",
    val goal: String = "",
    val target: String? = null,
    val payload: String? = null,
    val preApproved: Boolean = false,
    val executionTarget: String = "device",
    val status: String = "scheduled",
    val lastReport: String? = null,
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("raw_note", rawNote)
        put("time_hhmm", timeHhMm)
        put("goal", goal)
        if (!target.isNullOrBlank()) put("target", target)
        if (!payload.isNullOrBlank()) put("payload", payload)
        put("pre_approved", preApproved)
        put("execution_target", executionTarget)
        put("status", status)
        if (!lastReport.isNullOrBlank()) put("last_report", lastReport)
        put("created_at_ms", createdAtMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): ScheduledNote? {
            val raw = obj.optString("raw_note", obj.optString("note", "")).trim()
            val id = obj.optString("id", obj.optString("schedule_id", UUID.randomUUID().toString())).trim()
            if (raw.isEmpty() && id.isEmpty()) return null
            val parsed = ScheduledNoteParser.parse(raw)
            return ScheduledNote(
                id = id.ifEmpty { UUID.randomUUID().toString() },
                rawNote = raw,
                timeHhMm = obj.optString("time_hhmm", obj.optString("time", parsed?.timeHhMm.orEmpty())),
                goal = obj.optString("goal", parsed?.goal ?: raw),
                target = obj.optString("target", "").trim().takeIf { it.isNotEmpty() && it != "null" } ?: parsed?.target,
                payload = obj.optString("payload", "").trim().takeIf { it.isNotEmpty() && it != "null" } ?: parsed?.payload,
                preApproved = obj.optBoolean("pre_approved", false),
                executionTarget = obj.optString(
                    "execution_target",
                    parsed?.inferredExecutionTarget ?: "device"
                ).lowercase().let { if (it == "server") "server" else "device" },
                status = obj.optString("status", "scheduled").ifBlank { "scheduled" },
                lastReport = obj.optString("last_report", obj.optString("report", "")).trim()
                    .takeIf { it.isNotEmpty() && it != "null" },
                createdAtMs = obj.optLong("created_at_ms", System.currentTimeMillis())
            )
        }

        fun parseList(raw: String): List<ScheduledNote> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            return runCatching {
                val arr = if (trimmed.startsWith("[")) {
                    JSONArray(trimmed)
                } else {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("schedules")
                        ?: root.optJSONArray("notes")
                        ?: root.optJSONArray("items")
                        ?: JSONArray()
                }
                buildList {
                    for (i in 0 until arr.length()) {
                        arr.optJSONObject(i)?.let { fromJsonObject(it)?.let(::add) }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

sealed class RoTeViaResult<out T> {
    data class Success<T>(val data: T) : RoTeViaResult<T>()
    data class BlockedBlacklist(val packageName: String, val message: String = RoTeViaConstants.BLOCKED_BLACKLIST) : RoTeViaResult<Nothing>()
    data class LayerDisabled(val layer: String, val message: String = RoTeViaConstants.LAYER_DISABLED) : RoTeViaResult<Nothing>()
    data class Error(val message: String, val code: Int? = null) : RoTeViaResult<Nothing>()
}

class BlacklistedByServerException(
    message: String = RoTeViaConstants.BLOCKED_BLACKLIST
) : java.io.IOException(message)

/**
 * Verifies whether a configured server URL belongs to the local home network
 * (loopback, RFC1918 private LAN, link-local, or `.local` mDNS).
 */
fun isLocalHomeNetworkUrl(baseUrl: String): Boolean {
    val clean = baseUrl.trim()
    if (clean.isEmpty()) return false
    val host = runCatching {
        java.net.URI(if (clean.contains("://")) clean else "http://$clean").host
    }.getOrNull()?.lowercase()?.trim().orEmpty()
    if (host.isEmpty()) return false
    if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host.endsWith(".local")) {
        return true
    }
    val octets = host.split('.')
    if (octets.size == 4) {
        val nums = octets.map { it.toIntOrNull() }
        if (nums.all { it != null && it in 0..255 }) {
            val a = nums[0]!!
            val b = nums[1]!!
            return a == 10 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254) ||
                a == 127
        }
    }
    return false
}
