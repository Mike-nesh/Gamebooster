package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.session.profile.GameProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameProfileMapperTest {
    @Test
    fun retainsLegacyProfileAndSelectedFlag() {
        val original = GameProfile(
            packageName = "com.example.game",
            displayName = "Example",
            targetFps = 90,
            preferredRefreshRateHz = 120f,
            preferredResolution = "1920x1080",
            thermalMode = GameProfile.ThermalMode.BALANCED,
            preferredDns = "one.one.one.one",
            doNotDisturbEnabled = true,
            gameMode = GameProfile.GameMode.BATTERY,
        )
        val entity = GameProfileMapper.toEntity(original, original.packageName)
        assertTrue(entity.isSelected)
        assertEquals(original, GameProfileMapper.toLegacy(entity))
    }
}
