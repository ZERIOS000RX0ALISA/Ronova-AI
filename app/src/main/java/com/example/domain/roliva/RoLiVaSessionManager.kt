package com.example.domain.roliva

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Base64
import com.example.domain.audio.AudioApiClient
import com.example.domain.ronova.RonovaServerClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

enum class RoLiVaState(
    val statusEnglish: String,
    val statusArabic: String
) {
    READY("Ready...", "جاهز للاستماع..."),
    LISTENING("Listening...", "أستمع إليك..."),
    THINKING("Thinking...", "يفكر..."),
    SPEAKING("Speaking...", "يتحدث الآن..."),
    EXITING("Closing...", "جاري الإغلاق...");

    val bilingualSubtitle: String
        get() = "$statusEnglish / $statusArabic"

    companion object {
        fun fromWire(raw: String?): RoLiVaState? {
            return when (raw?.trim()?.lowercase()) {
                "ready", "standby", "idle" -> READY
                "listening", "listen", "recording" -> LISTENING
                "thinking", "processing" -> THINKING
                "speaking", "speak", "playing", "tts" -> SPEAKING
                "exiting", "closed" -> EXITING
                else -> null
            }
        }
    }
}

enum class RoLiVaVadMode(
    val wireValue: String,
    val displayLabel: String
) {
    AUTO("auto", "VAD Auto"),
    PTT("ptt", "Push-to-Talk")
}

enum class RoLiVaConnectionState(val pillLabel: String) {
    CONNECTING("Connecting"),
    CONNECTED("Connected"),
    DISCONNECTED("Disconnected"),
    ERROR("Reconnecting")
}

data class RoLiVaSessionConfig(
    val baseUrl: String,
    val voiceId: String,
    val speakerDisplayName: String,
    val speakerTierLabel: String,
    val chatId: String?,
    val workspaceId: String?,
    val username: String = "",
    val pin: String = "",
    val initialVadMode: RoLiVaVadMode = RoLiVaVadMode.AUTO
)

data class RoLiVaUiState(
    val isActive: Boolean = false,
    val connectionState: RoLiVaConnectionState = RoLiVaConnectionState.CONNECTING,
    val isAutoReconnecting: Boolean = false,
    val sessionState: RoLiVaState = RoLiVaState.READY,
    val vadMode: RoLiVaVadMode = RoLiVaVadMode.AUTO,
    val isMuted: Boolean = false,
    val isPttPressed: Boolean = false,
    val micRms: Float = 0f,
    val ttsAmplitude: Float = 0f,
    val speakerDisplayName: String = "Sarzex",
    val speakerTierLabel: String = "Fast • Live",
    val audioOutputRoute: RoLiVaAudioOutputRoute = RoLiVaAudioOutputRoute.SPEAKER,
    val isBluetoothHeadsetConnected: Boolean = false,
    val captionsEnabled: Boolean = true,
    val userTranscript: String = "",
    val assistantTranscript: String = "",
    val errorMessage: String? = null
)

interface RoLiVaSocketTransport {
    fun connect(
        wsUrl: String,
        headers: Map<String, String>,
        onOpen: () -> Unit,
        onTextMessage: (String) -> Unit,
        onBinaryMessage: (ByteArray) -> Unit,
        onFailure: (String) -> Unit,
        onClosed: () -> Unit
    )
    fun sendText(text: String): Boolean
    fun sendBinary(bytes: ByteArray): Boolean
    fun closeImmediate()
}

