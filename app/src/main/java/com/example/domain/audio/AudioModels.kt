package com.example.domain.audio

import org.json.JSONArray
import org.json.JSONObject

enum class AudioTier(
    val wireValue: String,
    val badgeLabel: String
) {
    FAST_LIVE(
        wireValue = "fast_live",
        badgeLabel = "Fast • Live"
    ),
    STUDIO_CLONE(
        wireValue = "clone_studio",
        badgeLabel = "Studio • Clone"
    );

    companion object {
        private val fastLiveEngines = setOf(
            "supertonic3",
            "supertonic-3",
            "supertonic",
            "piper",
            "kokoro"
        )

        private val studioCloneEngines = setOf(
            "xtts-v2",
            "xtts_v2",
            "xtts",
            "silma",
            "audar",
            "chatterbox-v3",
            "chatterbox_v3",
            "chatterbox",
            "magpietts",
            "magpie-tts",
            "magpie"
        )

        fun resolve(rawTier: String?, engine: String?, isCustom: Boolean): AudioTier {
            val cleanTier = rawTier?.trim()?.lowercase().orEmpty()
            when (cleanTier) {
                "fast_live", "fast", "live", "fast-live" -> return FAST_LIVE
                "clone_studio", "studio_clone", "studio", "clone", "clone-studio", "studio-clone" -> return STUDIO_CLONE
            }
            val cleanEngine = engine?.trim()?.lowercase().orEmpty()
            if (cleanEngine in fastLiveEngines || cleanEngine.contains("supertonic") || cleanEngine.contains("piper")) {
                return FAST_LIVE
            }
            if (cleanEngine in studioCloneEngines ||
                cleanEngine.contains("xtts") ||
                cleanEngine.contains("silma") ||
                cleanEngine.contains("audar") ||
                cleanEngine.contains("chatterbox") ||
                cleanEngine.contains("magpie")
            ) {
                return STUDIO_CLONE
            }
            return if (isCustom) STUDIO_CLONE else FAST_LIVE
        }
    }
}

data class TtsVoiceItem(
    val id: String,
    val personality: String,
    val engine: String,
    val language: String = "en",
    val tier: AudioTier = AudioTier.FAST_LIVE,
    val isCustom: Boolean = false,
    val previewUrl: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("personality", personality)
        put("engine", engine)
        put("language", language)
        put("tier", tier.wireValue)
        put("is_custom", isCustom)
        previewUrl?.takeIf { it.isNotBlank() }?.let { put("preview_url", it) }
    }

    companion object {
        fun fromJsonObject(obj: JSONObject): TtsVoiceItem? {
            val id = obj.optString("id", "").ifBlank {
                obj.optString("voice_id", "")
            }.trim()
            if (id.isEmpty()) return null
            val personality = obj.optString("personality", "")
                .ifBlank { obj.optString("display_name", "") }
                .ifBlank { obj.optString("name", "") }
                .ifBlank { id }
                .trim()
            val engine = obj.optString("engine", "")
                .ifBlank { obj.optString("provider", "") }
                .ifBlank { "Supertonic3" }
                .trim()
            val language = obj.optString("language", "")
                .ifBlank { obj.optString("lang", "") }
                .ifBlank { "Multi" }
                .trim()
            val isCustom = obj.optBoolean("is_custom", obj.optBoolean("custom", false))
            val rawTier = obj.optString("tier", "").takeIf { it.isNotBlank() }
            val tier = AudioTier.resolve(rawTier = rawTier, engine = engine, isCustom = isCustom)
            val previewUrl = obj.optString("preview_url", "").trim().ifEmpty { null }
            return TtsVoiceItem(
                id = id,
                personality = personality,
                engine = engine,
                language = language,
                tier = tier,
                isCustom = isCustom,
                previewUrl = previewUrl
            )
        }
    }
}

data class SttModelItem(
    val id: String,
    val name: String,
    val language: String? = null
) {
    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        language?.takeIf { it.isNotBlank() }?.let { put("language", it) }
    }

    companion object {
        fun fromJsonValue(value: Any?): SttModelItem? {
            return when (value) {
                is String -> {
                    val clean = value.trim()
                    if (clean.isEmpty()) null else SttModelItem(id = clean, name = clean)
                }
                is JSONObject -> {
                    val id = value.optString("id", "")
                        .ifBlank { value.optString("model", "") }
                        .ifBlank { value.optString("name", "") }
                        .trim()
                    if (id.isEmpty()) return null
                    val name = value.optString("name", "").ifBlank { id }.trim()
                    val lang = value.optString("language", "").trim().ifEmpty { null }
                    SttModelItem(id = id, name = name, language = lang)
                }
                else -> null
            }
        }
    }
}

