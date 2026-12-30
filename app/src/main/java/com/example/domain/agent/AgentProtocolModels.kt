package com.example.domain.agent

import com.example.domain.rotevia.RoTeViaReadMode
import com.example.domain.rotevia.WaitingApprovalPayload
import org.json.JSONArray
import org.json.JSONObject

enum class AgentSafetyMode(val wireValue: String, val label: String) {
    ASK("ask", "Ask"),
    AUTO("auto", "Auto");

    companion object {
        fun fromRaw(raw: String?): AgentSafetyMode {
            return entries.firstOrNull { it.wireValue.equals(raw?.trim(), ignoreCase = true) } ?: ASK
        }
    }
}

data class InstalledAppInfo(
    val name: String,
    val packageName: String
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("name", name)
        put("package", packageName)
    }
}

data class CompressedUiNode(
    val id: Int,
    val role: String,
    val text: String,
    val desc: String,
    val clickable: Boolean,
    val editable: Boolean,
    val bounds: List<Int>,
    val resourceId: String = ""
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("role", role)
        put("text", text)
        put("desc", desc)
        put("clickable", clickable)
        put("editable", editable)
        put("bounds", JSONArray(bounds))
        if (resourceId.isNotBlank()) {
            put("resource_id", resourceId)
        }
    }
}

data class AgentStartResponse(
    val sessionId: String,
    val visionAvailable: Boolean = false,
    val maxSteps: Int = DEFAULT_MAX_STEPS,
    val status: String = "running",
    val thought: String? = null,
    val message: String? = null
) {
    companion object {
        const val DEFAULT_MAX_STEPS = 15
    }
}

sealed class AgentAction {
    abstract val isUiMutating: Boolean
    abstract fun displayLabel(): String

    data class OpenApp(
        val packageName: String,
        val appName: String? = null
    ) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String {
            val target = appName?.takeIf { it.isNotBlank() } ?: packageName
            return "Open $target"
        }
    }

    data class NativeIntent(
        val kind: String,
        val url: String? = null,
        val phone: String? = null,
        val hour: Int? = null,
        val minute: Int? = null,
        val label: String? = null,
        val settingsTarget: String? = null,
        val query: String? = null
    ) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = when (kind.lowercase()) {
            "url", "browser", "web" -> "Open URL ${url.orEmpty().take(36)}"
            "alarm" -> {
                val h = hour ?: 0
                val m = minute ?: 0
                String.format(java.util.Locale.US, "Set alarm %02d:%02d", h, m)
            }
            "dial", "phone", "call" -> "Open dialer ${phone.orEmpty()}"
            "settings" -> "Open ${settingsTarget?.ifBlank { "system" } ?: "system"} settings"
            else -> "Launch intent ($kind)"
        }
    }

    data class TapNode(val id: Int) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = "Tap #$id"
    }

    data class TapXy(val x: Int, val y: Int) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = "Tap ($x, $y)"
    }

    data class TypeText(
        val id: Int?,
        val text: String,
        val submit: Boolean = false
    ) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String {
            val preview = if (text.length > 24) text.take(24) + "…" else text
            val suffix = if (submit) " + Enter" else ""
            return if (id != null) "Type \"$preview\" into #$id$suffix" else "Type \"$preview\"$suffix"
        }
    }

    data class Scroll(
        val direction: String = "down",
        val id: Int? = null
    ) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = "Scroll ${direction.lowercase()}"
    }

    data class Nav(val target: String) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = "Nav ${target.lowercase()}"
    }

    data class Wait(val ms: Long) : AgentAction() {
        override val isUiMutating: Boolean = false
        override fun displayLabel(): String = "Wait ${ms}ms"
    }

    data class Done(val summary: String? = null) : AgentAction() {
        override val isUiMutating: Boolean = false
        override fun displayLabel(): String = "Done"
    }

    data class RoTeViaNative(
        val action: String,
        val argsJson: String = "{}"
    ) : AgentAction() {
        override val isUiMutating: Boolean = action.equals("open_app", ignoreCase = true) ||
            action.equals("set_alarm_or_timer", ignoreCase = true)
        override fun displayLabel(): String {
            return when (action.trim().lowercase()) {
                "open_app" -> {
                    val appName = runCatching {
                        val obj = JSONObject(argsJson)
                        obj.optNonBlankString("app_name")
                            ?: obj.optNonBlankString("package")
                            ?: obj.optNonBlankString("target")
                    }.getOrNull()
                    if (!appName.isNullOrBlank()) "Open $appName" else "Open App"
                }
                "set_alarm_or_timer" -> "Set Alarm / Timer"
                else -> "Native: $action"
            }
        }
    }

    data class RoTeViaUi(
        val op: String,
        val id: Int? = null,
        val text: String? = null,
        val direction: String? = null,
        val action: String? = null,
        val argsJson: String = "{}"
    ) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = when (op.trim().lowercase()) {
            "click" -> if (id != null) "UI: Click #$id" else "UI: Click"
            "type" -> {
                val raw = text.orEmpty()
                val preview = if (raw.length > 20) raw.take(20) + "…" else raw
                if (id != null) "UI: Type \"$preview\" into #$id" else "UI: Type \"$preview\""
            }
            "swipe" -> "UI: Swipe ${direction.orEmpty().trim().lowercase().ifBlank { "up" }}"
            "global" -> "UI: ${action.orEmpty().trim().lowercase().ifBlank { "back" }.replaceFirstChar { it.uppercase() }}"
            else -> "UI: ${op.ifBlank { "action" }}"
        }
    }

    data class RoTeViaRead(
        val mode: RoTeViaReadMode = RoTeViaReadMode.BOTH,
        val targetArabic: Boolean = false,
        val preferCjk: Boolean = false
    ) : AgentAction() {
        override val isUiMutating: Boolean = false
        override fun displayLabel(): String = "Read (${mode.wireValue})"
    }

    data class RoTeViaShell(
        val command: String,
        val targetPackage: String? = null
    ) : AgentAction() {
        override val isUiMutating: Boolean = true
        override fun displayLabel(): String = "Shell: ${command.take(36)}"
    }

    data class Unknown(
        val rawType: String,
        val rawJson: String
    ) : AgentAction() {
        override val isUiMutating: Boolean = false
        override fun displayLabel(): String = if (rawType.isNotBlank()) rawType else "Unknown action"
    }
}

