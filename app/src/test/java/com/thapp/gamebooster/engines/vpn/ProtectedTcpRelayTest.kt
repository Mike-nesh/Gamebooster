package com.thapp.gamebooster.engines.vpn

import com.thapp.gamebooster.engines.vpn.relay.ProtectedTcpRelay
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Default production-denied transport test: never creates a SocketChannel,
 * never sends network traffic, and does not need an Android device.
 */
class ProtectedTcpRelayTest {
    @Test fun defaultSafetyGateDoesNotOpenAnySocket() {
        var protectCalls = 0
        var replyCalls = 0
        val relay = ProtectedTcpRelay(
            protectSocket = {
                protectCalls++
                true
            },
            offerTunReply = { _, _ ->
                replyCalls++
                true
            },
        )
        try {
            assertFalse(relay.start())
            assertFalse(relay.offerTunPacket(ByteBuffer.allocateDirect(100), 40))
            val stats = relay.snapshot()
            assertFalse(stats.active)
            assertEquals(0, stats.connections)
            assertEquals(0L, stats.opened)
            assertEquals(0L, stats.upstreamBytes)
            assertEquals(0L, stats.downstreamBytes)
            assertEquals(0, protectCalls)
            assertEquals(0, replyCalls)
        } finally {
            relay.close()
            relay.close()
        }
        assertFalse(relay.start())
    }
}
