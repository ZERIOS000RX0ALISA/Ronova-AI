package com.example.domain.agent

import com.example.domain.error.NetworkErrorMapper
import com.example.domain.ronova.RonovaServerClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class AgentApiClient(
    private val client: OkHttpClient = defaultAgentClient
) {
    suspend fun startAgent(
        baseUrl: String,
        goal: String,
        safetyMode: AgentSafetyMode,
        installedApps: List<InstalledAppInfo>,
        workspaceId: String? = null,
        username: String = "",
        pin: String = "",
        timeoutSecs: Int = 0
    ): Result<AgentStartResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Ronova Server is not configured.")
            )
        }
        val targetUrl = "$normalizedBase/api/agent/start"
        val appsArray = JSONArray().apply {
            installedApps.forEach { put(it.toJsonObject()) }
        }
        val payload = JSONObject().apply {
            put("goal", goal.trim())
            put("mode", safetyMode.wireValue)
            put("safety_mode", safetyMode.wireValue)
            put("installed_apps", appsArray)
            put("platform", "android")
            if (!workspaceId.isNullOrBlank()) {
                put("workspace_id", workspaceId)
            }
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            val callClient = clientWithAgentTimeout(timeoutSecs)
            callClient.newCall(request).execute().use { response ->
                val body = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/agent/start",
                        responseBody = body
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = body?.let { AgentJsonParser.parseStartResponse(it) }
                    ?: return@withContext Result.failure(
                        IOException("Invalid /api/agent/start response from server.")
                    )
                Result.success(parsed)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    suspend fun stepAgent(
        baseUrl: String,
        sessionId: String,
        stepId: Int,
        currentPackage: String,
        uiTree: List<CompressedUiNode>,
        screenWidth: Int,
        screenHeight: Int,
        screenshotB64: String? = null,
        lastActionResult: String? = null,
        approved: Boolean? = null,
        username: String = "",
        pin: String = "",
        timeoutSecs: Int = 0
    ): Result<AgentStepResponse> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Ronova Server is not configured.")
            )
        }
        val targetUrl = "$normalizedBase/api/agent/step"
        val uiArray = JSONArray().apply {
            uiTree.forEach { put(it.toJsonObject()) }
        }
        val payload = JSONObject().apply {
            put("session_id", sessionId)
            put("step_id", stepId)
            put("current_package", currentPackage)
            put("ui_tree", uiArray)
            put(
                "screen_size",
                JSONObject().apply {
                    put("width", screenWidth)
                    put("height", screenHeight)
                }
            )
            if (!screenshotB64.isNullOrBlank()) {
                put("screenshot_b64", screenshotB64)
            }
            if (!lastActionResult.isNullOrBlank()) {
                put("last_action_result", lastActionResult)
            }
            if (approved != null) {
                put("approved", approved)
            }
        }.toString()

        var lastError: Throwable? = null
        val retryDelays = longArrayOf(800L, 1600L)
        for (attempt in 0..retryDelays.size) {
            val request = Request.Builder()
                .url(targetUrl)
                .header("Accept", "application/json")
                .applyRonovaHeaders(username, pin)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()

            val callClient = clientWithAgentTimeout(timeoutSecs)
            try {
                callClient.newCall(request).execute().use { response ->
                    val body = response.body?.string()
                    if (response.code == 401) {
                        return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                    }
                    if (response.code == 403) {
                        return@withContext Result.failure(
                            com.example.domain.rotevia.BlacklistedByServerException(
                                com.example.domain.rotevia.RoTeViaConstants.BLOCKED_BLACKLIST
                            )
                        )
                    }
                    if (!response.isSuccessful) {
                        val msg = NetworkErrorMapper.mapHttpError(
                            code = response.code,
                            baseUrl = normalizedBase,
                            path = "/api/agent/step",
                            responseBody = body
                        )
                        val err = IOException(msg)
                        if (response.code in listOf(502, 503, 504, 408) && attempt < retryDelays.size) {
                            lastError = err
                        } else {
                            return@withContext Result.failure(err)
                        }
                    } else {
                        val parsed = body?.let { AgentJsonParser.parseStepResponse(it, stepId) }
                            ?: return@withContext Result.failure(
                                IOException("Invalid /api/agent/step response from server.")
                            )
                        return@withContext Result.success(parsed)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val mapped = NetworkErrorMapper.mapException(e, normalizedBase)
                if (attempt < retryDelays.size && isRetryableNetworkFailure(e, mapped)) {
                    lastError = mapped
                } else {
                    return@withContext Result.failure(mapped)
                }
            }

            if (attempt < retryDelays.size) {
                delay(retryDelays[attempt])
            }
        }

        Result.failure(lastError ?: IOException("Failed to execute agent step $stepId."))
    }

    suspend fun stopAgent(
        baseUrl: String,
        sessionId: String?,
        reason: String = "user_stopped",
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val normalizedBase = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (normalizedBase.isBlank() || normalizedBase.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val targetUrl = "$normalizedBase/api/agent/stop"
        val payload = JSONObject().apply {
            if (!sessionId.isNullOrBlank()) {
                put("session_id", sessionId)
            }
            put("reason", reason)
        }.toString()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            stopClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 404) {
                    val msg = NetworkErrorMapper.mapHttpError(
                        code = response.code,
                        baseUrl = normalizedBase,
                        path = "/api/agent/stop",
                        responseBody = response.body?.string()
                    )
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, normalizedBase))
        }
    }

    internal fun clientWithAgentTimeout(timeoutSecs: Int): OkHttpClient {
        val clampedSecs = timeoutSecs.coerceAtLeast(0).toLong()
        return client.newBuilder()
            .connectTimeout(AGENT_CONNECT_TIMEOUT_SECS, TimeUnit.SECONDS)
            .readTimeout(clampedSecs, TimeUnit.SECONDS)
            .callTimeout(clampedSecs, TimeUnit.SECONDS)
            .build()
    }

    private fun isRetryableNetworkFailure(raw: Exception, mapped: Exception): Boolean {
        return raw is IOException || RonovaServerClient.isTransientNetworkMessage(mapped.message)
    }

    private fun Request.Builder.applyRonovaHeaders(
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
        const val AGENT_CONNECT_TIMEOUT_SECS = 15L

        val defaultAgentClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(AGENT_CONNECT_TIMEOUT_SECS, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .addInterceptor(com.example.domain.ronova.RonovaAuthInterceptor(alwaysTreatAsRonovaServer = true))
            .build()

        private val stopClient: OkHttpClient = defaultAgentClient.newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .build()
    }
}