data class AudioCatalogResponse(
    val ttsVoices: List<TtsVoiceItem> = emptyList(),
    val activeVoiceId: String = "",
    val sttModels: List<SttModelItem> = emptyList(),
    val activeSttModel: String = "",
    val ttsSpeed: Float = DEFAULT_TTS_SPEED
) {
    fun resolveActiveVoice(preferredVoiceId: String? = null): TtsVoiceItem? {
        val candidateId = preferredVoiceId?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) }
            ?: activeVoiceId.trim().takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) }
        if (candidateId != null) {
            ttsVoices.firstOrNull {
                it.id.equals(candidateId, ignoreCase = true) ||
                    it.personality.equals(candidateId, ignoreCase = true)
            }?.let { return it }
        }
        return ttsVoices.firstOrNull()
    }

    fun resolveActiveSttModel(preferredSttId: String? = null): SttModelItem? {
        val candidate = preferredSttId?.trim()?.takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) }
            ?: activeSttModel.trim().takeIf { it.isNotEmpty() && !it.equals("Auto", ignoreCase = true) }
        if (candidate != null) {
            sttModels.firstOrNull {
                it.id.equals(candidate, ignoreCase = true) ||
                    it.name.equals(candidate, ignoreCase = true)
            }?.let { return it }
        }
        return sttModels.firstOrNull()
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("active_voice_id", activeVoiceId)
        put("active_stt_model", activeSttModel)
        put("tts_speed", ttsSpeed.toDouble())
        put("tts_voices", JSONArray().apply {
            ttsVoices.forEach { put(it.toJsonObject()) }
        })
        put("stt_models", JSONArray().apply {
            sttModels.forEach { put(it.toJsonObject()) }
        })
    }

    companion object {
        const val DEFAULT_TTS_SPEED = 1.0f
        const val MIN_TTS_SPEED = 0.5f
        const val MAX_TTS_SPEED = 2.0f

        fun fromJsonString(rawJson: String): AudioCatalogResponse? {
            if (rawJson.isBlank()) return null
            return runCatching {
                val obj = JSONObject(rawJson)
                fromJsonObject(obj)
            }.getOrNull()
        }

        fun fromJsonObject(obj: JSONObject): AudioCatalogResponse {
            val voicesArray = obj.optJSONArray("tts_voices")
                ?: obj.optJSONArray("voices")
                ?: JSONArray()
            val voices = buildList {
                for (i in 0 until voicesArray.length()) {
                    val item = voicesArray.optJSONObject(i) ?: continue
                    TtsVoiceItem.fromJsonObject(item)?.let(::add)
                }
            }

            val sttArray = obj.optJSONArray("stt_models") ?: JSONArray()
            val sttList = buildList {
                for (i in 0 until sttArray.length()) {
                    SttModelItem.fromJsonValue(sttArray.opt(i))?.let(::add)
                }
            }

            val activeVoiceId = obj.optString("active_voice_id", "")
                .ifBlank { obj.optString("active_voice", "") }
                .trim()
                .ifBlank { voices.firstOrNull()?.id.orEmpty() }

            val activeSttModel = obj.optString("active_stt_model", "")
                .ifBlank { obj.optString("active_stt", "") }
                .trim()
                .ifBlank { sttList.firstOrNull()?.id.orEmpty() }

            val rawSpeed = obj.optDouble("tts_speed", DEFAULT_TTS_SPEED.toDouble())
            val speed = if (rawSpeed.isNaN() || rawSpeed <= 0.0) {
                DEFAULT_TTS_SPEED
            } else {
                rawSpeed.toFloat().coerceIn(MIN_TTS_SPEED, MAX_TTS_SPEED)
            }

            return AudioCatalogResponse(
                ttsVoices = voices,
                activeVoiceId = activeVoiceId,
                sttModels = sttList,
                activeSttModel = activeSttModel,
                ttsSpeed = speed
            )
        }
    }
}
