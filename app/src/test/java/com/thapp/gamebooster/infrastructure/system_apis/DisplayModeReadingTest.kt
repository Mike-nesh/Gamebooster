package com.thapp.gamebooster.infrastructure.system_apis

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayModeReadingTest {
    @Test
    fun displayModeKeepsExactRatesWithoutAssumingLtpo() {
        val reading = DisplayModeReading(
            modeId = 3,
            widthPixels = 1080,
            heightPixels = 2400,
            refreshRateHz = 119.88f,
            alternativeRefreshRatesHz = listOf(60f, 90f),
        )
        assertEquals(3, reading.modeId)
        assertEquals(119.88f, reading.refreshRateHz, 0.001f)
        assertEquals(listOf(60f, 90f), reading.alternativeRefreshRatesHz)
    }
}
