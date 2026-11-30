package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM fixtures; no Android/Root/ADB/sockets are opened. */
class TcpPacketCodecTest {
    private val nothing = ByteBuffer.allocate(0)

    private val reversedV4 = TcpPacketCodec.FlowKey(
        version = 4, sourceHigh = 0L, sourceLow = 0x08080808L,
        destinationHigh = 0L, destinationLow = 0x0a000002L,
        sourcePort = 443, destinationPort = 42001,
    )

    private val reversedV6 = TcpPacketCodec.FlowKey(
        version = 6,
        sourceHigh = 0x20010db800000000L, sourceLow = 0x0000000000000001L,
        destinationHigh = 0xfd00000000000000UL.toLong(),
        destinationLow = 0x0000000000000002L,
        sourcePort = 443, destinationPort = 42001,
    )

    private fun clientSegment(
        key: TcpPacketCodec.FlowKey,
        seq: Long,
        ack: Long = 0L,
        flags: Int,
        payload: ByteBuffer = nothing,
        mss: Int = 1200,
    ): Pair<ByteBuffer, Int> {
        val destination = ByteBuffer.allocateDirect(1500)
        val written = TcpPacketCodec.reply(
            key, seq, ack, flags, 4096, payload, destination,
            synMss = if (flags and TcpPacketCodec.SYN != 0) mss else 0,
        )
        assertTrue(written > 0)
        return destination to written
    }

    @Test fun ipv4SynParsesOptionsAndReverseAcknowledgement() {
        val (syn, bytes) = clientSegment(reversedV4, seq = 15L,
            flags = TcpPacketCodec.SYN)
        val v = TcpPacketCodec.View()
        assertTrue(v.parse(syn, bytes))
        assertEquals(4, v.version)
        assertEquals(42001, v.sourcePort)
        assertEquals(443, v.destinationPort)
        assertEquals(1200, v.mss)
        assertEquals(15L, v.seq)
        assertEquals(0, v.payloadLength)
        val key = TcpPacketCodec.keyOf(v)
        assertEquals("8.8.8.8", key.remoteAddress().hostAddress)

        val response = ByteBuffer.allocateDirect(1500)
        val responseSize = TcpPacketCodec.reply(
            key, 989L, TcpPacketCodec.increment(v.seq, 1),
            TcpPacketCodec.SYN or TcpPacketCodec.ACK, 4096,
            nothing, response, synMss = 1200,
        )
        assertEquals(44, responseSize)
        val result = TcpPacketCodec.View()
        assertTrue(result.parse(response, responseSize))
        assertEquals(443, result.sourcePort)
        assertEquals(42001, result.destinationPort)
        assertEquals(16L, result.ack)
    }

    @Test fun ipv6PayloadHasValidMandatoryTcpChecksum() {
        val payload = ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4, 5, 6))
        val (segment, length) = clientSegment(
            reversedV6, 100L, 40L,
            TcpPacketCodec.ACK or TcpPacketCodec.PSH, payload,
        )
        assertEquals(66, length)
        val v = TcpPacketCodec.View()
        assertTrue(v.parse(segment, length))
        assertEquals(6, v.version)
        assertEquals(6, v.payloadLength)
        assertEquals(100L, v.seq)
        assertEquals(40L, v.ack)

        val checksumAt = 40 + 16
        segment.put(checksumAt, (segment.get(checksumAt).toInt() xor 1).toByte())
        assertFalse(v.parse(segment, length))
    }

    @Test fun ipv4FragmentAndUnknownIpv6ExtensionsFailClosed() {
        val (v4, v4Length) = clientSegment(reversedV4, 10L,
            flags = TcpPacketCodec.SYN)
        // More Fragments is not a complete transport segment.
        v4.put(6, 0x20)
        assertFalse(TcpPacketCodec.View().parse(v4, v4Length))

        val (v6, v6Length) = clientSegment(reversedV6, 10L,
            flags = TcpPacketCodec.SYN)
        v6.put(6, 44) // IPv6 Fragment header, no speculative parsing.
        assertFalse(TcpPacketCodec.View().parse(v6, v6Length))
    }

    @Test fun oversizedReplyAndOutOfOrderSequenceAreRejectedOrBounded() {
        val (incoming, length) = clientSegment(
            reversedV4, seq = 0xffff_fffeL, flags = TcpPacketCodec.SYN)
        val v = TcpPacketCodec.View()
        assertTrue(v.parse(incoming, length))
        assertEquals(0xffff_ffffL, TcpPacketCodec.increment(v.seq, 1))
        assertEquals(0L, TcpPacketCodec.increment(v.seq, 2))
        assertTrue(TcpPacketCodec.afterOrEqual(0L, 0xffff_fffeL))
        assertFalse(TcpPacketCodec.afterOrEqual(0xffff_fffeL, 0L))

        val out = ByteBuffer.allocateDirect(1500)
        val big = ByteBuffer.allocateDirect(1500)
        big.limit(1460)
        assertEquals(0, TcpPacketCodec.reply(
            TcpPacketCodec.keyOf(v), 123L, 0L,
            TcpPacketCodec.ACK, 0, big, out, mtu = 1280))
    }
}
