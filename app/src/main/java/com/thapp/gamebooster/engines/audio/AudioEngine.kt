package com.thapp.gamebooster.engines.audio

import com.thapp.gamebooster.R

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

data class AudioLatencySnapshot(
    val supportsLowLatencyFeature: Boolean,
    val supportsProAudioFeature: Boolean,
    val nativeSampleRateHz: Int?,
    val nativeFramesPerBuffer: Int?,
    val bluetoothOutputActive: Boolean,
    val spatializerAvailable: Boolean,
    val ringerModeLabel: String,
    val recommendation: String,
)

@Singleton
class AudioEngine @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    fun readSnapshot(): AudioLatencySnapshot {
        val packageManager = context.packageManager
        val audioManager = context.getSystemService(AudioManager::class.java)

        val lowLatency = packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY)
        val proAudio = packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_PRO)

        val sampleRate = audioManager
            ?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)
            ?.toIntOrNull()

        val framesPerBuffer = audioManager
            ?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)
            ?.toIntOrNull()

        val bluetoothActive = audioManager?.let { manager ->
            try {
                manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { device ->
                    device.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                            device.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    device.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
            } catch (_: Exception) { false }
        } ?: false

        val spatializerAvailable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2 && audioManager != null) {
            try { audioManager.spatializer.isAvailable } catch (_: Exception) { false }
        } else {
            false
        }

        val ringerLabel = when (audioManager?.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> context.getString(R.string.device_message_silent_10)
            AudioManager.RINGER_MODE_VIBRATE -> context.getString(R.string.device_message_vibrate_11)
            AudioManager.RINGER_MODE_NORMAL -> context.getString(R.string.device_message_normal_12)
            else -> context.getString(R.string.device_message_unknown_13)
        }

        val recommendation = buildString {
            if (bluetoothActive) {
                append(context.getString(R.string
                    .device_message_bluetooth_audio_detected_it_can_add_80_to_200_ms_of_lat_14))
                append(context.getString(R.string
                    .device_message_wired_or_usb_c_headphones_can_reduce_latency_for_compet_15))
            } else if (lowLatency) {
                append(context.getString(R.string
                    .device_message_low_latency_audio_supported_1_s_frames_per_buffer_at_2_16,
                    framesPerBuffer ?: "?", sampleRate ?: "?"))
            } else {
                append(context.getString(R.string
                    .device_message_the_device_does_not_declare_feature_audio_low_latency_17))
            }
            append(context.getString(R.string
                .device_message_android_assigns_the_aaudio_oboe_fast_path_to_the_game_p_18))
        }

        return AudioLatencySnapshot(
            supportsLowLatencyFeature = lowLatency,
            supportsProAudioFeature = proAudio,
            nativeSampleRateHz = sampleRate,
            nativeFramesPerBuffer = framesPerBuffer,
            bluetoothOutputActive = bluetoothActive,
            spatializerAvailable = spatializerAvailable,
            ringerModeLabel = ringerLabel,
            recommendation = recommendation,
        )
    }
}
