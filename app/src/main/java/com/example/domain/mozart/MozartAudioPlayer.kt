package com.example.domain.mozart

import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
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
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

data class MozartPlaybackState(
    val activeTrackId: String? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val errorMessage: String? = null
) {
    fun progressFractionFor(trackId: String, fallbackDurationSeconds: Int): Float {
        if (activeTrackId != trackId) return 0f
        val effectiveDuration = if (durationMs > 0L) durationMs else (fallbackDurationSeconds.coerceAtLeast(1) * 1000L)
        return (positionMs.toFloat() / effectiveDuration.toFloat()).coerceIn(0f, 1f)
    }

    fun elapsedMsFor(trackId: String): Long {
        return if (activeTrackId == trackId) positionMs else 0L
    }

    fun totalMsFor(trackId: String, fallbackDurationSeconds: Int): Long {
        return if (activeTrackId == trackId && durationMs > 0L) {
            durationMs
        } else {
            fallbackDurationSeconds.coerceAtLeast(1) * 1000L
        }
    }
}

interface MozartAudioController {
    val playbackState: StateFlow<MozartPlaybackState>

    fun togglePlayPause(
        track: MozartTrackItem,
        serverBaseUrl: String,
        username: String = "",
        pin: String = ""
    )

    fun seekToFraction(trackId: String, fraction: Float)

    fun stop()

    fun release()
}

