package com.example.domain.adapter

import com.example.data.model.Attachment
import com.example.data.model.ClientToolCall
import com.example.data.model.ConnectionStatus
import com.example.data.model.EndpointProfile
import com.example.data.model.ModelInfo
import com.example.data.model.ReasoningMode
import com.example.data.model.StreamChunk
import com.example.data.model.StreamUsageMetrics
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedChatResponse
import com.example.data.model.UnifiedMessage
import com.example.domain.collam.CollamJsonParser
import com.example.domain.mozart.MozartJsonParser
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaStepNoteParser
import com.example.domain.ronova.RonovaToolParser
import com.example.domain.ronova.WebImagesParser
import com.example.domain.safety.SafetyJsonParser
import com.example.domain.uitools.ClientUiToolsProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class OpenAICompatibleAdapter(
    override val endpointProfile: EndpointProfile,
    private val client: OkHttpClient = defaultClient,
    private val isRonovaServer: Boolean = endpointProfile.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
) : ModelAdapter {

    override val id: String = "openai-compatible"

    private val activeCall = AtomicReference<Call?>(null)

    private val streamingClient: OkHttpClient = client.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(0, TimeUnit.SECONDS)
        .pingInterval(0, TimeUnit.SECONDS)
        .build()

    internal fun getStreamingClient(): OkHttpClient = streamingClient

    companion object {
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        fun parseCompactingStatusEvent(raw: String): String? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            return runCatching {
                val obj = JSONObject(trimmed)
                if (!obj.optString("type", "").equals("status", ignoreCase = true)) return@runCatching null
                val state = obj.optString("state", "").trim()
                if (!state.equals("compacting", ignoreCase = true)) return@runCatching null
                val handoff = if (obj.has("handoff") && !obj.isNull("handoff")) {
                    obj.optInt("handoff", -1).takeIf { it >= 0 }
                } else null
                if (handoff != null) "Compacting context… • Handoff #$handoff" else "Compacting context…"
            }.getOrNull()
        }
    }

    private fun normalizeBaseUrl(url: String): String {
        val trimmed = url.trim().removeSuffix("/")
        return if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            "http://$trimmed"
        } else {
            trimmed
        }
    }

    private fun buildRequest(url: String, method: String = "GET", body: okhttp3.RequestBody? = null): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")

        // Include API key only if provided and non-empty (never logged)
        val apiKey = endpointProfile.apiKey?.trim()
        if (!apiKey.isNullOrEmpty()) {
            builder.header("Authorization", "Bearer $apiKey")
        }

        when (method.uppercase()) {
            "GET" -> builder.get()
            "POST" -> body?.let { builder.post(it) } ?: builder.get()
            else -> builder.method(method, body)
        }
        return builder.build()
    }

    override suspend fun listModels(): Result<List<ModelInfo>> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(endpointProfile.baseUrl)
        if (baseUrl.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(
                IllegalArgumentException("Malformed base URL: '$baseUrl'. Please verify the address format.")
            )
        }

        val modelsUrl = "$baseUrl/models"
        val request = buildRequest(modelsUrl)
        val call = client.newCall(request)
        activeCall.set(call)

        try {
            val response = call.execute()
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val errorBody = resp.body?.string()
                    val errorMsg = mapHttpError(resp.code, baseUrl, "/models", errorBody)
                    return@withContext Result.failure(IOException(errorMsg))
                }

                val bodyString = resp.body?.string()
                if (bodyString.isNullOrBlank()) {
                    return@withContext Result.failure(
                        IOException("Empty response received from $modelsUrl")
                    )
                }

                val models = parseModelsList(bodyString)
                if (models.isEmpty()) {
                    return@withContext Result.failure(
                        IOException("Connected successfully, but the server returned 0 available models.")
                    )
                }
                Result.success(models)
            }
        } catch (e: Exception) {
            Result.failure(mapException(e, baseUrl))
        } finally {
            activeCall.set(null)
        }
    }

    override suspend fun testConnection(): Result<ConnectionStatus> = withContext(Dispatchers.IO) {
        val startTime = System.currentTimeMillis()
        val listResult = listModels()
        val latency = System.currentTimeMillis() - startTime

        listResult.fold(
            onSuccess = { models ->
                Result.success(
                    ConnectionStatus(
                        isSuccessful = true,
                        latencyMs = latency,
                        message = "Connected successfully in ${latency}ms. Discovered ${models.size} model(s).",
                        modelCount = models.size,
                        models = models
                    )
                )
            },
            onFailure = { error ->
                Result.failure(error)
            }
        )
    }

    private fun buildMessagesArray(
        messages: List<UnifiedMessage>,
        includeRonovaRefIds: Boolean = false
    ): JSONArray {
        val messagesArray = JSONArray()
        for (msg in messages) {
            val msgObj = JSONObject()
            msgObj.put("role", msg.role)

            if (!msg.toolCallId.isNullOrBlank()) {
                msgObj.put("tool_call_id", msg.toolCallId)
            }
            if (!msg.name.isNullOrBlank()) {
                msgObj.put("name", msg.name)
            }

            if (msg.toolCalls.isNotEmpty()) {
                if (msg.content.isNotBlank()) {
                    msgObj.put("content", msg.content)
                } else {
                    msgObj.put("content", JSONObject.NULL)
                }
                val tcArr = JSONArray()
                msg.toolCalls.forEach { tc ->
                    tcArr.put(
                        JSONObject().apply {
                            put("id", tc.id)
                            put("type", "function")
                            put(
                                "function",
                                JSONObject().apply {
                                    put("name", tc.name)
                                    put("arguments", tc.argumentsJson.ifBlank { "{}" })
                                }
                            )
                        }
                    )
                }
                msgObj.put("tool_calls", tcArr)
            } else if (msg.attachments.isEmpty()) {
                msgObj.put("content", msg.content)
            } else {
                val imageParts = mutableListOf<JSONObject>()
                var fullText = msg.content
                for (att in msg.attachments) {
                    if (att.isImage && !att.base64Data.isNullOrEmpty()) {
                        val imgObj = JSONObject()
                        imgObj.put("type", "image_url")
                        val urlObj = JSONObject()
                        urlObj.put("url", "data:${att.mimeType};base64,${att.base64Data}")
                        imgObj.put("image_url", urlObj)
                        if (includeRonovaRefIds && !att.serverRefId.isNullOrBlank()) {
                            imgObj.put("ref_id", att.serverRefId)
                        }
                        imageParts.add(imgObj)
                    } else if (att.isImage && includeRonovaRefIds && !att.serverRefId.isNullOrBlank()) {
                        fullText += "\n[Reference Image ID: ${att.serverRefId}]"
                    } else if (com.example.domain.ronova.RonovaContextWindowBuilder.shouldInlineTextAttachment(att)) {
                        val block = com.example.domain.ronova.RonovaContextWindowBuilder.formatAttachedFileBlock(
                            att.name,
                            att.extractedText.orEmpty()
                        )
                        fullText = if (fullText.isBlank()) block else "$fullText\n\n$block"
                    } else if (!att.extractedText.isNullOrEmpty() &&
                        !att.isImage &&
                        att.extractedText.toByteArray(Charsets.UTF_8).size <= com.example.domain.ronova.RonovaContextWindowBuilder.INLINE_TEXT_ATTACHMENT_MAX_BYTES
                    ) {
                        val block = com.example.domain.ronova.RonovaContextWindowBuilder.formatAttachedFileBlock(
                            att.name,
                            att.extractedText
                        )
                        fullText = if (fullText.isBlank()) block else "$fullText\n\n$block"
                    }
                }
                if (imageParts.isEmpty()) {
                    msgObj.put("content", fullText)
                } else {
                    val contentArray = JSONArray()
                    imageParts.forEach { contentArray.put(it) }
                    val textObj = JSONObject()
                    textObj.put("type", "text")
                    textObj.put("text", fullText)
                    contentArray.put(textObj)
                    msgObj.put("content", contentArray)
                }
            }
            messagesArray.put(msgObj)
        }
        return messagesArray
    }

    private fun parseToolCallsArray(arr: JSONArray?): List<ClientToolCall> {
        if (arr == null || arr.length() == 0) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val tcObj = arr.optJSONObject(i) ?: continue
                val fnObj = tcObj.optJSONObject("function") ?: continue
                val name = fnObj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val id = tcObj.optString("id", "").trim().ifEmpty { "call_$i" }
                val args = fnObj.optString("arguments", "{}").ifBlank { "{}" }
                add(ClientToolCall(id = id, name = name, argumentsJson = args))
            }
        }
    }

    override suspend fun sendMessage(request: UnifiedChatRequest): Result<UnifiedChatResponse> = withContext(Dispatchers.IO) {
        val baseUrl = normalizeBaseUrl(endpointProfile.baseUrl)
        val chatUrl = "$baseUrl/chat/completions"

        val payload = JSONObject().apply {
            put("model", request.model)
            put("messages", buildMessagesArray(request.messages))
            request.temperature?.let { put("temperature", it) }
            request.maxTokens?.let { put("max_tokens", it) }
            if (request.thinkingEnabled && supportsThinking()) {
                val budget = request.thinkingBudget ?: endpointProfile.thinkingBudget ?: 2048
                put("reasoning_effort", if (budget > 3000) "high" else "medium")
            }
            request.clientUiToolsConfig?.let { uiToolsCfg ->
                ClientUiToolsProtocol.buildToolsJsonArray(uiToolsCfg)?.let { clientToolsArr ->
                    put("tools", clientToolsArr)
                }
            }
            put("stream", false)
        }

        val httpRequestBody = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val httpRequest = buildRequest(chatUrl, method = "POST", body = httpRequestBody)
        val call = client.newCall(httpRequest)
        activeCall.set(call)

        try {
            val response = call.execute()
            response.use { resp ->
                if (!resp.isSuccessful) {
                    val errorBody = resp.body?.string()
                    val errorMsg = mapHttpError(resp.code, baseUrl, "/chat/completions", errorBody)
                    return@withContext Result.failure(IOException(errorMsg))
                }

                val bodyString = resp.body?.string()
                    ?: return@withContext Result.failure(IOException("Empty response body received from chat endpoint."))

                val json = try {
                    JSONObject(bodyString)
                } catch (e: JSONException) {
                    return@withContext Result.failure(
                        IOException("Non-OpenAI-compatible response shape from chat endpoint: ${e.message}")
                    )
                }

                val choices = json.optJSONArray("choices")
                if (choices == null || choices.length() == 0) {
                    return@withContext Result.failure(
                        IOException("Invalid response: 'choices' array missing or empty.")
                    )
                }

                val firstChoice = choices.getJSONObject(0)
                val messageObj = firstChoice.optJSONObject("message")

                // Extract reasoning_content safely (never stringify null)
                val rawReasoning = when {
                    messageObj != null && messageObj.has("reasoning_content") && !messageObj.isNull("reasoning_content") ->
                        messageObj.optString("reasoning_content")
                    messageObj != null && messageObj.has("reasoning") && !messageObj.isNull("reasoning") ->
                        messageObj.optString("reasoning")
                    messageObj != null && messageObj.has("thought") && !messageObj.isNull("thought") ->
                        messageObj.optString("thought")
                    else -> null
                }
                val reasoning = if (!rawReasoning.isNullOrBlank() && rawReasoning != "null") rawReasoning else null

                // Extract content safely (never include reasoning, never "null")
                val rawContent = if (messageObj != null && messageObj.has("content") && !messageObj.isNull("content")) {
                    messageObj.optString("content")
                } else null
                val content = if (!rawContent.isNullOrEmpty() && rawContent != "null") rawContent else ""

                val finishReason = firstChoice.optString("finish_reason", null)?.takeIf { it != "null" }
                val id = json.optString("id", System.currentTimeMillis().toString())
                val parsedToolCalls = parseToolCallsArray(messageObj?.optJSONArray("tool_calls"))

                Result.success(
                    UnifiedChatResponse(
                        id = id,
                        text = content,
                        reasoningContent = reasoning,
                        finishReason = finishReason,
                        toolCalls = parsedToolCalls
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(mapException(e, baseUrl))
        } finally {
            activeCall.set(null)
        }
    }

    internal fun buildStreamingRequestPayload(request: UnifiedChatRequest): JSONObject {
        val useRonovaPayload = isRonovaServer || request.isRonovaServer
        return JSONObject().apply {
            put("model", request.model)
            put("messages", buildMessagesArray(request.messages, includeRonovaRefIds = useRonovaPayload))
            request.temperature?.let { put("temperature", it) }
            request.maxTokens?.let { put("max_tokens", it) }
            if (useRonovaPayload) {
                val explicitMode = request.reasoningMode
                if (explicitMode != null) {
                    val resolved = if (explicitMode == ReasoningMode.AUTO) {
                        ReasoningMode.MEDIUM
                    } else {
                        explicitMode
                    }
                    put("reasoning_effort", resolved.effort ?: "medium")
                    put("reasoning_budget", resolved.budgetTokens ?: 2048)
                    put("chat_template_kwargs", JSONObject().put("enable_thinking", resolved.enableThinking))
                } else if (request.thinkingEnabled) {
                    put("chat_template_kwargs", JSONObject().put("enable_thinking", true))
                } else {
                    put("reasoning_effort", "none")
                    put("reasoning_budget", 0)
                    put("chat_template_kwargs", JSONObject().put("enable_thinking", false))
                }

                request.ronovaMaxTurns?.let { put("ronova_max_turns", it) }
                request.ronovaMiyoEnabled?.let { put("ronova_miyo_enabled", it) }
                request.ronovaExcludeMemory?.let { put("ronova_exclude_memory", it) }
                request.ronovaPinnedNote?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    put("ronova_pinned_note", it)
                }
                request.ronovaWorkspaceId?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    put("ronova_workspace_id", it)
                }
                request.ronovaWorkspaceSystemPrompt?.trim()?.takeIf { it.isNotEmpty() }?.let {
                    put("ronova_workspace_system_prompt", it)
                }
                request.ronovaStrictMemoryIsolation?.let {
                    put("ronova_strict_memory_isolation", it)
                }
                if (request.ronovaCollamRefIds.isNotEmpty()) {
                    val arr = JSONArray()
                    request.ronovaCollamRefIds.distinct().forEach { arr.put(it) }
                    put("ronova_ref_ids", arr)
                }
                val toolsArr = JSONArray()
                request.ronovaEnabledTools
                    .orEmpty()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .forEach { toolsArr.put(it) }
                put("enabled_tools", toolsArr)
                val normalizedScope = request.ronovaScope.trim().lowercase()
                put("scope", if (normalizedScope == "studio") "studio" else "chat")
            } else if (request.thinkingEnabled && supportsThinking()) {
                val budget = request.thinkingBudget ?: endpointProfile.thinkingBudget ?: 2048
                put("reasoning_effort", if (budget > 3000) "high" else "medium")
            }
            request.clientUiToolsConfig?.let { uiToolsCfg ->
                ClientUiToolsProtocol.buildToolsJsonArray(uiToolsCfg)?.let { clientToolsArr ->
                    put("tools", clientToolsArr)
                }
            }
            put("stream", true)
            put("stream_options", JSONObject().put("include_usage", true))
        }
    }

    internal fun parseUsageMetrics(chunkJson: JSONObject): StreamUsageMetrics? {
        val usageObj = chunkJson.optJSONObject("usage")
        val timingsObj = chunkJson.optJSONObject("timings")
        if (usageObj == null && timingsObj == null) return null

        val promptTokens = usageObj?.optInt("prompt_tokens", 0)?.coerceAtLeast(0) ?: 0
        val completionTokens = usageObj?.optInt("completion_tokens", 0)?.coerceAtLeast(0) ?: 0
        val rawTotalTokens = usageObj?.optInt("total_tokens", 0)?.coerceAtLeast(0) ?: 0
        val totalTokens = if (rawTotalTokens > 0) rawTotalTokens else (promptTokens + completionTokens)

        val promptTps = timingsObj?.let {
            if (it.has("prompt_per_second") && !it.isNull("prompt_per_second")) {
                it.optDouble("prompt_per_second").takeIf { v -> !v.isNaN() && v >= 0.0 }
            } else null
        }
        val predictedTps = timingsObj?.let {
            if (it.has("predicted_per_second") && !it.isNull("predicted_per_second")) {
                it.optDouble("predicted_per_second").takeIf { v -> !v.isNaN() && v >= 0.0 }
            } else null
        }

        return StreamUsageMetrics(
            promptTokens = promptTokens,
            completionTokens = completionTokens,
            totalTokens = totalTokens,
            promptPerSecond = promptTps,
            predictedPerSecond = predictedTps
        )
    }

    override fun streamMessage(request: UnifiedChatRequest): Flow<StreamChunk> = flow {
        val baseUrl = normalizeBaseUrl(endpointProfile.baseUrl)
        val chatUrl = "$baseUrl/chat/completions"

        val payload = buildStreamingRequestPayload(request)

        val httpRequestBody = payload.toString().toRequestBody(JSON_MEDIA_TYPE)
        val isRonovaTarget = isRonovaServer || request.isRonovaServer
        val httpRequestBuilder = buildRequest(chatUrl, method = "POST", body = httpRequestBody)
            .newBuilder()
            .header("Accept", "text/event-stream")
        if (isRonovaTarget) {
            request.ronovaChatId?.trim()?.takeIf { it.isNotEmpty() }?.let { chatId ->
                val encoded = RonovaServerClient.encodeHeaderValue(chatId)
                if (encoded.isNotEmpty()) httpRequestBuilder.header(RonovaServerClient.HEADER_CHAT_ID, encoded)
            }
            request.ronovaChatTitle?.trim()?.takeIf { it.isNotEmpty() }?.let { chatTitle ->
                val encoded = RonovaServerClient.encodeHeaderValue(chatTitle)
                if (encoded.isNotEmpty()) httpRequestBuilder.header(RonovaServerClient.HEADER_CHAT_TITLE, encoded)
            }
            request.ronovaWorkspace?.trim()?.takeIf { it.isNotEmpty() }?.let { workspace ->
                val encoded = RonovaServerClient.encodeHeaderValue(workspace)
                if (encoded.isNotEmpty()) httpRequestBuilder.header(RonovaServerClient.HEADER_WORKSPACE, encoded)
            }
            request.ronovaWorkspaceId?.trim()?.takeIf { it.isNotEmpty() }?.let { workspaceId ->
                val encoded = RonovaServerClient.encodeHeaderValue(workspaceId)
                if (encoded.isNotEmpty()) httpRequestBuilder.header(RonovaServerClient.HEADER_WORKSPACE_ID, encoded)
            }
        }
        val httpRequest = httpRequestBuilder.build()

        val call = streamingClient.newCall(httpRequest)
        activeCall.set(call)

        try {
            val response = call.execute()
            if (!response.isSuccessful) {
                val errorBody = response.body?.string()
                val safetyEvent = errorBody?.let { SafetyJsonParser.parseSafetyEvent(it) }
                if (safetyEvent != null) {
                    response.close()
                    emit(
                        StreamChunk(
                            text = "",
                            isFinished = true,
                            finishReason = if (safetyEvent.isBlock) "safety_block" else "safety_notice",
                            rawData = errorBody,
                            safetyEvent = safetyEvent
                        )
                    )
                    return@flow
                }
                val errorMsg = mapHttpError(response.code, baseUrl, "/chat/completions", errorBody)
                response.close()
                throw IOException(errorMsg)
            }

            val contentType = response.header("Content-Type").orEmpty()
            val body = response.body ?: throw IOException("Empty response stream.")

            if (contentType.contains("application/json", ignoreCase = true) &&
                !contentType.contains("text/event-stream", ignoreCase = true)
            ) {
                val jsonText = body.use { it.string() }
                val jsonSafetyEvent = SafetyJsonParser.parseSafetyEvent(jsonText)
                if (jsonSafetyEvent != null) {
                    emit(
                        StreamChunk(
                            text = "",
                            isFinished = true,
                            finishReason = if (jsonSafetyEvent.isBlock) "safety_block" else "safety_notice",
                            rawData = jsonText,
                            safetyEvent = jsonSafetyEvent
                        )
                    )
                    return@flow
                }
                val parsedJson = runCatching { JSONObject(jsonText) }.getOrNull()
                if (parsedJson != null) {
                    val choices = parsedJson.optJSONArray("choices")
                    val firstChoice = choices?.optJSONObject(0)
                    val messageObj = firstChoice?.optJSONObject("message")
                    val content = messageObj?.optString("content", "")
                        ?.takeIf { it.isNotEmpty() && it != "null" }
                        .orEmpty()
                    val reasoning = listOf("reasoning_content", "reasoning", "thought")
                        .firstNotNullOfOrNull { key ->
                            messageObj?.optString(key, "")
                                ?.takeIf { it.isNotEmpty() && it != "null" }
                        }
                    val finishReason = firstChoice?.optString("finish_reason", "")
                        ?.takeIf { it.isNotEmpty() && it != "null" }
                        ?: "stop"
                    val jsonWebImages = WebImagesParser.parseFromJsonObject(parsedJson)
                    val jsonToolCalls = parseToolCallsArray(messageObj?.optJSONArray("tool_calls"))
                    if (content.isNotEmpty() || reasoning != null || jsonWebImages.isNotEmpty() || jsonToolCalls.isNotEmpty()) {
                        emit(
                            StreamChunk(
                                text = content,
                                reasoningContent = reasoning,
                                isFinished = true,
                                finishReason = finishReason,
                                rawData = jsonText,
                                usageMetrics = parseUsageMetrics(parsedJson),
                                webImages = jsonWebImages,
                                toolCalls = jsonToolCalls
                            )
                        )
                        return@flow
                    }
                }
                emit(StreamChunk(text = "", isFinished = true, finishReason = "completed", rawData = jsonText))
                return@flow
            }

            val reader = BufferedReader(InputStreamReader(body.byteStream(), Charsets.UTF_8))

            reader.use { bufferedReader ->
                var line: String?
                var streamFinished = false
                var currentEventType: String? = null
                var activeToolIsNonTerminal = false
                data class ToolCallAcc(
                    var id: String = "",
                    var name: String = "",
                    val args: StringBuilder = StringBuilder()
                )
                val toolCallAccumulators = linkedMapOf<Int, ToolCallAcc>()
                fun drainAccumulatedToolCalls(): List<ClientToolCall> {
                    if (toolCallAccumulators.isEmpty()) return emptyList()
                    val list = toolCallAccumulators.entries
                        .sortedBy { it.key }
                        .mapIndexedNotNull { idx, (_, acc) ->
                            val cleanName = acc.name.trim()
                            if (cleanName.isEmpty()) null
                            else ClientToolCall(
                                id = acc.id.trim().ifEmpty { "call_$idx" },
                                name = cleanName,
                                argumentsJson = acc.args.toString().ifBlank { "{}" }
                            )
                        }
                    toolCallAccumulators.clear()
                    return list
                }

                while (bufferedReader.readLine().also { line = it } != null) {
                    val currentLine = line?.trim() ?: continue
                    if (currentLine.isEmpty()) {
                        currentEventType = null
                        continue
                    }
                    if (currentLine.startsWith(":")) {
                        // SSE keep-alive / comment resets client wait cleanly without disturbing active event/tool state
                        emit(
                            StreamChunk(
                                text = "",
                                isFinished = false,
                                rawData = currentLine,
                                isHeartbeat = true
                            )
                        )
                        continue
                    }
                    if (currentLine.startsWith("event:")) {
                        currentEventType = currentLine.removePrefix("event:").trim()
                        continue
                    }
                    if (currentLine.startsWith("{")) {
                        val compactStatus = parseCompactingStatusEvent(currentLine)
                        if (compactStatus != null) {
                            emit(
                                StreamChunk(
                                    text = "",
                                    isFinished = false,
                                    rawData = currentLine,
                                    statusMessage = compactStatus
                                )
                            )
                            continue
                        }
                        val rawSafety = SafetyJsonParser.parseSafetyEvent(currentLine)
                        if (rawSafety != null) {
                            val isBlocking = rawSafety.isBlock
                            emit(
                                StreamChunk(
                                    text = "",
                                    isFinished = isBlocking,
                                    finishReason = if (isBlocking) "safety_block" else null,
                                    rawData = currentLine,
                                    safetyEvent = rawSafety
                                )
                            )
                            if (isBlocking) {
                                streamFinished = true
                                activeToolIsNonTerminal = false
                                break
                            }
                            continue
                        }
                    }

                    if (currentLine.startsWith("data:")) {
                        val eventTypeForFrame = currentEventType
                        currentEventType = null
                        val dataPayload = currentLine.removePrefix("data:").trim()
                        if (eventTypeForFrame.equals("ronova_step_note", ignoreCase = true) ||
                            eventTypeForFrame.equals("step_note", ignoreCase = true)
                        ) {
                            val parsedNote = RonovaStepNoteParser.parsePayload(dataPayload)
                            if (parsedNote != null) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        stepNote = parsedNote
                                    )
                                )
                            }
                            continue
                        }
                        if (eventTypeForFrame.equals("ronova_tool", ignoreCase = true)) {
                            val parsedTool = RonovaToolParser.parseJson(dataPayload)
                            if (parsedTool != null) {
                                activeToolIsNonTerminal = parsedTool.state.isNonTerminal
                                val toolMozartProposal = if (
                                    parsedTool.tool.equals("mozart_prepare", ignoreCase = true) &&
                                    !parsedTool.state.isNonTerminal
                                ) {
                                    MozartJsonParser.parseProposal(dataPayload)
                                } else {
                                    null
                                }
                                val toolWebImages = WebImagesParser.parseJson(dataPayload)
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        toolEvent = parsedTool,
                                        mozartProposal = toolMozartProposal,
                                        webImages = toolWebImages
                                    )
                                )
                            }
                            continue
                        }
                        if (eventTypeForFrame.equals("web_images", ignoreCase = true)) {
                            val parsedWebImages = WebImagesParser.parseJson(dataPayload)
                            if (parsedWebImages.isNotEmpty()) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        webImages = parsedWebImages
                                    )
                                )
                            }
                            continue
                        }
                        if (eventTypeForFrame.equals("collam_proposal", ignoreCase = true)) {
                            val parsedProposal = CollamJsonParser.parseProposal(dataPayload)
                            if (parsedProposal != null) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        collamProposal = parsedProposal
                                    )
                                )
                            } else {
                                runCatching {
                                    com.example.diagnostics.RonovaLogManager.getInstance().log(
                                        level = com.example.diagnostics.LogLevel.WARN,
                                        category = com.example.diagnostics.LogCategory.NETWORK,
                                        eventName = "COLLAM_SSE_PROPOSAL_IGNORED",
                                        message = "Failed to parse SSE collam_proposal payload: ${dataPayload.take(180)}",
                                        component = "OpenAICompatibleAdapter"
                                    )
                                }
                            }
                            continue
                        }
                        if (eventTypeForFrame.equals("mozart_proposal", ignoreCase = true)) {
                            val parsedMozart = MozartJsonParser.parseProposal(dataPayload)
                            if (parsedMozart != null) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        mozartProposal = parsedMozart
                                    )
                                )
                            }
                            continue
                        }
                        if (eventTypeForFrame.equals("safety_event", ignoreCase = true)) {
                            val parsedSafety = SafetyJsonParser.parseSafetyEvent(dataPayload)
                            if (parsedSafety != null) {
                                val isBlocking = parsedSafety.isBlock
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = isBlocking,
                                        finishReason = if (isBlocking) "safety_block" else null,
                                        rawData = dataPayload,
                                        safetyEvent = parsedSafety
                                    )
                                )
                                if (isBlocking) {
                                    streamFinished = true
                                    activeToolIsNonTerminal = false
                                    break
                                }
                            }
                            continue
                        }
                        if (eventTypeForFrame.equals("ronova_status", ignoreCase = true) ||
                            eventTypeForFrame.equals("status", ignoreCase = true)
                        ) {
                            val parsedStatus = parseCompactingStatusEvent(dataPayload)
                                ?: parseRonovaStatusPayload(dataPayload)
                            if (!parsedStatus.isNullOrBlank()) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        statusMessage = parsedStatus
                                    )
                                )
                            }
                            continue
                        }
                        if (dataPayload.startsWith("{")) {
                            val inlineCompact = parseCompactingStatusEvent(dataPayload)
                            if (inlineCompact != null) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        statusMessage = inlineCompact
                                    )
                                )
                                continue
                            }
                            val inlineStepNote = runCatching {
                                RonovaStepNoteParser.parseInlineJsonObject(JSONObject(dataPayload))
                            }.getOrNull()
                            if (inlineStepNote != null) {
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        stepNote = inlineStepNote
                                    )
                                )
                                continue
                            }
                        }
                        if (dataPayload == "[DONE]") {
                            streamFinished = true
                            activeToolIsNonTerminal = false
                            val trailingTools = drainAccumulatedToolCalls()
                            emit(
                                StreamChunk(
                                    text = "",
                                    isFinished = true,
                                    finishReason = if (trailingTools.isNotEmpty()) "tool_calls" else "stop",
                                    toolCalls = trailingTools
                                )
                            )
                            break
                        }

                        try {
                            val chunkJson = JSONObject(dataPayload)
                            val parsedUsage = parseUsageMetrics(chunkJson)
                            val choices = chunkJson.optJSONArray("choices")
                            if (choices != null && choices.length() > 0) {
                                val choice = choices.getJSONObject(0)
                                val delta = choice.optJSONObject("delta")

                                val deltaToolCalls = delta?.optJSONArray("tool_calls")
                                if (deltaToolCalls != null) {
                                    for (tIdx in 0 until deltaToolCalls.length()) {
                                        val tcObj = deltaToolCalls.optJSONObject(tIdx) ?: continue
                                        val callIndex = tcObj.optInt("index", tIdx)
                                        val acc = toolCallAccumulators.getOrPut(callIndex) { ToolCallAcc() }
                                        val rawId = tcObj.optString("id", "").trim()
                                        if (rawId.isNotEmpty() && rawId != "null") {
                                            acc.id = rawId
                                        }
                                        tcObj.optJSONObject("function")?.let { fnObj ->
                                            val rawName = fnObj.optString("name", "")
                                            if (rawName.isNotEmpty() && rawName != "null") {
                                                if (acc.name.isEmpty()) {
                                                    acc.name = rawName
                                                } else if (!acc.name.equals(rawName, ignoreCase = false)) {
                                                    acc.name += rawName
                                                }
                                            }
                                            if (fnObj.has("arguments") && !fnObj.isNull("arguments")) {
                                                val rawArgs = fnObj.optString("arguments", "")
                                                if (rawArgs.isNotEmpty() && rawArgs != "null") {
                                                    acc.args.append(rawArgs)
                                                }
                                            }
                                        }
                                    }
                                }

                                // Parsing rule:
                                // 1. delta.reasoning_content present, non-null, non-empty
                                val rawReasoning = when {
                                    delta != null && delta.has("reasoning_content") && !delta.isNull("reasoning_content") ->
                                        delta.optString("reasoning_content")
                                    delta != null && delta.has("reasoning") && !delta.isNull("reasoning") ->
                                        delta.optString("reasoning")
                                    delta != null && delta.has("thought") && !delta.isNull("thought") ->
                                        delta.optString("thought")
                                    else -> null
                                }
                                val reasoning = if (!rawReasoning.isNullOrEmpty() && rawReasoning != "null") rawReasoning else null

                                // 2. delta.content present, non-null, non-empty
                                val rawContent = if (delta != null && delta.has("content") && !delta.isNull("content")) {
                                    delta.optString("content")
                                } else null
                                val content = if (!rawContent.isNullOrEmpty() && rawContent != "null") rawContent else ""

                                val finishReason = if (choice.has("finish_reason") && !choice.isNull("finish_reason")) {
                                    choice.optString("finish_reason").takeIf { it != "null" }
                                } else null

                                // 3. emit if reasoning/content/finishReason or trailing usage/timings metrics are present
                                val isToolCallsStop = finishReason.equals("tool_calls", ignoreCase = true)
                                val completedClientToolCalls = if (isToolCallsStop && !activeToolIsNonTerminal) {
                                    drainAccumulatedToolCalls()
                                } else {
                                    emptyList()
                                }
                                if (reasoning != null ||
                                    content.isNotEmpty() ||
                                    finishReason != null ||
                                    parsedUsage != null ||
                                    completedClientToolCalls.isNotEmpty()
                                ) {
                                    val isDone = (finishReason != null && !isToolCallsStop && !activeToolIsNonTerminal) ||
                                        completedClientToolCalls.isNotEmpty()
                                    emit(
                                        StreamChunk(
                                            text = content,
                                            reasoningContent = reasoning,
                                            isFinished = isDone,
                                            finishReason = finishReason,
                                            rawData = dataPayload,
                                            usageMetrics = parsedUsage,
                                            toolCalls = completedClientToolCalls
                                        )
                                    )
                                    if (isDone) {
                                        streamFinished = true
                                        if (completedClientToolCalls.isNotEmpty()) {
                                            break
                                        }
                                    }
                                }
                            } else if (chunkJson.has("tool") && chunkJson.has("state")) {
                                val fallbackTool = RonovaToolParser.parseJsonObject(chunkJson)
                                if (fallbackTool != null) {
                                    activeToolIsNonTerminal = fallbackTool.state.isNonTerminal
                                    emit(
                                        StreamChunk(
                                            text = "",
                                            isFinished = false,
                                            rawData = dataPayload,
                                            toolEvent = fallbackTool
                                        )
                                    )
                                }
                            } else if (chunkJson.optString("event").equals("collam_proposal", ignoreCase = true) ||
                                chunkJson.optString("type").equals("collam_proposal", ignoreCase = true) ||
                                chunkJson.has("collam_proposal") ||
                                chunkJson.has("proposal")
                            ) {
                                val fallbackProposal = CollamJsonParser.parseProposalObject(chunkJson)
                                if (fallbackProposal != null) {
                                    emit(
                                        StreamChunk(
                                            text = "",
                                            isFinished = false,
                                            rawData = dataPayload,
                                            collamProposal = fallbackProposal
                                        )
                                    )
                                }
                            } else if (SafetyJsonParser.parseSafetyEventObject(chunkJson) != null) {
                                val fallbackSafety = SafetyJsonParser.parseSafetyEventObject(chunkJson)
                                if (fallbackSafety != null) {
                                    val isBlocking = fallbackSafety.isBlock
                                    emit(
                                        StreamChunk(
                                            text = "",
                                            isFinished = isBlocking,
                                            finishReason = if (isBlocking) "safety_block" else null,
                                            rawData = dataPayload,
                                            safetyEvent = fallbackSafety
                                        )
                                    )
                                    if (isBlocking) {
                                        streamFinished = true
                                        activeToolIsNonTerminal = false
                                        break
                                    }
                                }
                            } else if (chunkJson.has("web_images") ||
                                chunkJson.optString("event").equals("web_images", ignoreCase = true) ||
                                chunkJson.optString("type").equals("web_images", ignoreCase = true)
                            ) {
                                val fallbackWebImages = WebImagesParser.parseFromJsonObject(chunkJson)
                                if (fallbackWebImages.isNotEmpty()) {
                                    emit(
                                        StreamChunk(
                                            text = "",
                                            isFinished = false,
                                            rawData = dataPayload,
                                            webImages = fallbackWebImages
                                        )
                                    )
                                }
                            } else if (parsedUsage != null) {
                                // Final OpenAI/llama-server SSE usage chunk often has "choices": []
                                emit(
                                    StreamChunk(
                                        text = "",
                                        isFinished = false,
                                        rawData = dataPayload,
                                        usageMetrics = parsedUsage
                                    )
                                )
                            }
                        } catch (e: JSONException) {
                            // Skip unparseable delta or non-standard chunk
                        }
                    }
                }

                if (!streamFinished) {
                    val trailingTools = drainAccumulatedToolCalls()
                    emit(
                        StreamChunk(
                            text = "",
                            isFinished = true,
                            finishReason = if (trailingTools.isNotEmpty()) "tool_calls" else "completed",
                            toolCalls = trailingTools
                        )
                    )
                }
            }
        } catch (e: Exception) {
            throw mapException(e, baseUrl)
        } finally {
            activeCall.set(null)
        }
    }.flowOn(Dispatchers.IO)

    private fun parseRonovaStatusPayload(dataPayload: String): String? {
        val trimmed = dataPayload.trim()
        if (trimmed.isEmpty() || trimmed == "[DONE]") return null
        if (trimmed.startsWith("{")) {
            return runCatching {
                val obj = JSONObject(trimmed)
                val keys = listOf("status", "message", "label", "text", "detail")
                keys.firstNotNullOfOrNull { key ->
                    if (obj.has(key) && !obj.isNull(key)) {
                        obj.optString(key).trim().takeIf { it.isNotEmpty() && it != "null" }
                    } else null
                }
            }.getOrNull() ?: trimmed
        }
        return trimmed
    }

    override fun supportsVision(): Boolean = endpointProfile.capabilities.vision
    override fun supportsTools(): Boolean = endpointProfile.capabilities.tools
    override fun supportsThinking(): Boolean = endpointProfile.capabilities.thinking
    override fun supportsStreaming(): Boolean = true

    override fun cancel() {
        activeCall.get()?.cancel()
        activeCall.set(null)
    }

    private fun detectModelCapabilities(id: String): Triple<Boolean, Boolean, Boolean> {
        val lower = id.lowercase()
        val supportsVision = lower.contains("vision") || lower.contains("vl") || lower.contains("4o") || lower.contains("4-turbo") || lower.contains("llava") || lower.contains("minicpm")
        val supportsThinking = lower.contains("r1") || lower.contains("reason") || lower.contains("think") || lower.contains("o1") || lower.contains("o3") || lower.contains("qwq")
        val supportsTools = lower.contains("tool") || lower.contains("function") || lower.contains("gpt-") || lower.contains("qwen") || lower.contains("llama")
        return Triple(supportsVision, supportsThinking, supportsTools)
    }

    private fun parseModelsList(jsonString: String): List<ModelInfo> {
        val list = mutableListOf<ModelInfo>()
        try {
            val trimmed = jsonString.trim()
            if (trimmed.startsWith("[")) {
                val array = JSONArray(trimmed)
                for (i in 0 until array.length()) {
                    val item = array.get(i)
                    if (item is JSONObject) {
                        val id = item.optString("id").ifEmpty { item.optString("name") }
                        if (id.isNotEmpty()) {
                            val (vision, thinking, tools) = detectModelCapabilities(id)
                            list.add(
                                ModelInfo(
                                    id = id,
                                    name = item.optString("name", id),
                                    ownedBy = item.optString("owned_by", null),
                                    supportsVision = vision,
                                    supportsThinking = thinking,
                                    supportsTools = tools
                                )
                            )
                        }
                    } else if (item is String && item.isNotEmpty()) {
                        val (vision, thinking, tools) = detectModelCapabilities(item)
                        list.add(
                            ModelInfo(
                                id = item,
                                name = item,
                                supportsVision = vision,
                                supportsThinking = thinking,
                                supportsTools = tools
                            )
                        )
                    }
                }
            } else {
                val root = JSONObject(trimmed)
                val dataArray = root.optJSONArray("data") ?: root.optJSONArray("models")
                if (dataArray != null) {
                    for (i in 0 until dataArray.length()) {
                        val item = dataArray.optJSONObject(i)
                        if (item != null) {
                            val id = item.optString("id").ifEmpty { item.optString("name") }
                            if (id.isNotEmpty()) {
                                val (vision, thinking, tools) = detectModelCapabilities(id)
                                list.add(
                                    ModelInfo(
                                        id = id,
                                        name = item.optString("name", id),
                                        ownedBy = item.optString("owned_by", null),
                                        supportsVision = vision,
                                        supportsThinking = thinking,
                                        supportsTools = tools
                                    )
                                )
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {
            // Non-OpenAI-compatible format
        }
        return list
    }

    private fun mapHttpError(code: Int, baseUrl: String, path: String, responseBody: String? = null): String {
        return com.example.domain.error.NetworkErrorMapper.mapHttpError(code, baseUrl, path, responseBody)
    }

    private fun mapException(e: Exception, baseUrl: String): Exception {
        return com.example.domain.error.NetworkErrorMapper.mapException(e, baseUrl)
    }
}
