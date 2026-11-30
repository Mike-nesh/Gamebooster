package com.thapp.gamebooster.engines.session

import org.junit.Assert.assertEquals
import org.junit.Test

class AdaptiveSessionPolicyTest {
    private val sample = AdaptiveSessionPolicy.Reading("com.example.game", 52.0, 20.0, 25.0, 1000)
    @Test fun dropsOnlyWithFreshMatchingSamples() {
        assertEquals(45, AdaptiveSessionPolicy.nextCap("frames", sample.pkg, 90, 0, sample, 2000))
        assertEquals(90, AdaptiveSessionPolicy.nextCap("frames", sample.pkg, 90, 0, sample, 6000))
        assertEquals(90, AdaptiveSessionPolicy.nextCap("frames", "com.other.game", 90, 0, sample, 2000))
        assertEquals(30, AdaptiveSessionPolicy.nextCap("frames", sample.pkg, 30, 0, sample, 2000))
    }
    @Test fun thermalControllerLeavesSevereForFullRollbackAndNeverRaisesCap() {
        assertEquals(45, AdaptiveSessionPolicy.nextCap("thermal", sample.pkg, 90, 2, null, 2000))
        assertEquals(90, AdaptiveSessionPolicy.nextCap("thermal", sample.pkg, 90, 3, null, 2000))
        assertEquals(30, AdaptiveSessionPolicy.nextCap("thermal", sample.pkg, 30, 2, null, 2000))
        assertEquals(90, AdaptiveSessionPolicy.nextCap("thermal", sample.pkg, 90, null, null, 2000))
    }
    @Test fun stabilityUsesObservedLongFrameNotClaimedImprovement() {
        val unstable = sample.copy(fps = 89.0, meanMillis = 11.0, worstMillis = 45.0)
        assertEquals(60, AdaptiveSessionPolicy.nextCap("stability", sample.pkg, 90, 0, unstable, 2000))
        assertEquals(90, AdaptiveSessionPolicy.nextCap("frames", sample.pkg, 90, 0, unstable, 2000))
    }
}
