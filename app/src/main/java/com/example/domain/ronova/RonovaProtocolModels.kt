package com.example.domain.ronova

import org.json.JSONArray
import org.json.JSONObject

data class VisionStatusResponse(
    val available: Boolean = false,
    val enabled: Boolean = false,
    val model: String? = null,
    val mmproj: String? = null
)

object VisionStatusParser {
    fun parseJson(raw: String): VisionStatusResponse? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val target = root.optJSONObject("vision") ?: root
            val available = target.optBoolean("available", false) ||
                target.optBoolean("mmproj_available", false) ||
                target.optBoolean("supported", false)
            val enabled = target.optBoolean("enabled", false) ||
                target.optBoolean("active", false)
            val model = target.optOptionalString("model")
            val mmproj = target.optOptionalString("mmproj") ?: target.optOptionalString("mmproj_path")
            VisionStatusResponse(
                available = available,
                enabled = enabled,
                model = model,
                mmproj = mmproj
            )
        }.getOrNull()
    }
}

data class CatalogToolItem(
    val id: String,
    val name: String,
    val description: String = "",
    val enabledByDefault: Boolean = false,
    val activeServerCount: Int = 0
)

object ToolsCatalogParser {
    const val TOOL_WEB_AND_IMAGES = "web_and_images"
    const val TOOL_MATH = "math"
    const val TOOL_RESEARCH = "research"
    const val TOOL_MCP = "mcp"

    fun defaultFallbackTools(): List<CatalogToolItem> = listOf(
        CatalogToolItem(
            id = TOOL_WEB_AND_IMAGES,
            name = "Web & Images",
            description = "Live web search & inline visual results",
            enabledByDefault = false
        ),
        CatalogToolItem(
            id = TOOL_MATH,
            name = "Math Verify",
            description = "Symbolic computation & verification",
            enabledByDefault = false
        ),
        CatalogToolItem(
            id = TOOL_RESEARCH,
            name = "Research",
            description = "YouTube • arXiv • GitHub",
            enabledByDefault = false
        ),
        CatalogToolItem(
            id = TOOL_MCP,
            name = "MCP",
            description = "Connected Model Context Protocol servers",
            enabledByDefault = false,
            activeServerCount = 0
        )
    )

    fun parseJson(raw: String): List<CatalogToolItem> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val arr = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("tools")
                        ?: root.optJSONArray("catalog")
                        ?: root.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            parseJsonArray(arr)
        }.getOrDefault(emptyList())
    }

    fun parseJsonArray(arr: JSONArray): List<CatalogToolItem> {
        val result = mutableListOf<CatalogToolItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val rawId = obj.optOptionalString("id")
                ?: obj.optOptionalString("tool")
                ?: obj.optOptionalString("key")
                ?: continue
            val rawName = obj.optOptionalString("name")
                ?: obj.optOptionalString("label")
                ?: obj.optOptionalString("title")
                ?: formatDefaultToolName(rawId)
            if (isAlwaysOnMemoryTool(rawId, rawName)) continue

            val rawDesc = obj.optOptionalString("description")
                ?: obj.optOptionalString("subtitle")
                ?: formatDefaultToolDescription(rawId)
            val enabledByDefault = obj.optBoolean("enabled_by_default", false) ||
                obj.optBoolean("default_enabled", false) ||
                obj.optBoolean("enabled", false)
            val serverCount = resolveServerCount(obj)

            result.add(
                CatalogToolItem(
                    id = rawId,
                    name = rawName,
                    description = if (rawId.equals(TOOL_RESEARCH, ignoreCase = true) && rawDesc.isBlank()) {
                        "YouTube • arXiv • GitHub"
                    } else {
                        rawDesc
                    },
                    enabledByDefault = enabledByDefault,
                    activeServerCount = serverCount
                )
            )
        }
        return result.distinctBy { it.id.lowercase() }
    }

    private fun isAlwaysOnMemoryTool(id: String, name: String): Boolean {
        val lowerId = id.lowercase()
        val lowerName = name.lowercase()
        return lowerId.contains("silverplace") ||
            lowerId.contains("miyo") ||
            lowerName.contains("silverplace") ||
            lowerName.contains("miyo")
    }

    private fun resolveServerCount(obj: JSONObject): Int {
        val numericKeys = listOf("active_server_count", "active_servers", "server_count", "servers_count", "count")
        for (key in numericKeys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val raw = obj.opt(key)
                if (raw is Number) return raw.toInt().coerceAtLeast(0)
                if (raw is JSONArray) return raw.length()
            }
        }
        obj.optJSONArray("servers")?.let { arr ->
            var active = 0
            for (i in 0 until arr.length()) {
                val server = arr.optJSONObject(i)
                if (server == null || server.optBoolean("active", true) || server.optBoolean("connected", false)) {
                    active++
                }
            }
            return active
        }
        return 0
    }

    private fun formatDefaultToolName(id: String): String = when (id.trim().lowercase()) {
        TOOL_WEB_AND_IMAGES, "web_images", "web_search" -> "Web & Images"
        TOOL_MATH -> "Math Verify"
        TOOL_RESEARCH -> "Research"
        TOOL_MCP -> "MCP"
        else -> id.replace('_', ' ').replaceFirstChar { it.uppercaseChar() }
    }

    private fun formatDefaultToolDescription(id: String): String = when (id.trim().lowercase()) {
        TOOL_WEB_AND_IMAGES, "web_images", "web_search" -> "Live web search & inline visual results"
        TOOL_MATH -> "Symbolic computation & verification"
        TOOL_RESEARCH -> "YouTube • arXiv • GitHub"
        TOOL_MCP -> "Connected Model Context Protocol servers"
        else -> ""
    }
}

