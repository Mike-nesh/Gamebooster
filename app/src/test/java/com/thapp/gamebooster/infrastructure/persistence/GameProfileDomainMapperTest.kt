package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.session.profile.GameProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class GameProfileDomainMapperTest {
    @Test
    fun keepsEveryPersistedFieldAndEnumName() {
        val legacy = GameProfile(
            packageName = "com.example.game",
            displayName = "Original",
            targetFps = 120,
            preferredRefreshRateHz = 90f,
            preferredResolution = "1280x720",
            thermalMode = GameProfile.ThermalMode.PERFORMANCE,
            preferredDns = "dns.example",
            doNotDisturbEnabled = true,
            gameMode = GameProfile.GameMode.BATTERY,
        )
        val domain = GameProfileDomainMapper.toDomain(legacy)
        assertEquals(legacy.thermalMode.name, domain.thermalMode.name)
        assertEquals(legacy.gameMode.name, domain.gameMode.name)
        assertEquals(legacy, GameProfileDomainMapper.toLegacy(domain))
    }
}
