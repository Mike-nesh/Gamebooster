package com.thapp.gamebooster.core.net

import org.junit.Assert.*
import org.junit.Test

class NetPolicyModelTest {
    @Test fun policySemanticsAreExplicit() {
        assertEquals(EffectiveNetAction.SINKHOLE,
            AppNetPolicy.BLOCK.effectiveWithoutProxy())
        assertEquals(EffectiveNetAction.DIRECT,
            AppNetPolicy.BYPASS.effectiveWithoutProxy())
        assertEquals(EffectiveNetAction.DIRECT,
            AppNetPolicy.ALLOW.effectiveWithoutProxy())
        assertEquals(EffectiveNetAction.UNSUPPORTED,
            AppNetPolicy.THROTTLE.effectiveWithoutProxy())
        assertFalse(NetPolicyCapabilities().tcpUdpForwarding)
    }

    @Test fun packageAndCustomRateMustBeValid() {
        assertEquals(16_384,
            AppNetRule("com.example.sync", AppNetPolicy.THROTTLE,
                ThrottlePreset.KB16).limitBytesPerSecond)
        assertEquals(3_000,
            AppNetRule("com.example.cloud", AppNetPolicy.THROTTLE,
                ThrottlePreset.CUSTOM, 3_000).limitBytesPerSecond)
        assertFalse(AppNetRule.isValidPackage("com.example; rm -rf"))
        try {
            AppNetRule("com.example.cloud", AppNetPolicy.THROTTLE,
                ThrottlePreset.CUSTOM)
            fail("Custom bandwidth limit requires a value")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun bucketRefillsUsingMonotonicClock() {
        val bucket = TokenBucket(1024L, 1024L, 1_000_000_000L)
        assertTrue(bucket.tryConsume(1024, 1_000_000_000L))
        assertFalse(bucket.tryConsume(1, 1_000_000_000L))
        assertTrue(bucket.tryConsume(512, 1_500_000_000L))
        assertFalse(bucket.tryConsume(1024, 1_500_000_000L))
        assertTrue(bucket.tryConsume(1024, 3_000_000_000L))
    }
}