data class AgentStepResponse(
    val stepId: Int,
    val maxSteps: Int = AgentStartResponse.DEFAULT_MAX_STEPS,
    val thought: String = "",
    val status: String = "running",
    val done: Boolean = false,
    val finalMessage: String? = null,
    val error: String? = null,
    val visionAvailable: Boolean? = null,
    val requiresApproval: Boolean = false,
    val approvalReason: String? = null,
    val waitingApproval: WaitingApprovalPayload? = null,
    val action: AgentAction? = null,
    val rawStepJson: String? = null,
    val isExplicitlyDangerous: Boolean = false
)

enum class AgentStepStatus(val badgeLabel: String) {
    RUNNING("Running"),
    SUCCEEDED("Done"),
    WAITING_APPROVAL("Approval"),
    DENIED("Denied"),
    FAILED("Failed"),
    COMPLETED("Complete")
}

data class AgentStepLogEntry(
    val stepId: Int,
    val thought: String,
    val actionLabel: String,
    val status: AgentStepStatus,
    val detail: String? = null,
    val usedVisionFallback: Boolean = false,
    val timestampMs: Long = System.currentTimeMillis()
)

data class AgentSessionUiState(
    val goal: String = "",
    val safetyMode: AgentSafetyMode = AgentSafetyMode.ASK,
    val isRunning: Boolean = false,
    val isWaitingApproval: Boolean = false,
    val isStopping: Boolean = false,
    val sessionId: String? = null,
    val currentStep: Int = 0,
    val maxSteps: Int = AgentStartResponse.DEFAULT_MAX_STEPS,
    val currentThought: String = "",
    val pendingApprovalActionLabel: String? = null,
    val pendingApprovalReason: String? = null,
    val pendingWaitingApproval: WaitingApprovalPayload? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val finalResult: String? = null,
    val visionAvailable: Boolean = false,
    val logs: List<AgentStepLogEntry> = emptyList()
)

object AgentJsonParser {

