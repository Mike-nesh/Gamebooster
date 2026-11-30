package com.thapp.gamebooster.session.profile

import java.io.DataOutputStream
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileGameModeMigrationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun versionOneRemainsReadableAndUpgradesWithoutDiscardingPreferences() {
        val file = File(temporary.root, "profiles")
        DataOutputStream(file.outputStream()).use {
            it.writeInt(1)
            it.writeUTF("com.example.game")
            it.writeInt(1)
            it.writeUTF("com.example.game")
            it.writeUTF("Mi juego")
            it.writeInt(60)
            it.writeFloat(60f)
            it.writeUTF("75%")
            it.writeUTF(GameProfile.ThermalMode.SYSTEM_DEFAULT.name)
            it.writeUTF("")
            it.writeBoolean(false)
        }
        val store = GameProfileStore(file)
        val old = store.load()
        val original = requireNotNull(old.profiles["com.example.game"])
        assertEquals(GameProfile.GameMode.PERFORMANCE, original.gameMode)
        val battery = original.copy(gameMode = GameProfile.GameMode.BATTERY)
        store.save(old.copy(profiles = mapOf(battery.packageName to battery)))
        assertEquals(battery, GameProfileStore(file).load().profiles[battery.packageName])
    }

    @Test fun unsupportedFutureVersionIsPreserved() {
        val file = File(temporary.root, "future")
        DataOutputStream(file.outputStream()).use { it.writeInt(3) }
        val before = file.readBytes()
        try {
            GameProfileStore(file).load()
            fail("Unsupported version must fail")
        } catch (_: IllegalArgumentException) { }
        assertArrayEquals(before, file.readBytes())
    }
}
