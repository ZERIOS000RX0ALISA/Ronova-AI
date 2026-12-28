package com.example.domain.workspaces

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class WorkspaceIconKey(
    val wireKey: String,
    val label: String
) {
    FOLDER("folder", "Folder"),
    GRADUATION_CAP("school", "Study"),
    PEN("edit", "Writing"),
    CODE("code", "Code"),
    SPARKLES("auto_awesome", "Creative"),
    BOOK("menu_book", "Research"),
    BRIEFCASE("work", "Work"),
    LAYERS("layers", "Project");

    companion object {
        fun fromRaw(raw: String?): WorkspaceIconKey {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull {
                it.wireKey.equals(clean, ignoreCase = true) ||
                    it.name.equals(clean, ignoreCase = true) ||
                    (clean == "graduation_cap" && it == GRADUATION_CAP) ||
                    (clean == "pen" && it == PEN)
            } ?: FOLDER
        }
    }
}

enum class WorkspaceColorKey(
    val wireKey: String,
    val label: String,
    val badgeBgHex: Long,
    val badgeTintHex: Long
) {
    CHARCOAL("charcoal", "Graphite", 0xFF232329L, 0xFFC4C4CEL),
    CRIMSON("crimson", "Crimson", 0xFF2B181CL, 0xFFF87171L),
    AMBER("amber", "Amber", 0xFF292116L, 0xFFE5B84BL),
    EMERALD("emerald", "Emerald", 0xFF162720L, 0xFF4ADE80L),
    INDIGO("indigo", "Indigo", 0xFF1C2032L, 0xFF818CF8L),
    CYAN("cyan", "Cyan", 0xFF15252BL, 0xFF38BDF8L),
    ROSE("rose", "Rose", 0xFF2A1925L, 0xFFF472B6L);

    companion object {
        fun fromRaw(raw: String?): WorkspaceColorKey {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return entries.firstOrNull {
                it.wireKey.equals(clean, ignoreCase = true) ||
                    it.name.equals(clean, ignoreCase = true)
            } ?: CHARCOAL
        }
    }
}

enum class SourceIndexStatus(
    val wireKey: String,
    val displayLabel: String
) {
    INDEXING("indexing", "Indexing..."),
    INDEXED("indexed", "Indexed"),
    FAILED("failed", "Failed");

    companion object {
        fun fromRaw(raw: String?): SourceIndexStatus {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return when (clean) {
                "indexing", "pending", "processing", "queued", "uploading" -> INDEXING
                "failed", "error" -> FAILED
                else -> INDEXED
            }
        }
    }
}

data class WorkspaceMetadata(
    val localWorkspaceId: String,
    val serverWorkspaceId: String = "",
    val name: String = "",
    val iconKey: WorkspaceIconKey = WorkspaceIconKey.FOLDER,
    val colorKey: WorkspaceColorKey = WorkspaceColorKey.CHARCOAL,
    val systemPrompt: String = "",
    val strictMemoryIsolation: Boolean = true,
    val updatedAtMs: Long = 0L
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("local_workspace_id", localWorkspaceId)
        put("server_workspace_id", serverWorkspaceId)
        put("name", name)
        put("icon", iconKey.wireKey)
        put("color", colorKey.wireKey)
        put("system_prompt", systemPrompt)
        put("strict_memory_isolation", strictMemoryIsolation)
        put("updated_at_ms", updatedAtMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject, fallbackLocalId: String = ""): WorkspaceMetadata? {
            val localId = obj.optString("local_workspace_id", fallbackLocalId).trim()
            if (localId.isEmpty()) return null
            return WorkspaceMetadata(
                localWorkspaceId = localId,
                serverWorkspaceId = obj.optString("server_workspace_id", "").trim(),
                name = obj.optString("name", "").trim(),
                iconKey = WorkspaceIconKey.fromRaw(obj.optString("icon", "folder")),
                colorKey = WorkspaceColorKey.fromRaw(obj.optString("color", "charcoal")),
                systemPrompt = obj.optString("system_prompt", ""),
                strictMemoryIsolation = obj.optBoolean("strict_memory_isolation", true),
                updatedAtMs = obj.optLong("updated_at_ms", 0L).coerceAtLeast(0L)
            )
        }
    }
}

data class WorkspaceSourceItem(
    val id: String,
    val workspaceId: String,
    val filename: String,
    val fileType: String,
    val mimeType: String = "",
    val sizeBytes: Long = 0L,
    val status: SourceIndexStatus = SourceIndexStatus.INDEXED,
    val errorMessage: String? = null,
    val createdAtMs: Long = 0L
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("workspace_id", workspaceId)
        put("filename", filename)
        put("file_type", fileType)
        put("mime_type", mimeType)
        put("size_bytes", sizeBytes)
        put("status", status.wireKey)
        errorMessage?.let { put("error_message", it) }
        put("created_at_ms", createdAtMs)
    }
}

