package com.thapp.gamebooster.engines.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.core.net.DnsWireCodec
import com.thapp.gamebooster.core.net.IcmpTooBigCodec
import com.thapp.gamebooster.core.net.TcpPacketCodec
import com.thapp.gamebooster.core.net.UdpPacketCodec
import com.thapp.gamebooster.core.net.VpnIngressPreflight
import com.thapp.gamebooster.core.net.VpnTunSourceGuard
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** ARM/device coverage of rejected IPv6 extensions, spoofing and MTU replies.
 * Never opens a VPN, socket, or permission dialog.
 */
@RunWith(AndroidJUnit4::class)
class HybridVpnProtocolEdgeDeviceTest {
    private fun put16(b: ByteBuffer, at: Int, value: Int) {
        b.put(at, (value ushr 8).toByte()); b.put(at + 1, value.toByte())
    }
    private fun u16(b: ByteBuffer, at: Int): Int =
        ((b.get(at).toInt() and 255) shl 8) or (b.get(at + 1).toInt() and 255)
    private fun sum(b: ByteBuffer, start: Int, size: Int, seed: Long = 0L): Long {
        var n = seed
        for (at in start until (start + size) step 2) {
            n += (b.get(at).toLong() and 255L) shl 8
            if (at + 1 < start + size) n += b.get(at + 1).toLong() and 255L
        }
        return n
    }
    private fun checksum(n0: Long): Int {
        var n = n0
        while (n ushr 16 != 0L) n = (n and 65535L) + (n ushr 16)
        return (n.inv() and 65535L).toInt()
    }
    @Test fun ipv6UdpHasMandatoryChecksumAndValidRoundTripOnArm() {
        val raw = ByteBuffer.allocateDirect(128)
        raw.put(0, 0x60); put16(raw, 4, 13)
        raw.put(6, 17); raw.put(7, 64)
        raw.put(8, 0xfd.toByte()); raw.put(23, 2)
        raw.put(24, 0x20); raw.put(25, 1); raw.put(26, 0x0d)
        raw.put(27, 0xb8.toByte()); raw.put(39, 1)
        put16(raw, 40, 49000); put16(raw, 42, 53)
        put16(raw, 44, 13)
        for (i in 0 until 5) raw.put(48 + i, (97 + i).toByte())
        val pseudo = sum(raw, 8, 32, 13 + 17L)
        val check = checksum(sum(raw, 40, 13, pseudo))
        put16(raw, 46, if (check == 0) 65535 else check)
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(raw, 53))
        val key = UdpPacketCodec.FlowKey().from(view)
        val reply = ByteBuffer.allocateDirect(1500)
        val bytes = UdpPacketCodec.encodeReply(
            key, ByteBuffer.wrap(byteArrayOf(1, 2, 3)), reply)
        assertEquals(51, bytes)
        val parsed = UdpPacketCodec.View()
        assertTrue(parsed.parse(reply, bytes))
        assertEquals(53, parsed.sourcePort)
        assertEquals(49000, parsed.destinationPort)
        put16(raw, 46, 0)
        assertFalse(view.parse(raw, 53))
    }
    @Test fun fragmentedAndExtendedPacketsAreNeverClassifiedAsForwardable() {
        val v4 = ByteBuffer.allocateDirect(1500)
        v4.put(0, 0x45); put16(v4, 2, 28)
        v4.put(9, 17); v4.put(6, 0x20)
        assertEquals(VpnIngressPreflight.Result.FRAGMENT,
            VpnIngressPreflight.inspect(v4, 28, 1500))
        val v6 = ByteBuffer.allocateDirect(1500)
        v6.put(0, 0x60); put16(v6, 4, 8)
        v6.put(6, 44)
        assertEquals(VpnIngressPreflight.Result.FRAGMENT,
            VpnIngressPreflight.inspect(v6, 48, 1500))
        for (next in listOf(0, 43, 50, 51, 60, 135, 139, 140)) {
            v6.put(6, next.toByte())
            assertEquals(VpnIngressPreflight.Result.IPV6_EXTENSION,
                VpnIngressPreflight.inspect(v6, 48, 1500))
        }
        v6.put(6, 17)
        assertEquals(VpnIngressPreflight.Result.UDP,
            VpnIngressPreflight.inspect(v6, 48, 1500))
        assertEquals(VpnIngressPreflight.Result.MALFORMED,
            VpnIngressPreflight.inspect(v6, 49, 1500))
    }
    @Test fun mtuTooBigProducesIpv4AndIpv6ControlMessages() {
        val v4Key = TcpPacketCodec.FlowKey(
            4, 0, 0x08080808, 0, 0x0a000002, 443, 51000)
        val v4 = ByteBuffer.allocateDirect(1500)
        val v4size = TcpPacketCodec.reply(v4Key, 5, 0, TcpPacketCodec.ACK,
            4096, ByteBuffer.allocate(1360), v4)
        assertEquals(1400, v4size)
        assertEquals(VpnIngressPreflight.Result.TOO_BIG,
            VpnIngressPreflight.inspect(v4, v4size, 1280))
        val v4reply = ByteBuffer.allocateDirect(1280)
        val v4written = IcmpTooBigCodec.encode(v4, v4size, 1280, v4reply)
        assertEquals(56, v4written)
        assertEquals(3, v4reply.get(20).toInt() and 255)
        assertEquals(4, v4reply.get(21).toInt() and 255)
        val v6Key = TcpPacketCodec.FlowKey(
            6, 0x20010db800000000L, 1, 0xfd00000000000000UL.toLong(),
            2, 443, 51001)
        val v6 = ByteBuffer.allocateDirect(1500)
        val v6size = TcpPacketCodec.reply(v6Key, 5, 0, TcpPacketCodec.ACK,
            4096, ByteBuffer.allocate(1350), v6)
        assertEquals(1410, v6size)
        assertEquals(VpnIngressPreflight.Result.TOO_BIG,
            VpnIngressPreflight.inspect(v6, v6size, 1280))
        val v6reply = ByteBuffer.allocateDirect(1280)
        assertEquals(1280, IcmpTooBigCodec.encode(v6, v6size, 1280, v6reply))
        assertEquals(58, v6reply.get(6).toInt() and 255)
        assertEquals(2, v6reply.get(40).toInt() and 255)
    }
    @Test fun exactTunSourceAddressIsRequiredForBothIpFamilies() {
        val ipv4 = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
        val ipv6 = ByteArray(16).also { it[0] = 0xfd.toByte(); it[15] = 1 }
        val guard = VpnTunSourceGuard(ipv4, ipv6)
        val v4 = ByteBuffer.allocateDirect(64)
        v4.put(0, 0x45)
        for (i in 0..3) v4.put(12 + i, ipv4[i])
        assertTrue(guard.accepts(v4, 20))
        v4.put(15, 2)
        assertFalse(guard.accepts(v4, 20))
        val v6 = ByteBuffer.allocateDirect(64)
        v6.put(0, 0x60)
        for (i in 0 until 16) v6.put(8 + i, ipv6[i])
        assertTrue(guard.accepts(v6, 40))
        v6.put(23, 2)
        assertFalse(guard.accepts(v6, 40))
    }
    @Test fun dnsAaaaNxDomainCanBeEncodedOnDevice() {
        val wire = byteArrayOf(
            7, 101, 120, 97, 109, 112, 108, 101,
            3, 99, 111, 109, 0, 0, 28, 0, 1)
        val query = DnsWireCodec.Question(
            transactionId = 8080, name = "example.com", qType = 28,
            wireQuestion = wire, recursionDesired = true, cacheEligible = true)
        val reply = ByteBuffer.allocateDirect(512)
        val count = DnsWireCodec.writeNxDomain(query, reply)
        assertEquals(12 + wire.size, count)
        assertTrue(DnsWireCodec.matchesReply(query, reply, 0, count))
        assertEquals(3, reply.get(3).toInt() and 15)
    }
}
