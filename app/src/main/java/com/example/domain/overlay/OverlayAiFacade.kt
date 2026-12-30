package com.example.domain.overlay

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.example.data.model.Attachment
import com.example.data.model.EndpointProfile
import com.example.data.model.ProfileCapabilities
import com.example.data.model.ProfileCategory
import com.example.data.model.ProviderType
import com.example.data.model.ReasoningMode
import com.example.data.model.UnifiedChatRequest
import com.example.data.model.UnifiedMessage
import com.example.domain.adapter.ModelAdapterFactory
import com.example.domain.audio.AndroidTtsAudioPlaybackController
import com.example.domain.audio.AudioApiClient
import com.example.domain.ronova.RonovaServerClient
import com.example.domain.ronova.RonovaServerState
import com.example.domain.ronova.RonovaServerStore
import com.example.domain.ronova.RonovaUserSelection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

/**
 * Coordinates Quick Chat streaming, translation, clipboard summarization/explanation,
 * SilverPlace memory saving, STT, TTS (server + local fallback), and server health probes
 * for the Phase 3 Floating Overlay.
 */
class OverlayAiFacade(
    context: Context,
    private val serverStore: RonovaServerStore = RonovaServerStore.getInstance(context),
    private val overlayStore: FloatingOverlayPreferencesStore = FloatingOverlayPreferencesStore.getInstance(context),
    private val ronovaServerClient: RonovaServerClient = RonovaServerClient(),
    private val audioApiClient: AudioApiClient = AudioApiClient()
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val playbackController = AndroidTtsAudioPlaybackController(appContext)

    private var ttsStateWatchJob: Job? = null
    private var localTts: TextToSpeech? = null
    private var localTtsReady = false

    fun resolveQuickChatEndpointAndModel(): Pair<EndpointProfile, String>? {
        val server = serverStore.state.value
        if (!server.isConnected || server.serverBaseUrl.isBlank()) return null

        val overlaySettings = overlayStore.settings.value
        val configuredModel = overlaySettings.quickChatModel.trim()
        val selectedModel = if (configuredModel.isNotEmpty() &&
            !configuredModel.equals(RonovaUserSelection.AUTO, ignoreCase = true)
        ) {
            configuredModel
        } else {
            RonovaServerClient.resolveModelForCategory(
                category = ProfileCategory.FLASH,
                selection = server.selection,
                catalog = server.catalog
            )
        }

        val profile = EndpointProfile(
            id = RonovaServerState.DEFAULT_RONOVA_ENDPOINT_ID,
            name = "Ronova Server",
            category = ProfileCategory.FLASH,
            providerType = ProviderType.OPENAI_COMPATIBLE,
            baseUrl = RonovaServerClient.buildOpenAiBaseUrl(server.serverBaseUrl),
            selectedModel = selectedModel,
            capabilities = ProfileCapabilities(
                chat = true,
                vision = true,
                tools = true,
                streaming = true,
                thinking = true
            )
        )
        return profile to selectedModel
    }

    suspend fun askQuickChat(
        prompt: String,
        imageBase64: String? = null,
        systemPromptOverride: String? = null,
        reasoningOverride: ReasoningMode? = null,
        history: List<UnifiedMessage> = emptyList(),
        onDelta: (String) -> Unit = {}
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanPrompt = prompt.trim()
        if (cleanPrompt.isEmpty() && imageBase64.isNullOrBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Enter a prompt first."))
        }

        val resolved = resolveQuickChatEndpointAndModel()
            ?: return@withContext Result.failure(IllegalStateException("Ronova Server is not connected."))

        val (profile, model) = resolved
        val server = serverStore.state.value
        val overlaySettings = overlayStore.settings.value
        val reasoningMode = reasoningOverride ?: overlaySettings.quickChatThinkingLevel.reasoningMode

        val attachments = if (!imageBase64.isNullOrBlank()) {
            listOf(
                Attachment(
                    name = "screen_capture.jpg",
                    mimeType = "image/jpeg",
                    base64Data = imageBase64,
                    isImage = true
                )
            )
        } else {
            emptyList()
        }

        val systemText = systemPromptOverride?.takeIf { it.isNotBlank() }
            ?: "You are Ronova, a crisp and helpful floating mobile assistant. Keep answers concise and easy to read on a small screen card."

        val messages = buildList {
            add(UnifiedMessage(role = "system", content = systemText))
            addAll(history)
            add(
                UnifiedMessage(
                    role = "user",
                    content = cleanPrompt.ifBlank { "Describe and help with this screen capture." },
                    attachments = attachments
                )
            )
        }

        val activeWsId = server.activeWorkspaceId.takeIf { it.isNotBlank() }
        val activeWsMeta = activeWsId?.let { server.metadataForWorkspace(it) }

        val request = UnifiedChatRequest(
            messages = messages,
            model = model,
            temperature = server.generationTemperature.toDouble(),
            thinkingEnabled = reasoningMode.enableThinking,
            thinkingBudget = reasoningMode.budgetTokens,
            attachments = attachments,
            isRonovaServer = true,
            reasoningMode = reasoningMode,
            ronovaChatId = "floating_quick_chat",
            ronovaChatTitle = "Floating Quick Chat",
            ronovaWorkspace = activeWsMeta?.name,
            ronovaWorkspaceId = activeWsId,
            ronovaMiyoEnabled = server.miyoEnabled,
            ronovaExcludeMemory = true,
            ronovaScope = "chat"
        )

        val adapter = ModelAdapterFactory.create(profile, serverStore)
        val fullBuilder = StringBuilder()
        return@withContext try {
            adapter.streamMessage(request).collect { chunk ->
                if (chunk.safetyEvent?.isBlock == true) {
                    throw IllegalStateException(chunk.safetyEvent.message.ifBlank { "Blocked by safety filter" })
                }
                if (chunk.text.isNotEmpty()) {
                    fullBuilder.append(chunk.text)
                    val snapshot = fullBuilder.toString()
                    withContext(Dispatchers.Main) {
                        onDelta(snapshot)
                    }
                }
            }
            val finalText = fullBuilder.toString().trim()
            if (finalText.isEmpty()) {
                Result.failure(IllegalStateException("Empty response received from Ronova Server."))
            } else {
                Result.success(finalText)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    suspend fun translateText(
        sourceText: String,
        targetArabic: Boolean,
        onDelta: (String) -> Unit = {}
    ): Result<String> {
        val clean = sourceText.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("No text detected to translate."))
        }
        val targetLang = if (targetArabic) "Arabic" else "English"
        val prompt = "Translate the following screen text clearly and naturally into $targetLang. Return only the clean translation:\n\n$clean"
        return askQuickChat(
            prompt = prompt,
            systemPromptOverride = "You are a fast, accurate screen translator. Output only the requested translation.",
            reasoningOverride = ReasoningMode.OFF,
            onDelta = onDelta
        )
    }

    suspend fun processClipboardAction(
        text: String,
        actionMode: String,
        onDelta: (String) -> Unit = {}
    ): Result<String> {
        val clean = text.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Clipboard / note text is empty."))
        }
        val instruction = when (actionMode.lowercase()) {
            "summarize" -> "Summarize the key points clearly in 3-5 concise bullets:"
            "explain" -> "Explain what this text means clearly and simply:"
            else -> "Help with the following note:"
        }
        return askQuickChat(
            prompt = "$instruction\n\n$clean",
            reasoningOverride = ReasoningMode.LOW,
            onDelta = onDelta
        )
    }

    suspend fun saveToSilverPlaceMemory(noteText: String): Result<Unit> {
        val clean = noteText.trim()
        if (clean.isEmpty()) {
            return Result.failure(IllegalArgumentException("Enter or paste a note before saving."))
        }
        val server = serverStore.state.value
        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
            return Result.failure(IllegalStateException("Connect to Ronova Server to save to SilverPlace Memory."))
        }
        val activeWsId = server.activeWorkspaceId
        val wsName = activeWsId.takeIf { it.isNotBlank() }?.let { server.metadataForWorkspace(it)?.name }.orEmpty()
        return ronovaServerClient.postChatMeta(
            baseUrl = server.serverBaseUrl,
            chatId = "silverplace_clip_${UUID.randomUUID().toString().take(8)}",
            title = clean.lineSequence().firstOrNull()?.take(42).orEmpty().ifBlank { "Floating Note" },
            workspace = wsName,
            excludeFromMemory = false,
            pinnedNote = clean,
            username = server.username,
            pin = server.pin
        )
    }

    suspend fun transcribeAudioWav(wavBytes: ByteArray): Result<String> {
        val server = serverStore.state.value
        if (!server.isConnected || server.serverBaseUrl.isBlank()) {
            return Result.failure(IllegalStateException("Connect to Ronova Server for speech-to-text."))
        }
        return audioApiClient.transcribeStt(
            baseUrl = server.serverBaseUrl,
            audioBytes = wavBytes,
            sttModel = server.activeSttModel.takeIf { it.isNotBlank() },
            username = server.username,
            pin = server.pin
        )
    }

    suspend fun speakText(
        text: String,
        key: String = "floating_tts",
        onSpeakingChanged: (Boolean) -> Unit
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onSpeakingChanged(false)
            return
        }
        stopSpeaking()
        val server = serverStore.state.value
        if (server.isConnected && server.serverBaseUrl.isNotBlank()) {
            val activeVoice = server.resolveActiveVoiceItem()?.id
                ?: server.activeVoiceId.ifBlank { server.selection.tts }.ifBlank { "auto" }
            val ttsResult = audioApiClient.synthesizeTts(
                baseUrl = server.serverBaseUrl,
                text = clean.take(1500),
                voiceId = activeVoice,
                speed = server.ttsSpeed,
                username = server.username,
                pin = server.pin
            )
            val audioBytes = ttsResult.getOrNull()
            if (audioBytes != null && audioBytes.isNotEmpty()) {
                withContext(Dispatchers.Main) {
                    ttsStateWatchJob?.cancel()
                    ttsStateWatchJob = scope.launch {
                        playbackController.state.collect { st ->
                            onSpeakingChanged(st.isPlaying || st.isLoading)
                        }
                    }
                    onSpeakingChanged(true)
                    playbackController.playAudioBytes(key, audioBytes)
                }
                return
            }
        }

        // Local Android TextToSpeech fallback when server TTS is unavailable
        speakWithLocalTts(clean, key, onSpeakingChanged)
    }

    private suspend fun speakWithLocalTts(
        text: String,
        utteranceId: String,
        onSpeakingChanged: (Boolean) -> Unit
    ) = withContext(Dispatchers.Main) {
        val existing = localTts
        if (existing != null && localTtsReady) {
            dispatchLocalTts(existing, text, utteranceId, onSpeakingChanged)
            return@withContext
        }
        onSpeakingChanged(true)
        var created: TextToSpeech? = null
        created = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                localTtsReady = true
                created?.let { engine ->
                    engine.language = Locale.getDefault()
                    dispatchLocalTts(engine, text, utteranceId, onSpeakingChanged)
                }
            } else {
                onSpeakingChanged(false)
            }
        }
        localTts = created
    }

    private fun dispatchLocalTts(
        engine: TextToSpeech,
        text: String,
        utteranceId: String,
        onSpeakingChanged: (Boolean) -> Unit
    ) {
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                scope.launch { onSpeakingChanged(true) }
            }

            override fun onDone(id: String?) {
                scope.launch { onSpeakingChanged(false) }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                scope.launch { onSpeakingChanged(false) }
            }
        })
        onSpeakingChanged(true)
        engine.speak(text.take(1500), TextToSpeech.QUEUE_FLUSH, Bundle(), utteranceId)
    }

    fun stopSpeaking() {
        ttsStateWatchJob?.cancel()
        ttsStateWatchJob = null
        playbackController.stop()
        runCatching { localTts?.stop() }
    }

    suspend fun probeServerOnline(): Boolean {
        val server = serverStore.state.value
        if (!server.isConnected || server.serverBaseUrl.isBlank()) return false
        return ronovaServerClient.fetchSettingTxt(
            baseUrl = server.serverBaseUrl,
            username = server.username,
            pin = server.pin
        ).isSuccess
    }

    fun release() {
        stopSpeaking()
        playbackController.release()
        runCatching { localTts?.shutdown() }
        localTts = null
        localTtsReady = false
    }
}
