package com.thapp.gamebooster.session.profile

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameProfilePersistenceTest {
    @get:Rule val temporary = TemporaryFolder()
    private fun profile() = GameProfile("com.example.game", "Juego", 120, 120f, "85%",
        GameProfile.ThermalMode.PERFORMANCE, "one.one.one.one", true)

    @Test fun savedProfileAndSelectionSurviveRepositoryRecreation() {
        val file = File(temporary.root, "profiles")
        val first = testProfileRepository(GameProfileStore(file))
        assertTrue(first.saveProfile(profile()) is GameProfileRepository.ProfileSaveResult.Saved)
        val second = testProfileRepository(GameProfileStore(file))
        assertEquals(profile(), second.getProfile("com.example.game"))
        assertEquals(profile(), second.selectedProfile())
    }

    @Test fun invalidUpdateDoesNotReplacePersistedProfile() {
        val file = File(temporary.root, "profiles")
        val repository = testProfileRepository(GameProfileStore(file))
        repository.saveProfile(profile())
        assertTrue(repository.saveProfile(profile().copy(targetFps = -1)) is GameProfileRepository
            .ProfileSaveResult.Invalid)
        assertTrue(repository.saveProfile(profile().copy(preferredRefreshRateHz = Float
            .NaN)) is GameProfileRepository.ProfileSaveResult.Invalid)
        assertEquals(profile(), testProfileRepository(GameProfileStore(file)).selectedProfile())
    }

    @Test fun failedDiskWriteDoesNotPublishSavedState() {
        val parentIsFile = temporary.newFile("cannot-create-directory")
        val repository = testProfileRepository(GameProfileStore(File(parentIsFile, "profiles")))
        assertTrue(repository.saveProfile(profile()) is GameProfileRepository.ProfileSaveResult.Failed)
        assertNull(repository.getProfile(profile().packageName))
    }

    @Test fun corruptFileIsPreservedAndNotSilentlyReplaced() {
        val file = temporary.newFile("profiles")
        val corrupt = byteArrayOf(1, 2, 3, 4)
        file.writeBytes(corrupt)
        val repository = testProfileRepository(GameProfileStore(file))
        assertNotNull(repository.storageError())
        assertTrue(repository.saveProfile(profile()) is GameProfileRepository.ProfileSaveResult.Failed)
        assertArrayEquals(corrupt, file.readBytes())
    }

    @Test fun removingSelectedProfileIsDurable() {
        val file = File(temporary.root, "profiles")
        val repository = testProfileRepository(GameProfileStore(file))
        repository.saveProfile(profile())
        assertTrue(repository.removeProfile(profile().packageName))
        val reopened = testProfileRepository(GameProfileStore(file))
        assertNull(reopened.selectedProfile())
        assertTrue(reopened.allProfiles().isEmpty())
    }
}
