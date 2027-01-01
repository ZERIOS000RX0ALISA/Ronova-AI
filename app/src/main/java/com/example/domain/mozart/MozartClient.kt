package com.example.domain.mozart

import com.example.domain.error.NetworkErrorMapper
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.safety.SafetyJsonParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class MozartClient(
    private val standardClient: OkHttpClient = RonovaServerClient.defaultClient,
    private val streamingClient: OkHttpClient = defaultStreamingClient
) {
    fun streamExecute(
        baseUrl: String,
        proposal: MozartProposal,
        chatId: String? = null,
        selectedModelOverride: String? = null,
        username: String = "",
        pin: String = ""
    ): Flow<MozartStreamEvent> {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val payload = buildExecutePayload(
            proposal = proposal,
            chatId = chatId,
            selectedModelOverride = selectedModelOverride
        )
        return streamMozartEndpoint(
            root = root,
            path = "/api/mozart/execute",
            method = "POST",
            payload = payload,
            username = username,
            pin = pin
        )
    }

    internal fun buildExecutePayload(
        proposal: MozartProposal,
        chatId: String? = null,
        selectedModelOverride: String? = null
    ): JSONObject {
        val cleanOverride = selectedModelOverride?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("Auto", ignoreCase = true)
        }
        val effectiveProposal = if (
            cleanOverride != null &&
            (proposal.model.isBlank() || proposal.model.equals("Auto", ignoreCase = true))
        ) {
            proposal.copy(model = cleanOverride, modelId = cleanOverride)
        } else {
            proposal
        }
        return effectiveProposal.toJsonObject().apply {
            cleanOverride?.let { overrideModel ->
                val current = optString("model", "").trim()
                if (current.isEmpty() || current.equals("Auto", ignoreCase = true)) {
                    put("model", overrideModel)
                }
            }
            chatId?.takeIf { it.isNotBlank() }?.let { put("chat_id", it) }
        }
    }

    suspend fun fetchJobStatus(
        baseUrl: String,
        jobId: String,
        username: String = "",
        pin: String = ""
    ): Result<MozartActiveJobStatus?> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val cleanJobId = jobId.trim()
        if (root.isBlank() || root.toHttpUrlOrNull() == null || cleanJobId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL or jobId"))
        }
        val request = Request.Builder()
            .url("$root/api/mozart/status/$cleanJobId")
            .header("Accept", "application/json")
            .applyIdentityHeaders(username, pin)
            .get()
            .build()

        try {
            standardClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (response.code == 404 || response.code == 204) {
                    return@withContext Result.success(MozartActiveJobStatus(status = MozartServerJobStatus.IDLE))
                }
                if (!response.isSuccessful) {
                    val safety = bodyStr?.let { SafetyJsonParser.parseSafetyEvent(it) }
                    if (safety != null) {
                        return@withContext Result.success(
                            MozartActiveJobStatus(
                                jobId = cleanJobId,
                                status = MozartServerJobStatus.FAILED,
                                safetyEvent = safety,
                                errorMessage = safety.effectiveMessage
                            )
                        )
                    }
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/mozart/status/$cleanJobId", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyStr?.let { MozartJsonParser.parseJobStatus(it) }?.let { status ->
                    status.copy(
                        jobId = status.jobId ?: cleanJobId,
                        track = status.track?.withResolvedUrl(root)
                    )
                }
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun cancelJob(
        baseUrl: String,
        jobId: String? = null,
        chatId: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val cleanJobId = jobId?.trim()?.takeIf { it.isNotEmpty() }
        val targetPath = if (cleanJobId != null) "/api/mozart/cancel/$cleanJobId" else "/api/mozart/cancel"
        val payload = JSONObject().apply {
            cleanJobId?.let { put("job_id", it) }
            chatId?.takeIf { it.isNotBlank() }?.let { put("chat_id", it) }
        }
        val request = Request.Builder()
            .url("$root$targetPath")
            .header("Accept", "application/json")
            .applyIdentityHeaders(username, pin)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        try {
            standardClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (response.code == 404 || response.code == 409) {
                    return@withContext Result.success(Unit)
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, targetPath, bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun fetchEngineStatus(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<MozartEngineStatus?> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }

        val candidatePaths = listOf("/api/mozart/status", "/api/mozart/engines", "/api/mozart/health")
        var lastError: Exception? = null
        for (path in candidatePaths) {
            val request = Request.Builder()
                .url("$root$path")
                .header("Accept", "application/json")
                .applyIdentityHeaders(username, pin)
                .get()
                .build()
            try {
                standardClient.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.code == 401) {
                        return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                    }
                    if (response.code == 404 || response.code == 405) {
                        return@use
                    }
                    if (!response.isSuccessful) {
                        lastError = IOException(NetworkErrorMapper.mapHttpError(response.code, root, path, bodyStr))
                        return@use
                    }
                    val parsed = bodyStr?.let { MozartJsonParser.parseEngineStatus(it) }
                    if (parsed != null) {
                        return@withContext Result.success(parsed)
                    }
                }
            } catch (e: Exception) {
                lastError = NetworkErrorMapper.mapException(e, root)
            }
        }
        if (lastError != null) Result.failure(lastError!!) else Result.success(null)
    }

    suspend fun fetchTracks(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<List<MozartTrackItem>> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val candidatePaths = listOf("/api/mozart/tracks", "/api/studio/audio", "/api/mozart/library")
        for (path in candidatePaths) {
            val request = Request.Builder()
                .url("$root$path")
                .header("Accept", "application/json")
                .applyIdentityHeaders(username, pin)
                .get()
                .build()
            try {
                standardClient.newCall(request).execute().use { response ->
                    val bodyStr = response.body?.string()
                    if (response.code == 401) {
                        return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                    }
                    if (response.code == 404 || response.code == 405) {
                        return@use
                    }
                    if (!response.isSuccessful) {
                        return@withContext Result.failure(
                            IOException(NetworkErrorMapper.mapHttpError(response.code, root, path, bodyStr))
                        )
                    }
                    val parsed = bodyStr?.let { MozartJsonParser.parseTracksList(it) }
                        ?.map { it.withResolvedUrl(root) }
                        .orEmpty()
                    return@withContext Result.success(parsed)
                }
            } catch (e: Exception) {
                return@withContext Result.failure(NetworkErrorMapper.mapException(e, root))
            }
        }
        Result.success(emptyList())
    }

    suspend fun deleteTrack(
        baseUrl: String,
        trackId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val cleanId = trackId.trim()
        if (root.isBlank() || root.toHttpUrlOrNull() == null || cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid URL or trackId"))
        }
        val request = Request.Builder()
            .url("$root/api/mozart/tracks/$cleanId")
            .header("Accept", "application/json")
            .applyIdentityHeaders(username, pin)
            .delete()
            .build()
        try {
            standardClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (response.code == 404 || response.code == 204) {
                    return@withContext Result.success(Unit)
                }
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(NetworkErrorMapper.mapHttpError(response.code, root, "/api/mozart/tracks/$cleanId", bodyStr))
                    )
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun downloadAudioBytes(
        audioUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (audioUrl.isBlank() || audioUrl.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid audio URL: '$audioUrl'"))
        }
        val request = Request.Builder()
            .url(audioUrl)
            .applyIdentityHeaders(username, pin)
            .get()
            .build()
        try {
            standardClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP ${response.code} downloading audio"))
                }
                val bytes = response.body?.bytes()
                    ?: return@withContext Result.failure(IOException("Empty audio response"))
                Result.success(bytes)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun streamMozartEndpoint(
        root: String,
        path: String,
        method: String = "POST",
        payload: JSONObject? = null,
        username: String,
        pin: String
    ): Flow<MozartStreamEvent> = flow {
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            throw IllegalArgumentException("Invalid Ronova Server URL: '$root'")
        }
        val targetUrl = "$root$path"
        val requestBuilder = Request.Builder()
            .url(targetUrl)
            .header("Accept", "text/event-stream, application/json")
            .applyIdentityHeaders(username, pin)
        if (method.equals("GET", ignoreCase = true)) {
            requestBuilder.get()
        } else {
            val bodyJson = (payload ?: JSONObject()).toString()
            requestBuilder.post(bodyJson.toRequestBody(JSON_MEDIA_TYPE))
        }

        val call = streamingClient.newCall(requestBuilder.build())
        val cancellationHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                call.cancel()
            }
        }

        try {
            val response = call.execute()
            if (!response.isSuccessful) {
                val errBody = response.body?.string()
                val safetyEvt = errBody?.let { SafetyJsonParser.parseSafetyEvent(it) }
                response.close()
                if (safetyEvt != null) {
                    emit(MozartStreamEvent.Safety(safetyEvt))
                    emit(MozartStreamEvent.Done)
                    return@flow
                }
                if (response.code == 401) {
                    throw IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE)
                }
                throw IOException(NetworkErrorMapper.mapHttpError(response.code, root, path, errBody))
            }

            val contentType = response.header("Content-Type").orEmpty()
            val body = response.body ?: throw IOException("Empty response from $path")

            if (contentType.contains("application/json", ignoreCase = true) &&
                !contentType.contains("text/event-stream", ignoreCase = true)
            ) {
                val jsonText = body.use { it.string() }
                val safetyEvt = SafetyJsonParser.parseSafetyEvent(jsonText)
                if (safetyEvt != null) {
                    emit(MozartStreamEvent.Safety(safetyEvt))
                    emit(MozartStreamEvent.Done)
                    return@flow
                }
                val jobStatus = MozartJsonParser.parseJobStatus(jsonText)
                when {
                    jobStatus != null && jobStatus.status == MozartServerJobStatus.CANCELLED -> {
                        emit(MozartStreamEvent.Cancelled(jobStatus.errorMessage))
                        emit(MozartStreamEvent.Done)
                    }
                    jobStatus != null && jobStatus.status == MozartServerJobStatus.FAILED -> {
                        emit(MozartStreamEvent.Error(jobStatus.errorMessage ?: "Music generation failed"))
                    }
                    jobStatus != null && jobStatus.status == MozartServerJobStatus.COMPLETED && jobStatus.track != null -> {
                        emit(MozartStreamEvent.Result(jobStatus.track.withResolvedUrl(root)))
                        emit(MozartStreamEvent.Done)
                    }
                    jobStatus != null && !jobStatus.jobId.isNullOrBlank() -> {
                        val progress = jobStatus.toMozartProgress() ?: MozartProgress(
                            stage = "Composing...",
                            percent = 0,
                            jobId = jobStatus.jobId
                        )
                        emit(MozartStreamEvent.Progress(progress))
                        emit(MozartStreamEvent.Done)
                    }
                    else -> {
                        val track = MozartJsonParser.parseTrackItem(jsonText)?.withResolvedUrl(root)
                        if (track != null) {
                            emit(MozartStreamEvent.Result(track))
                            emit(MozartStreamEvent.Done)
                        } else {
                            val err = parseErrorMessage(jsonText) ?: "Unexpected JSON response from $path"
                            emit(MozartStreamEvent.Error(err))
                        }
                    }
                }
                return@flow
            }

            val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))
            reader.use { bufferedReader ->
                var line: String?
                var currentEventType: String? = null
                var emittedDone = false

                while (bufferedReader.readLine().also { line = it } != null) {
                    val currentLine = line?.trim() ?: continue
                    if (currentLine.isEmpty()) {
                        currentEventType = null
                        continue
                    }
                    if (currentLine.startsWith(":")) {
                        emit(MozartStreamEvent.Heartbeat)
                        continue
                    }
                    if (currentLine.startsWith("event:")) {
                        currentEventType = currentLine.removePrefix("event:").trim()
                        continue
                    }
                    if (currentLine.startsWith("data:")) {
                        val eventType = currentEventType
                        currentEventType = null
                        val dataPayload = currentLine.removePrefix("data:").trim()
                        if (dataPayload == "[DONE]") {
                            emittedDone = true
                            emit(MozartStreamEvent.Done)
                            break
                        }

                        when {
                            eventType.equals("mozart_progress", ignoreCase = true) ||
                                eventType.equals("mozart_started", ignoreCase = true) ||
                                eventType.equals("job_started", ignoreCase = true) ||
                                eventType.equals("progress", ignoreCase = true) -> {
                                MozartJsonParser.parseProgress(dataPayload)?.let {
                                    emit(MozartStreamEvent.Progress(it))
                                }
                            }
                            eventType.equals("mozart_result", ignoreCase = true) ||
                                eventType.equals("mozart_completed", ignoreCase = true) ||
                                eventType.equals("completed", ignoreCase = true) -> {
                                MozartJsonParser.parseTrackItem(dataPayload)?.withResolvedUrl(root)?.let {
                                    emit(MozartStreamEvent.Result(it))
                                }
                            }
                            eventType.equals("mozart_cancelled", ignoreCase = true) ||
                                eventType.equals("cancelled", ignoreCase = true) -> {
                                val cancelMsg = parseErrorMessage(dataPayload)
                                emit(MozartStreamEvent.Cancelled(cancelMsg))
                            }
                            eventType.equals("safety_event", ignoreCase = true) -> {
                                SafetyJsonParser.parseSafetyEvent(dataPayload)?.let { evt ->
                                    emit(MozartStreamEvent.Safety(evt))
                                    if (evt.isBlock) {
                                        emittedDone = true
                                        emit(MozartStreamEvent.Done)
                                    }
                                }
                                if (emittedDone) break
                            }
                            eventType.equals("error", ignoreCase = true) ||
                                eventType.equals("mozart_error", ignoreCase = true) -> {
                                val errMsg = parseErrorMessage(dataPayload) ?: dataPayload.ifBlank { "Music generation failed" }
                                emit(MozartStreamEvent.Error(errMsg))
                            }
                            else -> {
                                val obj = runCatching { JSONObject(dataPayload) }.getOrNull()
                                if (obj != null) {
                                    val statusVal = obj.optString("status", "").lowercase()
                                    val safetyEvt = SafetyJsonParser.parseSafetyEventObject(obj)
                                    val errMsg = parseErrorMessage(dataPayload)
                                    val parsedTrack = if (obj.has("audio_url") || obj.has("audioUrl") || statusVal == "completed") {
                                        MozartJsonParser.parseTrackObject(obj)?.withResolvedUrl(root)
                                    } else {
                                        null
                                    }
                                    val parsedProgress = MozartJsonParser.parseProgress(dataPayload)
                                    when {
                                        safetyEvt != null -> {
                                            emit(MozartStreamEvent.Safety(safetyEvt))
                                            if (safetyEvt.isBlock) {
                                                emittedDone = true
                                                emit(MozartStreamEvent.Done)
                                            }
                                        }
                                        statusVal == "cancelled" || statusVal == "canceled" ->
                                            emit(MozartStreamEvent.Cancelled(errMsg))
                                        errMsg != null ->
                                            emit(MozartStreamEvent.Error(errMsg))
                                        parsedTrack != null ->
                                            emit(MozartStreamEvent.Result(parsedTrack))
                                        parsedProgress != null ->
                                            emit(MozartStreamEvent.Progress(parsedProgress))
                                    }
                                    if (emittedDone) break
                                }
                            }
                        }
                    }
                }
                if (!emittedDone) {
                    emit(MozartStreamEvent.Done)
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (io: IOException) {
            throw NetworkErrorMapper.mapException(io, root)
        } finally {
            cancellationHandle?.dispose()
        }
    }.flowOn(Dispatchers.IO)

    private fun parseErrorMessage(dataPayload: String): String? {
        return runCatching {
            val obj = JSONObject(dataPayload)
            when {
                obj.has("error") && !obj.isNull("error") -> {
                    val err = obj.opt("error")
                    if (err is JSONObject) err.optString("message").takeIf { it.isNotBlank() }
                    else obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
                }
                obj.has("detail") && !obj.isNull("detail") ->
                    obj.optString("detail").takeIf { it.isNotBlank() && it != "null" }
                else -> null
            }
        }.getOrNull()
    }

    private fun Request.Builder.applyIdentityHeaders(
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
        val defaultStreamingClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .addInterceptor(com.example.domain.ronova.RonovaAuthInterceptor(alwaysTreatAsRonovaServer = true))
            .build()

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
