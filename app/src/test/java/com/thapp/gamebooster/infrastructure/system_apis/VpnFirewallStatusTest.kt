package com.thapp.gamebooster.infrastructure.system_apis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VpnFirewallStatusTest {
    @Test
    fun defaultStatusDoesNotClaimTunnelOrBlockedApps() {
        val status = VpnFirewallStatus()
        assertFalse(status.running)
        assertEquals(0, status.blockedCount)
        assertEquals(0L, status.refusedConnections)
        assertEquals(0L, status.droppedPackets)
    }

    @Test
    fun statusCountsPreserveLegacyInformation() {
        val status = VpnFirewallStatus(
            running = true,
            blockedCount = 2,
            error = null,
            refusedConnections = 8L,
            droppedPackets = 3L,
        )
        assertEquals(8L, status.refusedConnections)
        assertEquals(3L, status.droppedPackets)
    }
}