class AndroidMozartAudioController(
    private val context: Context,
    dispatcher: CoroutineDispatcher = Dispatchers.Main.immediate
) : MozartAudioController {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val _playbackState = MutableStateFlow(MozartPlaybackState())
    override val playbackState: StateFlow<MozartPlaybackState> = _playbackState.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var tickerJob: Job? = null
    private var preparedTrackId: String? = null
    private var pendingSeekFraction: Float? = null

    override fun togglePlayPause(
        track: MozartTrackItem,
        serverBaseUrl: String,
        username: String,
        pin: String
    ) {
        val current = _playbackState.value
        if (current.activeTrackId == track.id && preparedTrackId == track.id && mediaPlayer != null) {
            val player = mediaPlayer ?: return
            if (current.isBuffering) return
            if (current.isPlaying) {
                runCatching { player.pause() }
                stopTicker()
                _playbackState.update {
                    it.copy(
                        isPlaying = false,
                        positionMs = runCatching { player.currentPosition.toLong() }.getOrDefault(it.positionMs)
                    )
                }
            } else {
                runCatching { player.start() }
                _playbackState.update { it.copy(isPlaying = true, errorMessage = null) }
                startTicker()
            }
            return
        }

        startTrack(track = track, serverBaseUrl = serverBaseUrl, username = username, pin = pin)
    }

    private fun startTrack(
        track: MozartTrackItem,
        serverBaseUrl: String,
        username: String,
        pin: String
    ) {
        releasePlayerOnly()
        val resolvedUrl = MozartUrlHelper.resolveAudioUrl(serverBaseUrl, track)
        val fallbackDurationMs = track.durationSeconds.coerceAtLeast(1) * 1000L
        if (resolvedUrl.isBlank()) {
            _playbackState.value = MozartPlaybackState(
                activeTrackId = track.id,
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = fallbackDurationMs,
                errorMessage = "Audio URL unavailable."
            )
            return
        }

        _playbackState.value = MozartPlaybackState(
            activeTrackId = track.id,
            isPlaying = false,
            isBuffering = true,
            positionMs = 0L,
            durationMs = fallbackDurationMs,
            errorMessage = null
        )

        val headers = buildMap {
            val cleanUser = RonovaServerClient.sanitizeUsername(username)
            val cleanPin = RonovaServerClient.sanitizePin(pin)
            if (cleanUser.isNotEmpty()) put(RonovaServerClient.HEADER_RONOVA_USER, cleanUser)
            if (cleanPin.isNotEmpty()) put(RonovaServerClient.HEADER_RONOVA_PIN, cleanPin)
        }

        val player = MediaPlayer()
        mediaPlayer = player
        preparedTrackId = null

        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            player.setDataSource(appContext, Uri.parse(resolvedUrl), headers)
            player.setOnPreparedListener { mp ->
                if (mediaPlayer !== mp) return@setOnPreparedListener
                preparedTrackId = track.id
                val nativeDuration = runCatching { mp.duration.toLong() }.getOrDefault(0L)
                val finalDuration = if (nativeDuration > 0L) nativeDuration else fallbackDurationMs
                pendingSeekFraction?.let { fraction ->
                    pendingSeekFraction = null
                    val targetMs = (finalDuration * fraction.coerceIn(0f, 1f)).toInt()
                    runCatching { mp.seekTo(targetMs) }
                }
                runCatching { mp.start() }
                _playbackState.update {
                    it.copy(
                        activeTrackId = track.id,
                        isPlaying = true,
                        isBuffering = false,
                        durationMs = finalDuration,
                        positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L),
                        errorMessage = null
                    )
                }
                startTicker()
            }
            player.setOnCompletionListener { mp ->
                if (mediaPlayer !== mp) return@setOnCompletionListener
                stopTicker()
                _playbackState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        positionMs = 0L
                    )
                }
                runCatching { mp.seekTo(0) }
            }
            player.setOnErrorListener { mp, what, extra ->
                if (mediaPlayer !== mp) return@setOnErrorListener true
                stopTicker()
                preparedTrackId = null
                _playbackState.update {
                    it.copy(
                        isPlaying = false,
                        isBuffering = false,
                        errorMessage = "Audio stream error ($what/$extra)"
                    )
                }
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            releasePlayerOnly()
            _playbackState.value = MozartPlaybackState(
                activeTrackId = track.id,
                isPlaying = false,
                isBuffering = false,
                positionMs = 0L,
                durationMs = fallbackDurationMs,
                errorMessage = e.localizedMessage ?: "Unable to stream audio."
            )
        }
    }

    override fun seekToFraction(trackId: String, fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        val current = _playbackState.value
        if (current.activeTrackId != trackId) return
        val player = mediaPlayer
        if (player != null && preparedTrackId == trackId) {
            val total = if (current.durationMs > 0L) current.durationMs else 1000L
            val targetMs = (total * clamped).toLong()
            runCatching { player.seekTo(targetMs.toInt()) }
            _playbackState.update { it.copy(positionMs = targetMs) }
        } else if (current.isBuffering) {
            pendingSeekFraction = clamped
        }
    }

    override fun stop() {
        releasePlayerOnly()
        _playbackState.value = MozartPlaybackState()
    }

    override fun release() {
        releasePlayerOnly()
        _playbackState.value = MozartPlaybackState()
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer
                if (mp != null && preparedTrackId != null && _playbackState.value.isPlaying) {
                    val pos = runCatching { mp.currentPosition.toLong() }.getOrNull()
                    if (pos != null) {
                        _playbackState.update { state ->
                            if (state.isPlaying) state.copy(positionMs = pos) else state
                        }
                    }
                }
                delay(250L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun releasePlayerOnly() {
        stopTicker()
        preparedTrackId = null
        pendingSeekFraction = null
        val old = mediaPlayer
        mediaPlayer = null
        if (old != null) {
            runCatching { old.stop() }
            runCatching { old.reset() }
            runCatching { old.release() }
        }
    }
}

object MozartAudioHelper {
    internal fun resolveAudioMimeType(
        fileName: String,
        fallbackMimeType: String = "audio/wav"
    ): String {
        val ext = fileName.substringAfterLast('.', "").trim().lowercase()
        return when (ext) {
            "mp3" -> "audio/mpeg"
            "wav" -> "audio/wav"
            "flac" -> "audio/flac"
            "ogg", "oga" -> "audio/ogg"
            "m4a" -> "audio/mp4"
            "aac" -> "audio/aac"
            "opus" -> "audio/opus"
            else -> fallbackMimeType.trim().takeIf { it.startsWith("audio/", ignoreCase = true) } ?: "audio/wav"
        }
    }

    suspend fun saveAudioToDownloads(
        context: Context,
        bytes: ByteArray,
        fileName: String,
        mimeType: String = "audio/wav"
    ): Result<String> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("Audio payload is empty."))
        }
        val cleanName = fileName.trim().ifBlank { "mozart_${System.currentTimeMillis()}.wav" }
        val resolvedMimeType = resolveAudioMimeType(cleanName, mimeType)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Audio.Media.DISPLAY_NAME, cleanName)
                    put(MediaStore.Audio.Media.MIME_TYPE, resolvedMimeType)
                    put(MediaStore.Audio.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/Ronova Mozart")
                    put(MediaStore.Audio.Media.IS_MUSIC, 1)
                    put(MediaStore.Audio.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return@withContext Result.failure(IOException("Unable to create MediaStore entry."))
                try {
                    resolver.openOutputStream(uri)?.use { out ->
                        out.write(bytes)
                        out.flush()
                    } ?: run {
                        resolver.delete(uri, null, null)
                        return@withContext Result.failure(IOException("Unable to write audio output stream."))
                    }
                    values.clear()
                    values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (writeError: Exception) {
                    runCatching { resolver.delete(uri, null, null) }
                    throw writeError
                }
                Result.success("Saved $cleanName to Music/Ronova Mozart")
            } else {
                @Suppress("DEPRECATION")
                val musicDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
                val targetDir = File(musicDir, "Ronova Mozart").apply { mkdirs() }
                val outFile = File(targetDir, cleanName)
                outFile.writeBytes(bytes)
                Result.success("Saved $cleanName")
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
}
