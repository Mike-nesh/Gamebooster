package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.domain.models.GameProfile as DomainGameProfile
import com.thapp.gamebooster.domain.models.GameProfileMode
import com.thapp.gamebooster.domain.models.GameProfileThermalMode
import com.thapp.gamebooster.session.profile.GameProfile as LegacyGameProfile

object GameProfileDomainMapper {
    fun toDomain(legacy: LegacyGameProfile): DomainGameProfile = DomainGameProfile(
        packageName = legacy.packageName,
        displayName = legacy.displayName,
        targetFps = legacy.targetFps,
        preferredRefreshRateHz = legacy.preferredRefreshRateHz,
        preferredResolution = legacy.preferredResolution,
        thermalMode = GameProfileThermalMode.valueOf(legacy.thermalMode.name),
        preferredDns = legacy.preferredDns,
        doNotDisturbEnabled = legacy.doNotDisturbEnabled,
        gameMode = GameProfileMode.valueOf(legacy.gameMode.name),
    )

    fun toLegacy(domain: DomainGameProfile): LegacyGameProfile = LegacyGameProfile(
        packageName = domain.packageName,
        displayName = domain.displayName,
        targetFps = domain.targetFps,
        preferredRefreshRateHz = domain.preferredRefreshRateHz,
        preferredResolution = domain.preferredResolution,
        thermalMode = LegacyGameProfile.ThermalMode.valueOf(domain.thermalMode.name),
        preferredDns = domain.preferredDns,
        doNotDisturbEnabled = domain.doNotDisturbEnabled,
        gameMode = LegacyGameProfile.GameMode.valueOf(domain.gameMode.name),
    )
}
