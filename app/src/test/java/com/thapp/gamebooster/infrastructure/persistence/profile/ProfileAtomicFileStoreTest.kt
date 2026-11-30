package com.thapp.gamebooster.infrastructure.persistence.profile

import com.thapp.gamebooster.session.profile.GameProfile
import com.thapp.gamebooster.session.profile.GameProfileStore
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfileAtomicFileStoreTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun savesIntoHistoricalPathWithoutCreatingAnAlternateDatabase() {
        val path = File(temporary.root, "game_profiles.v1")
        val store = ProfileAtomicFileStore(path)
        val profile = GameProfile(
            "com.example.game", "Game", 60, null, null,
            GameProfile.ThermalMode.SYSTEM_DEFAULT, null, false,
        )
        val snapshot = GameProfileStore.Snapshot(mapOf(profile.packageName to profile), profile.packageName)
        store.save(snapshot)
        assertEquals(snapshot, store.load())
        assertEquals(listOf("game_profiles.v1"), temporary.root.listFiles()!!.map { it.name })
    }

    @Test
    fun invalidWriteCannotDestroyAnUnrecognizedOriginal() {
        val path = temporary.newFile("game_profiles.v1")
        val original = byteArrayOf(6, 5, 4, 3, 2, 1)
        path.writeBytes(original)
        val profile = GameProfile(
            "com.example.game", "Game", -1, null, null,
            GameProfile.ThermalMode.SYSTEM_DEFAULT, null, false,
        )
        try {
            ProfileAtomicFileStore(path).save(
                GameProfileStore.Snapshot(mapOf(profile.packageName to profile), null),
            )
            fail("Expected validation failure")
        } catch (_: IllegalArgumentException) {
            assertArrayEquals(original, path.readBytes())
        }
    }
}
