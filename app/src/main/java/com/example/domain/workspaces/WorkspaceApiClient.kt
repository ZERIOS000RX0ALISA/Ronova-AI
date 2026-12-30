package com.example.domain.workspaces

import com.example.domain.error.NetworkErrorMapper
import com.example.domain.ronova.RonovaServerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class WorkspaceNotFoundException(message: String) : IOException(message)

class WorkspaceApiClient(
    private val client: OkHttpClient = RonovaServerClient.defaultClient
) {
    suspend fun fetchWorkspaces(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<List<RemoteWorkspaceDto>> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/workspaces"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(WorkspaceJsonParser.parseWorkspaceList(bodyString.orEmpty()))
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun createWorkspace(
        baseUrl: String,
        name: String,
        iconKey: WorkspaceIconKey = WorkspaceIconKey.FOLDER,
        colorKey: WorkspaceColorKey = WorkspaceColorKey.CHARCOAL,
        systemPrompt: String = "",
        strictMemoryIsolation: Boolean = true,
        username: String = "",
        pin: String = "",
        id: String? = null
    ): Result<RemoteWorkspaceDto> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace name cannot be empty."))
        }
        val cleanId = id?.trim()?.takeIf { it.isNotEmpty() }
        val targetUrl = "$normalizedBase/api/workspaces"
        val payload = JSONObject().apply {
            cleanId?.let { put("id", it) }
            put("name", cleanName)
            put("icon", iconKey.wireKey)
            put("color", colorKey.wireKey)
            put("system_prompt", systemPrompt.trim())
            put("strict_isolation", strictMemoryIsolation)
            put("strict_memory_isolation", strictMemoryIsolation)
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = parseUpsertWorkspaceResponse(
                    bodyString = bodyString,
                    fallbackId = cleanId,
                    fallbackName = cleanName,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = systemPrompt.trim(),
                    strictIsolation = strictMemoryIsolation
                ) ?: return@withContext Result.failure(IOException("Invalid workspace response from $targetUrl"))
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun putWorkspace(
        baseUrl: String,
        workspaceId: String,
        name: String,
        iconKey: WorkspaceIconKey = WorkspaceIconKey.FOLDER,
        colorKey: WorkspaceColorKey = WorkspaceColorKey.CHARCOAL,
        systemPrompt: String = "",
        strictMemoryIsolation: Boolean = true,
        username: String = "",
        pin: String = ""
    ): Result<RemoteWorkspaceDto> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID cannot be blank."))
        }
        val cleanName = name.trim().ifEmpty { "Workspace" }
        val targetUrl = "$normalizedBase/api/workspaces/$cleanId"
        val payload = JSONObject().apply {
            put("id", cleanId)
            put("name", cleanName)
            put("icon", iconKey.wireKey)
            put("color", colorKey.wireKey)
            put("system_prompt", systemPrompt.trim())
            put("strict_isolation", strictMemoryIsolation)
            put("strict_memory_isolation", strictMemoryIsolation)
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .put(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanId",
                        responseBody = bodyString
                    )
                    if (response.code == 404) {
                        return@withContext Result.failure(WorkspaceNotFoundException(msg))
                    }
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = parseUpsertWorkspaceResponse(
                    bodyString = bodyString,
                    fallbackId = cleanId,
                    fallbackName = cleanName,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = systemPrompt.trim(),
                    strictIsolation = strictMemoryIsolation
                ) ?: RemoteWorkspaceDto(
                    id = cleanId,
                    name = cleanName,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = systemPrompt.trim(),
                    strictMemoryIsolation = strictMemoryIsolation,
                    updatedAtMs = System.currentTimeMillis()
                )
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun updateWorkspace(
        baseUrl: String,
        workspaceId: String,
        name: String? = null,
        iconKey: WorkspaceIconKey? = null,
        colorKey: WorkspaceColorKey? = null,
        systemPrompt: String? = null,
        strictMemoryIsolation: Boolean? = null,
        username: String = "",
        pin: String = ""
    ): Result<RemoteWorkspaceDto> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/workspaces/$cleanId"
        val payload = JSONObject().apply {
            name?.trim()?.takeIf { it.isNotEmpty() }?.let { put("name", it) }
            iconKey?.let { put("icon", it.wireKey) }
            colorKey?.let { put("color", it.wireKey) }
            systemPrompt?.let { put("system_prompt", it.trim()) }
            strictMemoryIsolation?.let {
                put("strict_isolation", it)
                put("strict_memory_isolation", it)
            }
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .patch(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanId",
                        responseBody = bodyString
                    )
                    if (response.code == 404) {
                        return@withContext Result.failure(WorkspaceNotFoundException(msg))
                    }
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { WorkspaceJsonParser.parseWorkspaceResponse(it) }
                    ?: RemoteWorkspaceDto(
                        id = cleanId,
                        name = name ?: "Workspace",
                        iconKey = iconKey ?: WorkspaceIconKey.FOLDER,
                        colorKey = colorKey ?: WorkspaceColorKey.CHARCOAL,
                        systemPrompt = systemPrompt.orEmpty(),
                        strictMemoryIsolation = strictMemoryIsolation ?: true,
                        updatedAtMs = System.currentTimeMillis()
                    )
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun deleteWorkspace(
        baseUrl: String,
        workspaceId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/workspaces/$cleanId"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .delete()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful && response.code != 404) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanId",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun fetchWorkspaceSources(
        baseUrl: String,
        workspaceId: String,
        username: String = "",
        pin: String = ""
    ): Result<List<WorkspaceSourceItem>> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/workspaces/$cleanId/sources"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanId/sources",
                        responseBody = bodyString
                    )
                    if (response.code == 404) {
                        return@withContext Result.failure(WorkspaceNotFoundException(msg))
                    }
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(
                    WorkspaceJsonParser.parseSourcesList(
                        raw = bodyString.orEmpty(),
                        fallbackWorkspaceId = cleanId
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun uploadWorkspaceSource(
        baseUrl: String,
        workspaceId: String,
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        username: String = "",
        pin: String = "",
        workspaceName: String? = null
    ): Result<WorkspaceSourceItem> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID cannot be blank."))
        }
        val cleanFilename = filename.trim().ifEmpty { "source_document" }
        val resolvedMime = mimeType.trim().ifEmpty { "application/octet-stream" }
        val mediaType = runCatching { resolvedMime.toMediaType() }
            .getOrDefault("application/octet-stream".toMediaType())

        val multipartBuilder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = cleanFilename,
                body = bytes.toRequestBody(mediaType)
            )
        workspaceName?.trim()?.takeIf { it.isNotEmpty() }?.let { wsName ->
            multipartBuilder.addFormDataPart("workspace_name", wsName)
        }
        val multipartBody = multipartBuilder.build()

        val targetUrl = "$normalizedBase/api/workspaces/$cleanId/sources"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .post(multipartBody)
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanId/sources",
                        responseBody = bodyString
                    )
                    if (response.code == 404) {
                        return@withContext Result.failure(WorkspaceNotFoundException(msg))
                    }
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let {
                    WorkspaceJsonParser.parseSourceResponse(it, fallbackWorkspaceId = cleanId)
                } ?: WorkspaceSourceItem(
                    id = "src_${System.currentTimeMillis()}",
                    workspaceId = cleanId,
                    filename = cleanFilename,
                    fileType = WorkspaceJsonParser.inferFileTypeLabel(cleanFilename, resolvedMime),
                    mimeType = resolvedMime,
                    sizeBytes = bytes.size.toLong(),
                    status = SourceIndexStatus.INDEXED,
                    createdAtMs = System.currentTimeMillis()
                )
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun deleteWorkspaceSource(
        baseUrl: String,
        workspaceId: String,
        sourceId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanWsId = workspaceId.trim()
        val cleanSourceId = sourceId.trim()
        if (cleanWsId.isEmpty() || cleanSourceId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID and Source ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/workspaces/$cleanWsId/sources/$cleanSourceId"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .delete()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful && response.code != 404) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanWsId/sources/$cleanSourceId",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun fetchWorkspaceMap(
        baseUrl: String,
        workspaceId: String,
        username: String = "",
        pin: String = ""
    ): Result<List<WorkspaceMapEntry>> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanId = workspaceId.trim()
        if (cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Workspace ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/workspaces/$cleanId/map"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/workspaces/$cleanId/map",
                        responseBody = bodyString
                    )
                    if (response.code == 404) {
                        return@withContext Result.failure(WorkspaceNotFoundException(msg))
                    }
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(WorkspaceJsonParser.parseWorkspaceMap(bodyString.orEmpty()))
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun fetchSilverPlaceStatus(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<IndexingStatusResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/silverplace/status"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/silverplace/status",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { WorkspaceJsonParser.parseIndexingStatus(it) }
                    ?: IndexingStatusResponse()
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun triggerSilverPlace(
        baseUrl: String,
        workspaceId: String? = null,
        username: String = "",
        pin: String = "",
        onProgressEvent: ((SilverPlaceProgressEvent) -> Unit)? = null
    ): Result<IndexingStatusResponse?> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/silverplace/trigger"
        val payload = JSONObject().apply {
            workspaceId?.trim()?.takeIf { it.isNotEmpty() }?.let {
                put("workspace_id", it)
            }
        }.toString()

        val acceptHeader = if (onProgressEvent != null) {
            "application/json, text/event-stream"
        } else {
            "application/json"
        }
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", acceptHeader)
            .applyRonovaIdentityHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                val contentType = response.header("Content-Type").orEmpty()
                if (!response.isSuccessful) {
                    val bodyString = response.body?.string()
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/silverplace/trigger",
                        responseBody = bodyString
                    )
                    if (response.code == 404) {
                        return@withContext Result.failure(WorkspaceNotFoundException(msg))
                    }
                    return@withContext Result.failure(IOException(msg))
                }
                if (contentType.contains("text/event-stream", ignoreCase = true)) {
                    val body = response.body ?: return@withContext Result.success(IndexingStatusResponse(isIndexing = true))
                    parseSseStream(
                        reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8)),
                        workspaceFilter = workspaceId?.trim().orEmpty(),
                        allowGenericEvents = true
                    ) { evt ->
                        onProgressEvent?.invoke(evt)
                    }
                    return@withContext Result.success(IndexingStatusResponse(isIndexing = true))
                }
                val bodyString = response.body?.string()
                val parsed = bodyString?.let { WorkspaceJsonParser.parseIndexingStatus(it) }
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    fun observeSilverPlaceProgress(
        baseUrl: String,
        workspaceId: String? = null,
        username: String = "",
        pin: String = ""
    ): Flow<SilverPlaceProgressEvent> = flow {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@flow
        }
        val cleanWsId = workspaceId?.trim().orEmpty()
        val sseClient = client.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()

        val primaryUrl = "$normalizedBase/api/silverplace/events".toHttpUrlOrNull()
            ?.newBuilder()
            ?.apply {
                if (cleanWsId.isNotEmpty()) {
                    addQueryParameter("workspace_id", cleanWsId)
                }
            }
            ?.build()
            ?.toString()
            ?: return@flow

        val fallbackUrl = "$normalizedBase/api/events".toHttpUrlOrNull()
            ?.newBuilder()
            ?.apply {
                if (cleanWsId.isNotEmpty()) {
                    addQueryParameter("workspace_id", cleanWsId)
                }
            }
            ?.build()
            ?.toString()

        val candidateUrls = listOfNotNull(primaryUrl, fallbackUrl)
        for (url in candidateUrls) {
            if (!currentCoroutineContext().isActive) break
            val request = Request.Builder()
                .url(url)
                .header("Accept", "text/event-stream")
                .header("Cache-Control", "no-cache")
                .applyRonovaIdentityHeaders(username, pin)
                .get()
                .build()

            val call = sseClient.newCall(request)
            try {
                val shouldTryNext = call.execute().use { response ->
                    if (response.code == 404 || response.code == 405 || response.code == 501) {
                        true
                    } else if (!response.isSuccessful) {
                        false
                    } else {
                        val contentType = response.header("Content-Type").orEmpty()
                        val body = response.body ?: return@use false
                        if (contentType.contains("application/json", ignoreCase = true) &&
                            !contentType.contains("text/event-stream", ignoreCase = true)
                        ) {
                            val jsonText = body.string()
                            WorkspaceJsonParser.parseSilverPlaceProgressEvent(jsonText)?.let { evt ->
                                if (matchesWorkspaceFilter(evt, cleanWsId)) {
                                    emit(evt)
                                }
                            }
                            return@use false
                        }
                        val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
                        val isSharedEventsEndpoint = url == fallbackUrl
                        parseSseStream(
                            reader = reader,
                            workspaceFilter = cleanWsId,
                            allowGenericEvents = !isSharedEventsEndpoint
                        ) { evt ->
                            emit(evt)
                        }
                        false
                    }
                }
                if (!shouldTryNext) break
            } catch (_: Exception) {
                call.cancel()
                break
            } finally {
                call.cancel()
            }
        }
    }.flowOn(Dispatchers.IO)

    private suspend fun parseSseStream(
        reader: BufferedReader,
        workspaceFilter: String,
        allowGenericEvents: Boolean,
        onEvent: suspend (SilverPlaceProgressEvent) -> Unit
    ) {
        reader.use { bufferedReader ->
            var currentEventType: String? = null
            val dataLines = mutableListOf<String>()

            suspend fun flushFrame() {
                if (dataLines.isEmpty()) {
                    currentEventType = null
                    return
                }
                val payload = dataLines.joinToString("\n").trim()
                val eventType = currentEventType
                dataLines.clear()
                currentEventType = null
                if (payload.isEmpty() || payload == "[DONE]") return

                val isSilverPlaceEvent = eventType.equals("silverplace_progress", ignoreCase = true) ||
                    (allowGenericEvents && (eventType.isNullOrBlank() || eventType.equals("progress", ignoreCase = true) || eventType.equals("message", ignoreCase = true)))
                if (!isSilverPlaceEvent) {
                    val obj = runCatching { JSONObject(payload) }.getOrNull()
                    val innerType = obj?.optString("event", "")?.ifBlank { obj.optString("type", "") }.orEmpty()
                    if (!innerType.equals("silverplace_progress", ignoreCase = true)) return
                }

                WorkspaceJsonParser.parseSilverPlaceProgressEvent(payload)?.let { evt ->
                    if (matchesWorkspaceFilter(evt, workspaceFilter)) {
                        onEvent(evt)
                    }
                }
            }

            while (currentCoroutineContext().isActive) {
                val rawLine = bufferedReader.readLine() ?: break
                val trimmed = rawLine.trim()
                if (trimmed.isEmpty()) {
                    flushFrame()
                    continue
                }
                if (trimmed.startsWith(":")) {
                    continue
                }
                if (trimmed.startsWith("event:")) {
                    currentEventType = trimmed.removePrefix("event:").trim()
                    continue
                }
                if (trimmed.startsWith("data:")) {
                    val chunk = trimmed.removePrefix("data:").trim()
                    if (chunk == "[DONE]") {
                        flushFrame()
                        break
                    }
                    dataLines.add(chunk)
                    // Fast path: single-line complete JSON object dispatches immediately
                    // even if the server omits an empty delimiter line between frames.
                    if (dataLines.size == 1 && chunk.startsWith("{") && chunk.endsWith("}")) {
                        val validJson = runCatching { JSONObject(chunk) }.isSuccess
                        if (validJson) {
                            flushFrame()
                        }
                    }
                }
            }
            flushFrame()
        }
    }

    private fun matchesWorkspaceFilter(
        event: SilverPlaceProgressEvent,
        workspaceFilter: String
    ): Boolean {
        if (workspaceFilter.isBlank() || event.workspaceId.isBlank()) return true
        return event.workspaceId.equals(workspaceFilter, ignoreCase = true)
    }

    suspend fun updateSilverPlaceConfig(
        baseUrl: String,
        engineId: String,
        activeModel: String? = null,
        paths: List<String>? = null,
        username: String = "",
        pin: String = ""
    ): Result<IndexingStatusResponse?> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanEngine = engineId.trim()
        if (cleanEngine.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Engine ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/silverplace/config"
        val payload = JSONObject().apply {
            put("engine", cleanEngine)
            put("engine_id", cleanEngine)
            activeModel?.trim()?.takeIf { it.isNotEmpty() }?.let { model ->
                put("model", model)
                put("active_model", model)
            }
            if (paths != null) {
                val cleanPaths = paths.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
                val arr = JSONArray()
                cleanPaths.forEach { arr.put(it) }
                put("paths", arr)
                put("folders", arr)
                cleanPaths.firstOrNull()?.let { put("path", it) }
            }
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .patch(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/silverplace/config",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { WorkspaceJsonParser.parseIndexingStatus(it) }
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun deleteChat(
        baseUrl: String,
        chatId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanChatId = chatId.trim()
        if (cleanChatId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Chat ID cannot be blank."))
        }
        val targetUrl = "$normalizedBase/api/chats/$cleanChatId"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .delete()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful && response.code != 404) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/chats/$cleanChatId",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    private fun parseUpsertWorkspaceResponse(
        bodyString: String?,
        fallbackId: String?,
        fallbackName: String,
        iconKey: WorkspaceIconKey,
        colorKey: WorkspaceColorKey,
        systemPrompt: String,
        strictIsolation: Boolean
    ): RemoteWorkspaceDto? {
        val raw = bodyString?.trim().orEmpty()
        if (raw.isEmpty()) {
            return fallbackId?.let {
                RemoteWorkspaceDto(
                    id = it,
                    name = fallbackName,
                    iconKey = iconKey,
                    colorKey = colorKey,
                    systemPrompt = systemPrompt,
                    strictMemoryIsolation = strictIsolation,
                    updatedAtMs = System.currentTimeMillis()
                )
            }
        }
        WorkspaceJsonParser.parseWorkspaceResponse(raw)?.let { return it }
        return runCatching {
            val root = JSONObject(raw)
            val target = root.optJSONObject("workspace")
                ?: root.optJSONObject("data")
                ?: root
            val parsedId = listOf("id", "workspace_id", "uuid")
                .firstNotNullOfOrNull { key ->
                    target.optString(key, "").trim().takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) }
                }
                ?: fallbackId
                ?: return@runCatching null
            RemoteWorkspaceDto(
                id = parsedId,
                name = fallbackName,
                iconKey = iconKey,
                colorKey = colorKey,
                systemPrompt = systemPrompt,
                strictMemoryIsolation = strictIsolation,
                updatedAtMs = System.currentTimeMillis()
            )
        }.getOrNull()
    }

    private fun Request.Builder.applyRonovaIdentityHeaders(
        username: String,
        pin: String
    ): Request.Builder {
        val cleanUser = RonovaServerClient.sanitizeUsername(username)
        val cleanPin = RonovaServerClient.sanitizePin(pin)
        if (cleanUser.isNotEmpty()) {
            header(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
        }
        if (cleanPin.isNotEmpty()) {
            header(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
        }
        return this
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
