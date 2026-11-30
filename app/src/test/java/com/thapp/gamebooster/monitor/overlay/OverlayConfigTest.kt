package com.thapp.gamebooster.monitor.overlay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayConfigTest {
    @Test fun nonFiniteTextSizesNeverReachTheRenderer() {
        for (size in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val safe = OverlayConfig.Default.copy(textSizeSp = size).sanitized()
            assertTrue(safe.textSizeSp.isFinite())
            assertEquals(OverlayConfig.Default.textSizeSp, safe.textSizeSp, 0f)
            assertEquals(safe, safe.sanitized())
        }
    }

    @Test fun finiteValuesStillUseExistingBounds() {
        assertEquals(OverlayConfig.MIN_TEXT_SP, OverlayConfig.Default.copy(textSizeSp = -1f).sanitized().textSizeSp, 0f)
        assertEquals(OverlayConfig.MAX_TEXT_SP, OverlayConfig.Default.copy(textSizeSp = 1000f).sanitized()
            .textSizeSp, 0f)
        assertEquals(OverlayConfig.Default, OverlayConfig.Default.sanitized())
    }
}
