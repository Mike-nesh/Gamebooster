package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnIngressPreflightTest {
    private fun ipv4(proto: Int = 17, size: Int = 28): ByteBuffer =
        ByteBuffer.allocate(1500).also { b ->
            b.put(0, 0x45)
            b.put(2, (size ushr 8).toByte())
            b.put(3, size.toByte())
            b.put(9, proto.toByte())
        }

    private fun ipv6(proto: Int = 17, size: Int = 48): ByteBuffer =
        ByteBuffer.allocate(1500).also { b ->
            b.put(0, 0x60)
            b.put(4, ((size - 40) ushr 8).toByte())
            b.put(5, (size - 40).toByte())
            b.put(6, proto.toByte())
        }

    @Test fun acceptsOnlyPlainIpv4AndIpv6TcpUdp() {
        assertEquals(VpnIngressPreflight.Result.UDP,
            VpnIngressPreflight.inspect(ipv4(), 28, 1500))
        assertEquals(VpnIngressPreflight.Result.TCP,
            VpnIngressPreflight.inspect(ipv4(6, 40), 40, 1500))
        assertEquals(VpnIngressPreflight.Result.UDP,
            VpnIngressPreflight.inspect(ipv6(), 48, 1500))
        assertEquals(VpnIngressPreflight.Result.TCP,
            VpnIngressPreflight.inspect(ipv6(6, 60), 60, 1500))
    }

    @Test fun fragmentsAndUnimplementedIpv6ExtensionsAreExplicitlyRejected() {
        val v4 = ipv4()
        v4.put(6, 0x20)
        assertEquals(VpnIngressPreflight.Result.FRAGMENT,
            VpnIngressPreflight.inspect(v4, 28, 1500))

        val v6 = ipv6(44)
        assertEquals(VpnIngressPreflight.Result.FRAGMENT,
            VpnIngressPreflight.inspect(v6, 48, 1500))
        for (next in listOf(0, 43, 50, 51, 60, 135, 139, 140)) {
            assertEquals(VpnIngressPreflight.Result.IPV6_EXTENSION,
                VpnIngressPreflight.inspect(ipv6(next), 48, 1500))
        }
    }

    @Test fun unsupportedProtocolsAreNotMisclassifiedAsTransportTraffic() {
        assertEquals(VpnIngressPreflight.Result.UNSUPPORTED_PROTOCOL,
            VpnIngressPreflight.inspect(ipv4(1), 28, 1500))
        assertEquals(VpnIngressPreflight.Result.UNSUPPORTED_PROTOCOL,
            VpnIngressPreflight.inspect(ipv6(58), 48, 1500))
    }

    @Test fun oversizedPacketsAreReportedOnlyAfterHeaderValidation() {
        assertEquals(VpnIngressPreflight.Result.TOO_BIG,
            VpnIngressPreflight.inspect(ipv4(17, 1300), 1300, 1280))
        assertEquals(VpnIngressPreflight.Result.TOO_BIG,
            VpnIngressPreflight.inspect(ipv6(17, 1300), 1300, 1280))
        assertEquals(VpnIngressPreflight.Result.MALFORMED,
            VpnIngressPreflight.inspect(ipv4(17, 1300), 1299, 1280))
    }

    @Test fun invalidAndTruncatedPacketsNeverReachRelayClassification() {
        assertEquals(VpnIngressPreflight.Result.MALFORMED,
            VpnIngressPreflight.inspect(ByteBuffer.allocate(10), 10, 1500))
        assertEquals(VpnIngressPreflight.Result.MALFORMED,
            VpnIngressPreflight.inspect(ipv4(17, 28), 29, 1500))
        assertEquals(VpnIngressPreflight.Result.MALFORMED,
            VpnIngressPreflight.inspect(ipv6(17, 48), 47, 1500))
        val jumbo = ipv6(17, 48)
        jumbo.put(4, 0)
        jumbo.put(5, 0)
        assertEquals(VpnIngressPreflight.Result.MALFORMED,
            VpnIngressPreflight.inspect(jumbo, 48, 1500))
    }

    @Test fun randomMalformedFramesNeverThrowOrEscapeBounds() {
        val rng = Random(0x1008)
        val buffer = ByteBuffer.allocate(1500)
        repeat(4_000) {
            val raw = ByteArray(1500)
            rng.nextBytes(raw)
            buffer.clear()
            buffer.put(raw)
            buffer.clear()
            val length = rng.nextInt(0, 1550)
            val result = VpnIngressPreflight.inspect(buffer, length, 1500)
            assertTrue(result in VpnIngressPreflight.Result.entries)
        }
    }
}
