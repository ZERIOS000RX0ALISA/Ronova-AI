package com.example.domain.uitools

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

enum class UiToolComponent(
    val wireName: String,
    val displayName: String,
    val subtitle: String
) {
    CHART(
        wireName = "chart",
        displayName = "Charts",
        subtitle = "Bar, line, pie & doughnut Canvas charts"
    ),
    MERMAID(
        wireName = "mermaid",
        displayName = "Mermaid Diagrams",
        subtitle = "Flowcharts, sequence & state diagrams"
    ),
    SVG(
        wireName = "svg",
        displayName = "SVG",
        subtitle = "Clean inline vector graphics"
    ),
    CHECKLIST(
        wireName = "checklist",
        displayName = "Interactive Checklists",
        subtitle = "Tap-to-check task lists inside chat"
    );

    companion object {
        fun fromWire(raw: String?): UiToolComponent? {
            val clean = raw?.trim()?.lowercase()?.removeSurrounding("\"") ?: return null
            return when (clean) {
                "chart", "charts", "chartjs", "chart.js" -> CHART
                "mermaid", "diagram" -> MERMAID
                "svg" -> SVG
                "checklist", "checklists", "todo", "task_list" -> CHECKLIST
                else -> entries.firstOrNull { it.wireName.equals(clean, ignoreCase = true) }
            }
        }
    }
}

data class ClientUiToolsConfig(
    val chartsEnabled: Boolean = true,
    val mermaidEnabled: Boolean = true,
    val svgEnabled: Boolean = true,
    val checklistEnabled: Boolean = true
) {
    fun isEnabled(component: UiToolComponent): Boolean = when (component) {
        UiToolComponent.CHART -> chartsEnabled
        UiToolComponent.MERMAID -> mermaidEnabled
        UiToolComponent.SVG -> svgEnabled
        UiToolComponent.CHECKLIST -> checklistEnabled
    }

    fun enabledComponents(): List<UiToolComponent> =
        UiToolComponent.entries.filter { isEnabled(it) }

    fun anyEnabled(): Boolean =
        chartsEnabled || mermaidEnabled || svgEnabled || checklistEnabled

    fun enabledCount(): Int = enabledComponents().size

    fun withComponentEnabled(component: UiToolComponent, enabled: Boolean): ClientUiToolsConfig = when (component) {
        UiToolComponent.CHART -> copy(chartsEnabled = enabled)
        UiToolComponent.MERMAID -> copy(mermaidEnabled = enabled)
        UiToolComponent.SVG -> copy(svgEnabled = enabled)
        UiToolComponent.CHECKLIST -> copy(checklistEnabled = enabled)
    }

    fun toJsonString(): String = JSONObject().apply {
        put("charts_enabled", chartsEnabled)
        put("mermaid_enabled", mermaidEnabled)
        put("svg_enabled", svgEnabled)
        put("checklist_enabled", checklistEnabled)
    }.toString()

    companion object {
        fun fromJsonString(raw: String?): ClientUiToolsConfig {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty() || !trimmed.startsWith("{")) return ClientUiToolsConfig()
            return runCatching {
                val obj = JSONObject(trimmed)
                ClientUiToolsConfig(
                    chartsEnabled = obj.optBoolean("charts_enabled", true),
                    mermaidEnabled = obj.optBoolean("mermaid_enabled", true),
                    svgEnabled = obj.optBoolean("svg_enabled", true),
                    checklistEnabled = obj.optBoolean("checklist_enabled", true)
                )
            }.getOrDefault(ClientUiToolsConfig())
        }
    }
}

