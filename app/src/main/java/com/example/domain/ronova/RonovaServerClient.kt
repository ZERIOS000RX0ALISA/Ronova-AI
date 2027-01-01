package com.example.domain.ronova

import com.example.data.model.ProfileCategory
import com.example.domain.error.NetworkErrorMapper
import com.example.domain.safety.SafetyJsonParser
import com.example.domain.safety.SafetyMode
import com.example.domain.safety.SafetyStatusResponse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class SafetyPinException(message: String) : IOException(message)

data class CatalogEntry(
    val name: String,
    val path: String
)

data class RonovaServerCatalog(
    val controllerPort: Int = 0,
    val portModel: Int = 0,
    val contextSize: Int = DEFAULT_CONTEXT_SIZE,
    val modelContextSizes: Map<String, Int> = emptyMap(),
    val llmEngines: List<CatalogEntry> = emptyList(),
    val llmModels: List<CatalogEntry> = emptyList(),
    val imageEngines: List<CatalogEntry> = emptyList(),
    val imageModels: List<CatalogEntry> = emptyList(),
    val loraModels: List<CatalogEntry> = emptyList(),
    val ttsEngines: List<CatalogEntry> = emptyList(),
    val ttsModels: List<CatalogEntry> = emptyList(),
    val sttEngines: List<CatalogEntry> = emptyList(),
    val sttModels: List<CatalogEntry> = emptyList(),
    val musicEngines: List<CatalogEntry> = emptyList(),
    val musicModels: List<CatalogEntry> = emptyList()
) {
    fun contextSizeForModel(modelName: String): Int {
        val cleanName = modelName.trim()
        if (cleanName.isNotEmpty()) {
            modelContextSizes[cleanName]?.takeIf { it > 0 }?.let { return it }
            modelContextSizes.entries.firstOrNull {
                it.key.equals(cleanName, ignoreCase = true)
            }?.value?.takeIf { it > 0 }?.let { return it }
        }
        return contextSize.takeIf { it > 0 } ?: DEFAULT_CONTEXT_SIZE
    }

    companion object {
        const val DEFAULT_CONTEXT_SIZE = 120_000
    }
}

data class RonovaUserSelection(
    val flash: String = AUTO,
    val think: String = AUTO,
    val astra: String = AUTO,
    val image: String = AUTO,
    val lora: String = AUTO,
    val tts: String = AUTO,
    val stt: String = AUTO,
    val music: String = AUTO
) {
    companion object {
        const val AUTO = "Auto"
    }
}

