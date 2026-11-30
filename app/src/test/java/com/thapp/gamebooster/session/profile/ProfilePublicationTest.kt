package com.thapp.gamebooster.session.profile

import com.thapp.gamebooster.ui.profiles.ActiveProfileBus
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ProfilePublicationTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test fun concurrentSavingAndSelectionPublishThePersistedWinner() {
        val file = File(temporary.root, "profiles")
        val repository = testProfileRepository(GameProfileStore(file))
        ActiveProfileBus.initialize(repository)
        val executor = Executors.newFixedThreadPool(2)
        val start = CountDownLatch(1)
        try {
            val saving = executor.submit(Callable {
                start.await()
                (0 until 20).map { index ->
                    ActiveProfileBus.saveAndSelect(ProfileDefaults.create("com.example.first", "Saved $index"))
                }
            })
            val selecting = executor.submit(Callable {
                start.await()
                (0 until 20).map { ActiveProfileBus.selectPackage("com.example.second", "Selected") }
            })
            start.countDown()
            for (result in saving.get(30, TimeUnit.SECONDS) + selecting.get(30, TimeUnit.SECONDS)) {
                assertTrue(result is GameProfileRepository.ProfileSaveResult.Saved)
            }
            assertEquals(repository.selectedProfile(), ActiveProfileBus.selectedProfile.value)
            assertEquals(GameProfileStore(file).load().profiles, ActiveProfileBus.savedProfiles.value)
            assertEquals(repository.selectedProfile(), testProfileRepository(GameProfileStore(file)).selectedProfile())
        } finally { executor.shutdownNow() }
    }

    @Test fun failedSaveDoesNotPublishAnUnpersistedSelection() {
        val file = File(temporary.root, "profiles")
        file.writeText("corrupt original")
        ActiveProfileBus.initialize(testProfileRepository(GameProfileStore(file)))
        val before = ActiveProfileBus.selectedProfile.value
        val profile = ProfileDefaults.create("com.example.game", "Game")
        assertTrue(ActiveProfileBus.saveAndSelect(profile) is GameProfileRepository.ProfileSaveResult.Failed)
        assertEquals(before, ActiveProfileBus.selectedProfile.value)
        assertFalse(ActiveProfileBus.savedProfiles.value.containsKey(profile.packageName))
        assertEquals("corrupt original", file.readText())
    }
}
