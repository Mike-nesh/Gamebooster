package com.thapp.gamebooster.infrastructure.persistence.profile

import com.thapp.gamebooster.session.profile.GameProfile
import com.thapp.gamebooster.session.profile.GameProfileStore
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class GameProfileBinaryCodecTest {
    @Test
    fun versionTwoBytesMatchHistoricalEncodingExactly() {
        val profile = GameProfile(
            "com.example.game",
            "Mi juego",
            90,
            120f,
            "85%",
            GameProfile.ThermalMode.PERFORMANCE,
            "dns.example",
            true,
            GameProfile.GameMode.BATTERY,
        )
        val snapshot = GameProfileStore.Snapshot(mapOf(profile.packageName to profile), profile.packageName)
        val original = ByteArrayOutputStream()
        DataOutputStream(original).use { output ->
            output.writeInt(2)
            output.writeUTF(profile.packageName)
            output.writeInt(1)
            output.writeUTF(profile.packageName)
            output.writeUTF(profile.displayName)
            output.writeInt(90)
            output.writeFloat(120f)
            output.writeUTF("85%")
            output.writeUTF("PERFORMANCE")
            output.writeUTF("dns.example")
            output.writeBoolean(true)
            output.writeUTF("BATTERY")
        }
        val encoded = ByteArrayOutputStream()
        DataOutputStream(encoded).use { GameProfileBinaryCodec.write(it, snapshot) }
        assertArrayEquals(original.toByteArray(), encoded.toByteArray())
        val restored = DataInputStream(ByteArrayInputStream(encoded.toByteArray())).use {
            GameProfileBinaryCodec.read(it)
        }
        assertEquals(snapshot, restored)
    }

    @Test
    fun versionOneKeepsPerformanceAsGameMode() {
        val encoded = ByteArrayOutputStream()
        DataOutputStream(encoded).use { output ->
            output.writeInt(1)
            output.writeUTF("com.example.game")
            output.writeInt(1)
            output.writeUTF("com.example.game")
            output.writeUTF("Old")
            output.writeInt(60)
            output.writeFloat(60f)
            output.writeUTF("")
            output.writeUTF("SYSTEM_DEFAULT")
            output.writeUTF("")
            output.writeBoolean(false)
        }
        val restored = DataInputStream(ByteArrayInputStream(encoded.toByteArray())).use {
            GameProfileBinaryCodec.read(it)
        }
        assertEquals(GameProfile.GameMode.PERFORMANCE, restored.profiles.getValue("com.example.game").gameMode)
        assertEquals("com.example.game", restored.selectedPackage)
    }
}
