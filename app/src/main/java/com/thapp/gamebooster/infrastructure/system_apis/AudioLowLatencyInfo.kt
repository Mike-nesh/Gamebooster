package com.thapp.gamebooster.infrastructure.system_apis

data class AudioLowLatencyInfo(
    val sampleRateHz: Int?,
    val framesPerBuffer: Int?,
    val lowLatencyHardwareAdvertised: Boolean,
)
