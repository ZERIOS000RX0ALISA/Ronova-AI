package com.example.domain.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.SystemClock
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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class AudioPlaybackState(
    val activeKey: String? = null,
    val isLoading: Boolean = false,
    val isPlaying: Boolean = false,
    val errorMessage: String? = null
)

data class VoiceCaptureState(
    val isRecording: Boolean = false,
    val elapsedSeconds: Float = 0f,
    val amplitude: Float = 0f,
    val recordedWavBytes: ByteArray? = null,
    val errorMessage: String? = null
)

interface TtsAudioPlaybackController {
    val state: StateFlow<AudioPlaybackState>

    fun setLoading(key: String)
    fun playAudioBytes(key: String, bytes: ByteArray, fileExtension: String = "wav")
    fun playStreamUrl(key: String, url: String, username: String = "", pin: String = "")
    fun setError(key: String, message: String)
    fun stop()
    fun release()
}

interface VoiceRecorderController {
    val state: StateFlow<VoiceCaptureState>

    fun startRecording(maxDurationSeconds: Float = 60f)
    suspend fun stopRecording(): ByteArray?
    fun cancelRecording()
    fun clearRecordedAudio()
    fun release()
}

class AndroidTtsAudioPlaybackController(
    private val context: Context
) : TtsAudioPlaybackController {

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow(AudioPlaybackState())
    override val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var tempAudioFile: File? = null

    override fun setLoading(key: String) {
        releaseMediaPlayerOnly()
        _state.value = AudioPlaybackState(
            activeKey = key,
            isLoading = true,
            isPlaying = false,
            errorMessage = null
        )
    }

    override fun playAudioBytes(key: String, bytes: ByteArray, fileExtension: String) {
        releaseMediaPlayerOnly()
        if (bytes.isEmpty()) {
            _state.value = AudioPlaybackState(
                activeKey = key,
                isLoading = false,
                isPlaying = false,
                errorMessage = "Empty audio buffer."
            )
            return
        }
        val ext = detectAudioExtension(bytes, fileExtension)
        val tmp = runCatching {
            File.createTempFile("ronova_tts_", ".$ext", appContext.cacheDir).apply {
                writeBytes(bytes)
            }
        }.getOrNull()
        if (tmp == null) {
            _state.value = AudioPlaybackState(
                activeKey = key,
                errorMessage = "Unable to buffer audio clip."
            )
            return
        }
        tempAudioFile = tmp
        prepareMediaPlayer(key) { mp ->
            mp.setDataSource(tmp.absolutePath)
        }
    }

    override fun playStreamUrl(key: String, url: String, username: String, pin: String) {
        releaseMediaPlayerOnly()
        if (url.isBlank()) {
            _state.value = AudioPlaybackState(
                activeKey = key,
                errorMessage = "Preview URL unavailable."
            )
            return
        }
        _state.value = AudioPlaybackState(
            activeKey = key,
            isLoading = true,
            isPlaying = false,
            errorMessage = null
        )
        val headers = buildMap {
            val cleanUser = RonovaServerClient.sanitizeUsername(username)
            val cleanPin = RonovaServerClient.sanitizePin(pin)
            if (cleanUser.isNotEmpty()) put(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
            if (cleanPin.isNotEmpty()) put(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
        }
        prepareMediaPlayer(key) { mp ->
            mp.setDataSource(appContext, Uri.parse(url), headers)
        }
    }

    private fun prepareMediaPlayer(key: String, configureSource: (MediaPlayer) -> Unit) {
        val player = MediaPlayer()
        mediaPlayer = player
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            configureSource(player)
            player.setOnPreparedListener { mp ->
                if (mediaPlayer !== mp) return@setOnPreparedListener
                runCatching { mp.start() }
                _state.value = AudioPlaybackState(
                    activeKey = key,
                    isLoading = false,
                    isPlaying = true,
                    errorMessage = null
                )
            }
            player.setOnCompletionListener { mp ->
                if (mediaPlayer !== mp) return@setOnCompletionListener
                releaseMediaPlayerOnly()
                _state.value = AudioPlaybackState()
            }
            player.setOnErrorListener { mp, what, extra ->
                if (mediaPlayer !== mp) return@setOnErrorListener true
                releaseMediaPlayerOnly()
                _state.value = AudioPlaybackState(
                    activeKey = key,
                    isLoading = false,
                    isPlaying = false,
                    errorMessage = "Playback failed ($what/$extra)"
                )
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            releaseMediaPlayerOnly()
            _state.value = AudioPlaybackState(
                activeKey = key,
                isLoading = false,
                isPlaying = false,
                errorMessage = e.localizedMessage ?: "Unable to play audio."
            )
        }
    }

    override fun setError(key: String, message: String) {
        releaseMediaPlayerOnly()
        _state.value = AudioPlaybackState(
            activeKey = key,
            isLoading = false,
            isPlaying = false,
            errorMessage = message
        )
    }

    override fun stop() {
        releaseMediaPlayerOnly()
        _state.value = AudioPlaybackState()
    }

    override fun release() {
        stop()
    }

    private fun releaseMediaPlayerOnly() {
        val old = mediaPlayer
        mediaPlayer = null
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.reset() }
            runCatching { old.release() }
        }
        tempAudioFile?.let { file ->
            runCatching { file.delete() }
        }
        tempAudioFile = null
    }

    private fun detectAudioExtension(bytes: ByteArray, fallback: String): String {
        if (bytes.size >= 4) {
            val header = String(bytes, 0, 4, Charsets.US_ASCII)
            if (header == "RIFF") return "wav"
            if (header == "OggS") return "ogg"
            if (header == "fLaC") return "flac"
            if (header.startsWith("ID3") || ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0)) {
                return "mp3"
            }
        }
        return fallback.ifBlank { "wav" }
    }
}

