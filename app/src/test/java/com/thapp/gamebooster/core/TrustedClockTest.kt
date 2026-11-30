package com.thapp.gamebooster.core

import com.thapp.gamebooster.core.time.ElapsedRealtimeAnchor
import com.thapp.gamebooster.core.time.NtpSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class TrustedClockTest {

    @Test
    fun `anchor computes accurate forward time using elapsedRealtime delta`() {
        val anchor = ElapsedRealtimeAnchor()
        val baseNetworkTime = 1_710_000_000_000L
        val baseElapsed = 50_000L

        anchor.anchorFromNtp(
            NtpSample(
                serverHost = "time.google.com",
                networkTimeMillis = baseNetworkTime,
                elapsedRealtimeMillis = baseElapsed,
                roundTripMillis = 25L,
            ),
        )

        val computed = anchor.nowTrustedMillis(currentElapsedRealtimeMillis = baseElapsed + 120_000L)
        assertNotNull(computed)
        assertEquals(baseNetworkTime + 120_000L, computed)
    }

    @Test
    fun `anchor invalidates if elapsedRealtime goes backwards after reboot`() {
        val anchor = ElapsedRealtimeAnchor()
        anchor.updateManualAnchor(
            networkTimeMillis = 1_710_000_000_000L,
            elapsedRealtimeMillis = 500_000L,
        )

        val computedAfterReboot = anchor.nowTrustedMillis(currentElapsedRealtimeMillis = 10_000L)
        assertNull(computedAfterReboot)
    }
}
