package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM fixtures, without Android, VPN permissions, sockets or network. */
class UdpPacketCodecTest {
    private fun u16(buffer: ByteBuffer, at: Int): Int =
        ((buffer.get(at).toInt() and 255) shl 8) or
            (buffer.get(at + 1).toInt() and 255)

    private fun put16(buffer: ByteBuffer, at: Int, value: Int) {
        buffer.put(at, (value ushr 8).toByte())
        buffer.put(at + 1, value.toByte())
    }

    private fun sum(
        buffer: ByteBuffer, start: Int, length: Int, initial: Long = 0L,
    ): Long {
        var n = initial
        var at = start
        while (at + 1 < start + length) {
            n += u16(buffer, at).toLong()
            at += 2
        }
        if (at < start + length) {
            n += (buffer.get(at).toInt() and 255).toLong() shl 8
        }
        return n
    }

    private fun folded(value: Long): Int {
        var n = value
        while (n ushr 16 != 0L) n = (n and 65535L) + (n ushr 16)
        return (n.inv() and 65535L).toInt()
    }

    private fun ipv4Request(): Pair<ByteBuffer, Int> {
        val length = 33
        val b = ByteBuffer.allocateDirect(128)
        b.put(0, 0x45.toByte())
        put16(b, 2, length)
        put16(b, 6, 0x4000)
        b.put(8, 64)
        b.put(9, 17)
        b.put(12, 10); b.put(13, 10)
        b.put(14, 1); b.put(15, 2)
        b.put(16, 8); b.put(17, 8)
        b.put(18, 8); b.put(19, 8)
        put16(b, 10, folded(sum(b, 0, 20)))
        put16(b, 20, 41000)
        put16(b, 22, 53)
        put16(b, 24, 13)
        put16(b, 26, 0) // legal missing checksum in IPv4
        for (i in 0 until 5) b.put(28 + i, (65 + i).toByte())
        return b to length
    }

    private fun ipv6Request(): Pair<ByteBuffer, Int> {
        val length = 40 + 8 + 5
        val b = ByteBuffer.allocateDirect(128)
        b.put(0, 0x60.toByte())
        put16(b, 4, 13)
        b.put(6, 17)
        b.put(7, 64)
        b.put(8, 0xfd.toByte())
        b.put(23, 2)
        b.put(24, 0x20)
        b.put(25, 0x01)
        b.put(26, 0x0d)
        b.put(27, 0xb8.toByte())
        b.put(39, 1)
        put16(b, 40, 49000)
        put16(b, 42, 53)
        put16(b, 44, 13)
        put16(b, 46, 0)
        for (i in 0 until 5) b.put(48 + i, (97 + i).toByte())
        val pseudo = sum(b, 8, 32, 13 + 17L)
        val checksum = folded(sum(b, 40, 13, pseudo))
        put16(b, 46, if (checksum == 0) 65535 else checksum)
        return b to length
    }

    @Test fun ipv4ReversesPortsAndAddressesAndWritesCorrectChecksums() {
        val (raw, length) = ipv4Request()
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(raw, length))
        assertEquals(5, view.payloadLength)
        val key = UdpPacketCodec.FlowKey().from(view).frozen()
        assertEquals("8.8.8.8", key.remoteAddress().hostAddress)

        val encoded = ByteBuffer.allocateDirect(1500)
        val replyLength = UdpPacketCodec.encodeReply(
            key, ByteBuffer.wrap(byteArrayOf(9, 8, 7)), encoded)
        assertEquals(31, replyLength)
        assertEquals(0, folded(sum(encoded, 0, 20)))
        val parsedReply = UdpPacketCodec.View()
        assertTrue(parsedReply.parse(encoded, replyLength))
        assertEquals(53, parsedReply.sourcePort)
        assertEquals(41000, parsedReply.destinationPort)
        assertEquals(3, parsedReply.payloadLength)
    }

    @Test fun ipv6HasMandatoryUdpChecksumAndProperReversePseudoheader() {
        val (raw, length) = ipv6Request()
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(raw, length))
        val key = UdpPacketCodec.FlowKey().from(view)
        assertEquals(53, key.destinationPort)
        assertTrue(key.remoteAddress().hostAddress.contains(":"))

        val out = ByteBuffer.allocateDirect(1500)
        val bytes = UdpPacketCodec.encodeReply(
            key, ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)), out)
        assertEquals(52, bytes)
        val response = UdpPacketCodec.View()
        assertTrue(response.parse(out, bytes))
        assertEquals(53, response.sourcePort)
        assertEquals(49000, response.destinationPort)

        // A zero UDP checksum is illegal in IPv6.
        put16(raw, 46, 0)
        assertFalse(view.parse(raw, length))
    }

    @Test fun exactIpLengthRejectsTrailingBytesForBothFamilies() {
        val (v4, n4) = ipv4Request()
        val (v6, n6) = ipv6Request()
        assertTrue(UdpPacketCodec.View().parse(v4, n4))
        assertTrue(UdpPacketCodec.View().parse(v6, n6))
        // TUN provides raw IP packets, not Ethernet frames. Unaccounted
        // trailing bytes must never be interpreted as a valid UDP datagram.
        v4.put(n4, 0x7f.toByte())
        v6.put(n6, 0x7f.toByte())
        assertFalse(UdpPacketCodec.View().parse(v4, n4 + 1))
        assertFalse(UdpPacketCodec.View().parse(v6, n6 + 1))
        // A normal packet following a malformed one must still be accepted.
        assertTrue(UdpPacketCodec.View().parse(v4, n4))
        assertTrue(UdpPacketCodec.View().parse(v6, n6))
    }

    @Test fun fragmentsUnknownExtensionsAndMulticastNeverBecomeFlows() {
        val (v4, v4Size) = ipv4Request()
        put16(v4, 6, 0x2000)
        assertFalse(UdpPacketCodec.View().parse(v4, v4Size))

        val (v6, v6Size) = ipv6Request()
        v6.put(6, 44) // IPv6 fragment extension, not UDP
        assertFalse(UdpPacketCodec.View().parse(v6, v6Size))
        v6.put(6, 17)
        v6.put(24, 0xff.toByte()) // multicast
        assertFalse(UdpPacketCodec.View().parse(v6, v6Size))
    }

    @Test fun tamperedChecksumIsRejectedAndMtuBoundsAreEnforced() {
        val (v6, size) = ipv6Request()
        v6.put(50, (v6.get(50).toInt() xor 1).toByte())
        assertFalse(UdpPacketCodec.View().parse(v6, size))
        val (valid, validLen) = ipv4Request()
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(valid, validLen))
        val out = ByteBuffer.allocateDirect(1500)
        val huge = ByteBuffer.allocateDirect(1500)
        huge.limit(1400)
        assertEquals(0, UdpPacketCodec.encodeReply(
            UdpPacketCodec.FlowKey().from(view), huge, out, mtu = 1280))
    }

    @Test fun reusableLookupAndFrozenKeysRemainEqualOnlyForSameFiveTuple() {
        val (raw, length) = ipv4Request()
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(raw, length))
        val mutable = UdpPacketCodec.FlowKey().from(view)
        val stored = mutable.frozen()
        assertEquals(stored, mutable)
        assertEquals(stored.hashCode(), mutable.hashCode())
        val map = hashMapOf(stored to 7)
        assertEquals(7, map[mutable])
        val (different, changedLen) = ipv4Request()
        put16(different, 22, 443)
        assertTrue(view.parse(different, changedLen))
        mutable.from(view)
        assertFalse(stored == mutable)
        assertEquals(7, map[stored])
    }
}