class OkHttpRoLiVaSocketTransport(
    private val client: OkHttpClient = defaultWsClient
) : RoLiVaSocketTransport {

    @Volatile
    private var webSocket: WebSocket? = null

    override fun connect(
        wsUrl: String,
        headers: Map<String, String>,
        onOpen: () -> Unit,
        onTextMessage: (String) -> Unit,
        onBinaryMessage: (ByteArray) -> Unit,
        onFailure: (String) -> Unit,
        onClosed: () -> Unit
    ) {
        closeImmediate()
        val reqBuilder = Request.Builder().url(wsUrl)
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        webSocket = client.newWebSocket(
            reqBuilder.build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    onOpen()
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    onTextMessage(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    onBinaryMessage(bytes.toByteArray())
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val msg = if (response?.code == 401) {
                        RonovaServerClient.INVALID_CREDENTIALS_MESSAGE
                    } else {
                        t.localizedMessage ?: "Live voice connection failed."
                    }
                    onFailure(msg)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    onClosed()
                }
            }
        )
    }

    override fun sendText(text: String): Boolean {
        return webSocket?.send(text) == true
    }

    override fun sendBinary(bytes: ByteArray): Boolean {
        return webSocket?.send(bytes.toByteString(0, bytes.size)) == true
    }

    override fun closeImmediate() {
        val current = webSocket
        webSocket = null
        if (current != null) {
            runCatching { current.close(1000, "User ended RoLiVa session") }
            runCatching { current.cancel() }
        }
    }

    companion object {
        val defaultWsClient: OkHttpClient = RonovaServerClient.defaultClient.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }
}

interface RoLiVaAudioHardware {
    fun startMicCapture(onPcmChunk: (ByteArray, Float) -> Unit)
    fun stopMicCapture()
    fun enqueueTtsPcm(pcmBytes: ByteArray, sampleRateHz: Int = 24_000, onAmplitude: (Float) -> Unit)
    fun flushTtsPlayback()
    fun release()
}

