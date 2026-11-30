package com.thapp.gamebooster.domain.models

data class GameProfile(
    val packageName: String,
    val displayName: String,
    val targetFps: Int?,
    val preferredRefreshRateHz: Float?,
    val preferredResolution: String?,
    val thermalMode: GameProfileThermalMode,
    val preferredDns: String?,
    val doNotDisturbEnabled: Boolean,
    val gameMode: GameProfileMode = GameProfileMode.PERFORMANCE,
)
