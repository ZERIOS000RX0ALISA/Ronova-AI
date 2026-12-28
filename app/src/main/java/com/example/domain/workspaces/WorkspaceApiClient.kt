package com.example.domain.workspaces

import com.example.domain.error.NetworkErrorMapper
import com.example.domain.ronova.RonovaServerClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException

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
        pin: String = ""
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
        val targetUrl = "$normalizedBase/api/workspaces"
        val payload = JSONObject().apply {
            put("name", cleanName)
            put("icon", iconKey.wireKey)
            put("color", colorKey.wireKey)
            put("system_prompt", systemPrompt.trim())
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
                val parsed = bodyString?.let { WorkspaceJsonParser.parseWorkspaceResponse(it) }
                    ?: return@withContext Result.failure(IOException("Invalid workspace response from $targetUrl"))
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
            strictMemoryIsolation?.let { put("strict_memory_isolation", it) }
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
        pin: String = ""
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

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = cleanFilename,
                body = bytes.toRequestBody(mediaType)
            )
            .build()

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
