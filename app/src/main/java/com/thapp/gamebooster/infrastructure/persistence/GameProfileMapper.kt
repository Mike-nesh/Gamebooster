package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.session.profile.GameProfile

object GameProfileMapper {
    fun toEntity(profile: GameProfile, selectedPackage: String?): GameProfileEntity =
        GameProfileEntity(
            packageName = profile.packageName,
            displayName = profile.displayName,
            targetFps = profile.targetFps,
            preferredRefreshRateHz = profile.preferredRefreshRateHz,
            preferredResolution = profile.preferredResolution,
            thermalMode = profile.thermalMode.name,
            preferredDns = profile.preferredDns,
            doNotDisturbEnabled = profile.doNotDisturbEnabled,
            gameMode = profile.gameMode.name,
            isSelected = profile.packageName == selectedPackage,
        )

    fun toLegacy(entity: GameProfileEntity): GameProfile = GameProfile(
        packageName = entity.packageName,
        displayName = entity.displayName,
        targetFps = entity.targetFps,
        preferredRefreshRateHz = entity.preferredRefreshRateHz,
        preferredResolution = entity.preferredResolution,
        thermalMode = GameProfile.ThermalMode.valueOf(entity.thermalMode),
        preferredDns = entity.preferredDns,
        doNotDisturbEnabled = entity.doNotDisturbEnabled,
        gameMode = GameProfile.GameMode.valueOf(entity.gameMode),
    )
}