class AndroidRoLiVaAudioHardware(
    private val context: Context? = null,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : RoLiVaAudioHardware {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    @Volatile
    private var audioRecord: AudioRecord? = null
    private var micJob: Job? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var gainControl: AutomaticGainControl? = null

    @Volatile
    private var audioTrack: AudioTrack? = null
    private var activeTrackSampleRate = 24_000
    private val playbackQueue = LinkedBlockingQueue<Pair<ByteArray, Int>>()
    private var playbackJob: Job? = null

    @Volatile
    private var isMicRunning = false

    @Volatile
    private var isPlaybackRunning = false

    @SuppressLint("MissingPermission")
    override fun startMicCapture(onPcmChunk: (ByteArray, Float) -> Unit) {
        stopMicCapture()

        val nativeRate = context?.applicationContext
            ?.getSystemService(Context.AUDIO_SERVICE)
            ?.let { it as? AudioManager }
            ?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
            ?.toIntOrNull()
        val candidateRates = buildList {
            add(MIC_SAMPLE_RATE_HZ)
            if (nativeRate != null && nativeRate in 8_000..48_000 && nativeRate != MIC_SAMPLE_RATE_HZ) {
                add(nativeRate)
            }
            add(48_000)
            add(44_100)
        }.distinct()

        var recorder: AudioRecord? = null
        var chosenInputRate = MIC_SAMPLE_RATE_HZ

        for (rate in candidateRates) {
            val minBuf = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) continue
            val frameMinBytes = (rate / 25) * 2 * 2
            val bufSize = (minBuf * 2).coerceAtLeast(frameMinBytes)
            val candidate = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    rate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            } catch (_: Exception) {
                null
            }
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                recorder = candidate
                chosenInputRate = rate
                break
            } else {
                runCatching { candidate?.release() }
            }
        }

        val activeRecorder = recorder ?: return

        val sessionId = activeRecorder.audioSessionId
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                gainControl = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }

        audioRecord = activeRecorder
        isMicRunning = true
        try {
            activeRecorder.startRecording()
        } catch (_: Exception) {
            stopMicCapture()
            return
        }

        micJob = scope.launch(Dispatchers.IO) {
            // 40ms frame at the actual hardware capture rate, resampled cleanly to 16kHz Int16 Mono PCM
            val frameSamples = (chosenInputRate / 25).coerceAtLeast(640)
            val shortBuf = ShortArray(frameSamples)
            while (isActive && isMicRunning) {
                val read = activeRecorder.read(shortBuf, 0, shortBuf.size)
                if (read > 0) {
                    val rms = AudioPcmResampler.computeRmsNormalized(shortBuf, read)
                    val resampled16kBytes = AudioPcmResampler.resampleMonoPcm16ToTarget(
                        input = shortBuf,
                        inputLength = read,
                        inputSampleRateHz = chosenInputRate,
                        targetSampleRateHz = MIC_SAMPLE_RATE_HZ
                    )
                    if (resampled16kBytes.isNotEmpty()) {
                        onPcmChunk(resampled16kBytes, rms)
                    }
                } else {
                    delay(10L)
                }
            }
        }
    }

    override fun stopMicCapture() {
        isMicRunning = false
        micJob?.cancel()
        micJob = null
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { gainControl?.release() }
        gainControl = null
        val rec = audioRecord
        audioRecord = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
    }

    override fun enqueueTtsPcm(pcmBytes: ByteArray, sampleRateHz: Int, onAmplitude: (Float) -> Unit) {
        val (cleanPcm, detectedRate) = stripOptionalWavHeader(pcmBytes, sampleRateHz)
        if (cleanPcm.isEmpty()) return
        playbackQueue.offer(cleanPcm to detectedRate)
        if (!isPlaybackRunning) {
            isPlaybackRunning = true
            playbackJob = scope.launch(Dispatchers.IO) {
                try {
                    while (isActive && isPlaybackRunning) {
                        val next = playbackQueue.poll(60L, TimeUnit.MILLISECONDS)
                        if (next == null) {
                            if (playbackQueue.isEmpty()) {
                                onAmplitude(0f)
                            }
                            continue
                        }
                        val (chunk, rate) = next
                        val track = ensureAudioTrack(rate) ?: continue
                        val amp = computePcm16Amplitude(chunk)
                        onAmplitude(amp)
                        track.write(chunk, 0, chunk.size)
                    }
                } finally {
                    onAmplitude(0f)
                }
            }
        }
    }

    private fun ensureAudioTrack(sampleRateHz: Int): AudioTrack? {
        val existing = audioTrack
        if (existing != null && activeTrackSampleRate == sampleRateHz && existing.state == AudioTrack.STATE_INITIALIZED) {
            if (existing.playState != AudioTrack.PLAYSTATE_PLAYING) {
                runCatching { existing.play() }
            }
            return existing
        }
        releaseTrackOnly()
        val minBuf = AudioTrack.getMinBufferSize(
            sampleRateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)

        val track = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRateHz)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    AudioManager.STREAM_VOICE_CALL,
                    sampleRateHz,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                    AudioTrack.MODE_STREAM
                )
            }
        } catch (_: Exception) {
            null
        } ?: return null

        if (track.state != AudioTrack.STATE_INITIALIZED) {
            runCatching { track.release() }
            return null
        }
        activeTrackSampleRate = sampleRateHz
        audioTrack = track
        runCatching { track.play() }
        return track
    }

    override fun flushTtsPlayback() {
        isPlaybackRunning = false
        playbackJob?.cancel()
        playbackJob = null
        playbackQueue.clear()
        releaseTrackOnly()
    }

    private fun releaseTrackOnly() {
        val track = audioTrack
        audioTrack = null
        if (track != null) {
            runCatching { track.pause() }
            runCatching { track.flush() }
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }

    override fun release() {
        stopMicCapture()
        flushTtsPlayback()
    }

    companion object {
        const val MIC_SAMPLE_RATE_HZ = 16_000

        fun stripOptionalWavHeader(bytes: ByteArray, fallbackRate: Int): Pair<ByteArray, Int> {
            if (bytes.size >= 44 &&
                bytes[0] == 'R'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() &&
                bytes[3] == 'F'.code.toByte()
            ) {
                val sr = (bytes[24].toInt() and 0xFF) or
                    ((bytes[25].toInt() and 0xFF) shl 8) or
                    ((bytes[26].toInt() and 0xFF) shl 16) or
                    ((bytes[27].toInt() and 0xFF) shl 24)
                val safeRate = if (sr in 8_000..48_000) sr else fallbackRate
                return bytes.copyOfRange(44, bytes.size) to safeRate
            }
            return bytes to fallbackRate
        }

        fun computePcm16Amplitude(pcm: ByteArray): Float {
            if (pcm.size < 2) return 0f
            val samples = pcm.size / 2
            var sumSq = 0.0
            for (i in 0 until samples) {
                val lo = pcm[i * 2].toInt() and 0xFF
                val hi = pcm[i * 2 + 1].toInt()
                val s = (hi shl 8) or lo
                sumSq += s.toDouble() * s.toDouble()
            }
            val rms = sqrt(sumSq / samples).toFloat() / 32768f
            return (rms * 4.2f).coerceIn(0f, 1f)
        }
    }
}

