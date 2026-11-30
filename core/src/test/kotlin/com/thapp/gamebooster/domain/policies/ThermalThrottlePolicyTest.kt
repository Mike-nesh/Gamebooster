package com.thapp.gamebooster.domain.policies

import com.thapp.gamebooster.domain.models.ThermalFrameSample
import org.junit.Assert.assertEquals
import org.junit.Test

class ThermalThrottlePolicyTest {
    private val sample = ThermalFrameSample("com.example.game", 38.0, 40.0, 130.0, 1000L)

    @Test
    fun moderateThermalPressureReducesCapWithoutIncreasingIt() {
        assertEquals(45, ThermalThrottlePolicy.nextCap(
            "adaptive", "com.example.game", 90, 2, null, 1100L,
        ))
        assertEquals(30, ThermalThrottlePolicy.nextCap(
            "adaptive", "com.example.game", 45, 2, null, 1100L,
        ))
    }

    @Test
    fun staleOrUnrelatedSamplesCannotChangeCap() {
        assertEquals(90, ThermalThrottlePolicy.nextCap(
            "adaptive", "com.example.game", 90, 0, sample, 9000L,
        ))
        assertEquals(90, ThermalThrottlePolicy.nextCap(
            "adaptive", "other.game", 90, 0, sample, 1100L,
        ))
    }

    @Test
    fun safetyGuardOwnsSevereThermalRecovery() {
        assertEquals(90, ThermalThrottlePolicy.nextCap(
            "adaptive", "com.example.game", 90, 3, sample, 1100L,
        ))
        assertEquals(90, ThermalThrottlePolicy.nextCap(
            "adaptive", "com.example.game", 90, null, sample, 1100L,
        ))
    }

    @Test
    fun frameInstabilityOnlyReducesWhenVerified() {
        assertEquals(30, ThermalThrottlePolicy.nextCap(
            "stability", "com.example.game", 90, 0, sample, 1100L,
        ))
        assertEquals(90, ThermalThrottlePolicy.nextCap(
            "thermal", "com.example.game", 90, 0, sample, 1100L,
        ))
    }
}