class ClientUiToolsPreferencesStore private constructor(
    private val prefs: SharedPreferences
) {
    private val _config = MutableStateFlow(loadConfig())
    val config: StateFlow<ClientUiToolsConfig> = _config.asStateFlow()

    fun updateConfig(transform: (ClientUiToolsConfig) -> ClientUiToolsConfig) {
        val next = transform(_config.value)
        _config.value = next
        prefs.edit().putString(KEY_UI_TOOLS_JSON, next.toJsonString()).apply()
    }

    fun setComponentEnabled(component: UiToolComponent, enabled: Boolean) {
        updateConfig { it.withComponentEnabled(component, enabled) }
    }

    private fun loadConfig(): ClientUiToolsConfig =
        ClientUiToolsConfig.fromJsonString(prefs.getString(KEY_UI_TOOLS_JSON, null))

    companion object {
        private const val PREFS_NAME = "ronova_client_ui_tools"
        private const val KEY_UI_TOOLS_JSON = "ui_tools_config_json"

        @Volatile
        private var instance: ClientUiToolsPreferencesStore? = null

        fun getInstance(context: Context): ClientUiToolsPreferencesStore {
            return instance ?: synchronized(this) {
                instance ?: ClientUiToolsPreferencesStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
        }

        fun forTesting(prefs: SharedPreferences): ClientUiToolsPreferencesStore {
            return ClientUiToolsPreferencesStore(prefs)
        }
    }
}

object LocalUiSpecLoader {

    fun loadSpec(
        context: Context?,
        component: UiToolComponent,
        config: ClientUiToolsConfig = ClientUiToolsConfig()
    ): Result<String> {
        if (!config.isEnabled(component)) {
            return Result.failure(
                IllegalStateException("UI tool '${component.wireName}' is disabled in App Settings.")
            )
        }
        val assetPath = "ui_specs/${component.wireName}.txt"
        val loadedFromAsset = context?.let { ctx ->
            runCatching {
                ctx.assets.open(assetPath).bufferedReader(Charsets.UTF_8).use { it.readText().trim() }
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
        val spec = loadedFromAsset ?: fallbackSpec(component)
        return Result.success(spec)
    }

    internal fun fallbackSpec(component: UiToolComponent): String = when (component) {
        UiToolComponent.CHART -> """
            Fenced Code Block:
            ```chart
            {"type":"bar","title":"Quarterly Revenue","labels":["Q1","Q2","Q3"],"datasets":[{"label":"Revenue","data":[12,19,27]}]}
            ```
            Rules:
            - Fence language must be `chart` or `chartjs`.
            - Body must be a single valid JSON object (no comments, no JS functions).
            - Supported `type`: `bar`, `line`, `pie`, `doughnut`.
            - Required fields: `labels` (string array) and either `datasets` (`[{"label":"...","data":[...]}]`) or `values` (number array). Optional `title`.
        """.trimIndent()
        UiToolComponent.MERMAID -> """
            Fenced Code Block:
            ```mermaid
            flowchart TD
              A["Start"] --> B{"Decision"}
              B -->|"Yes"| C["Done"]
            ```
            Rules:
            - Fence language must be `mermaid`.
            - Supported diagrams: `flowchart TD`, `flowchart LR`, `graph TD`, `sequenceDiagram`, `stateDiagram-v2`, `classDiagram`, `erDiagram`, `gantt`.
            - Quote labels containing spaces, punctuation, parentheses, or RTL text.
        """.trimIndent()
        UiToolComponent.SVG -> """
            Fenced Code Block:
            ```svg
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 120">
              <rect x="8" y="8" width="224" height="104" rx="12" fill="#141418" stroke="#DC143C" stroke-width="2"/>
            </svg>
            ```
            Rules:
            - Fence language must be `svg`.
            - Include `xmlns="http://www.w3.org/2000/svg"` and `viewBox="0 0 W H"`.
            - Never include `<script>`, `on*` event attributes, `<foreignObject>`, or external URLs.
        """.trimIndent()
        UiToolComponent.CHECKLIST -> """
            Interactive Checklist Syntax:
            - [ ] First task to complete
            - [x] Already completed task

            Or fenced:
            ```checklist
            # Release Tasks
            - [ ] Verify build
            - [x] Run unit tests
            ```
        """.trimIndent()
    }
}

object ClientUiToolsProtocol {
    const val TOOL_GET_UI_SPEC = "get_ui_spec"

    fun buildToolsJsonArray(config: ClientUiToolsConfig): JSONArray? {
        val enabled = config.enabledComponents()
        if (enabled.isEmpty()) return null

        val enumArr = JSONArray().apply {
            enabled.forEach { put(it.wireName) }
        }
        val toolFn = JSONObject().apply {
            put("name", TOOL_GET_UI_SPEC)
            put(
                "description",
                "Returns the exact formatting spec for an on-device interactive UI block (${enabled.joinToString(", ") { it.wireName }}) before outputting it in chat."
            )
            put(
                "parameters",
                JSONObject().apply {
                    put("type", "object")
                    put(
                        "properties",
                        JSONObject().apply {
                            put(
                                "component",
                                JSONObject().apply {
                                    put("type", "string")
                                    put("enum", enumArr)
                                    put("description", "UI component spec to load.")
                                }
                            )
                        }
                    )
                    put("required", JSONArray().put("component"))
                }
            )
        }
        return JSONArray().put(
            JSONObject().apply {
                put("type", "function")
                put("function", toolFn)
            }
        )
    }

    fun parseComponentArgument(argumentsJson: String): UiToolComponent? {
        val trimmed = argumentsJson.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null) {
                val raw = listOf("component", "type", "name", "tool", "ui_component")
                    .firstNotNullOfOrNull { key ->
                        if (obj.has(key) && !obj.isNull(key)) {
                            obj.optString(key, "").trim().takeIf { it.isNotEmpty() }
                        } else null
                    }
                return UiToolComponent.fromWire(raw)
            }
        }
        return UiToolComponent.fromWire(trimmed)
    }

    fun resolveLocalToolResponse(
        context: Context?,
        argumentsJson: String,
        config: ClientUiToolsConfig
    ): Pair<Boolean, String> {
        val component = parseComponentArgument(argumentsJson)
        if (component == null) {
            val allowed = config.enabledComponents().joinToString(", ") { it.wireName }
            val errJson = JSONObject().apply {
                put("status", "error")
                put("error", "Unknown component. Supported enabled components: $allowed")
            }.toString()
            return false to errJson
        }
        val specResult = LocalUiSpecLoader.loadSpec(context, component, config)
        return specResult.fold(
            onSuccess = { spec ->
                val okJson = JSONObject().apply {
                    put("status", "ok")
                    put("component", component.wireName)
                    put("spec", spec)
                }.toString()
                true to okJson
            },
            onFailure = { err ->
                val errJson = JSONObject().apply {
                    put("status", "disabled")
                    put("component", component.wireName)
                    put("error", err.message ?: "Component disabled")
                }.toString()
                false to errJson
            }
        )
    }
}
