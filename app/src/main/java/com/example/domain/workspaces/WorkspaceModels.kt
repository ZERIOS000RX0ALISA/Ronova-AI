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
    QUEUED("queued", "Queued"),
    INDEXING("indexing", "Indexing..."),
    INDEXED("indexed", "Indexed"),
    FAILED("failed", "Failed");

    companion object {
        fun fromRaw(raw: String?): SourceIndexStatus {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return when (clean) {
                "queued", "pending" -> QUEUED
                "indexing", "processing", "uploading", "running", "active" -> INDEXING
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
    val createdAtMs: Long = 0L,
    val progressPercent: Int? = null,
    val processedCount: Int? = null,
    val totalCount: Int? = null,
    val currentEntry: String? = null
) {
    val isZipArchive: Boolean
        get() = filename.trim().endsWith(".zip", ignoreCase = true) ||
            fileType.equals("Archive", ignoreCase = true)

    fun toFallbackProgressEvent(): SilverPlaceProgressEvent? {
        if (status != SourceIndexStatus.INDEXING) return null
        val hasProgressInfo = progressPercent != null ||
            processedCount != null ||
            totalCount != null ||
            !currentEntry.isNullOrBlank()
        if (!hasProgressInfo) return null
        return SilverPlaceProgressEvent(
            workspaceId = workspaceId,
            sourceId = id,
            filename = filename,
            status = status,
            percent = progressPercent,
            processed = processedCount ?: 0,
            total = totalCount ?: 0,
            currentEntry = currentEntry.orEmpty(),
            errorMessage = errorMessage
        )
    }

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
        progressPercent?.let { put("progress_percent", it) }
        processedCount?.let { put("processed_count", it) }
        totalCount?.let { put("total_count", it) }
        currentEntry?.takeIf { it.isNotBlank() }?.let { put("current_entry", it) }
    }
}

data class SilverPlaceProgressEvent(
    val workspaceId: String = "",
    val sourceId: String = "",
    val filename: String = "",
    val status: SourceIndexStatus = SourceIndexStatus.INDEXING,
    val percent: Int? = null,
    val processed: Int = 0,
    val total: Int = 0,
    val currentEntry: String = "",
    val errorMessage: String? = null
) {
    val resolvedPercent: Int?
        get() = when {
            percent != null -> percent.coerceIn(0, 100)
            total > 0 -> ((processed.toDouble() / total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
            else -> null
        }

    fun formatCompactSubtitle(): String {
        val entry = currentEntry.trim()
        val pct = resolvedPercent
        val base = when {
            total > 0 || processed > 0 -> "${pct ?: 0}% ($processed/$total)"
            pct != null -> "${pct}%"
            else -> ""
        }
        return when {
            base.isNotEmpty() && entry.isNotEmpty() -> "$base • $entry"
            base.isNotEmpty() -> base
            entry.isNotEmpty() -> entry
            else -> ""
        }
    }
}

enum class WorkspaceMapEntryType(
    val wireKey: String,
    val badgeLabel: String
) {
    TEXT("text", "Text"),
    IMAGE("image", "Image"),
    OCR("ocr", "OCR");

    companion object {
        fun fromRaw(raw: String?, filename: String = ""): WorkspaceMapEntryType {
            val clean = raw?.trim()?.lowercase().orEmpty()
            return when {
                clean == "ocr" || clean.contains("ocr") -> OCR
                clean == "image" || clean.contains("vision") || clean.contains("img") || clean == "siglip" || clean == "siglip2" -> IMAGE
                clean == "text" || clean == "markdown" || clean == "code" || clean == "pdf" -> TEXT
                filename.substringAfterLast('.', "").lowercase() in setOf(
                    "png", "jpg", "jpeg", "webp", "gif", "bmp", "tif", "tiff"
                ) -> IMAGE
                else -> TEXT
            }
        }
    }
}

data class WorkspaceMapEntry(
    val id: String = "",
    val sourceId: String = "",
    val archiveName: String = "",
    val filename: String,
    val path: String = "",
    val entryType: WorkspaceMapEntryType = WorkspaceMapEntryType.TEXT,
    val chunkCount: Int = 0
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        if (id.isNotBlank()) put("id", id)
        if (sourceId.isNotBlank()) put("source_id", sourceId)
        if (archiveName.isNotBlank()) put("archive_name", archiveName)
        put("filename", filename)
        if (path.isNotBlank()) put("path", path)
        put("type", entryType.wireKey)
        put("chunk_count", chunkCount)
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

data class IndexingEngineInfo(
    val id: String,
    val displayLabel: String,
    val modelName: String,
    val path: String = "",
    val paths: List<String> = emptyList(),
    val availableModels: List<String> = emptyList(),
    val isReady: Boolean = false
) {
    val resolvedPaths: List<String>
        get() = (paths + listOfNotNull(path.takeIf { it.isNotBlank() }))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()

    val resolvedAvailableModels: List<String>
        get() = (availableModels + listOfNotNull(modelName.takeIf { it.isNotBlank() }))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
}

data class IndexingStatusResponse(
    val queuedCount: Int = 0,
    val isIndexing: Boolean = false,
    val engines: List<IndexingEngineInfo> = defaultEngines()
) {
    companion object {
        fun defaultEngines(): List<IndexingEngineInfo> = listOf(
            IndexingEngineInfo(
                id = "text_embedding",
                displayLabel = "Text Embedding",
                modelName = "bge-m3"
            ),
            IndexingEngineInfo(
                id = "reranker",
                displayLabel = "Reranker",
                modelName = "bge-reranker-v2-m3"
            ),
            IndexingEngineInfo(
                id = "vision_embedding",
                displayLabel = "Vision Embedding",
                modelName = "siglip2"
            ),
            IndexingEngineInfo(
                id = "ocr_engine",
                displayLabel = "OCR Engine",
                modelName = "tesseract"
            )
        )
    }
}

enum class PendingDeleteType(val wireKey: String) {
    CHAT("chat"),
    SOURCE("source"),
    WORKSPACE("workspace");

    companion object {
        fun fromRaw(raw: String?): PendingDeleteType? = entries.firstOrNull {
            it.wireKey.equals(raw?.trim(), ignoreCase = true)
        }
    }
}

data class PendingDeleteAction(
    val id: String,
    val type: PendingDeleteType,
    val targetId: String,
    val parentWorkspaceId: String = "",
    val createdAtMs: Long = System.currentTimeMillis()
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type.wireKey)
        put("target_id", targetId)
        if (parentWorkspaceId.isNotBlank()) {
            put("parent_workspace_id", parentWorkspaceId)
        }
        put("created_at_ms", createdAtMs)
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): PendingDeleteAction? {
            val id = obj.optString("id", "").trim()
            val type = PendingDeleteType.fromRaw(obj.optString("type", "")) ?: return null
            val targetId = obj.optString("target_id", "").trim()
            if (targetId.isEmpty()) return null
            return PendingDeleteAction(
                id = id.ifEmpty { "${type.wireKey}:$targetId" },
                type = type,
                targetId = targetId,
                parentWorkspaceId = obj.optString("parent_workspace_id", "").trim(),
                createdAtMs = obj.optLong("created_at_ms", 0L).coerceAtLeast(0L)
            )
        }
    }
}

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
            obj.has("strict_isolation") && !obj.isNull("strict_isolation") ->
                obj.optBoolean("strict_isolation", true)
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
        val nestedProgress = obj.optJSONObject("progress")
        val progressPercent = parsePercentInt(nestedProgress ?: obj, "percent", "percentage", "pct", "progress_pct", "progress_percent", "progress")
            ?: if (nestedProgress != null) parsePercentInt(obj, "percent", "percentage", "pct", "progress_pct", "progress_percent") else null
        val processedCount = firstNonNegativeInt(
            nestedProgress ?: obj,
            "processed", "processed_count", "processedCount", "completed", "done"
        ) ?: if (nestedProgress != null) firstNonNegativeInt(obj, "processed", "processed_count", "processedCount", "completed", "done") else null
        val totalCount = firstNonNegativeInt(
            nestedProgress ?: obj,
            "total", "total_count", "totalCount", "total_items", "totalItems", "total_entries", "totalEntries"
        ) ?: if (nestedProgress != null) firstNonNegativeInt(obj, "total", "total_count", "totalCount", "total_items", "totalItems", "total_entries", "totalEntries") else null
        val currentEntry = firstNonBlank(
            nestedProgress ?: obj,
            "current_entry", "currentEntry", "current_file", "currentFile", "current_item", "currentItem", "entry"
        ).ifEmpty {
            if (nestedProgress != null) {
                firstNonBlank(obj, "current_entry", "currentEntry", "current_file", "currentFile", "current_item", "currentItem", "entry")
            } else {
                ""
            }
        }.takeIf { it.isNotEmpty() }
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
            createdAtMs = createdAtMs,
            progressPercent = progressPercent,
            processedCount = processedCount,
            totalCount = totalCount,
            currentEntry = currentEntry
        )
    }

    fun parseSilverPlaceProgressEvent(raw: String): SilverPlaceProgressEvent? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || !trimmed.startsWith("{")) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val dataObj = root.optJSONObject("data")
                ?: root.optJSONObject("payload")
                ?: root.optJSONObject("source")
            val primary = dataObj ?: root
            val progressObj = primary.optJSONObject("progress") ?: root.optJSONObject("progress")

            val workspaceId = firstNonBlank(primary, "workspace_id", "workspaceId", "ws_id")
                .ifEmpty { firstNonBlank(root, "workspace_id", "workspaceId", "ws_id") }
            val sourceId = firstNonBlank(primary, "source_id", "sourceId", "file_id", "fileId")
                .ifEmpty { firstNonBlank(root, "source_id", "sourceId", "file_id", "fileId") }
                .ifEmpty {
                    val candidateId = firstNonBlank(primary, "id")
                    if (candidateId != workspaceId) candidateId else ""
                }
            val filename = firstNonBlank(primary, "filename", "file_name", "source_filename", "name")
                .ifEmpty { firstNonBlank(root, "filename", "file_name", "source_filename", "name") }

            val statusRaw = firstNonBlank(primary, "status", "indexing_status", "state")
                .ifEmpty { firstNonBlank(root, "status", "indexing_status", "state") }
            val status = if (statusRaw.isNotEmpty()) {
                SourceIndexStatus.fromRaw(statusRaw)
            } else {
                SourceIndexStatus.INDEXING
            }

            val pct = (progressObj?.let {
                parsePercentInt(it, "percent", "percentage", "pct", "progress_pct", "progress_percent", "progress")
            } ?: parsePercentInt(primary, "percent", "percentage", "pct", "progress_pct", "progress_percent", "progress")
                ?: parsePercentInt(root, "percent", "percentage", "pct", "progress_pct", "progress_percent"))

            val processed = (progressObj?.let {
                firstNonNegativeInt(it, "processed", "processed_count", "processedCount", "completed", "done", "current")
            } ?: firstNonNegativeInt(primary, "processed", "processed_count", "processedCount", "completed", "done", "current")
                ?: firstNonNegativeInt(root, "processed", "processed_count", "processedCount", "completed", "done")
                ?: 0)

            val total = (progressObj?.let {
                firstNonNegativeInt(it, "total", "total_count", "totalCount", "total_items", "totalItems", "total_entries", "totalEntries", "count")
            } ?: firstNonNegativeInt(primary, "total", "total_count", "totalCount", "total_items", "totalItems", "total_entries", "totalEntries", "count")
                ?: firstNonNegativeInt(root, "total", "total_count", "totalCount", "total_items", "totalItems", "total_entries", "totalEntries")
                ?: 0)

            val currentEntry = (progressObj?.let {
                firstNonBlank(it, "current_entry", "currentEntry", "current_file", "currentFile", "current_item", "currentItem", "entry", "file")
            } ?: "").ifEmpty {
                firstNonBlank(primary, "current_entry", "currentEntry", "current_file", "currentFile", "current_item", "currentItem", "entry", "file")
            }.ifEmpty {
                firstNonBlank(root, "current_entry", "currentEntry", "current_file", "currentFile", "current_item", "currentItem", "entry")
            }

            val errorMessage = firstNonBlank(primary, "error_message", "errorMessage", "error")
                .ifEmpty { firstNonBlank(root, "error_message", "errorMessage", "error") }
                .takeIf { it.isNotEmpty() }

            val hasMeaningfulPayload = sourceId.isNotEmpty() ||
                filename.isNotEmpty() ||
                workspaceId.isNotEmpty() ||
                pct != null ||
                total > 0 ||
                currentEntry.isNotEmpty() ||
                statusRaw.isNotEmpty()
            if (!hasMeaningfulPayload) return@runCatching null

            SilverPlaceProgressEvent(
                workspaceId = workspaceId,
                sourceId = sourceId,
                filename = filename,
                status = status,
                percent = pct,
                processed = processed,
                total = total,
                currentEntry = currentEntry,
                errorMessage = errorMessage
            )
        }.getOrNull()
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

    fun parseWorkspaceMap(raw: String): List<WorkspaceMapEntry> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val entries = mutableListOf<WorkspaceMapEntry>()

            fun parseEntryObj(
                obj: JSONObject,
                defaultSourceId: String = "",
                defaultArchiveName: String = ""
            ): WorkspaceMapEntry? {
                val rawPath = firstNonBlank(obj, "path", "entry_path", "relative_path", "inner_path")
                val rawName = firstNonBlank(obj, "filename", "file_name", "name", "entry_name", "title")
                val displayName = rawName.ifEmpty { rawPath.substringAfterLast('/') }.trim()
                if (displayName.isEmpty()) return null
                val sourceId = firstNonBlank(obj, "source_id", "archive_id", "parent_id").ifEmpty { defaultSourceId }
                val archiveName = firstNonBlank(obj, "archive_name", "archive", "zip_name", "parent_name").ifEmpty { defaultArchiveName }
                val rawType = firstNonBlank(obj, "type", "entry_type", "modality", "kind", "content_type")
                val chunks = firstNonNegativeInt(obj, "chunk_count", "chunks", "chunks_count", "num_chunks") ?: 0
                val entryId = firstNonBlank(obj, "id", "entry_id")
                return WorkspaceMapEntry(
                    id = entryId,
                    sourceId = sourceId,
                    archiveName = archiveName,
                    filename = displayName,
                    path = rawPath.ifEmpty { displayName },
                    entryType = WorkspaceMapEntryType.fromRaw(rawType, displayName),
                    chunkCount = chunks
                )
            }

            fun collectFromArray(
                arr: JSONArray,
                defaultSourceId: String = "",
                defaultArchiveName: String = ""
            ) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val nested = item.optJSONArray("entries")
                        ?: item.optJSONArray("files")
                        ?: item.optJSONArray("children")
                        ?: item.optJSONArray("items")
                    if (nested != null) {
                        val parentSid = firstNonBlank(item, "source_id", "archive_id", "id").ifEmpty { defaultSourceId }
                        val parentName = firstNonBlank(item, "archive_name", "filename", "name", "zip_name").ifEmpty { defaultArchiveName }
                        collectFromArray(nested, parentSid, parentName)
                    } else {
                        parseEntryObj(item, defaultSourceId, defaultArchiveName)?.let(entries::add)
                    }
                }
            }

            when {
                trimmed.startsWith("[") -> collectFromArray(JSONArray(trimmed))
                trimmed.startsWith("{") -> {
                    val root = JSONObject(trimmed)
                    val topArr = root.optJSONArray("entries")
                        ?: root.optJSONArray("files")
                        ?: root.optJSONArray("items")
                        ?: root.optJSONArray("archives")
                        ?: root.optJSONArray("map")
                        ?: root.optJSONArray("data")
                    if (topArr != null) {
                        collectFromArray(topArr)
                    } else {
                        val mapObj = root.optJSONObject("archives")
                            ?: root.optJSONObject("map")
                            ?: root.optJSONObject("data")
                            ?: root
                        val keys = mapObj.keys()
                        while (keys.hasNext()) {
                            val key = keys.next()
                            when (val child = mapObj.opt(key)) {
                                is JSONArray -> {
                                    val sid = if (key.endsWith(".zip", ignoreCase = true)) "" else key
                                    val archName = if (key.endsWith(".zip", ignoreCase = true)) key else ""
                                    collectFromArray(child, sid, archName)
                                }
                                is JSONObject -> {
                                    val childArr = child.optJSONArray("entries")
                                        ?: child.optJSONArray("files")
                                        ?: child.optJSONArray("items")
                                        ?: child.optJSONArray("children")
                                    if (childArr != null) {
                                        val sid = firstNonBlank(child, "source_id", "id").ifEmpty {
                                            if (key.endsWith(".zip", ignoreCase = true)) "" else key
                                        }
                                        val archName = firstNonBlank(child, "archive_name", "filename", "name").ifEmpty {
                                            if (key.endsWith(".zip", ignoreCase = true)) key else ""
                                        }
                                        collectFromArray(childArr, sid, archName)
                                    } else {
                                        parseEntryObj(child)?.let(entries::add)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            entries.toList()
        }.getOrDefault(emptyList())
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

    fun parseIndexingStatus(raw: String): IndexingStatusResponse? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        return runCatching {
            val root = JSONObject(trimmed)
            val target = when {
                root.has("engines") || root.has("models") || root.has("queued_count") ||
                    root.has("queuedCount") || root.has("text_embedding") -> root
                root.optJSONObject("data") != null -> root.optJSONObject("data") ?: root
                root.optJSONObject("status") != null -> root.optJSONObject("status") ?: root
                else -> root
            }

            val queuedCount = firstNonNegativeInt(
                target,
                "queued_count", "queuedCount", "queued", "pending_count", "pendingCount", "waiting_count", "waitingCount"
            ) ?: 0
            val queueStatusText = firstNonBlank(target, "queue_status", "queueStatus", "state", "status")
            val isIndexing = firstBooleanOrNull(
                target,
                "is_indexing", "isIndexing", "indexing", "is_running", "isRunning", "running", "active"
            ) ?: (queueStatusText.lowercase() in setOf("indexing", "running", "active", "processing"))

            val enginesObj = target.optJSONObject("engines") ?: target.optJSONObject("models")
            val enginesArr = target.optJSONArray("engines") ?: target.optJSONArray("models")

            fun findEngineJson(vararg aliases: String): JSONObject? {
                if (enginesObj != null) {
                    for (alias in aliases) {
                        enginesObj.optJSONObject(alias)?.let { return it }
                    }
                    val keys = enginesObj.keys()
                    while (keys.hasNext()) {
                        val key = keys.next()
                        if (aliases.any { it.equals(key, ignoreCase = true) }) {
                            enginesObj.optJSONObject(key)?.let { return it }
                        }
                    }
                }
                if (enginesArr != null) {
                    for (i in 0 until enginesArr.length()) {
                        val item = enginesArr.optJSONObject(i) ?: continue
                        val candidateId = firstNonBlank(item, "id", "key", "type", "role", "label", "name", "model")
                        if (aliases.any { candidateId.equals(it, ignoreCase = true) || candidateId.contains(it, ignoreCase = true) }) {
                            return item
                        }
                    }
                }
                for (alias in aliases) {
                    target.optJSONObject(alias)?.let { return it }
                }
                return null
            }

            fun extractStringList(obj: JSONObject?, vararg keys: String): List<String> {
                if (obj == null) return emptyList()
                val collected = linkedSetOf<String>()
                for (key in keys) {
                    if (!obj.has(key) || obj.isNull(key)) continue
                    val raw = obj.opt(key)
                    when (raw) {
                        is JSONArray -> {
                            for (i in 0 until raw.length()) {
                                when (val entry = raw.opt(i)) {
                                    is String -> entry.trim().takeIf { it.isNotEmpty() }?.let(collected::add)
                                    is JSONObject -> firstNonBlank(
                                        entry,
                                        "name", "model", "model_name", "id", "path"
                                    ).takeIf { it.isNotEmpty() }?.let(collected::add)
                                }
                            }
                        }
                        is String -> {
                            raw.split(',', ';', '\n')
                                .map { it.trim() }
                                .filter { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                                .forEach(collected::add)
                        }
                    }
                }
                return collected.toList()
            }

            fun findTopLevelListForAliases(containerKey: String, vararg aliases: String): List<String> {
                val container = target.optJSONObject(containerKey) ?: return emptyList()
                for (alias in aliases) {
                    if (container.has(alias) && !container.isNull(alias)) {
                        val arr = container.optJSONArray(alias)
                        if (arr != null) {
                            return extractStringList(container, alias)
                        }
                    }
                }
                val keys = container.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    if (aliases.any { it.equals(key, ignoreCase = true) }) {
                        return extractStringList(container, key)
                    }
                }
                return emptyList()
            }

            fun buildEngine(
                canonicalId: String,
                displayLabel: String,
                defaultModel: String,
                vararg aliases: String
            ): IndexingEngineInfo {
                val obj = findEngineJson(*aliases) ?: return IndexingEngineInfo(
                    id = canonicalId,
                    displayLabel = displayLabel,
                    modelName = defaultModel,
                    path = "",
                    paths = emptyList(),
                    availableModels = listOf(defaultModel),
                    isReady = false
                )
                val modelName = firstNonBlank(
                    obj,
                    "active_model", "activeModel", "selected_model", "selectedModel",
                    "model", "model_name", "modelName", "name", "engine"
                ).ifEmpty { defaultModel }
                val singlePath = firstNonBlank(
                    obj,
                    "path", "model_path", "modelPath", "binary_path", "binaryPath", "location", "dir", "folder"
                )
                val multiPaths = extractStringList(
                    obj,
                    "paths", "folders", "dirs", "directories", "search_paths", "searchPaths", "model_paths", "modelPaths"
                )
                val topPaths = findTopLevelListForAliases("paths", *aliases) +
                    findTopLevelListForAliases("folders", *aliases)
                val mergedPaths = (listOfNotNull(singlePath.takeIf { it.isNotEmpty() }) + multiPaths + topPaths)
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()

                val engineModels = extractStringList(
                    obj,
                    "available_models", "availableModels", "discovered_models", "discoveredModels",
                    "models", "options", "candidates"
                )
                val topModels = findTopLevelListForAliases("available_models", *aliases) +
                    findTopLevelListForAliases("discovered_models", *aliases)
                val mergedModels = (engineModels + topModels + listOf(modelName))
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()

                val statusStr = firstNonBlank(obj, "status", "state").lowercase()
                val ready = firstBooleanOrNull(
                    obj,
                    "ready", "is_ready", "isReady", "available", "is_available", "isAvailable", "exists", "found", "loaded", "ok"
                ) ?: when (statusStr) {
                    "ready", "ok", "available", "found", "loaded", "active" -> true
                    "not_found", "not found", "missing", "unavailable", "error", "disabled" -> false
                    else -> false
                }
                return IndexingEngineInfo(
                    id = canonicalId,
                    displayLabel = displayLabel,
                    modelName = modelName,
                    path = singlePath.ifEmpty { mergedPaths.firstOrNull().orEmpty() },
                    paths = mergedPaths,
                    availableModels = mergedModels,
                    isReady = ready
                )
            }

            val engines = listOf(
                buildEngine(
                    canonicalId = "text_embedding",
                    displayLabel = "Text Embedding",
                    defaultModel = "bge-m3",
                    "text_embedding", "textEmbedding", "embedding", "text", "Text Embedding", "bge-m3"
                ),
                buildEngine(
                    canonicalId = "reranker",
                    displayLabel = "Reranker",
                    defaultModel = "bge-reranker-v2-m3",
                    "reranker", "rerank", "Reranker", "bge-reranker-v2-m3"
                ),
                buildEngine(
                    canonicalId = "vision_embedding",
                    displayLabel = "Vision Embedding",
                    defaultModel = "siglip2",
                    "vision_embedding", "visionEmbedding", "vision", "Vision Embedding", "siglip2"
                ),
                buildEngine(
                    canonicalId = "ocr_engine",
                    displayLabel = "OCR Engine",
                    defaultModel = "tesseract",
                    "ocr_engine", "ocrEngine", "ocr", "OCR Engine", "tesseract"
                )
            )

            IndexingStatusResponse(
                queuedCount = queuedCount,
                isIndexing = isIndexing,
                engines = engines
            )
        }.getOrNull()
    }

    private fun firstNonNegativeInt(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val raw = obj.opt(key)
                if (raw is Number) {
                    val v = raw.toInt()
                    if (v >= 0) return v
                } else if (raw is String) {
                    raw.trim().toIntOrNull()?.takeIf { it >= 0 }?.let { return it }
                }
            }
        }
        return null
    }

    private fun parsePercentInt(obj: JSONObject, vararg keys: String): Int? {
        for (key in keys) {
            if (!obj.has(key) || obj.isNull(key)) continue
            val raw = obj.opt(key)
            if (raw is JSONObject || raw is JSONArray) continue
            when (raw) {
                is Double, is Float -> {
                    val d = (raw as Number).toDouble()
                    if (d.isNaN()) continue
                    val pct = if (d > 0.0 && d < 1.0) kotlin.math.round(d * 100.0).toInt() else kotlin.math.round(d).toInt()
                    return pct.coerceIn(0, 100)
                }
                is Number -> return raw.toInt().coerceIn(0, 100)
                is String -> {
                    val cleaned = raw.trim().removeSuffix("%").trim()
                    cleaned.toDoubleOrNull()?.let { d ->
                        val pct = if (d > 0.0 && d < 1.0) kotlin.math.round(d * 100.0).toInt() else kotlin.math.round(d).toInt()
                        return pct.coerceIn(0, 100)
                    }
                }
            }
        }
        return null
    }

    private fun firstBooleanOrNull(obj: JSONObject, vararg keys: String): Boolean? {
        for (key in keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                val raw = obj.opt(key)
                if (raw is Boolean) return raw
                if (raw is Number) return raw.toInt() != 0
                if (raw is String) {
                    when (raw.trim().lowercase()) {
                        "true", "1", "yes" -> return true
                        "false", "0", "no" -> return false
                    }
                }
            }
        }
        return null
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
