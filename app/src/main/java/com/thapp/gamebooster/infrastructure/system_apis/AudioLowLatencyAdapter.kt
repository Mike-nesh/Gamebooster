package com.thapp.gamebooster.infrastructure.system_apis

import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class AudioLowLatencyAdapter @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    fun inspect(): AudioLowLatencyInfo {
        val audio = context.getSystemService(AudioManager::class.java)
        val sampleRate = runCatching {
            audio?.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        }.getOrNull()?.takeIf { it > 0 }
        val framesPerBuffer = runCatching {
            audio?.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()
        }.getOrNull()?.takeIf { it > 0 }
        return AudioLowLatencyInfo(
            sampleRateHz = sampleRate,
            framesPerBuffer = framesPerBuffer,
            lowLatencyHardwareAdvertised = context.packageManager.hasSystemFeature(
                PackageManager.FEATURE_AUDIO_LOW_LATENCY,
            ),
        )
    }
}
