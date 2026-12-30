package com.example.domain.roliva

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import kotlin.math.roundToInt
import kotlin.math.sqrt

enum class RoLiVaAudioOutputRoute(val displayLabel: String) {
    SPEAKER("Speaker"),
    EARPIECE("Earpiece")
}

object AudioPcmResampler {

    /**
     * Resamples mono 16-bit signed PCM samples from [inputSampleRateHz] to [targetSampleRateHz]
     * (default 16000Hz) and encodes them as little-endian Int16 PCM bytes for `WS /api/roliva/live`.
     */
    fun resampleMonoPcm16ToTarget(
        input: ShortArray,
        inputLength: Int,
        inputSampleRateHz: Int,
        targetSampleRateHz: Int = 16_000
    ): ByteArray {
        val n = inputLength.coerceAtMost(input.size)
        if (n <= 0 || inputSampleRateHz <= 0 || targetSampleRateHz <= 0) {
            return ByteArray(0)
        }
        if (inputSampleRateHz == targetSampleRateHz) {
            val out = ByteArray(n * 2)
            for (i in 0 until n) {
                val s = input[i].toInt()
                out[i * 2] = (s and 0xFF).toByte()
                out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            }
            return out
        }

        val outCount = ((n.toLong() * targetSampleRateHz) / inputSampleRateHz).toInt().coerceAtLeast(1)
        val out = ByteArray(outCount * 2)
        val step = inputSampleRateHz.toDouble() / targetSampleRateHz.toDouble()

        for (i in 0 until outCount) {
            val srcPos = i * step
            val idx0 = srcPos.toInt().coerceIn(0, n - 1)
            val idx1 = (idx0 + 1).coerceIn(0, n - 1)
            val frac = srcPos - idx0
            val s0 = input[idx0].toDouble()
            val s1 = input[idx1].toDouble()
            val interpolated = (s0 + (s1 - s0) * frac).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[i * 2] = (interpolated and 0xFF).toByte()
            out[i * 2 + 1] = ((interpolated shr 8) and 0xFF).toByte()
        }
        return out
    }

    fun computeRmsNormalized(samples: ShortArray, length: Int): Float {
        val n = length.coerceAtMost(samples.size)
        if (n <= 0) return 0f
        var sumSq = 0.0
        for (i in 0 until n) {
            val s = samples[i].toDouble()
            sumSq += s * s
        }
        return (sqrt(sumSq / n).toFloat() / 32768f * 4.5f).coerceIn(0f, 1f)
    }
}

interface RoLiVaAudioRoutingController {
    fun applyRoute(route: RoLiVaAudioOutputRoute)
    fun isBluetoothHeadsetConnected(): Boolean
    fun release()
}

class AndroidRoLiVaAudioRoutingController(
    context: Context
) : RoLiVaAudioRoutingController {

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    override fun isBluetoothHeadsetConnected(): Boolean {
        val am = audioManager ?: return false
        return runCatching {
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.any { device ->
                device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER ||
                            device.type == AudioDeviceInfo.TYPE_HEARING_AID))
            }
        }.getOrDefault(false)
    }

    override fun applyRoute(route: RoLiVaAudioOutputRoute) {
        val am = audioManager ?: return
        runCatching {
            am.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val devices = am.availableCommunicationDevices
                val targetDevice = when {
                    isBluetoothHeadsetConnected() && route != RoLiVaAudioOutputRoute.SPEAKER -> {
                        devices.firstOrNull {
                            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                                it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                        } ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                    }
                    route == RoLiVaAudioOutputRoute.SPEAKER -> {
                        devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                    }
                    else -> {
                        devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_EARPIECE }
                            ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
                    }
                }
                if (targetDevice != null) {
                    am.setCommunicationDevice(targetDevice)
                } else {
                    @Suppress("DEPRECATION")
                    am.isSpeakerphoneOn = (route == RoLiVaAudioOutputRoute.SPEAKER)
                }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = (route == RoLiVaAudioOutputRoute.SPEAKER)
            }
        }
    }

    override fun release() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                am.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = AudioManager.MODE_NORMAL
        }
    }
}
