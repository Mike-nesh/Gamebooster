package com.thapp.gamebooster.session.detection

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GameCategoryCompatTest {
    @Test fun android7And71UseLegacyGameFlag() {
        val game = 0x02000000
        assertTrue(GameCategoryCompat.isGame(24, null, game))
        assertTrue(GameCategoryCompat.isGame(25, null, game or 1))
        assertFalse(GameCategoryCompat.isGame(24, null, 0))
        assertFalse(GameCategoryCompat.isGame(25, null, 1))
    }

    @Test fun android8Through17UseCategoryAndNeverFlagAlone() {
        val oldGameFlag = 0x02000000
        for (api in listOf(26, 28, 29, 33, 35, 36, 37)) {
            assertTrue(GameCategoryCompat.isGame(api, 0, 0))
            assertFalse(GameCategoryCompat.isGame(api, 1, oldGameFlag))
            assertFalse(GameCategoryCompat.isGame(api, null, oldGameFlag))
        }
    }
}