    fun parseStartResponse(raw: String): AgentStartResponse? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val sessionId = root.optNonBlankString("session_id")
                ?: root.optNonBlankString("task_id")
                ?: root.optNonBlankString("agent_id")
                ?: root.optNonBlankString("id")
                ?: return@runCatching null
            val visionAvailable = root.optBoolean("vision_available", false) ||
                root.optBoolean("vision_enabled", false)
            val maxSteps = root.optInt("max_steps", AgentStartResponse.DEFAULT_MAX_STEPS)
                .takeIf { it > 0 } ?: AgentStartResponse.DEFAULT_MAX_STEPS
            val status = root.optNonBlankString("status") ?: "running"
            val thought = root.optNonBlankString("thought")
            val message = root.optNonBlankString("message")
            AgentStartResponse(
                sessionId = sessionId,
                visionAvailable = visionAvailable,
                maxSteps = maxSteps,
                status = status,
                thought = thought,
                message = message
            )
        }.getOrNull()
    }

    fun parseStepResponse(raw: String, fallbackStepId: Int): AgentStepResponse? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val stepId = root.optInt("step_id", root.optInt("step", fallbackStepId))
            val maxSteps = root.optInt("max_steps", AgentStartResponse.DEFAULT_MAX_STEPS)
                .takeIf { it > 0 } ?: AgentStartResponse.DEFAULT_MAX_STEPS
            val thought = root.optNonBlankString("thought")
                ?: root.optNonBlankString("reasoning")
                ?: ""
            val rawStatus = root.optNonBlankString("status") ?: "running"
            val statusLower = rawStatus.lowercase()
            val isDone = root.optBoolean("done", false) ||
                root.optBoolean("completed", false) ||
                statusLower == "done" ||
                statusLower == "completed"
            val actionObj = root.optJSONObject("action")
                ?: root.optJSONObject("tool_call")
                ?: root.optJSONObject("command")
                ?: if (!isDone && (
                        root.optNonBlankString("type") != null ||
                            root.optNonBlankString("action") != null ||
                            root.optNonBlankString("tool") != null ||
                            root.optNonBlankString("native_action") != null
                        )
                ) {
                    root
                } else {
                    null
                }
            val parsedAction = actionObj?.let { parseAction(it, stepRoot = root) }

            val finalDone = isDone || parsedAction is AgentAction.Done

            val waitingObj = root.optJSONObject("waiting_approval")
                ?: root.optJSONObject("approval")
                ?: if (root.has("approval_id")) root else null
            val waitingApproval = waitingObj?.let { WaitingApprovalPayload.fromJsonObject(it) }

            val requiresApproval = waitingApproval != null ||
                root.optBoolean("requires_approval", false) ||
                root.optBoolean("ask_user", false) ||
                statusLower == "requires_approval" ||
                statusLower == "waiting_approval" ||
                statusLower == "needs_approval" ||
                statusLower == "ask_user"

            val approvalReason = waitingApproval?.reason?.takeIf { it.isNotBlank() }
                ?: root.optNonBlankString("approval_reason")
                ?: root.optNonBlankString("reason")
                ?: actionObj?.optNonBlankString("approval_reason")
                ?: actionObj?.optNonBlankString("reason")

            val finalMessage = root.optNonBlankString("final_message")
                ?: root.optNonBlankString("result")
                ?: root.optNonBlankString("summary")
                ?: root.optNonBlankString("answer")
                ?: (parsedAction as? AgentAction.Done)?.summary
                ?: if (isDone) root.optNonBlankString("message") else null

            val error = root.optNonBlankString("error")
                ?: if (statusLower == "failed" || statusLower == "error") {
                    root.optNonBlankString("message") ?: "Agent failed to execute step."
                } else {
                    null
                }

            val visionAvailable = if (root.has("vision_available") && !root.isNull("vision_available")) {
                root.optBoolean("vision_available", false)
            } else {
                null
            }

            val riskLevel = (root.optNonBlankString("risk_level")
                ?: actionObj?.optNonBlankString("risk_level")
                ?: waitingApproval?.classification
                ?: "").lowercase()
            val isExplicitlyDangerous = root.optBoolean("dangerous", false) ||
                root.optBoolean("is_dangerous", false) ||
                root.optBoolean("destructive", false) ||
                root.optBoolean("is_destructive", false) ||
                (actionObj?.optBoolean("dangerous", false) == true) ||
                (actionObj?.optBoolean("destructive", false) == true) ||
                riskLevel in setOf("destructive", "dangerous", "high", "critical", "red")

            AgentStepResponse(
                stepId = stepId,
                maxSteps = maxSteps,
                thought = thought,
                status = rawStatus,
                done = finalDone,
                finalMessage = finalMessage,
                error = error,
                visionAvailable = visionAvailable,
                requiresApproval = requiresApproval,
                approvalReason = approvalReason,
                waitingApproval = waitingApproval,
                action = parsedAction,
                rawStepJson = trimmed,
                isExplicitlyDangerous = isExplicitlyDangerous
            )
        }.getOrNull()
    }

    fun parseAction(obj: JSONObject, stepRoot: JSONObject? = null): AgentAction {
        val nestedParams = obj.optJSONObject("params")
            ?: obj.optJSONObject("args")
            ?: obj.optJSONObject("arguments")
            ?: obj.optJSONObject("input")
            ?: obj.optJSONObject("payload")
        val args = nestedParams
            ?: stepRoot?.optJSONObject("params")
            ?: stepRoot?.optJSONObject("args")
            ?: obj
        val typeRaw = (
            obj.optNonBlankString("type")
                ?: obj.optNonBlankString("action")
                ?: obj.optNonBlankString("name")
                ?: obj.optNonBlankString("tool")
                ?: ""
            ).trim().lowercase()

        fun str(key: String): String? = args.optNonBlankString(key) ?: obj.optNonBlankString(key)
        fun intOrNull(key: String): Int? = when {
            args.has(key) && !args.isNull(key) -> args.optInt(key)
            obj.has(key) && !obj.isNull(key) -> obj.optInt(key)
            else -> null
        }

        return when (typeRaw) {
            "open_app", "launch_app", "app" -> {
                val pkg = str("package") ?: str("package_name") ?: str("pkg") ?: str("target") ?: ""
                val appName = str("app_name") ?: str("name")?.takeIf { !it.equals(typeRaw, ignoreCase = true) }
                AgentAction.OpenApp(packageName = pkg, appName = appName)
            }

            "intent", "android_intent" -> {
                val url = str("url") ?: str("uri")
                val dial = str("dial") ?: str("phone") ?: str("number")
                val settings = str("settings") ?: str("settings_target")
                val hour = intOrNull("hour")
                val minute = intOrNull("minute")
                val explicitKind = str("kind") ?: str("intent_type") ?: str("intent")
                    ?: str("sub_action")
                    ?: when {
                        url != null -> "url"
                        hour != null || minute != null -> "alarm"
                        dial != null -> "dial"
                        settings != null -> "settings"
                        else -> "settings"
                    }
                val targetValue = str("value") ?: str("target")
                AgentAction.NativeIntent(
                    kind = explicitKind,
                    url = url ?: if (explicitKind.equals("url", ignoreCase = true)) targetValue else null,
                    phone = dial ?: if (explicitKind.equals("dial", ignoreCase = true)) targetValue else null,
                    hour = hour,
                    minute = minute,
                    label = str("label") ?: str("message") ?: str("title"),
                    settingsTarget = settings ?: if (explicitKind.equals("settings", ignoreCase = true)) targetValue else null,
                    query = str("query")
                )
            }

            "tap", "click" -> {
                val id = intOrNull("id") ?: intOrNull("node_id") ?: intOrNull("target_id")
                val x = intOrNull("x")
                val y = intOrNull("y")
                if (id != null) {
                    AgentAction.TapNode(id = id)
                } else if (x != null && y != null) {
                    AgentAction.TapXy(x = x, y = y)
                } else {
                    AgentAction.Unknown(typeRaw, obj.toString())
                }
            }

            "tap_xy", "click_xy", "tap_coords" -> {
                val coords = args.optJSONArray("coords") ?: obj.optJSONArray("coords")
                val x = intOrNull("x") ?: coords?.optInt(0, 500) ?: 500
                val y = intOrNull("y") ?: coords?.optInt(1, 500) ?: 500
                AgentAction.TapXy(x = x, y = y)
            }

            "type", "input", "set_text", "type_text" -> {
                val id = intOrNull("id") ?: intOrNull("node_id") ?: intOrNull("target_id")
                val text = str("text") ?: str("value") ?: ""
                val submit = args.optBoolean("submit", obj.optBoolean("submit", false)) ||
                    args.optBoolean("enter", obj.optBoolean("enter", false))
                AgentAction.TypeText(id = id, text = text, submit = submit)
            }

            "scroll", "swipe" -> {
                val dir = str("direction") ?: str("dir") ?: "down"
                val id = intOrNull("id") ?: intOrNull("node_id")
                AgentAction.Scroll(direction = dir, id = id)
            }

            "nav", "navigate", "global_action" -> {
                val target = str("target") ?: str("key") ?: str("dir") ?: str("action_name") ?: "back"
                AgentAction.Nav(target = target)
            }

            "back" -> AgentAction.Nav(target = "back")
            "home" -> AgentAction.Nav(target = "home")
            "recents" -> AgentAction.Nav(target = "recents")

            "wait", "sleep", "delay" -> {
                val ms = when {
                    args.has("ms") && !args.isNull("ms") -> args.optLong("ms", 1000L)
                    obj.has("ms") && !obj.isNull("ms") -> obj.optLong("ms", 1000L)
                    args.has("duration_ms") && !args.isNull("duration_ms") -> args.optLong("duration_ms", 1000L)
                    args.has("seconds") && !args.isNull("seconds") -> (args.optDouble("seconds", 1.0) * 1000.0).toLong()
                    else -> 1000L
                }.coerceIn(100L, 10_000L)
                AgentAction.Wait(ms = ms)
            }

            "rotevia_native" -> {
                val nativeAction = resolveRoTeViaNativeAction(
                    obj = obj,
                    nestedParams = nestedParams,
                    stepRoot = stepRoot
                )
                AgentAction.RoTeViaNative(
                    action = nativeAction,
                    argsJson = args.toString()
                )
            }

            "battery_status",
            "storage_network",
            "read_notifications",
            "read_clipboard",
            "set_alarm_or_timer",
            "read_file" -> {
                AgentAction.RoTeViaNative(
                    action = typeRaw,
                    argsJson = args.toString()
                )
            }

            "rotevia_ui" -> {
                val explicitOp = (
                    str("op")
                        ?: str("operation")
                        ?: str("command")
                        ?: str("sub_action")
                        ?: str("kind")
                        ?: ""
                    ).trim().lowercase().let { rawOp ->
                        when {
                            rawOp.isNotEmpty() && rawOp != "rotevia_ui" -> rawOp
                            str("direction") != null || str("dir") != null -> "swipe"
                            str("text") != null -> "type"
                            intOrNull("id") != null || intOrNull("node_id") != null -> "click"
                            (str("action") ?: str("target") ?: str("key"))?.lowercase() in setOf("back", "home", "recents") -> "global"
                            else -> ""
                        }
                    }
                val targetId = intOrNull("id") ?: intOrNull("node_id") ?: intOrNull("target_id")
                val textVal = str("text") ?: str("value")
                val dirVal = str("direction") ?: str("dir")
                val globalAct = (str("action") ?: str("target") ?: str("key"))
                    ?.takeUnless { it.equals("rotevia_ui", ignoreCase = true) }
                AgentAction.RoTeViaUi(
                    op = explicitOp,
                    id = targetId,
                    text = textVal,
                    direction = dirVal,
                    action = globalAct,
                    argsJson = args.toString()
                )
            }

            "rotevia_read" -> {
                AgentAction.RoTeViaRead(
                    mode = RoTeViaReadMode.fromRaw(str("mode")),
                    targetArabic = args.optBoolean("target_arabic", obj.optBoolean("target_arabic", false)),
                    preferCjk = args.optBoolean("prefer_cjk", obj.optBoolean("prefer_cjk", false))
                )
            }

            "rotevia_shell" -> {
                AgentAction.RoTeViaShell(
                    command = str("command") ?: str("cmd") ?: "",
                    targetPackage = str("target_package") ?: str("package")
                )
            }

            "done", "finish", "complete" -> {
                AgentAction.Done(summary = str("summary") ?: str("message") ?: str("result"))
            }

            else -> AgentAction.Unknown(rawType = typeRaw, rawJson = obj.toString())
        }
    }

    private fun resolveRoTeViaNativeAction(
        obj: JSONObject,
        nestedParams: JSONObject?,
        stepRoot: JSONObject?
    ): String {
        val nestedInner = nestedParams?.optJSONObject("params") ?: nestedParams?.optJSONObject("args")
        val rootParams = stepRoot?.optJSONObject("params") ?: stepRoot?.optJSONObject("args")
        val containers = listOfNotNull(nestedInner, nestedParams, obj, rootParams, stepRoot)
        val keys = listOf(
            "native_action",
            "tool",
            "action",
            "name",
            "handler",
            "sub_action",
            "method",
            "function",
            "command"
        )
        for (container in containers) {
            for (key in keys) {
                val candidate = container.optNonBlankString(key) ?: continue
                val cleanLower = candidate.trim().lowercase()
                if (cleanLower != "rotevia_native" && cleanLower != "native") {
                    return candidate.trim()
                }
            }
        }
        return ""
    }
}

private fun JSONObject.optNonBlankString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "")
        .trim()
        .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}