data class WebImageResult(
    val title: String,
    val imageUrl: String,
    val thumbnailUrl: String,
    val sourceUrl: String
) {
    val effectiveThumbnailUrl: String
        get() = thumbnailUrl.ifBlank { imageUrl }

    val effectiveFullImageUrl: String
        get() = imageUrl.ifBlank { thumbnailUrl }

    fun toJsonObject(): JSONObject {
        return JSONObject().apply {
            put("title", title)
            put("image_url", imageUrl)
            put("thumbnail_url", thumbnailUrl)
            put("source_url", sourceUrl)
        }
    }
}

object WebImagesParser {
    fun parseJson(raw: String): List<WebImageResult> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            when {
                trimmed.startsWith("[") -> parseJsonArray(JSONArray(trimmed))
                trimmed.startsWith("{") -> parseFromJsonObject(JSONObject(trimmed))
                else -> emptyList()
            }
        }.getOrDefault(emptyList())
    }

    fun parseFromJsonObject(obj: JSONObject): List<WebImageResult> {
        val arr = obj.optJSONArray("web_images")
            ?: obj.optJSONArray("images")
            ?: obj.optJSONArray("results")
            ?: obj.optJSONObject("data")?.let { nested ->
                nested.optJSONArray("web_images")
                    ?: nested.optJSONArray("images")
                    ?: nested.optJSONArray("results")
            }
            ?: return emptyList()
        return parseJsonArray(arr)
    }

    fun parseJsonArray(arr: JSONArray): List<WebImageResult> {
        val items = mutableListOf<WebImageResult>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            parseSingleObject(obj)?.let { items.add(it) }
        }
        return items.distinctBy { "${it.effectiveFullImageUrl}|${it.sourceUrl}" }
    }

    fun parseSingleObject(obj: JSONObject): WebImageResult? {
        val imageUrl = obj.optOptionalString("image_url")
            ?: obj.optOptionalString("imageUrl")
            ?: obj.optOptionalString("url")
            ?: ""
        val thumbUrl = obj.optOptionalString("thumbnail_url")
            ?: obj.optOptionalString("thumbnailUrl")
            ?: obj.optOptionalString("thumb_url")
            ?: obj.optOptionalString("thumb")
            ?: ""
        if (imageUrl.isBlank() && thumbUrl.isBlank()) return null

        val title = obj.optOptionalString("title")
            ?: obj.optOptionalString("caption")
            ?: obj.optOptionalString("alt")
            ?: "Web Image"
        val sourceUrl = obj.optOptionalString("source_url")
            ?: obj.optOptionalString("sourceUrl")
            ?: obj.optOptionalString("page_url")
            ?: obj.optOptionalString("link")
            ?: imageUrl

        return WebImageResult(
            title = title,
            imageUrl = imageUrl.ifBlank { thumbUrl },
            thumbnailUrl = thumbUrl.ifBlank { imageUrl },
            sourceUrl = sourceUrl
        )
    }
}

private fun JSONObject.optOptionalString(key: String): String? {
    if (!has(key) || isNull(key)) return null
    return optString(key, "")
        .trim()
        .takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
}
