package com.thapp.gamebooster.engines.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionSafetyPolicyTest {
    @Test fun criticalBoundaryAndMissingBatteryFailClosed() {
        for (level in listOf(null, Int.MIN_VALUE, -1, 0, 14, 15, 101)) assertTrue(SessionSafetyPolicy
            .batteryUnsafe(level))
        for (level in listOf(16, 50, 100)) assertFalse(SessionSafetyPolicy.batteryUnsafe(level))
    }
    @Test fun severeAndUnknownThermalsFailClosed() {
        for (status in listOf(null, -1, 3, 4, 5, 6, 99)) assertTrue(SessionSafetyPolicy.thermalUnsafe(status))
        for (status in 0..2) assertFalse(SessionSafetyPolicy.thermalUnsafe(status))
    }
}
