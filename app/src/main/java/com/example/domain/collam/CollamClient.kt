package com.example.domain.collam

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
import okhttp3.MediaType.Companion.toMediaTypeOrNull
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

class CollamClient(
    private val standardClient: OkHttpClient = RonovaServerClient.defaultClient,
    private val streamingClient: OkHttpClient = defaultStreamingClient
) {
    suspend fun uploadImage(
        baseUrl: String,
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        username: String = "",
        pin: String = ""
    ): Result<CollamUploadResult> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }

        val targetUrl = "$root/api/collam/upload"
        val mediaType = mimeType.ifBlank { "image/png" }.toMediaTypeOrNull() ?: "image/png".toMediaType()
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                name = "file",
                filename = fileName.ifBlank { "reference.png" },
                body = bytes.toRequestBody(mediaType)
            )
            .build()

        val request = Request.Builder()
            .url(targetUrl)
            .header("Accept", "application/json")
            .applyIdentityHeaders(username, pin)
            .post(multipart)
            .build()

        try {
            standardClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/collam/upload", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyStr?.let { CollamJsonParser.parseUploadResult(it) }
                    ?: return@withContext Result.failure(IOException("Invalid upload response from /api/collam/upload"))
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    fun streamExecute(
        baseUrl: String,
        proposal: CollamProposal,
        count: Int = 1,
        chatId: String? = null,
        username: String = "",
        pin: String = ""
    ): Flow<CollamStreamEvent> {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("proposal_id", proposal.proposalId)
            put("mode", proposal.mode.wireValue)
            put("model_id", proposal.modelId ?: proposal.model)
            put("model", proposal.model)
            val lorasArr = JSONArray()
            proposal.loras.forEach { lorasArr.put(it) }
            put("loras", lorasArr)
            put("prompt", proposal.prompt)
            put("negative_prompt", proposal.negativePrompt)
            put("strength", proposal.strength.toDouble())
            proposal.refImageId?.takeIf { it.isNotBlank() }?.let { refId ->
                put("init_img_id", refId)
                put("ref_image_id", refId)
                put("ref_id", refId)
            }
            proposal.sourceImageUrl?.takeIf { it.isNotBlank() }?.let { put("source_image_url", it) }
            put("width", proposal.width)
            put("height", proposal.height)
            put("steps", proposal.steps)
            val resolvedCfg = (proposal.cfgScale ?: 7.0f).toDouble()
            put("cfg_scale", resolvedCfg)
            put("cfg", resolvedCfg)
            put("sampling", proposal.sampling)
            put("filename", proposal.filename)
            proposal.seed?.let { put("seed", it) }
            if (count > 1) {
                put("count", count)
            }
            chatId?.takeIf { it.isNotBlank() }?.let { put("chat_id", it) }
        }
        return streamCollamEndpoint(
            root = root,
            path = "/api/collam/execute",
            payload = payload,
            username = username,
            pin = pin
        )
    }

    fun streamUpscale(
        baseUrl: String,
        imageId: String,
        scale: String = "4x AnimeSharp",
        targetSize: Int? = null,
        chatId: String? = null,
        username: String = "",
        pin: String = ""
    ): Flow<CollamStreamEvent> {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val payload = JSONObject().apply {
            put("image_id", imageId)
            put("scale", scale)
            put("upscaler", scale)
            targetSize?.takeIf { it > 0 }?.let {
                put("target_size", it)
                put("max_size", it)
            }
            chatId?.takeIf { it.isNotBlank() }?.let { put("chat_id", it) }
        }
        return streamCollamEndpoint(
            root = root,
            path = "/api/collam/upscale",
            method = "POST",
            payload = payload,
            username = username,
            pin = pin
        )
    }

    fun streamJob(
        baseUrl: String,
        jobId: String,
        username: String = "",
        pin: String = ""
    ): Flow<CollamStreamEvent> {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val cleanJobId = jobId.trim()
        return streamCollamEndpoint(
            root = root,
            path = "/api/collam/jobs/$cleanJobId/stream",
            method = "GET",
            payload = null,
            username = username,
            pin = pin
        )
    }

    suspend fun fetchActiveJob(
        baseUrl: String,
        targetJobId: String? = null,
        targetChatId: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<CollamActiveJobStatus?> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val targetUrl = "$root/api/collam/active"
        val request = Request.Builder()
            .url(targetUrl)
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
                    return@withContext Result.success(CollamActiveJobStatus(status = CollamServerJobStatus.IDLE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/collam/active", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyStr?.let {
                    CollamJsonParser.parseActiveJobStatus(
                        jsonString = it,
                        targetJobId = targetJobId,
                        targetChatId = targetChatId
                    )
                }?.let { status ->
                    status.copy(results = status.results.map { item -> item.withResolvedUrls(root) })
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
        val payload = JSONObject().apply {
            jobId?.takeIf { it.isNotBlank() }?.let { put("job_id", it) }
            chatId?.takeIf { it.isNotBlank() }?.let { put("chat_id", it) }
        }
        val request = Request.Builder()
            .url("$root/api/collam/cancel")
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
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/collam/cancel", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    private fun streamCollamEndpoint(
        root: String,
        path: String,
        method: String = "POST",
        payload: JSONObject? = null,
        username: String,
        pin: String
    ): Flow<CollamStreamEvent> = flow {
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
                    emit(CollamStreamEvent.Safety(safetyEvt))
                    emit(CollamStreamEvent.Done)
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
                    emit(CollamStreamEvent.Safety(safetyEvt))
                    emit(CollamStreamEvent.Done)
                    return@flow
                }
                val activeStatus = CollamJsonParser.parseActiveJobStatus(jsonText)
                val singleItem = CollamJsonParser.parseStudioImageItem(jsonText)?.withResolvedUrls(root)
                when {
                    activeStatus != null && activeStatus.status == CollamServerJobStatus.CANCELLED -> {
                        emit(CollamStreamEvent.Cancelled(activeStatus.errorMessage))
                        emit(CollamStreamEvent.Done)
                    }
                    activeStatus != null && activeStatus.status == CollamServerJobStatus.FAILED -> {
                        emit(CollamStreamEvent.Error(activeStatus.errorMessage ?: "Generation error"))
                    }
                    activeStatus != null && activeStatus.results.isNotEmpty() -> {
                        activeStatus.results.forEach { img ->
                            emit(CollamStreamEvent.Result(img.withResolvedUrls(root)))
                        }
                        emit(CollamStreamEvent.Done)
                    }
                    singleItem != null -> {
                        emit(CollamStreamEvent.Result(singleItem))
                        emit(CollamStreamEvent.Done)
                    }
                    else -> {
                        val err = parseErrorMessage(jsonText) ?: "Unexpected JSON response from $path"
                        emit(CollamStreamEvent.Error(err))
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
                        emit(CollamStreamEvent.Heartbeat)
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
                            emit(CollamStreamEvent.Done)
                            break
                        }

                        when {
                            eventType.equals("collam_progress", ignoreCase = true) ||
                                eventType.equals("collam_started", ignoreCase = true) ||
                                eventType.equals("job_started", ignoreCase = true) -> {
                                CollamJsonParser.parseProgress(dataPayload)?.let {
                                    emit(CollamStreamEvent.Progress(it))
                                }
                            }
                            eventType.equals("collam_result", ignoreCase = true) -> {
                                CollamJsonParser.parseStudioImageItem(dataPayload)?.withResolvedUrls(root)?.let {
                                    emit(CollamStreamEvent.Result(it))
                                }
                            }
                            eventType.equals("collam_cancelled", ignoreCase = true) ||
                                eventType.equals("cancelled", ignoreCase = true) -> {
                                val cancelMsg = parseErrorMessage(dataPayload)
                                emit(CollamStreamEvent.Cancelled(cancelMsg))
                            }
                            eventType.equals("safety_event", ignoreCase = true) -> {
                                SafetyJsonParser.parseSafetyEvent(dataPayload)?.let { evt ->
                                    emit(CollamStreamEvent.Safety(evt))
                                    if (evt.isBlock) {
                                        emittedDone = true
                                        emit(CollamStreamEvent.Done)
                                    }
                                }
                                if (emittedDone) break
                            }
                            eventType.equals("error", ignoreCase = true) ||
                                eventType.equals("collam_error", ignoreCase = true) -> {
                                val errMsg = parseErrorMessage(dataPayload) ?: dataPayload.ifBlank { "Generation error" }
                                emit(CollamStreamEvent.Error(errMsg))
                            }
                            else -> {
                                // Flexible fallback based on JSON payload shape
                                val obj = runCatching { JSONObject(dataPayload) }.getOrNull()
                                if (obj != null) {
                                    val statusVal = obj.optString("status", "").lowercase()
                                    val safetyEvt = SafetyJsonParser.parseSafetyEventObject(obj)
                                    val errMsg = parseErrorMessage(dataPayload)
                                    val parsedResult = CollamJsonParser.parseStudioImageObject(obj)?.withResolvedUrls(root)
                                    val parsedProgress = CollamJsonParser.parseProgress(dataPayload)
                                    when {
                                        safetyEvt != null -> {
                                            emit(CollamStreamEvent.Safety(safetyEvt))
                                            if (safetyEvt.isBlock) {
                                                emittedDone = true
                                                emit(CollamStreamEvent.Done)
                                            }
                                        }
                                        statusVal == "cancelled" || statusVal == "canceled" ->
                                            emit(CollamStreamEvent.Cancelled(errMsg))
                                        errMsg != null -> emit(CollamStreamEvent.Error(errMsg))
                                        parsedResult != null && (obj.has("image_url") || obj.has("url") || obj.has("image") || obj.has("id")) ->
                                            emit(CollamStreamEvent.Result(parsedResult))
                                        parsedProgress != null -> emit(CollamStreamEvent.Progress(parsedProgress))
                                    }
                                    if (emittedDone) break
                                }
                            }
                        }
                    }
                }
                if (!emittedDone) {
                    emit(CollamStreamEvent.Done)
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

    suspend fun fetchStudioImages(
        baseUrl: String,
        category: StudioImageCategory = StudioImageCategory.ALL,
        username: String = "",
        pin: String = ""
    ): Result<List<StudioImageItem>> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val query = category.filterQuery?.let { "?type=$it" }.orEmpty()
        val targetUrl = "$root/api/studio/images$query"
        val request = Request.Builder()
            .url(targetUrl)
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
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(NetworkErrorMapper.mapHttpError(response.code, root, "/api/studio/images", bodyStr))
                    )
                }
                val parsed = bodyStr?.let { CollamJsonParser.parseStudioImagesList(it) }
                    ?.map { it.withResolvedUrls(root) }
                    .orEmpty()
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun deleteStudioImage(
        baseUrl: String,
        imageId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val targetUrl = "$root/api/studio/images/$imageId"
        val request = Request.Builder()
            .url(targetUrl)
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
                if (!response.isSuccessful) {
                    return@withContext Result.failure(
                        IOException(NetworkErrorMapper.mapHttpError(response.code, root, "/api/studio/images/$imageId", bodyStr))
                    )
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun downloadImageBytes(
        imageUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        if (imageUrl.isBlank() || imageUrl.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid image URL: '$imageUrl'"))
        }
        val request = Request.Builder()
            .url(imageUrl)
            .applyIdentityHeaders(username, pin)
            .get()
            .build()
        try {
            standardClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext Result.failure(IOException("HTTP ${response.code} downloading image"))
                }
                val bytes = response.body?.bytes()
                    ?: return@withContext Result.failure(IOException("Empty image response"))
                Result.success(bytes)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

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

    private fun StudioImageItem.withResolvedUrls(serverRoot: String): StudioImageItem {
        val resolvedMain = CollamUrlHelper.resolveStudioImageUrl(serverRoot, this).ifBlank { imageUrl }
        val resolvedThumb = thumbnailUrl?.takeIf { it.isNotBlank() }?.let { raw ->
            CollamUrlHelper.resolveImageUrl(serverRoot, raw).ifBlank { raw }
        }
        val resolvedSource = sourceImageUrl?.takeIf { it.isNotBlank() }?.let { raw ->
            CollamUrlHelper.resolveImageUrl(serverRoot, raw).ifBlank { raw }
        }
        return copy(
            imageUrl = resolvedMain,
            thumbnailUrl = resolvedThumb,
            sourceImageUrl = resolvedSource
        )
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
