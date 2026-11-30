package com.thapp.gamebooster.session.profile

object ProfileDefaults {

    const val DEFAULT_TARGET_FPS = 60
    const val MIN_TARGET_FPS = 30
    const val MAX_TARGET_FPS = 240

    fun create(
        packageName: String,
        displayName: String,
    ): GameProfile {
        return GameProfile(
            packageName = packageName,
            displayName = displayName,
            targetFps = DEFAULT_TARGET_FPS,
            preferredRefreshRateHz = null,
            preferredResolution = null,
            thermalMode = GameProfile.ThermalMode.SYSTEM_DEFAULT,
            preferredDns = null,
            doNotDisturbEnabled = false,
        )
    }

    fun isValidTargetFps(
        targetFps: Int?,
    ): Boolean {
        return targetFps == null ||
                targetFps in MIN_TARGET_FPS..MAX_TARGET_FPS
    }
}
