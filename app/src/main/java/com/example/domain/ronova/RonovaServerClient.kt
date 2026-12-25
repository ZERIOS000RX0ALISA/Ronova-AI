package com.example.domain.ronova

import com.example.data.model.ProfileCategory
import com.example.domain.error.NetworkErrorMapper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit

data class CatalogEntry(
    val name: String,
    val path: String
)

data class RonovaServerCatalog(
    val controllerPort: Int = 0,
    val portModel: Int = 0,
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
)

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
    suspend fun fetchSettingTxt(baseUrl: String): Result<RonovaServerCatalog> = withContext(Dispatchers.IO) {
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
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val bodyString = response.body?.string()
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
        selection: RonovaUserSelection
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
            .post(payload.toRequestBody(TEXT_PLAIN_MEDIA_TYPE))
            .build()

        try {
            client.newCall(request).execute().use { response ->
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

    companion object {
        val defaultClient: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()

        private val TEXT_PLAIN_MEDIA_TYPE = "text/plain; charset=utf-8".toMediaType()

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
                if (line.isEmpty()) continue

                if (line.startsWith("[") && line.endsWith("]") && line.length >= 2) {
                    currentSection = line.substring(1, line.length - 1).trim().uppercase()
                    continue
                }

                when (currentSection) {
                    "SERVER" -> {
                        val eqIdx = line.indexOf('=')
                        if (eqIdx > 0) {
                            val key = line.substring(0, eqIdx).trim().lowercase()
                            val value = line.substring(eqIdx + 1).trim()
                            when (key) {
                                "controller_port" -> value.toIntOrNull()?.let { controllerPort = it }
                                "port_model" -> value.toIntOrNull()?.let { portModel = it }
                            }
                        }
                    }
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