data class RemoteWorkspaceDto(
    val id: String,
    val name: String,
    val iconKey: WorkspaceIconKey = WorkspaceIconKey.FOLDER,
    val colorKey: WorkspaceColorKey = WorkspaceColorKey.CHARCOAL,
    val systemPrompt: String = "",
    val strictMemoryIsolation: Boolean = true,
    val updatedAtMs: Long = 0L,
    val createdAtMs: Long = 0L
)

object WorkspaceJsonParser {
    fun parseWorkspaceList(raw: String): List<RemoteWorkspaceDto> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val array = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("workspaces")
                        ?: root.optJSONArray("data")
                        ?: root.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    parseWorkspaceObject(obj)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseWorkspaceResponse(raw: String): RemoteWorkspaceDto? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val target = root.optJSONObject("workspace")
                ?: root.optJSONObject("data")
                ?: root
            parseWorkspaceObject(target)
        }.getOrNull()
    }

    fun parseWorkspaceObject(obj: JSONObject): RemoteWorkspaceDto? {
        val id = firstNonBlank(obj, "id", "workspace_id", "uuid")
        val name = firstNonBlank(obj, "name", "title")
        if (id.isEmpty() || name.isEmpty()) return null
        val iconRaw = firstNonBlank(obj, "icon", "icon_key")
        val colorRaw = firstNonBlank(obj, "color", "color_key")
        val systemPrompt = firstNonBlank(obj, "system_prompt", "instructions", "systemPrompt")
        val strictIsolation = when {
            obj.has("strict_memory_isolation") && !obj.isNull("strict_memory_isolation") ->
                obj.optBoolean("strict_memory_isolation", true)
            obj.has("strictMemoryIsolation") && !obj.isNull("strictMemoryIsolation") ->
                obj.optBoolean("strictMemoryIsolation", true)
            else -> true
        }
        val createdAtMs = parseTimestampMs(obj.opt("created_at") ?: obj.opt("createdAt"))
        val updatedAtMs = parseTimestampMs(obj.opt("updated_at") ?: obj.opt("updatedAt"))
            .takeIf { it > 0L } ?: createdAtMs
        return RemoteWorkspaceDto(
            id = id,
            name = name,
            iconKey = WorkspaceIconKey.fromRaw(iconRaw),
            colorKey = WorkspaceColorKey.fromRaw(colorRaw),
            systemPrompt = systemPrompt,
            strictMemoryIsolation = strictIsolation,
            updatedAtMs = updatedAtMs,
            createdAtMs = createdAtMs
        )
    }

    fun parseSourcesList(raw: String, fallbackWorkspaceId: String = ""): List<WorkspaceSourceItem> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val array = when {
                trimmed.startsWith("[") -> JSONArray(trimmed)
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    root.optJSONArray("sources")
                        ?: root.optJSONArray("files")
                        ?: root.optJSONArray("data")
                        ?: root.optJSONArray("items")
                        ?: JSONArray()
                }
                else -> JSONArray()
            }
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    parseSourceObject(obj, fallbackWorkspaceId)?.let(::add)
                }
            }
        }.getOrDefault(emptyList())
    }

    fun parseSourceResponse(raw: String, fallbackWorkspaceId: String = ""): WorkspaceSourceItem? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val target = root.optJSONObject("source")
                ?: root.optJSONObject("file")
                ?: root.optJSONObject("data")
                ?: root
            parseSourceObject(target, fallbackWorkspaceId)
        }.getOrNull()
    }

    fun parseSourceObject(obj: JSONObject, fallbackWorkspaceId: String = ""): WorkspaceSourceItem? {
        val id = firstNonBlank(obj, "id", "source_id", "file_id")
        val filename = firstNonBlank(obj, "filename", "file_name", "name", "title")
        if (id.isEmpty() && filename.isEmpty()) return null
        val workspaceId = firstNonBlank(obj, "workspace_id", "workspaceId").ifEmpty { fallbackWorkspaceId }
        val mimeType = firstNonBlank(obj, "mime_type", "mimeType", "content_type")
        val rawType = firstNonBlank(obj, "file_type", "type", "format")
        val statusRaw = firstNonBlank(obj, "status", "indexing_status", "state")
        val errorMsg = firstNonBlank(obj, "error_message", "error").takeIf { it.isNotEmpty() }
        val sizeBytes = when {
            obj.has("size_bytes") && !obj.isNull("size_bytes") -> obj.optLong("size_bytes", 0L)
            obj.has("size") && !obj.isNull("size") -> obj.optLong("size", 0L)
            else -> 0L
        }.coerceAtLeast(0L)
        val createdAtMs = parseTimestampMs(
            obj.opt("created_at") ?: obj.opt("updated_at") ?: obj.opt("created_at_ms")
        )
        val resolvedName = filename.ifEmpty { id }
        return WorkspaceSourceItem(
            id = id.ifEmpty { resolvedName },
            workspaceId = workspaceId,
            filename = resolvedName,
            fileType = inferFileTypeLabel(resolvedName, mimeType, rawType),
            mimeType = mimeType,
            sizeBytes = sizeBytes,
            status = SourceIndexStatus.fromRaw(statusRaw),
            errorMessage = errorMsg,
            createdAtMs = createdAtMs
        )
    }

    fun inferFileTypeLabel(filename: String, mimeType: String = "", rawType: String? = null): String {
        val cleanRaw = rawType?.trim().orEmpty()
        if (cleanRaw.isNotEmpty()) {
            return when (cleanRaw.lowercase()) {
                "md", "markdown" -> "Markdown"
                "pdf" -> "PDF"
                "zip", "tar", "gz", "tgz", "rar", "7z", "archive" -> "Archive"
                "txt", "text", "plain" -> "Text"
                "json" -> "JSON"
                "csv" -> "CSV"
                "code", "kt", "py", "js", "ts", "rs", "java", "cpp" -> "Code"
                else -> cleanRaw.replaceFirstChar { it.uppercase() }
            }
        }
        val ext = filename.substringAfterLast('.', "").lowercase()
        val mime = mimeType.lowercase()
        return when {
            ext in setOf("md", "markdown", "mdx") || mime.contains("markdown") -> "Markdown"
            ext == "pdf" || mime == "application/pdf" -> "PDF"
            ext in setOf("zip", "tar", "gz", "tgz", "rar", "7z", "bz2") || mime.contains("zip") || mime.contains("archive") -> "Archive"
            ext == "json" || mime == "application/json" -> "JSON"
            ext == "csv" || mime.contains("csv") -> "CSV"
            ext in setOf("kt", "kts", "java", "py", "js", "ts", "tsx", "jsx", "rs", "go", "c", "cpp", "h", "hpp", "sh", "yaml", "yml", "toml", "xml", "html", "css", "sql") -> "Code"
            ext in setOf("txt", "log", "rst") || mime.startsWith("text/") -> "Text"
            ext in setOf("png", "jpg", "jpeg", "webp", "gif") || mime.startsWith("image/") -> "Image"
            ext in setOf("doc", "docx", "odt", "rtf") -> "Document"
            else -> "Document"
        }
    }

    fun parseTimestampMs(raw: Any?): Long {
        if (raw == null || raw == JSONObject.NULL) return 0L
        if (raw is Number) {
            val v = raw.toLong()
            if (v <= 0L) return 0L
            return if (v < 10_000_000_000L) v * 1000L else v
        }
        val text = raw.toString().trim()
        if (text.isEmpty() || text == "null") return 0L
        text.toLongOrNull()?.let { numeric ->
            if (numeric <= 0L) return 0L
            return if (numeric < 10_000_000_000L) numeric * 1000L else numeric
        }
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply {
                    if (pattern.endsWith("'Z'")) {
                        timeZone = TimeZone.getTimeZone("UTC")
                    }
                }.parse(text)?.time
            }.getOrNull()
            if (parsed != null && parsed > 0L) return parsed
        }
        return 0L
    }

    private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val value = obj.optString(key, "").trim()
                if (value.isNotEmpty() && !value.equals("null", ignoreCase = true)) {
                    return value
                }
            }
        }
        return ""
    }
}

fun formatRelativeWorkspaceDate(
    timestampMs: Long,
    nowMs: Long = System.currentTimeMillis()
): String {
    if (timestampMs <= 0L) return "Today"
    val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
    val calThen = Calendar.getInstance().apply { timeInMillis = timestampMs }

    val sameYear = calNow.get(Calendar.YEAR) == calThen.get(Calendar.YEAR)
    val dayDiff = calNow.get(Calendar.DAY_OF_YEAR) - calThen.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> {
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
        }
        sameYear && dayDiff == 1 -> "Yesterday"
        sameYear -> SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(timestampMs))
        else -> SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(Date(timestampMs))
    }
}