class RonovaServerClient(
    private val client: OkHttpClient = defaultClient
) {
    suspend fun fetchSettingTxt(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<RonovaServerCatalog> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'. Expected e.g. http://192.168.1.10:1234")
            )
        }

        val targetUrl = "$normalizedBase/api/v1/setting.txt"
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "text/plain")
            .applyRonovaIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/v1/setting.txt",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                if (bodyString == null) {
                    return@withContext Result.failure(
                        IOException("Empty response body received from $targetUrl")
                    )
                }
                Result.success(parseSettingTxt(bodyString))
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun pushSettingUsTxt(
        baseUrl: String,
        selection: RonovaUserSelection,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }

        val targetUrl = "$normalizedBase/api/v1/settingus.txt"
        val payload = serializeSettingUsTxt(selection)
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "text/plain")
            .applyRonovaIdentityHeaders(username, pin)
            .post(payload.toRequestBody(TEXT_PLAIN_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string()
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/v1/settingus.txt",
                        responseBody = errorBody
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun postChatMeta(
        baseUrl: String,
        chatId: String,
        title: String,
        workspace: String,
        excludeFromMemory: Boolean,
        pinnedNote: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        if (chatId.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("chat_id cannot be blank"))
        }

        val targetUrl = "$normalizedBase/api/v1/memory/chat-meta"
        val jsonPayload = JSONObject().apply {
            put("chat_id", chatId)
            put("title", title)
            put("workspace", workspace)
            put("exclude_from_memory", excludeFromMemory)
            put("pinned_note", pinnedNote)
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val errorBody = response.body?.string()
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/v1/memory/chat-meta",
                        responseBody = errorBody
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun fetchSafetyStatus(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<SafetyStatusResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/safety/status"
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
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/safety/status",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { SafetyJsonParser.parseStatusResponse(it) }
                    ?: return@withContext Result.failure(
                        IOException("Invalid safety status payload from $targetUrl")
                    )
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun setSafetyPin(
        baseUrl: String,
        safetyPin: String,
        currentSafetyPin: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<SafetyStatusResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val cleanNewPin = safetyPin.trim()
        if (cleanNewPin.length !in 4..6 || !cleanNewPin.all { it.isDigit() }) {
            return@withContext Result.failure(
                IllegalArgumentException("Safety PIN must be 4 to 6 digits.")
            )
        }

        val targetUrl = "$normalizedBase/api/safety/pin"
        val jsonPayload = JSONObject().apply {
            put("new_pin", cleanNewPin)
            val cleanCurrent = currentSafetyPin?.trim().orEmpty()
            if (cleanCurrent.isNotEmpty()) {
                put("current_pin", cleanCurrent)
            }
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (!response.isSuccessful) {
                    val serverDetail = SafetyJsonParser.parseErrorDetail(bodyString)
                    if (response.code in listOf(400, 401, 403, 422)) {
                        val fallback = if (response.code == 401 || response.code == 403) {
                            "Incorrect current Safety PIN."
                        } else {
                            "Unable to update Safety PIN."
                        }
                        val friendlyMsg = SafetyJsonParser.sanitizeUserSafetyError(serverDetail, fallback)
                        return@withContext Result.failure(SafetyPinException(friendlyMsg))
                    }
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/safety/pin",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { SafetyJsonParser.parseStatusResponse(it) }
                    ?: SafetyStatusResponse(mode = SafetyMode.STANDARD, hasPin = true, selfSafety = true)
                val refreshed = fetchSafetyStatus(
                    baseUrl = normalizedBase,
                    username = username,
                    pin = pin
                ).getOrNull()
                val finalStatus = (refreshed ?: parsed).copy(hasPin = true)
                Result.success(finalStatus)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun setSafetyMode(
        baseUrl: String,
        mode: SafetyMode,
        safetyPin: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<SafetyStatusResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/safety/mode"
        val jsonPayload = JSONObject().apply {
            put("mode", mode.wireValue)
            val cleanSafetyPin = safetyPin?.trim().orEmpty()
            if (cleanSafetyPin.isNotEmpty() && mode != SafetyMode.KIDS) {
                put("pin", cleanSafetyPin)
            }
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .post(jsonPayload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (!response.isSuccessful) {
                    val serverDetail = SafetyJsonParser.parseErrorDetail(bodyString)
                    if (response.code in listOf(400, 401, 403, 422)) {
                        val fallback = if (response.code == 401 || response.code == 403) {
                            "Incorrect Safety PIN. Please try again."
                        } else {
                            "Unable to change safety mode."
                        }
                        val friendlyMsg = SafetyJsonParser.sanitizeUserSafetyError(serverDetail, fallback)
                        return@withContext Result.failure(SafetyPinException(friendlyMsg))
                    }
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/safety/mode",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { SafetyJsonParser.parseStatusResponse(it) }
                    ?: SafetyStatusResponse(mode = mode, hasPin = !safetyPin.isNullOrBlank(), selfSafety = true)
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun fetchVisionStatus(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<VisionStatusResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/vision/status"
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
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/vision/status",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { VisionStatusParser.parseJson(it) }
                    ?: return@withContext Result.failure(
                        IOException("Invalid vision status payload from $targetUrl")
                    )
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun toggleVision(
        baseUrl: String,
        enabled: Boolean,
        username: String = "",
        pin: String = ""
    ): Result<VisionStatusResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/vision/toggle"
        val payload = JSONObject().put("enabled", enabled).toString()
        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaIdentityHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        // Reloading llama-server with/without mmproj can take up to 60s
        val toggleClient = client.newBuilder()
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        try {
            toggleClient.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/vision/toggle",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { VisionStatusParser.parseJson(it) }
                    ?: VisionStatusResponse(available = true, enabled = enabled)
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun fetchToolsCatalog(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<List<CatalogToolItem>> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val targetUrl = "$normalizedBase/api/tools/catalog"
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
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/tools/catalog",
                        responseBody = bodyString
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyString?.let { ToolsCatalogParser.parseJson(it) } ?: emptyList()
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun probeServerHealth(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<Long> = withContext(Dispatchers.IO) {
        val normalizedBase = normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed Ronova Server URL: '$baseUrl'.")
            )
        }
        val startedMs = System.currentTimeMillis()
        val request = Request.Builder()
            .url("$normalizedBase/api/v1/setting.txt")
            .header("Accept", "text/plain")
            .applyRonovaIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            healthProbeClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(
                            NetworkErrorMapper.mapHttpError(
                                code = response.code,
                                baseUrl = normalizedBase,
                                path = "/api/v1/setting.txt",
                                responseBody = response.body?.string()
                            )
                        )
                    )
                }
                val elapsed = (System.currentTimeMillis() - startedMs).coerceAtLeast(1L)
                Result.success(elapsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    private fun Request.Builder.applyRonovaIdentityHeaders(
        username: String,
        pin: String
    ): Request.Builder {
        val cleanUser = sanitizeUsername(username)
        val cleanPin = sanitizePin(pin)
        if (cleanUser.isNotEmpty()) {
            header(HEADER_RONOVA_USER, cleanUser)
        }
        if (cleanPin.isNotEmpty()) {
            header(HEADER_RONOVA_PIN, cleanPin)
        }
        return this
    }

    companion object {
        const val HEADER_RONOVA_USER = "X-Ronova-User"
        const val HEADER_RONOVA_PIN = "X-Ronova-Pin"
        const val HEADER_CHAT_ID = "X-Ronova-Chat-Id"
        const val HEADER_CHAT_TITLE = "X-Ronova-Chat-Title"
        const val HEADER_WORKSPACE = "X-Ronova-Workspace"
        const val HEADER_WORKSPACE_ID = "X-Ronova-Workspace-Id"
        const val INVALID_CREDENTIALS_MESSAGE = "Invalid Username or PIN for this Ronova Server"
        const val MAX_USERNAME_LENGTH = 32
        const val MAX_PIN_LENGTH = 32

        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addInterceptor(RonovaAuthInterceptor(alwaysTreatAsRonovaServer = true))
            .build()

        private val healthProbeClient: OkHttpClient = defaultClient.newBuilder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .writeTimeout(4, TimeUnit.SECONDS)
            .build()

        fun isTransientNetworkMessage(message: String?): Boolean {
            val lower = message?.trim()?.lowercase().orEmpty()
            if (lower.isEmpty()) return false
            if (lower.contains("invalid username or pin") || lower.contains("401")) return false
            return lower.contains("connection refused") ||
                lower.contains("timed out") ||
                lower.contains("timeout") ||
                lower.contains("reset") ||
                lower.contains("broken pipe") ||
                lower.contains("eof") ||
                lower.contains("502") ||
                lower.contains("503") ||
                lower.contains("504") ||
                lower.contains("restarting") ||
                lower.contains("unavailable") ||
                lower.contains("failed to connect") ||
                lower.contains("unable to connect") ||
                lower.contains("unable to reach") ||
                lower.contains("network") ||
                lower.contains("socket")
        }

        private val TEXT_PLAIN_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun encodeHeaderValue(raw: String): String {
            val singleLine = raw.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim()
            if (singleLine.isEmpty()) return ""
            val sb = StringBuilder(singleLine.length)
            for (ch in singleLine) {
                val code = ch.code
                if (code in 0x20..0x7E) {
                    sb.append(ch)
                } else {
                    val bytes = ch.toString().toByteArray(Charsets.UTF_8)
                    for (b in bytes) {
                        sb.append('%')
                        val hex = (b.toInt() and 0xFF).toString(16).uppercase()
                        if (hex.length == 1) sb.append('0')
                        sb.append(hex)
                    }
                }
            }
            return sb.toString()
        }

        fun sanitizeUsername(raw: String): String {
            return raw.filter { ch ->
                (ch in 'a'..'z') || (ch in 'A'..'Z') || (ch in '0'..'9') || ch == '_' || ch == '-'
            }.take(MAX_USERNAME_LENGTH)
        }

        fun sanitizePin(raw: String): String {
            return raw.trim().take(MAX_PIN_LENGTH)
        }

        fun normalizeServerBaseUrl(rawUrl: String): String {
            var cleaned = rawUrl.trim().trimEnd('/')
            if (cleaned.isEmpty()) return ""
            if (!cleaned.startsWith("http://", ignoreCase = true) &&
                !cleaned.startsWith("https://", ignoreCase = true)
            ) {
                cleaned = "http://$cleaned"
            }
            if (cleaned.endsWith("/v1", ignoreCase = true)) {
                cleaned = cleaned.dropLast(3).trimEnd('/')
            }
            return cleaned
        }

        fun extractServerOrigin(rawUrl: String): String {
            val normalized = normalizeServerBaseUrl(rawUrl)
            if (normalized.isBlank()) return ""
            val httpUrl = normalized.toHttpUrlOrNull() ?: return normalized
            val scheme = httpUrl.scheme.lowercase()
            val host = httpUrl.host.lowercase()
            val isDefaultPort = (scheme == "http" && httpUrl.port == 80) ||
                (scheme == "https" && httpUrl.port == 443)
            val portSuffix = if (isDefaultPort) "" else ":${httpUrl.port}"
            return "$scheme://$host$portSuffix"
        }

        fun classifyServerUrlSlot(rawUrl: String): ServerUrlSlot {
            val normalized = normalizeServerBaseUrl(rawUrl)
            if (normalized.isBlank()) return ServerUrlSlot.LOCAL
            val httpUrl = normalized.toHttpUrlOrNull()
            val host = httpUrl?.host?.lowercase().orEmpty()
            val isPrivateOrTailscale = host == "localhost" ||
                host == "127.0.0.1" ||
                host == "10.0.2.2" ||
                host.startsWith("192.168.") ||
                host.startsWith("10.") ||
                host.startsWith("100.") ||
                host.endsWith(".local")
            return if (normalized.startsWith("https://", ignoreCase = true) && !isPrivateOrTailscale) {
                ServerUrlSlot.REMOTE
            } else {
                ServerUrlSlot.LOCAL
            }
        }

        fun buildOpenAiBaseUrl(serverBaseUrl: String): String {
            val root = normalizeServerBaseUrl(serverBaseUrl)
            return if (root.isEmpty()) "" else "$root/v1"
        }

        fun resolveModelForCategory(
            category: String,
            selection: RonovaUserSelection,
            catalog: RonovaServerCatalog?
        ): String {
            val chosen = when (category.lowercase()) {
                ProfileCategory.FLASH -> selection.flash
                ProfileCategory.SYSTEM -> selection.think
                ProfileCategory.ASTRA -> selection.astra
                else -> selection.astra
            }.trim()

            return if (chosen.isNotEmpty() && !chosen.equals(RonovaUserSelection.AUTO, ignoreCase = true)) {
                chosen
            } else {
                catalog?.llmModels?.firstOrNull()?.name?.takeIf { it.isNotBlank() }
                    ?: RonovaUserSelection.AUTO
            }
        }

        fun parseSettingTxt(raw: String): RonovaServerCatalog {
            var controllerPort = 0
            var portModel = 0
            var contextSize = RonovaServerCatalog.DEFAULT_CONTEXT_SIZE
            val modelContextSizes = linkedMapOf<String, Int>()
            val llmEngines = mutableListOf<CatalogEntry>()
            val llmModels = mutableListOf<CatalogEntry>()
            val imageEngines = mutableListOf<CatalogEntry>()
            val imageModels = mutableListOf<CatalogEntry>()
            val loraModels = mutableListOf<CatalogEntry>()
            val ttsEngines = mutableListOf<CatalogEntry>()
            val ttsModels = mutableListOf<CatalogEntry>()
            val sttEngines = mutableListOf<CatalogEntry>()
            val sttModels = mutableListOf<CatalogEntry>()
            val musicEngines = mutableListOf<CatalogEntry>()
            val musicModels = mutableListOf<CatalogEntry>()

            var currentSection = ""

            for (rawLine in raw.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#") || line.startsWith(";")) continue

                if (line.startsWith("[") && line.endsWith("]") && line.length >= 2) {
                    currentSection = line.substring(1, line.length - 1).trim().uppercase()
                    continue
                }

                if (currentSection == "MODEL_CONTEXTS") {
                    parseModelContextLine(line)?.let { (modelName, ctxLimit) ->
                        modelContextSizes[modelName] = ctxLimit
                    }
                    continue
                }

                // Support context_size in [SERVER], [CONTEXT], [SETTINGS], or top-level key=value
                val eqIdx = line.indexOf('=')
                if (eqIdx > 0) {
                    val key = line.substring(0, eqIdx).trim().lowercase()
                    val value = line.substring(eqIdx + 1).trim()
                    if (key == "context_size") {
                        value.toIntOrNull()?.takeIf { it > 0 }?.let { contextSize = it }
                        continue
                    }
                    if (currentSection == "SERVER") {
                        when (key) {
                            "controller_port" -> value.toIntOrNull()?.let { controllerPort = it }
                            "port_model" -> value.toIntOrNull()?.let { portModel = it }
                        }
                        continue
                    }
                }

                when (currentSection) {
                    "LLM_ENGINES" -> parseCatalogLine(line)?.let(llmEngines::add)
                    "LLM_MODELS" -> parseCatalogLine(line)?.let(llmModels::add)
                    "IMAGE_ENGINES" -> parseCatalogLine(line)?.let(imageEngines::add)
                    "IMAGE_MODELS" -> parseCatalogLine(line)?.let(imageModels::add)
                    "LORA_MODELS" -> parseCatalogLine(line)?.let(loraModels::add)
                    "TTS_ENGINES" -> parseCatalogLine(line)?.let(ttsEngines::add)
                    "TTS_MODELS" -> parseCatalogLine(line)?.let(ttsModels::add)
                    "STT_ENGINES" -> parseCatalogLine(line)?.let(sttEngines::add)
                    "STT_MODELS" -> parseCatalogLine(line)?.let(sttModels::add)
                    "MUSIC_ENGINES" -> parseCatalogLine(line)?.let(musicEngines::add)
                    "MUSIC_MODELS" -> parseCatalogLine(line)?.let(musicModels::add)
                }
            }

            return RonovaServerCatalog(
                controllerPort = controllerPort,
                portModel = portModel,
                contextSize = contextSize,
                modelContextSizes = modelContextSizes.toMap(),
                llmEngines = llmEngines,
                llmModels = llmModels,
                imageEngines = imageEngines,
                imageModels = imageModels,
                loraModels = loraModels,
                ttsEngines = ttsEngines,
                ttsModels = ttsModels,
                sttEngines = sttEngines,
                sttModels = sttModels,
                musicEngines = musicEngines,
                musicModels = musicModels
            )
        }

        private fun parseModelContextLine(line: String): Pair<String, Int>? {
            val separatorIdx = when {
                line.contains('=') -> line.indexOf('=')
                line.contains('|') -> line.indexOf('|')
                else -> -1
            }
            if (separatorIdx <= 0) return null
            val modelName = line.substring(0, separatorIdx).trim()
            val ctxSize = line.substring(separatorIdx + 1).trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
            if (modelName.isEmpty()) return null
            return modelName to ctxSize
        }

        private fun parseCatalogLine(line: String): CatalogEntry? {
            val pipeIdx = line.indexOf('|')
            if (pipeIdx == -1) {
                return line.takeIf { it.isNotBlank() }?.let { CatalogEntry(name = it, path = "") }
            }
            val name = line.substring(0, pipeIdx).trim()
            val path = line.substring(pipeIdx + 1).trim()
            if (name.isEmpty()) return null
            return CatalogEntry(name = name, path = path)
        }

        fun serializeSettingUsTxt(selection: RonovaUserSelection): String {
            fun normalizedValue(v: String): String = v.trim().ifEmpty { RonovaUserSelection.AUTO }
            return buildString {
                append("[LLM_TIERS]\n")
                append("flash=").append(normalizedValue(selection.flash)).append('\n')
                append("think=").append(normalizedValue(selection.think)).append('\n')
                append("astra=").append(normalizedValue(selection.astra)).append('\n')
                append('\n')
                append("[MEDIA]\n")
                append("image=").append(normalizedValue(selection.image)).append('\n')
                append("lora=").append(normalizedValue(selection.lora)).append('\n')
                append("tts=").append(normalizedValue(selection.tts)).append('\n')
                append("stt=").append(normalizedValue(selection.stt)).append('\n')
                append("music=").append(normalizedValue(selection.music))
            }
        }
    }
}
