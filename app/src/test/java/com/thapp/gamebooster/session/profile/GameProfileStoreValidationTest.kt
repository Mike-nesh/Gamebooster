package com.thapp.gamebooster.session.profile

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameProfileStoreValidationTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun profile() = ProfileDefaults.create("com.example.game", "Game")
    private fun snapshot() = profile().let { GameProfileStore.Snapshot(mapOf(it.packageName to it), it.packageName) }

    @Test fun oversizedSavePreservesReadableOriginalAndCleansTemporaryFile() {
        val file = File(temporary.root, "profiles")
        val store = GameProfileStore(file)
        val original = snapshot()
        store.save(original)
        val bytes = file.readBytes()
        val large = (0 until 90).associate { index ->
            val profile = profile().copy(packageName = "com.example.game$index", displayName = "x".repeat(50_000))
            profile.packageName to profile
        }
        try {
            store.save(GameProfileStore.Snapshot(large, large.keys.first()))
            fail("Oversized snapshot must be rejected before replacing the original")
        } catch (_: IllegalArgumentException) { }
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(original, store.load())
        assertEquals(listOf("profiles"), temporary.root.listFiles()!!.map { it.name })
    }

    @Test fun inconsistentSelectionOrMapKeyCannotReplaceOriginal() {
        val file = File(temporary.root, "profiles")
        val store = GameProfileStore(file)
        val original = snapshot()
        store.save(original)
        val bytes = file.readBytes()
        for (invalid in listOf(
            original.copy(selectedPackage = "com.example.missing"),
            GameProfileStore.Snapshot(mapOf("com.example.wrong" to profile()), null),
        )) {
            try { store.save(invalid); fail("Expected validation failure") }
            catch (_: IllegalArgumentException) { }
            assertArrayEquals(bytes, file.readBytes())
        }
    }

    @Test fun directStoreWritesRejectValuesThatTheReaderWouldReject() {
        val file = File(temporary.root, "profiles")
        val store = GameProfileStore(file)
        store.save(snapshot())
        val bytes = file.readBytes()
        for (invalid in listOf(profile().copy(displayName = " "), profile().copy(targetFps = 0),
            profile().copy(preferredRefreshRateHz = Float.NaN))) {
            try { store.save(GameProfileStore.Snapshot(mapOf(invalid.packageName to invalid), null)); fail() }
            catch (_: IllegalArgumentException) { }
            assertArrayEquals(bytes, file.readBytes())
        }
    }
}
