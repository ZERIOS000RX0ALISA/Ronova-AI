package com.example.domain.rotevia

import com.example.domain.error.NetworkErrorMapper
import com.example.domain.ronova.RonovaServerClient
import kotlinx.coroutines.CancellationException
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

class RoTeViaApiClient(
    private val client: OkHttpClient = defaultClient
) {
    suspend fun fetchSettings(
        baseUrl: String,
        username: String = "",
        pin: String = "",
        fallback: RonovaSettings = RonovaSettings()
    ): Result<RonovaSettings> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val req = Request.Builder()
            .url("$base/api/ronova/settings")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .get()
            .build()
        executeJson(req, base, "/api/ronova/settings") { body ->
            RonovaSettings.mergeFromJson(body, fallback) ?: throw IOException("Invalid /api/ronova/settings response.")
        }
    }

    suspend fun saveSettings(
        baseUrl: String,
        settings: RonovaSettings,
        username: String = "",
        pin: String = ""
    ): Result<RonovaSettings> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val req = Request.Builder()
            .url("$base/api/ronova/settings")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .post(settings.toJsonObject().toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(req, base, "/api/ronova/settings") { body ->
            if (body.isBlank()) {
                settings
            } else {
                val merged = RonovaSettings.mergeFromJson(body, settings) ?: settings
                // Never let a stale/empty server echo wipe newly saved local blacklist packages on POST
                if (settings.rotevia.appBlacklist.isNotEmpty() && merged.rotevia.appBlacklist.isEmpty()) {
                    merged.copy(rotevia = merged.rotevia.copy(appBlacklist = settings.rotevia.appBlacklist))
                } else {
                    merged
                }
            }
        }
    }

    suspend fun submitApproval(
        baseUrl: String,
        approvalId: String,
        approved: Boolean,
        username: String = "",
        pin: String = ""
    ): ApproveResult = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext ApproveResult.Failed("Ronova Server is not configured.")
        }
        val payload = JSONObject().apply {
            put("approval_id", approvalId)
            put("approved", approved)
        }.toString()
        val req = Request.Builder()
            .url("$base/api/rotevia/approve")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            client.newCall(req).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 409) {
                    val status = runCatching { JSONObject(body).optString("status", "") }.getOrDefault("")
                    if (status.equals("cancelled", ignoreCase = true) || body.contains("cancel", ignoreCase = true) || body.isBlank()) {
                        return@withContext ApproveResult.CancelledByKillSwitch()
                    }
                    return@withContext ApproveResult.CancelledByKillSwitch()
                }
                if (response.code == 403) {
                    return@withContext ApproveResult.Failed(RoTeViaConstants.BLOCKED_BLACKLIST)
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, base, "/api/rotevia/approve", body)
                    return@withContext ApproveResult.Failed(msg)
                }
                val status = runCatching { JSONObject(body).optString("status", "ok") }.getOrDefault("ok")
                ApproveResult.Decided(approved = approved, status = status)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ApproveResult.Failed(NetworkErrorMapper.mapException(e, base).message ?: "Approval request failed")
        }
    }

    suspend fun fetchAuditLog(
        baseUrl: String,
        limit: Int = 100,
        username: String = "",
        pin: String = ""
    ): Result<List<AuditLogEntry>> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val req = Request.Builder()
            .url("$base/api/rotevia/audit?limit=${limit.coerceIn(1, 500)}")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .get()
            .build()
        executeJson(req, base, "/api/rotevia/audit") { body ->
            AuditLogEntry.parseList(body)
        }
    }

    suspend fun fetchSchedules(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<List<ScheduledNote>> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val req = Request.Builder()
            .url("$base/api/rotevia/schedules")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .get()
            .build()
        executeJson(req, base, "/api/rotevia/schedules") { body ->
            ScheduledNote.parseList(body)
        }
    }

    suspend fun createSchedule(
        baseUrl: String,
        rawNote: String,
        preApproved: Boolean,
        executionTarget: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<ScheduledNote> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val payload = JSONObject().apply {
            put("raw_note", rawNote)
            put("pre_approved", preApproved)
            if (!executionTarget.isNullOrBlank()) {
                put("execution_target", executionTarget)
            }
        }.toString()
        val req = Request.Builder()
            .url("$base/api/rotevia/schedules")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(req, base, "/api/rotevia/schedules") { body ->
            val obj = JSONObject(body)
            val candidate = obj.optJSONObject("schedule") ?: obj
            ScheduledNote.fromJsonObject(candidate) ?: throw IOException("Invalid schedule response.")
        }
    }

    suspend fun deleteSchedule(
        baseUrl: String,
        scheduleId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val req = Request.Builder()
            .url("$base/api/rotevia/schedules/$scheduleId")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .delete()
            .build()
        executeJson(req, base, "/api/rotevia/schedules/$scheduleId") { Unit }
    }

    suspend fun sendOcrFallback(
        baseUrl: String,
        screenshotB64: String,
        mode: String = "tesseract",
        prompt: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val base = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (base.isBlank() || base.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Ronova Server is not configured."))
        }
        val payload = JSONObject().apply {
            put("screenshot_b64", screenshotB64)
            put("mode", mode)
            if (!prompt.isNullOrBlank()) put("prompt", prompt)
        }.toString()
        val req = Request.Builder()
            .url("$base/api/rotevia/ocr")
            .header("Accept", "application/json")
            .applyRonovaHeaders(username, pin)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        executeJson(req, base, "/api/rotevia/ocr") { body ->
            val obj = JSONObject(body)
            obj.optString("text", obj.optString("result", body)).trim()
        }
    }

    private fun <T> executeJson(
        request: Request,
        baseUrl: String,
        path: String,
        parser: (String) -> T
    ): Result<T> {
        return try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (response.code == 401) {
                    return Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (response.code == 403 && (body.contains("blacklist", ignoreCase = true) || body.contains("BLOCKED", ignoreCase = true))) {
                    return Result.failure(BlacklistedByServerException(RoTeViaConstants.BLOCKED_BLACKLIST))
                }
                if (!response.isSuccessful) {
                    return Result.failure(
                        IOException(NetworkErrorMapper.mapHttpError(response.code, baseUrl, path, body))
                    )
                }
                Result.success(parser(body))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, baseUrl))
        }
    }

    private fun Request.Builder.applyRonovaHeaders(username: String, pin: String): Request.Builder {
        val cleanUser = RonovaServerClient.sanitizeUsername(username)
        val cleanPin = RonovaServerClient.sanitizePin(pin)
        if (cleanUser.isNotEmpty()) header(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
        if (cleanPin.isNotEmpty()) header(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
        return this
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        val defaultClient: OkHttpClient = RonovaServerClient.defaultClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }
}
