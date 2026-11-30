package com.thapp.gamebooster.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM fixtures only. No tests have been executed. */
class PathMtuPolicyTest {
    @Test fun unknownAndInvalidMtuCannotBecomeAnAssumed1500() {
        assertNull(PathMtuPolicy.safeTunMtu(null, ipv6Required = true))
        assertNull(PathMtuPolicy.safeTunMtu(0, ipv6Required = true))
        assertNull(PathMtuPolicy.safeTunMtu(1279, ipv6Required = true))
        assertNull(PathMtuPolicy.safeTunMtu(9001, ipv6Required = true))
        assertEquals(1280, PathMtuPolicy.safeTunMtu(
            1280, ipv6Required = true))
        assertEquals(1400, PathMtuPolicy.safeTunMtu(
            1400, ipv6Required = true))
        assertEquals(1500, PathMtuPolicy.safeTunMtu(
            9000, ipv6Required = true))
    }

    @Test fun ipv4MayHaveSmallerPathMtuButIpv6Cannot() {
        assertEquals(576, PathMtuPolicy.pathMtu(
            family = 4, tunMtu = 1500, underlayMtu = 576))
        assertNull(PathMtuPolicy.pathMtu(
            family = 6, tunMtu = 1500, underlayMtu = 1279))
        assertEquals(1300, PathMtuPolicy.pathMtu(
            family = 6, tunMtu = 1500, underlayMtu = 1300))
        assertNull(PathMtuPolicy.pathMtu(
            family = 6, tunMtu = 1500, underlayMtu = null))
    }

    @Test fun duplicateAndroidCallbacksDoNotTearDownValidatedSockets() {
        val epoch = UnderlayMtuEpoch(1500)
        val before = epoch.snapshot()
        val stillUnknown = epoch.changed(null, null, false)
        assertEquals(before, stillUnknown)
        val wifi = epoch.changed(34L, 1500, true)
        assertTrue(wifi.validated)
        // ConnectivityManager often emits repeated capability callbacks,
        // and those must NOT revoke a healthy TCP/UDP network epoch.
        repeat(8) {
            assertEquals(wifi, epoch.changed(34L, 1500, true))
            assertTrue(epoch.accepts(wifi.generation, 1490))
        }
        val newMtu = epoch.changed(34L, 1400, true)
        assertTrue(newMtu.generation > wifi.generation)
        assertFalse(epoch.accepts(wifi.generation, 1300))
        assertEquals(newMtu, epoch.changed(34L, 1400, true))

        val noInternet = epoch.changed(34L, 1400, false)
        assertFalse(noInternet.validated)
        assertTrue(noInternet.generation > newMtu.generation)
        assertEquals(noInternet, epoch.changed(null, null, false))
        val recovered = epoch.changed(34L, 1400, true)
        assertTrue(recovered.generation > noInternet.generation)
        assertTrue(epoch.accepts(recovered.generation, 1300))
    }

    @Test fun migrationBetweenPhysicalNetworksInvalidatesExactlyOnce() {
        val epoch = UnderlayMtuEpoch(1500)
        val wifi = epoch.changed(1001L, 1500, true)
        val mobile = epoch.changed(1002L, 1500, true)
        assertEquals(wifi.generation + 1L, mobile.generation)
        assertEquals(mobile, epoch.changed(1002L, 1500, true))
        assertFalse(epoch.accepts(wifi.generation, 1000))
    }

    @Test fun unknownNetworkDoesNotGrantAnyTransport() {
        val tracked = UnderlayMtuEpoch(1500)
        assertFalse(tracked.snapshot().validated)
        assertFalse(tracked.accepts(0, 1280))
        val withoutCapability = tracked.changed(
            networkHandle = 100, physicalMtu = 1500,
            internetValidated = false)
        assertFalse(withoutCapability.validated)
        assertFalse(tracked.accepts(withoutCapability.generation, 1000))
    }

    @Test fun changingNetworkOrMtuRevokesOldGeneration() {
        val tracked = UnderlayMtuEpoch(1500)
        val wifi = tracked.changed(
            networkHandle = 101L, physicalMtu = 1500,
            internetValidated = true)
        assertTrue(wifi.validated)
        assertEquals(1500, wifi.effectiveTunMtu)
        assertTrue(tracked.accepts(wifi.generation, 1450))

        val mobile = tracked.changed(
            networkHandle = 202L, physicalMtu = 1350,
            internetValidated = true)
        assertTrue(mobile.validated)
        assertEquals(1350, mobile.effectiveTunMtu)
        assertFalse(tracked.accepts(wifi.generation, 1200))
        assertFalse(tracked.accepts(mobile.generation, 1400))
        assertTrue(tracked.accepts(mobile.generation, 1300))

        val loss = tracked.changed(
            networkHandle = null, physicalMtu = null,
            internetValidated = false)
        assertFalse(loss.validated)
        assertFalse(tracked.accepts(mobile.generation, 500))
    }

    @Test fun linkBelowIpv6MinimumNeverEnablesDualStack() {
        val tracked = UnderlayMtuEpoch(1500)
        val state = tracked.changed(
            networkHandle = 101L, physicalMtu = 1200,
            internetValidated = true)
        assertFalse(state.validated)
        assertNull(state.effectiveTunMtu)
        assertFalse(tracked.accepts(state.generation, 1100))
    }
}
