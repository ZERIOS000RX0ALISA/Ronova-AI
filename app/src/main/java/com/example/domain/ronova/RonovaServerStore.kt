package com.example.domain.ronova

import android.content.Context
import android.content.SharedPreferences
import com.example.data.model.EndpointProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class RonovaServerState(
    val serverBaseUrl: String = "",
    val isConnected: Boolean = false,
    val catalog: RonovaServerCatalog? = null,
    val selection: RonovaUserSelection = RonovaUserSelection(),
    val endpointProfileId: String = DEFAULT_RONOVA_ENDPOINT_ID,
    val lastSyncedAtMs: Long = 0L
) {
    companion object {
        const val DEFAULT_RONOVA_ENDPOINT_ID = "ronova-server-local-cloud"
    }
}

class RonovaServerStore(
    private val prefs: SharedPreferences
) {
    private val _state = MutableStateFlow(loadFromPrefs())
    val state: StateFlow<RonovaServerState> = _state.asStateFlow()

    private fun loadFromPrefs(): RonovaServerState {
        val baseUrl = prefs.getString(KEY_SERVER_BASE_URL, "") ?: ""
        val isConnected = prefs.getBoolean(KEY_IS_CONNECTED, false)
        val lastSyncedAtMs = prefs.getLong(KEY_LAST_SYNCED_AT, 0L)
        val catalogJson = prefs.getString(KEY_CATALOG_JSON, null)
        val catalog = catalogJson?.let { decodeCatalog(it) }
        val selection = RonovaUserSelection(
            flash = prefs.getString(KEY_SEL_FLASH, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            think = prefs.getString(KEY_SEL_THINK, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            astra = prefs.getString(KEY_SEL_ASTRA, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            image = prefs.getString(KEY_SEL_IMAGE, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            lora = prefs.getString(KEY_SEL_LORA, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            tts = prefs.getString(KEY_SEL_TTS, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            stt = prefs.getString(KEY_SEL_STT, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO,
            music = prefs.getString(KEY_SEL_MUSIC, RonovaUserSelection.AUTO) ?: RonovaUserSelection.AUTO
        )
        return RonovaServerState(
            serverBaseUrl = baseUrl,
            isConnected = isConnected,
            catalog = catalog,
            selection = selection,
            endpointProfileId = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            lastSyncedAtMs = lastSyncedAtMs
        )
    }

    fun saveServerBaseUrl(baseUrl: String) {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(baseUrl)
        prefs.edit().putString(KEY_SERVER_BASE_URL, normalized).apply()
        _state.value = _state.value.copy(serverBaseUrl = normalized)
    }

    fun saveConnection(
        serverBaseUrl: String,
        isConnected: Boolean,
        catalog: RonovaServerCatalog?
    ) {
        val normalized = RonovaServerClient.normalizeServerBaseUrl(serverBaseUrl)
        val now = if (isConnected) System.currentTimeMillis() else _state.value.lastSyncedAtMs
        val editor = prefs.edit()
            .putString(KEY_SERVER_BASE_URL, normalized)
            .putBoolean(KEY_IS_CONNECTED, isConnected)
            .putLong(KEY_LAST_SYNCED_AT, now)
        if (catalog != null) {
            editor.putString(KEY_CATALOG_JSON, encodeCatalog(catalog))
        }
        editor.apply()
        _state.value = _state.value.copy(
            serverBaseUrl = normalized,
            isConnected = isConnected,
            catalog = catalog ?: _state.value.catalog,
            lastSyncedAtMs = now
        )
    }

    fun markDisconnected(serverBaseUrl: String? = null) {
        val normalized = serverBaseUrl?.let { RonovaServerClient.normalizeServerBaseUrl(it) }
            ?: _state.value.serverBaseUrl
        prefs.edit()
            .putString(KEY_SERVER_BASE_URL, normalized)
            .putBoolean(KEY_IS_CONNECTED, false)
            .apply()
        _state.value = _state.value.copy(
            serverBaseUrl = normalized,
            isConnected = false
        )
    }

    fun saveSelection(selection: RonovaUserSelection) {
        prefs.edit()
            .putString(KEY_SEL_FLASH, selection.flash)
            .putString(KEY_SEL_THINK, selection.think)
            .putString(KEY_SEL_ASTRA, selection.astra)
            .putString(KEY_SEL_IMAGE, selection.image)
            .putString(KEY_SEL_LORA, selection.lora)
            .putString(KEY_SEL_TTS, selection.tts)
            .putString(KEY_SEL_STT, selection.stt)
            .putString(KEY_SEL_MUSIC, selection.music)
            .apply()
        _state.value = _state.value.copy(selection = selection)
    }

    fun isRonovaServerProfile(profile: EndpointProfile?): Boolean {
        if (profile == null) return false
        if (profile.id == _state.value.endpointProfileId ||
            profile.id == RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID
        ) {
            return true
        }
        val currentRoot = _state.value.serverBaseUrl
        if (currentRoot.isNotBlank()) {
            val expectedOpenAiUrl = RonovaServerClient.buildOpenAiBaseUrl(currentRoot)
            if (profile.baseUrl.trim().trimEnd('/').equals(expectedOpenAiUrl, ignoreCase = true)) {
                return true
            }
        }
        return false
    }

    private fun encodeCatalog(catalog: RonovaServerCatalog): String {
        fun List<CatalogEntry>.toJsonArray(): JSONArray {
            val arr = JSONArray()
            for (entry in this) {
                arr.put(
                    JSONObject().apply {
                        put("name", entry.name)
                        put("path", entry.path)
                    }
                )
            }
            return arr
        }

        return JSONObject().apply {
            put("controller_port", catalog.controllerPort)
            put("port_model", catalog.portModel)
            put("llm_engines", catalog.llmEngines.toJsonArray())
            put("llm_models", catalog.llmModels.toJsonArray())
            put("image_engines", catalog.imageEngines.toJsonArray())
            put("image_models", catalog.imageModels.toJsonArray())
            put("lora_models", catalog.loraModels.toJsonArray())
            put("tts_engines", catalog.ttsEngines.toJsonArray())
            put("tts_models", catalog.ttsModels.toJsonArray())
            put("stt_engines", catalog.sttEngines.toJsonArray())
            put("stt_models", catalog.sttModels.toJsonArray())
            put("music_engines", catalog.musicEngines.toJsonArray())
            put("music_models", catalog.musicModels.toJsonArray())
        }.toString()
    }

    private fun decodeCatalog(jsonString: String): RonovaServerCatalog? {
        fun JSONObject.readEntries(key: String): List<CatalogEntry> {
            val arr = optJSONArray(key) ?: return emptyList()
            val list = ArrayList<CatalogEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val name = obj.optString("name", "")
                val path = obj.optString("path", "")
                if (name.isNotBlank()) {
                    list.add(CatalogEntry(name = name, path = path))
                }
            }
            return list
        }

        return runCatching {
            val obj = JSONObject(jsonString)
            RonovaServerCatalog(
                controllerPort = obj.optInt("controller_port", 0),
                portModel = obj.optInt("port_model", 0),
                llmEngines = obj.readEntries("llm_engines"),
                llmModels = obj.readEntries("llm_models"),
                imageEngines = obj.readEntries("image_engines"),
                imageModels = obj.readEntries("image_models"),
                loraModels = obj.readEntries("lora_models"),
                ttsEngines = obj.readEntries("tts_engines"),
                ttsModels = obj.readEntries("tts_models"),
                sttEngines = obj.readEntries("stt_engines"),
                sttModels = obj.readEntries("stt_models"),
                musicEngines = obj.readEntries("music_engines"),
                musicModels = obj.readEntries("music_models")
            )
        }.getOrNull()
    }

    companion object {
        private const val PREFS_NAME = "ronova_server_prefs"
        private const val KEY_SERVER_BASE_URL = "server_base_url"
        private const val KEY_IS_CONNECTED = "is_connected"
        private const val KEY_LAST_SYNCED_AT = "last_synced_at_ms"
        private const val KEY_CATALOG_JSON = "catalog_json"
        private const val KEY_SEL_FLASH = "sel_flash"
        private const val KEY_SEL_THINK = "sel_think"
        private const val KEY_SEL_ASTRA = "sel_astra"
        private const val KEY_SEL_IMAGE = "sel_image"
        private const val KEY_SEL_LORA = "sel_lora"
        private const val KEY_SEL_TTS = "sel_tts"
        private const val KEY_SEL_STT = "sel_stt"
        private const val KEY_SEL_MUSIC = "sel_music"

        @Volatile
        private var instance: RonovaServerStore? = null

        fun getInstance(context: Context): RonovaServerStore {
            return instance ?: synchronized(this) {
                instance ?: RonovaServerStore(
                    context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                ).also { instance = it }
            }
        }
    }
}
