package com.example.domain.audio

import android.net.Uri
import android.util.Base64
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
import java.util.concurrent.TimeUnit

class AudioApiClient(
    private val standardClient: OkHttpClient = RonovaServerClient.defaultClient,
    private val audioIoClient: OkHttpClient = defaultAudioIoClient
) {
    suspend fun fetchCatalog(
        baseUrl: String,
        username: String = "",
        pin: String = ""
    ): Result<AudioCatalogResponse> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val request = Request.Builder()
            .url("$root/api/audio/catalog")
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
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/audio/catalog", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyStr?.let { AudioCatalogResponse.fromJsonString(it) }
                    ?: return@withContext Result.failure(IOException("Invalid audio catalog response."))
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun uploadCustomVoice(
        baseUrl: String,
        name: String,
        audioBytes: ByteArray,
        filename: String = "custom_voice.wav",
        mimeType: String = "audio/wav",
        username: String = "",
        pin: String = ""
    ): Result<TtsVoiceItem?> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL: '$baseUrl'"))
        }
        val cleanName = name.trim()
        if (cleanName.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Personality name cannot be empty."))
        }
        if (audioBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Recorded audio is empty."))
        }

        val multipartBody = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("name", cleanName)
            .addFormDataPart(
                "file",
                filename,
                audioBytes.toRequestBody(mimeType.toMediaType())
            )
            .build()

        val request = Request.Builder()
            .url("$root/api/audio/voices/upload")
            .header("Accept", "application/json")
            .applyIdentityHeaders(username, pin)
            .post(multipartBody)
            .build()

        try {
            audioIoClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/audio/voices/upload", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                val parsed = bodyStr?.let {
                    runCatching {
                        val obj = JSONObject(it)
                        val voiceObj = obj.optJSONObject("voice") ?: obj
                        TtsVoiceItem.fromJsonObject(voiceObj)
                    }.getOrNull()
                }
                Result.success(parsed)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun deleteCustomVoice(
        baseUrl: String,
        voiceId: String,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val cleanId = voiceId.trim()
        if (root.isBlank() || root.toHttpUrlOrNull() == null || cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL or voiceId"))
        }
        val request = Request.Builder()
            .url("$root/api/audio/voices/${Uri.encode(cleanId)}")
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
                if (response.code == 404) {
                    return@withContext Result.success(Unit)
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/audio/voices/$cleanId", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                Result.success(Unit)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun updateAudioPreferences(
        baseUrl: String,
        activeVoiceId: String? = null,
        activeSttModel: String? = null,
        ttsSpeed: Float? = null,
        username: String = "",
        pin: String = ""
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.success(Unit)
        }
        val payload = JSONObject().apply {
            activeVoiceId?.takeIf { it.isNotBlank() }?.let { put("voice_id", it); put("active_voice_id", it) }
            activeSttModel?.takeIf { it.isNotBlank() }?.let { put("stt_model", it); put("active_stt_model", it) }
            ttsSpeed?.let { put("tts_speed", it.toDouble()); put("speed", it.toDouble()) }
        }
        val candidatePaths = listOf("/api/audio/config", "/api/audio/settings")
        for (path in candidatePaths) {
            val request = Request.Builder()
                .url("$root$path")
                .header("Accept", "application/json")
                .applyIdentityHeaders(username, pin)
                .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
                .build()
            try {
                standardClient.newCall(request).execute().use { response ->
                    if (response.code == 401) {
                        return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                    }
                    if (response.code == 404 || response.code == 405) {
                        return@use
                    }
                    if (response.isSuccessful) {
                        return@withContext Result.success(Unit)
                    }
                }
            } catch (_: Exception) {
                return@withContext Result.success(Unit)
            }
        }
        Result.success(Unit)
    }

    suspend fun fetchVoicePreviewAudio(
        baseUrl: String,
        voiceId: String,
        username: String = "",
        pin: String = ""
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val cleanId = voiceId.trim()
        if (root.isBlank() || root.toHttpUrlOrNull() == null || cleanId.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Invalid Ronova Server URL or voiceId"))
        }
        val url = previewUrlFor(root, cleanId)
        val request = Request.Builder()
            .url(url)
            .header("Accept", "audio/*, application/octet-stream, */*")
            .applyIdentityHeaders(username, pin)
            .get()
            .build()
        try {
            audioIoClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val err = response.body?.string()
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/audio/preview/$cleanId", err)
                    return@withContext Result.failure(IOException(msg))
                }
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty()) {
                    return@withContext Result.failure(IOException("Empty preview audio received."))
                }
                Result.success(bytes)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun synthesizeTts(
        baseUrl: String,
        text: String,
        voiceId: String = "auto",
        speed: Float = 1.0f,
        username: String = "",
        pin: String = ""
    ): Result<ByteArray> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        val cleanText = text.trim()
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Connect to Ronova Server first."))
        }
        if (cleanText.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Message text is empty."))
        }
        val resolvedVoice = voiceId.trim().ifEmpty { "auto" }
        val payload = JSONObject().apply {
            put("text", cleanText)
            put("voice_id", resolvedVoice)
            put("speed", speed.coerceIn(AudioCatalogResponse.MIN_TTS_SPEED, AudioCatalogResponse.MAX_TTS_SPEED).toDouble())
        }
        val request = Request.Builder()
            .url("$root/api/audio/tts")
            .header("Accept", "audio/*, application/octet-stream, application/json")
            .applyIdentityHeaders(username, pin)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        try {
            audioIoClient.newCall(request).execute().use { response ->
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                val contentType = response.header("Content-Type").orEmpty().lowercase()
                val rawBytes = response.body?.bytes() ?: ByteArray(0)
                if (!response.isSuccessful) {
                    val bodyText = runCatching { String(rawBytes, Charsets.UTF_8) }.getOrNull()
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/audio/tts", bodyText)
                    return@withContext Result.failure(IOException(msg))
                }
                if (contentType.contains("application/json")) {
                    val jsonStr = String(rawBytes, Charsets.UTF_8)
                    val obj = runCatching { JSONObject(jsonStr) }.getOrNull()
                    val b64 = obj?.optString("audio_base64", "")
                        ?.ifBlank { obj.optString("audio", "") }
                        ?.ifBlank { obj.optString("data", "") }
                        ?.trim()
                    if (!b64.isNullOrEmpty()) {
                        val decoded = Base64.decode(b64, Base64.DEFAULT)
                        if (decoded.isNotEmpty()) {
                            return@withContext Result.success(decoded)
                        }
                    }
                    return@withContext Result.failure(IOException("Unsupported TTS JSON payload."))
                }
                if (rawBytes.isEmpty()) {
                    return@withContext Result.failure(IOException("Empty audio returned from server."))
                }
                Result.success(rawBytes)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    suspend fun transcribeStt(
        baseUrl: String,
        audioBytes: ByteArray,
        filename: String = "recording.wav",
        mimeType: String = "audio/wav",
        sttModel: String? = null,
        username: String = "",
        pin: String = ""
    ): Result<String> = withContext(Dispatchers.IO) {
        val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        if (root.isBlank() || root.toHttpUrlOrNull() == null) {
            return@withContext Result.failure(IllegalArgumentException("Connect to Ronova Server first."))
        }
        if (audioBytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Audio recording is empty."))
        }
        val builder = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                filename,
                audioBytes.toRequestBody(mimeType.toMediaType())
            )
        sttModel?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) }?.let {
            builder.addFormDataPart("model", it)
        }

        val request = Request.Builder()
            .url("$root/api/audio/stt")
            .header("Accept", "application/json, text/plain")
            .applyIdentityHeaders(username, pin)
            .post(builder.build())
            .build()

        try {
            audioIoClient.newCall(request).execute().use { response ->
                val bodyStr = response.body?.string()
                if (response.code == 401) {
                    return@withContext Result.failure(IOException(RonovaServerClient.INVALID_CREDENTIALS_MESSAGE))
                }
                if (!response.isSuccessful) {
                    val msg = NetworkErrorMapper.mapHttpError(response.code, root, "/api/audio/stt", bodyStr)
                    return@withContext Result.failure(IOException(msg))
                }
                val transcript = extractTranscript(bodyStr)
                if (transcript.isBlank()) {
                    return@withContext Result.failure(IOException("No speech detected in recording."))
                }
                Result.success(transcript)
            }
        } catch (e: Exception) {
            Result.failure(NetworkErrorMapper.mapException(e, root))
        }
    }

    private fun extractTranscript(rawBody: String?): String {
        val trimmed = rawBody?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("{")) {
            val obj = runCatching { JSONObject(trimmed) }.getOrNull()
            if (obj != null) {
                val parsed = obj.optString("text", "")
                    .ifBlank { obj.optString("transcript", "") }
                    .ifBlank { obj.optString("transcription", "") }
                    .trim()
                if (parsed.isNotEmpty()) return parsed
            }
        }
        return trimmed
    }

    private fun Request.Builder.applyIdentityHeaders(username: String, pin: String): Request.Builder {
        val cleanUser = RonovaServerClient.sanitizeUsername(username)
        val cleanPin = RonovaServerClient.sanitizePin(pin)
        if (cleanUser.isNotEmpty()) header(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
        if (cleanPin.isNotEmpty()) header(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
        return this
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        val defaultAudioIoClient: OkHttpClient = RonovaServerClient.defaultClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .build()

        fun previewUrlFor(baseUrl: String, voiceId: String): String {
            val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
            return "$root/api/audio/preview/${Uri.encode(voiceId.trim())}"
        }

        fun buildRoLiVaWebSocketUrl(baseUrl: String): String {
            val root = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
            if (root.isBlank()) return ""
            val wsRoot = when {
                root.startsWith("https://", ignoreCase = true) -> "wss://" + root.substring(8)
                root.startsWith("http://", ignoreCase = true) -> "ws://" + root.substring(7)
                root.startsWith("wss://", ignoreCase = true) || root.startsWith("ws://", ignoreCase = true) -> root
                else -> "ws://$root"
            }
            return "$wsRoot/api/roliva/live"
        }
    }
}