class AndroidVoiceRecorderController(
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : VoiceRecorderController {

    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _state = MutableStateFlow(VoiceCaptureState())
    override val state: StateFlow<VoiceCaptureState> = _state.asStateFlow()

    @Volatile
    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var pcmBuffer: ByteArrayOutputStream? = null
    private var startedAtMs: Long = 0L

    @SuppressLint("MissingPermission")
    override fun startRecording(maxDurationSeconds: Float) {
        cancelRecording()

        val sampleRate = SAMPLE_RATE_HZ
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuf = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
            .coerceAtLeast(sampleRate / 5 * 2)

        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                channelConfig,
                encoding,
                minBuf * 2
            )
        } catch (e: Exception) {
            _state.value = VoiceCaptureState(errorMessage = e.localizedMessage ?: "Microphone unavailable.")
            return
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            _state.value = VoiceCaptureState(errorMessage = "Unable to initialize microphone recorder.")
            return
        }

        val stream = ByteArrayOutputStream()
        pcmBuffer = stream
        audioRecord = recorder
        startedAtMs = SystemClock.elapsedRealtime()
        _state.value = VoiceCaptureState(
            isRecording = true,
            elapsedSeconds = 0f,
            amplitude = 0f,
            recordedWavBytes = null,
            errorMessage = null
        )

        try {
            recorder.startRecording()
        } catch (e: Exception) {
            runCatching { recorder.release() }
            audioRecord = null
            pcmBuffer = null
            _state.value = VoiceCaptureState(errorMessage = e.localizedMessage ?: "Microphone permission denied.")
            return
        }

        captureJob = scope.launch(Dispatchers.IO) {
            val shortChunk = ShortArray(1024)
            val byteChunk = ByteArray(shortChunk.size * 2)
            while (isActive && _state.value.isRecording) {
                val read = recorder.read(shortChunk, 0, shortChunk.size)
                if (read > 0) {
                    var sumSq = 0.0
                    for (i in 0 until read) {
                        val s = shortChunk[i].toInt()
                        sumSq += s.toDouble() * s.toDouble()
                        byteChunk[i * 2] = (s and 0xFF).toByte()
                        byteChunk[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
                    }
                    synchronized(stream) {
                        stream.write(byteChunk, 0, read * 2)
                    }
                    val rms = sqrt(sumSq / read).toFloat() / 32768f
                    val normalizedAmp = (rms * 4.2f).coerceIn(0f, 1f)
                    val elapsedSec = ((SystemClock.elapsedRealtime() - startedAtMs) / 1000f)
                        .coerceAtMost(maxDurationSeconds)
                    _state.value = _state.value.copy(
                        elapsedSeconds = elapsedSec,
                        amplitude = normalizedAmp
                    )
                    if (elapsedSec >= maxDurationSeconds) {
                        finalizeCaptureLocked()
                        break
                    }
                } else {
                    delay(12L)
                }
            }
        }
    }

    override suspend fun stopRecording(): ByteArray? {
        captureJob?.cancel()
        captureJob = null
        return finalizeCaptureLocked()
    }

    @Synchronized
    private fun finalizeCaptureLocked(): ByteArray? {
        val recorder = audioRecord
        audioRecord = null
        if (recorder != null) {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        val rawPcm = pcmBuffer?.let { stream ->
            synchronized(stream) { stream.toByteArray() }
        } ?: ByteArray(0)
        pcmBuffer = null

        val elapsedSec = if (startedAtMs > 0L) {
            ((SystemClock.elapsedRealtime() - startedAtMs) / 1000f).coerceAtLeast(0f)
        } else {
            _state.value.elapsedSeconds
        }

        val wav = if (rawPcm.isNotEmpty()) encodePcm16ToWav(rawPcm, SAMPLE_RATE_HZ, 1) else null
        _state.value = VoiceCaptureState(
            isRecording = false,
            elapsedSeconds = elapsedSec,
            amplitude = 0f,
            recordedWavBytes = wav,
            errorMessage = null
        )
        return wav
    }

    override fun cancelRecording() {
        captureJob?.cancel()
        captureJob = null
        val recorder = audioRecord
        audioRecord = null
        if (recorder != null) {
            runCatching { recorder.stop() }
            runCatching { recorder.release() }
        }
        pcmBuffer = null
        _state.value = VoiceCaptureState()
    }

    override fun clearRecordedAudio() {
        _state.value = _state.value.copy(recordedWavBytes = null, elapsedSeconds = 0f, errorMessage = null)
    }

    override fun release() {
        cancelRecording()
    }

    companion object {
        const val SAMPLE_RATE_HZ = 16_000

        fun encodePcm16ToWav(
            pcmData: ByteArray,
            sampleRate: Int = SAMPLE_RATE_HZ,
            channels: Int = 1
        ): ByteArray {
            val bitsPerSample = 16
            val byteRate = sampleRate * channels * bitsPerSample / 8
            val blockAlign = channels * bitsPerSample / 8
            val totalDataLen = pcmData.size + 36
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                put('R'.code.toByte()); put('I'.code.toByte()); put('F'.code.toByte()); put('F'.code.toByte())
                putInt(totalDataLen)
                put('W'.code.toByte()); put('A'.code.toByte()); put('V'.code.toByte()); put('E'.code.toByte())
                put('f'.code.toByte()); put('m'.code.toByte()); put('t'.code.toByte()); put(' '.code.toByte())
                putInt(16) // PCM chunk size
                putShort(1.toShort()) // PCM format
                putShort(channels.toShort())
                putInt(sampleRate)
                putInt(byteRate)
                putShort(blockAlign.toShort())
                putShort(bitsPerSample.toShort())
                put('d'.code.toByte()); put('a'.code.toByte()); put('t'.code.toByte()); put('a'.code.toByte())
                putInt(pcmData.size)
            }.array()
            return header + pcmData
        }
    }
}
