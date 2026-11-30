package com.thapp.gamebooster.ui.boost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BoostTelemetryStateTest {
    @Test fun initialStateDoesNotInventMeasurements() {
        val state = BoostContract.State()
        assertTrue(state.supportedRefreshRates.isEmpty())
        assertNull(state.liveTempCelsius)
        assertNull(state.liveRamFreeMb)
    }
    @Test fun measuredZeroCanBeDistinguishedFromMissingValue() {
        val state = BoostContract.State().copy(liveTempCelsius = 0f, liveRamFreeMb = 0L)
        assertEquals(0f, requireNotNull(state.liveTempCelsius), 0f)
        assertEquals(0L, requireNotNull(state.liveRamFreeMb))
        assertTrue(state.supportedRefreshRates.isEmpty())
    }
}
