package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Byte-level IPv4/IPv6 error-packet fixtures; drafted, not executed.
 * No real network, Android device or native process is opened.
 */
class IcmpTooBigCodecTest {
    private fun word(b: ByteBuffer, at: Int): Int =
        ((b.get(at).toInt() and 255) shl 8) or
            (b.get(at + 1).toInt() and 255)

    private fun put16(b: ByteBuffer, at: Int, value: Int) {
        b.put(at, (value ushr 8).toByte())
        b.put(at + 1, value.toByte())
    }

    private fun sum(b: ByteBuffer, at: Int, bytes: Int, initial: Long = 0): Long {
        var result = initial
        var offset = at
        while (offset + 1 < at + bytes) {
            result += word(b, offset)
            offset += 2
        }
        if (offset < at + bytes)
            result += (b.get(offset).toLong() and 255L) shl 8
        return result
    }

    private fun validChecksum(b: ByteBuffer, at: Int, size: Int, seed: Long = 0): Boolean {
        var result = sum(b, at, size, seed)
        while (result ushr 16 != 0L)
            result = (result and 65535L) + (result ushr 16)
        return result == 65535L
    }

    /** App 10.0.0.2 -> remote 8.8.8.8, 1400-byte DF/TCP datagram. */
    private fun original4(): Pair<ByteBuffer, Int> {
        val key = TcpPacketCodec.FlowKey(
            version = 4, sourceHigh = 0, sourceLow = 0x08080808L,
            destinationHigh = 0, destinationLow = 0x0a000002L,
            sourcePort = 443, destinationPort = 50000,
        )
        val output = ByteBuffer.allocateDirect(1500)
        val bytes = TcpPacketCodec.reply(
            key, 5L, 0L, TcpPacketCodec.ACK, 4096,
            ByteBuffer.allocate(1360), output)
        assertEquals(1400, bytes)
        return output to bytes
    }

    /** App ULA fd00::2 -> remote 2001:db8::1, 1410-byte IPv6/TCP. */
    private fun original6(): Pair<ByteBuffer, Int> {
        val key = TcpPacketCodec.FlowKey(
            version = 6,
            sourceHigh = 0x20010db800000000L, sourceLow = 1L,
            destinationHigh = 0xfd00000000000000UL.toLong(),
            destinationLow = 2L, sourcePort = 443, destinationPort = 51000,
        )
        val output = ByteBuffer.allocateDirect(1500)
        val bytes = TcpPacketCodec.reply(
            key, 5L, 0L, TcpPacketCodec.ACK, 4096,
            ByteBuffer.allocate(1350), output)
        assertEquals(1410, bytes)
        return output to bytes
    }

    @Test fun ipv4DfCreatesType3Code4WithQuotedOriginalHeader() {
        val (packet, bytes) = original4()
        val reply = ByteBuffer.allocateDirect(1280)
        val written = IcmpTooBigCodec.encode(packet, bytes, 1280, reply)
        assertEquals(56, written) // IP20 + ICMP8 + original IP20+8
        assertEquals(4, (reply.get(0).toInt() ushr 4) and 15)
        assertEquals(1, reply.get(9).toInt() and 255)
        assertEquals(3, reply.get(20).toInt() and 255)
        assertEquals(4, reply.get(21).toInt() and 255)
        assertEquals(1280, word(reply, 26))
        assertTrue(validChecksum(reply, 0, 20))
        assertTrue(validChecksum(reply, 20, 36))
        assertEquals(8, reply.get(12).toInt() and 255)
        assertEquals(10, reply.get(16).toInt() and 255)
        for (i in 0 until 28) assertEquals(packet.get(i), reply.get(28 + i))
    }

    @Test fun ipv6CreatesType2WithLengthAndPseudoheaderChecksum() {
        val (packet, bytes) = original6()
        val reply = ByteBuffer.allocateDirect(1280)
        val written = IcmpTooBigCodec.encode(packet, bytes, 1280, reply)
        assertEquals(1280, written)
        assertEquals(6, (reply.get(0).toInt() ushr 4) and 15)
        assertEquals(58, reply.get(6).toInt() and 255)
        assertEquals(2, reply.get(40).toInt() and 255)
        assertEquals(0, reply.get(41).toInt() and 255)
        assertEquals(1240, word(reply, 4))
        assertEquals(0, word(reply, 44))
        assertEquals(1280, word(reply, 46))
        val checksumSeed = sum(reply, 8, 32, 1240L + 58L)
        assertTrue(validChecksum(reply, 40, 1240, checksumSeed))
        assertEquals(0xfd.toByte(), reply.get(24)) // original app destination
        assertEquals(0x20.toByte(), reply.get(8)) // remote response source
        for (i in 0 until 80) assertEquals(packet.get(i), reply.get(48 + i))
    }

    @Test fun corruptTransportChecksumCannotTriggerSpoofedIcmp() {
        val (ipv4, size4) = original4()
        ipv4.put(100, (ipv4.get(100).toInt() xor 1).toByte())
        assertEquals(0, IcmpTooBigCodec.encode(
            ipv4, size4, 1280, ByteBuffer.allocateDirect(1280)))

        val (ipv6, size6) = original6()
        ipv6.put(100, (ipv6.get(100).toInt() xor 1).toByte())
        assertEquals(0, IcmpTooBigCodec.encode(
            ipv6, size6, 1280, ByteBuffer.allocateDirect(1280)))
    }

    @Test fun dfMissingSmallPacketsOrUntrustedFamiliesNeverGenerateIcmp() {
        val (packet, bytes) = original4()
        val out = ByteBuffer.allocateDirect(1280)
        assertEquals(0, IcmpTooBigCodec.encode(packet, bytes, 1500, out))
        // Turn off DF and fix original IPv4 checksum.
        put16(packet, 6, 0)
        put16(packet, 10, 0)
        var total = sum(packet, 0, 20)
        while (total ushr 16 != 0L)
            total = (total and 65535L) + (total ushr 16)
        put16(packet, 10, (total.inv() and 65535L).toInt())
        assertEquals(0, IcmpTooBigCodec.encode(packet, bytes, 1280, out))
        assertEquals(0, IcmpTooBigCodec.encode(packet, bytes, 0, out))
        assertEquals(0, IcmpTooBigCodec.encode(packet, 18, 1280, out))

        val (ipv6, ipv6Size) = original6()
        ipv6.put(8, 0xff.toByte()) // forged multicast source
        assertEquals(0, IcmpTooBigCodec.encode(
            ipv6, ipv6Size, 1280, out))
    }
}