class RoLiVaSessionManager(
    private val transport: RoLiVaSocketTransport = OkHttpRoLiVaSocketTransport(),
    private val hardware: RoLiVaAudioHardware = AndroidRoLiVaAudioHardware(),
    private val routingController: RoLiVaAudioRoutingController? = null,
    private val enableMicCapture: Boolean = true,
    private val reconnectBackoffDelaysMs: LongArray = DEFAULT_WS_RECONNECT_BACKOFF_MS,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _uiState = MutableStateFlow(RoLiVaUiState())
    val uiState: StateFlow<RoLiVaUiState> = _uiState.asStateFlow()

    private var activeConfig: RoLiVaSessionConfig? = null
    private var wsReconnectJob: Job? = null

    fun startSession(config: RoLiVaSessionConfig) {
        wsReconnectJob?.cancel()
        wsReconnectJob = null
        activeConfig = config
        val wsUrl = AudioApiClient.buildRoLiVaWebSocketUrl(config.baseUrl)
        val btConnected = routingController?.isBluetoothHeadsetConnected() == true
        val initialRoute = RoLiVaAudioOutputRoute.SPEAKER

        _uiState.value = RoLiVaUiState(
            isActive = true,
            connectionState = if (wsUrl.isBlank()) RoLiVaConnectionState.ERROR else RoLiVaConnectionState.CONNECTING,
            isAutoReconnecting = false,
            sessionState = RoLiVaState.READY,
            vadMode = config.initialVadMode,
            isMuted = false,
            isPttPressed = false,
            speakerDisplayName = config.speakerDisplayName.ifBlank { "Sarzex" },
            speakerTierLabel = config.speakerTierLabel.ifBlank { "Fast • Live" },
            audioOutputRoute = initialRoute,
            isBluetoothHeadsetConnected = btConnected,
            captionsEnabled = true,
            errorMessage = if (wsUrl.isBlank()) "Connect to Ronova Server first." else null
        )

        if (wsUrl.isBlank()) return
        routingController?.applyRoute(initialRoute)
        connectSocket(config = config, wsUrl = wsUrl)
    }

    private fun connectSocket(config: RoLiVaSessionConfig, wsUrl: String) {
        val headers = buildMap {
            val cleanUser = RonovaServerClient.sanitizeUsername(config.username)
            val cleanPin = RonovaServerClient.sanitizePin(config.pin)
            if (cleanUser.isNotEmpty()) put(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
            if (cleanPin.isNotEmpty()) put(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
        }

        transport.connect(
            wsUrl = wsUrl,
            headers = headers,
            onOpen = {
                wsReconnectJob?.cancel()
                wsReconnectJob = null
                _uiState.update {
                    if (!it.isActive || it.sessionState == RoLiVaState.EXITING) it
                    else it.copy(
                        connectionState = RoLiVaConnectionState.CONNECTED,
                        isAutoReconnecting = false,
                        sessionState = if (it.sessionState == RoLiVaState.SPEAKING) RoLiVaState.SPEAKING else RoLiVaState.READY,
                        errorMessage = null
                    )
                }
                sendConfigFrame(config, _uiState.value.vadMode)
                if (enableMicCapture) {
                    startHardwareMicLoop()
                }
            },
            onTextMessage = { raw ->
                handleIncomingJson(raw)
            },
            onBinaryMessage = { bytes ->
                handleIncomingBinaryAudio(bytes)
            },
            onFailure = { err ->
                val current = _uiState.value
                if (!current.isActive || current.sessionState == RoLiVaState.EXITING) return@connect
                _uiState.update {
                    it.copy(
                        connectionState = RoLiVaConnectionState.ERROR,
                        errorMessage = err
                    )
                }
                if (!err.contains("401", ignoreCase = true) &&
                    !err.contains("Unauthorized", ignoreCase = true) &&
                    err != RonovaServerClient.INVALID_CREDENTIALS_MESSAGE
                ) {
                    scheduleSilentWsReconnect()
                }
            },
            onClosed = {
                val current = _uiState.value
                if (!current.isActive || current.sessionState == RoLiVaState.EXITING) return@connect
                _uiState.update {
                    it.copy(connectionState = RoLiVaConnectionState.DISCONNECTED)
                }
                scheduleSilentWsReconnect()
            }
        )
    }

    private fun scheduleSilentWsReconnect() {
        val cfg = activeConfig ?: return
        val wsUrl = AudioApiClient.buildRoLiVaWebSocketUrl(cfg.baseUrl)
        if (wsUrl.isBlank()) return
        if (wsReconnectJob?.isActive == true) return

        wsReconnectJob = scope.launch {
            _uiState.update {
                if (!it.isActive || it.sessionState == RoLiVaState.EXITING) it
                else it.copy(
                    isAutoReconnecting = true,
                    connectionState = RoLiVaConnectionState.ERROR
                )
            }
            for (waitMs in reconnectBackoffDelaysMs) {
                if (!isActive) break
                val stateNow = _uiState.value
                if (!stateNow.isActive || stateNow.sessionState == RoLiVaState.EXITING) break
                if (stateNow.connectionState == RoLiVaConnectionState.CONNECTED) break
                if (waitMs > 0L) delay(waitMs)
                val refreshed = _uiState.value
                if (!refreshed.isActive ||
                    refreshed.sessionState == RoLiVaState.EXITING ||
                    refreshed.connectionState == RoLiVaConnectionState.CONNECTED
                ) {
                    break
                }
                _uiState.update {
                    it.copy(connectionState = RoLiVaConnectionState.CONNECTING)
                }
                connectSocket(config = cfg, wsUrl = wsUrl)
                // Give transport attempt time before checking next exponential step
                delay(750L)
                if (_uiState.value.connectionState == RoLiVaConnectionState.CONNECTED) {
                    break
                }
            }
            if (_uiState.value.connectionState != RoLiVaConnectionState.CONNECTED) {
                _uiState.update { it.copy(isAutoReconnecting = false) }
            }
        }
    }

    private fun startHardwareMicLoop() {
        hardware.startMicCapture { pcmBytes, rms ->
            val current = _uiState.value
            if (!current.isActive || current.sessionState == RoLiVaState.EXITING) return@startMicCapture
            if (current.isMuted) {
                if (current.micRms != 0f) _uiState.update { it.copy(micRms = 0f) }
                return@startMicCapture
            }
            if (current.vadMode == RoLiVaVadMode.PTT && !current.isPttPressed) {
                if (current.micRms != 0f) _uiState.update { it.copy(micRms = 0f) }
                return@startMicCapture
            }
            // Pause mic PCM forwarding while TTS is speaking (unless user actively holds PTT)
            // so speaker audio cannot feed back into STT.
            if (current.sessionState == RoLiVaState.SPEAKING &&
                !(current.vadMode == RoLiVaVadMode.PTT && current.isPttPressed)
            ) {
                if (current.micRms != 0f) _uiState.update { it.copy(micRms = 0f) }
                return@startMicCapture
            }

            _uiState.update { state ->
                val nextSessionState = if (state.sessionState == RoLiVaState.READY && rms > SPEECH_START_RMS_THRESHOLD) {
                    RoLiVaState.LISTENING
                } else {
                    state.sessionState
                }
                state.copy(
                    micRms = rms,
                    sessionState = nextSessionState
                )
            }

            if (current.connectionState == RoLiVaConnectionState.CONNECTED) {
                transport.sendBinary(pcmBytes)
            }
        }
    }

    fun onMicPermissionGranted() {
        val current = _uiState.value
        if (enableMicCapture && current.isActive && current.connectionState == RoLiVaConnectionState.CONNECTED) {
            startHardwareMicLoop()
        }
    }

    private fun sendConfigFrame(config: RoLiVaSessionConfig, vadMode: RoLiVaVadMode) {
        val payload = JSONObject().apply {
            put("type", "config")
            put("voice_id", config.voiceId.ifBlank { "auto" })
            config.chatId?.takeIf { it.isNotBlank() }?.let { put("chat_id", it) }
            config.workspaceId?.takeIf { it.isNotBlank() }?.let { put("workspace_id", it) }
            put("vad_mode", vadMode.wireValue)
            put("sample_rate", AndroidRoLiVaAudioHardware.MIC_SAMPLE_RATE_HZ)
        }
        transport.sendText(payload.toString())
    }

    internal fun handleIncomingJson(rawText: String) {
        val obj = runCatching { JSONObject(rawText) }.getOrNull() ?: return
        val type = obj.optString("type", "").trim().lowercase()
        when (type) {
            "state", "status" -> {
                val wireState = obj.optString("state", "").ifBlank { obj.optString("status", "") }
                val parsed = RoLiVaState.fromWire(wireState) ?: return
                _uiState.update { current ->
                    if (current.sessionState == RoLiVaState.EXITING) current
                    else current.copy(
                        sessionState = parsed,
                        ttsAmplitude = if (parsed == RoLiVaState.SPEAKING) current.ttsAmplitude else 0f
                    )
                }
            }
            "transcript" -> {
                val role = obj.optString("role", "").trim().lowercase()
                val text = obj.optString("text", "").trim()
                if (text.isNotEmpty()) {
                    _uiState.update { current ->
                        if (role == "assistant" || role == "model") {
                            current.copy(assistantTranscript = text)
                        } else {
                            current.copy(userTranscript = text)
                        }
                    }
                }
            }
            "audio_chunk", "audio" -> {
                val b64 = obj.optString("data", "")
                    .ifBlank { obj.optString("audio", "") }
                    .ifBlank { obj.optString("chunk", "") }
                    .trim()
                if (b64.isNotEmpty()) {
                    val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull()
                    if (bytes != null && bytes.isNotEmpty()) {
                        val sr = obj.optInt("sample_rate", 24_000)
                        handleIncomingBinaryAudio(bytes, sr)
                    }
                }
            }
            "error" -> {
                val msg = obj.optString("message", "").ifBlank { obj.optString("error", "Live voice error") }
                _uiState.update { it.copy(errorMessage = msg) }
            }
        }
    }

    internal fun handleIncomingBinaryAudio(bytes: ByteArray, sampleRateHz: Int = 24_000) {
        val current = _uiState.value
        if (!current.isActive || current.sessionState == RoLiVaState.EXITING) return
        _uiState.update {
            it.copy(
                sessionState = RoLiVaState.SPEAKING,
                micRms = 0f
            )
        }
        hardware.enqueueTtsPcm(bytes, sampleRateHz) { amp ->
            _uiState.update { state ->
                if (state.sessionState == RoLiVaState.SPEAKING) {
                    state.copy(ttsAmplitude = amp)
                } else if (state.ttsAmplitude != 0f) {
                    state.copy(ttsAmplitude = 0f)
                } else {
                    state
                }
            }
        }
    }

    fun toggleMute() {
        _uiState.update { current ->
            val nextMuted = !current.isMuted
            current.copy(
                isMuted = nextMuted,
                micRms = if (nextMuted) 0f else current.micRms
            )
        }
    }

    fun toggleVadMode() {
        val nextMode = if (_uiState.value.vadMode == RoLiVaVadMode.AUTO) {
            RoLiVaVadMode.PTT
        } else {
            RoLiVaVadMode.AUTO
        }
        _uiState.update {
            it.copy(
                vadMode = nextMode,
                isPttPressed = false
            )
        }
        activeConfig?.let { cfg ->
            sendConfigFrame(cfg, nextMode)
        }
    }

    fun setAudioOutputRoute(route: RoLiVaAudioOutputRoute) {
        val btConnected = routingController?.isBluetoothHeadsetConnected() ?: _uiState.value.isBluetoothHeadsetConnected
        routingController?.applyRoute(route)
        _uiState.update {
            it.copy(
                audioOutputRoute = route,
                isBluetoothHeadsetConnected = btConnected
            )
        }
    }

    fun toggleAudioOutputRoute() {
        val next = if (_uiState.value.audioOutputRoute == RoLiVaAudioOutputRoute.SPEAKER) {
            RoLiVaAudioOutputRoute.EARPIECE
        } else {
            RoLiVaAudioOutputRoute.SPEAKER
        }
        setAudioOutputRoute(next)
    }

    fun toggleCaptions() {
        _uiState.update { it.copy(captionsEnabled = !it.captionsEnabled) }
    }

    fun startPttPress() {
        val current = _uiState.value
        if (current.vadMode != RoLiVaVadMode.PTT || current.sessionState == RoLiVaState.EXITING) return
        if (current.sessionState == RoLiVaState.SPEAKING) {
            triggerBargeIn()
        }
        _uiState.update {
            it.copy(
                isPttPressed = true,
                sessionState = RoLiVaState.LISTENING
            )
        }
    }

    fun endPttPress() {
        val current = _uiState.value
        if (!current.isPttPressed) return
        _uiState.update {
            it.copy(
                isPttPressed = false,
                micRms = 0f,
                sessionState = RoLiVaState.THINKING
            )
        }
        transport.sendText(JSONObject().apply { put("type", "ptt_end") }.toString())
    }

    fun triggerBargeIn() {
        val current = _uiState.value
        if (!current.isActive || current.sessionState == RoLiVaState.EXITING) return
        hardware.flushTtsPlayback()
        _uiState.update {
            it.copy(
                sessionState = RoLiVaState.LISTENING,
                ttsAmplitude = 0f
            )
        }
        transport.sendText(JSONObject().apply { put("type", "cancel") }.toString())
    }

    fun beginExit() {
        if (_uiState.value.sessionState == RoLiVaState.EXITING) return
        wsReconnectJob?.cancel()
        wsReconnectJob = null
        hardware.stopMicCapture()
        hardware.flushTtsPlayback()
        transport.closeImmediate()
        routingController?.release()
        _uiState.update {
            it.copy(
                sessionState = RoLiVaState.EXITING,
                connectionState = RoLiVaConnectionState.DISCONNECTED,
                isAutoReconnecting = false,
                isPttPressed = false,
                micRms = 0f,
                ttsAmplitude = 0f
            )
        }
    }

    fun finishExit() {
        wsReconnectJob?.cancel()
        wsReconnectJob = null
        hardware.release()
        transport.closeImmediate()
        routingController?.release()
        _uiState.value = RoLiVaUiState(isActive = false)
    }

    fun simulateStateForDebug(state: RoLiVaState) {
        _uiState.update { it.copy(sessionState = state) }
    }

    companion object {
        const val SPEECH_START_RMS_THRESHOLD = 0.08f
        val DEFAULT_WS_RECONNECT_BACKOFF_MS = longArrayOf(1_000L, 2_000L, 4_000L, 8_000L, 15_000L)
    }
}
