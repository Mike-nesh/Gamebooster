package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer

/**
 * RFC 1191 IPv4 ICMP Destination Unreachable / Fragmentation Needed,
 * and RFC 8201 ICMPv6 Packet Too Big, constructed locally in response to
 * an OVERSIZED, well-formed TUN TCP/UDP datagram.
 *
 * Neither route ICMP errors coming from the Internet nor arbitrary echo
 * traffic is implemented here. Unsupported original packets return 0.
 * This code never fragments IP or uses raw sockets.
 */
object IcmpTooBigCodec {
    const val MAX_OUTPUT_BYTES = 1280
    private const val IPV4 = 4
    private const val IPV6 = 6
    private const val ICMPV4 = 1
    private const val ICMPV6 = 58
    private const val TCP = 6
    private const val UDP = 17
    private const val NO_ERROR = 0

    /**
     * Returns bytes written to [output] or 0 for unsupported/inapplicable
     * input. Position=0, limit=length on successful completion.
     *
     * [mtu] is a verified path MTU; never guess 1500 if no link data is
     * available. IPv4 PTB requires Don't Fragment. IPv6 PTB requires that
     * the original, unfragmented datagram uses TCP/UDP directly.
     */
    fun encode(
        original: ByteBuffer,
        length: Int,
        mtu: Int,
        output: ByteBuffer,
    ): Int {
        if (length < 40 || length > PathMtuPolicy.MAX_TUN_MTU ||
            length > original.limit() || output.capacity() < 56) return NO_ERROR
        // Never reflect a malformed TCP/UDP packet back as a forged
        // ICMP control message. This exceptional path may allocate one
        // parser object; it is not part of the per-packet hot loop.
        if (!validTransport(original, length)) return NO_ERROR
        val family = u8(original, 0) ushr 4
        if (family == IPV4) return encodeV4(original, length, mtu, output)
        if (family == IPV6) return encodeV6(original, length, mtu, output)
        return NO_ERROR
    }

    private fun validTransport(original: ByteBuffer, length: Int): Boolean {
        if (length < 1) return false
        val family = u8(original, 0) ushr 4
        if (family != IPV4 && family != IPV6) return false
        val protocolOffset = if (family == IPV4) 9 else 6
        if (length <= protocolOffset) return false
        return when (u8(original, protocolOffset)) {
            TCP -> TcpPacketCodec.View().parse(original, length)
            UDP -> UdpPacketCodec.View().parse(original, length)
            else -> false
        }
    }

    private fun encodeV4(
        src: ByteBuffer, length: Int, mtu: Int, dst: ByteBuffer,
    ): Int {
        if (mtu !in PathMtuPolicy.IPV4_MIN_RELAY_MTU..
            PathMtuPolicy.MAX_TUN_MTU) return 0
        val header = (u8(src, 0) and 15) * 4
        if (header !in 20..60 || length < header + 8) return 0
        val total = u16(src, 2)
        if (total != length || total <= mtu) return 0
        if (u8(src, 9) != TCP && u8(src, 9) != UDP) return 0
        // DF set, MF clear, offset zero; otherwise PTB is inapplicable.
        if ((u16(src, 6) and 0xE000) != 0x4000 ||
            (u16(src, 6) and 0x1FFF) != 0) return 0
        if (checksum(src, 0, header, 0L) != 0) return 0
        if (!unicastV4(src, 12) || !unicastV4(src, 16)) return 0

        // Include the full original IPv4 header plus 8 payload bytes
        // (the RFC-mandated transport quotation), without huge allocations.
        val quoted = header + 8
        val totalReply = 20 + 8 + quoted
        if (totalReply > dst.capacity() || totalReply > mtu ||
            totalReply > MAX_OUTPUT_BYTES) return 0
        dst.clear()
        dst.put(0, 0x45.toByte())
        dst.put(1, 0)
        put16(dst, 2, totalReply)
        put16(dst, 4, 0)
        put16(dst, 6, 0x4000)
        dst.put(8, 64)
        dst.put(9, ICMPV4.toByte())
        put16(dst, 10, 0)
        for (i in 0 until 4) {
            dst.put(12 + i, src.get(16 + i))
            dst.put(16 + i, src.get(12 + i))
        }
        dst.put(20, 3) // Destination Unreachable
        dst.put(21, 4) // Fragmentation Needed
        put16(dst, 22, 0)
        put16(dst, 24, 0) // Reserved
        put16(dst, 26, mtu) // Next-hop MTU in network order
        for (i in 0 until quoted) dst.put(28 + i, src.get(i))
        put16(dst, 22, checksum(dst, 20, 8 + quoted, 0))
        put16(dst, 10, checksum(dst, 0, 20, 0))
        dst.position(0)
        dst.limit(totalReply)
        return totalReply
    }

