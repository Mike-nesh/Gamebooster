package com.thapp.gamebooster.session.profile

import com.thapp.gamebooster.ui.profiles.ActiveProfileBus
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProfileRecoveryRegressionTest {
    @Test fun failedSelectionDoesNotPublishUnsavedProfile() {
        val directory = Files.createTempDirectory("profiles").toFile()
        try {
            val file = File(directory, "profiles"); file.writeText("damaged original")
            val repository = testProfileRepository(GameProfileStore(file))
            ActiveProfileBus.initialize(repository)
            val previous = ActiveProfileBus.selectedProfile.value
            assertTrue(ActiveProfileBus.selectPackage("com.example.game", "Game") is GameProfileRepository
                .ProfileSaveResult.Failed)
            assertEquals(previous, ActiveProfileBus.selectedProfile.value)
            assertFalse(ActiveProfileBus.savedProfiles.value.containsKey("com.example.game"))
            assertEquals("damaged original", file.readText())
        } finally { directory.deleteRecursively() }
    }
    @Test fun explicitRecoveryBacksUpOriginalAndAllowsSavingAgain() {
        val directory = Files.createTempDirectory("profiles").toFile()
        try {
            val file = File(directory, "profiles"); val original = byteArrayOf(1, 4, 7, 9); file.writeBytes(original)
            val repository = testProfileRepository(GameProfileStore(file))
            assertNotNull(repository.storageError())
            val backup = repository.recoverDamagedStore()
            assertArrayEquals(original, File(directory, backup).readBytes()); assertNull(repository.storageError())
            assertTrue(repository.saveProfile(ProfileDefaults.create("com.example.game",
                "Game")) is GameProfileRepository.ProfileSaveResult.Saved)
            assertEquals("Game", testProfileRepository(GameProfileStore(file)).selectedProfile()?.displayName)
        } finally { directory.deleteRecursively() }
    }
}
