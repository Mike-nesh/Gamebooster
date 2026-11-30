package com.thapp.gamebooster.engines.vpn

import com.thapp.gamebooster.engines.vpn.relay.ProtectedUdpRelay
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Offline fail-closed regression. No sockets or VPN are opened. */
class ProtectedUdpRelayTest {
    @Test fun defaultGateNeverOpensSelectorOrSendsDatagrams() {
        var attemptedProtect = 0
        var attemptedReply = 0
        val relay = ProtectedUdpRelay(
            protectSocket = {
                attemptedProtect++
                true
            },
            offerTunReply = { _, _ ->
                attemptedReply++
                true
            },
        )
        try {
            assertFalse(relay.start())
            assertFalse(relay.offerTunPacket(ByteBuffer.allocateDirect(100), 40))
            val counters = relay.snapshot()
            assertFalse(counters.running)
            assertEquals(0, counters.activeFlows)
            assertEquals(0L, counters.forwardedDatagrams)
            assertEquals(0L, counters.receivedDatagrams)
            assertEquals(0, attemptedProtect)
            assertEquals(0, attemptedReply)
        } finally {
            relay.close()
            relay.close()
        }
        assertFalse(relay.start())
    }
}