    private fun encodeV6(
        src: ByteBuffer, length: Int, mtu: Int, dst: ByteBuffer,
    ): Int {
        if (mtu !in PathMtuPolicy.IPV6_MIN_MTU..
            PathMtuPolicy.MAX_TUN_MTU || length < 60) return 0
        val payloadLength = u16(src, 4)
        if (40 + payloadLength != length || length <= mtu ||
            (u8(src, 6) != TCP && u8(src, 6) != UDP)) return 0
        if (!unicastV6(src, 8) || !unicastV6(src, 24)) return 0

        val header = 40
        val quote = minOf(length, MAX_OUTPUT_BYTES - header - 8,
            dst.capacity() - header - 8, mtu - header - 8)
        if (quote < 48) return 0 // IPv6 header and 8 transport bytes
        val icmpLength = 8 + quote
        val totalReply = header + icmpLength
        dst.clear()
        dst.put(0, 0x60.toByte())
        dst.put(1, 0)
        dst.put(2, 0)
        dst.put(3, 0)
        put16(dst, 4, icmpLength)
        dst.put(6, ICMPV6.toByte())
        dst.put(7, 64)
        for (i in 0 until 16) {
            dst.put(8 + i, src.get(24 + i))
            dst.put(24 + i, src.get(8 + i))
        }
        dst.put(40, 2) // Packet Too Big
        dst.put(41, 0)
        put16(dst, 42, 0)
        put32(dst, 44, mtu.toLong())
        for (i in 0 until quote) dst.put(48 + i, src.get(i))
        val pseudo = sumWords(dst, 8, 32, icmpLength.toLong() + ICMPV6)
        put16(dst, 42, checksum(dst, 40, icmpLength, pseudo))
        dst.position(0)
        dst.limit(totalReply)
        return totalReply
    }

    private fun unicastV4(packet: ByteBuffer, at: Int): Boolean {
        val one = u8(packet, at)
        val two = u8(packet, at + 1)
        return one in 1..223 && one != 127 &&
            !(one == 169 && two == 254)
    }

    private fun unicastV6(packet: ByteBuffer, at: Int): Boolean {
        val first = u8(packet, at)
        val second = u8(packet, at + 1)
        if (first == 0xff || (first == 0xfe && (second and 0xc0) == 0x80))
            return false
        var nonzero = 0
        for (i in 0 until 16) nonzero = nonzero or u8(packet, at + i)
        if (nonzero == 0) return false
        var prefixZero = true
        for (i in 0 until 15) if (u8(packet, at + i) != 0) prefixZero = false
        return !(prefixZero && u8(packet, at + 15) == 1)
    }

    private fun u8(b: ByteBuffer, at: Int): Int = b.get(at).toInt() and 255
    private fun u16(b: ByteBuffer, at: Int): Int =
        (u8(b, at) shl 8) or u8(b, at + 1)
    private fun put16(b: ByteBuffer, at: Int, n: Int) {
        b.put(at, (n ushr 8).toByte())
        b.put(at + 1, n.toByte())
    }
    private fun put32(b: ByteBuffer, at: Int, n: Long) {
        for (i in 0 until 4)
            b.put(at + i, (n ushr ((3 - i) * 8)).toByte())
    }
    private fun sumWords(
        b: ByteBuffer, at: Int, length: Int, seed: Long,
    ): Long {
        var total = seed
        var i = at
        while (i + 1 < at + length) {
            total += u16(b, i)
            i += 2
        }
        if (i < at + length) total += (u8(b, i).toLong() shl 8)
        return total
    }
    private fun checksum(
        b: ByteBuffer, at: Int, length: Int, seed: Long,
    ): Int {
        var total = sumWords(b, at, length, seed)
        while (total ushr 16 != 0L)
            total = (total and 65535L) + (total ushr 16)
        return (total.inv() and 65535L).toInt()
    }
}
