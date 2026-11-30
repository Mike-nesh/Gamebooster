package com.thapp.gamebooster.core.net

import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * IP/TCP framing for a local VPN relay. Network order is explicit;
 * sequence and ACK numbers are unsigned 32-bit values stored as Long.
 *
 * Unfragmented, unicast IPv4/IPv6 with immediate TCP only. Unknown IPv6
 * extension chains and invalid checksums are rejected without guessing.
 * A reusable View avoids per-packet allocations during parsing.
 */
object TcpPacketCodec {
    const val MAX_PACKET_BYTES = 1500
    const val SYN = 0x02
    const val ACK = 0x10
    const val FIN = 0x01
    const val RST = 0x04
    const val PSH = 0x08
    const val TCP = 6
    private const val MASK = 0xffff_ffffL

    fun sequence(value: Long): Long = value and MASK
    fun increment(value: Long, amount: Int): Long = (value + amount.toLong()) and MASK
    /** Relative comparison valid only when the two values are within 2^31. */
    fun afterOrEqual(a: Long, b: Long): Boolean =
        ((a - b) and MASK) < 0x8000_0000L

    class View {
        var version = 0
            private set
        var sourceHigh = 0L
            private set
        var sourceLow = 0L
            private set
        var destinationHigh = 0L
            private set
        var destinationLow = 0L
            private set
        var sourcePort = 0
            private set
        var destinationPort = 0
            private set
        var seq = 0L
            private set
        var ack = 0L
            private set
        var flags = 0
            private set
        var window = 0
            private set
        var payloadOffset = 0
            private set
        var payloadLength = 0
            private set
        var headerLength = 0
            private set
        var mss = 0
            private set

        fun parse(packet: ByteBuffer, length: Int): Boolean {
            version = 0
            if (length !in 40..TcpPacketCodec.MAX_PACKET_BYTES || length > packet.limit()) return false
            val family = TcpPacketCodec.u8(packet, 0) ushr 4
            val tcpAt: Int
            val tcpBytes: Int
            if (family == 4) {
                val ihl = (TcpPacketCodec.u8(packet, 0) and 15) * 4
                if (ihl !in 20..60 || length < ihl + 20 ||
                    TcpPacketCodec.u8(packet, 9) != TcpPacketCodec.TCP) return false
                val total = TcpPacketCodec.u16(packet, 2)
                if (total < ihl + 20 || total != length ||
                    (TcpPacketCodec.u16(packet, 6) and 0x3fff) != 0 ||
                    TcpPacketCodec.checksum(packet, 0, ihl, 0) != 0) return false
                val dst = TcpPacketCodec.u32(packet, 16)
                if (TcpPacketCodec.invalidV4Destination(dst)) return false
                sourceHigh = 0L
                sourceLow = TcpPacketCodec.u32(packet, 12)
                destinationHigh = 0L
                destinationLow = dst
                tcpAt = ihl
                tcpBytes = total - ihl
            } else if (family == 6) {
                if (length < 60 || TcpPacketCodec.u8(packet, 6) != TcpPacketCodec.TCP) return false
                val size = TcpPacketCodec.u16(packet, 4)
                if (size < 20 || 40 + size != length ||
                    TcpPacketCodec.invalidV6Destination(packet, 24)) return false
                sourceHigh = TcpPacketCodec.u64(packet, 8)
                sourceLow = TcpPacketCodec.u64(packet, 16)
                destinationHigh = TcpPacketCodec.u64(packet, 24)
                destinationLow = TcpPacketCodec.u64(packet, 32)
                tcpAt = 40
                tcpBytes = size
            } else return false

            val thl = ((TcpPacketCodec.u8(packet, tcpAt + 12) ushr 4) and 15) * 4
            if (thl !in 20..60 || thl > tcpBytes) return false
            if ((TcpPacketCodec.u8(packet, tcpAt + 12) and 0x0e) != 0) return false
            val sport = TcpPacketCodec.u16(packet, tcpAt)
            val dport = TcpPacketCodec.u16(packet, tcpAt + 2)
            if (sport == 0 || dport == 0) return false
            val tcpFlags = TcpPacketCodec.u8(packet, tcpAt + 13)
            if ((tcpFlags and TcpPacketCodec.SYN) != 0 &&
                (tcpFlags and (TcpPacketCodec.FIN or TcpPacketCodec.RST)) != 0)
                return false
            val pseudo = if (family == 4)
                TcpPacketCodec.words(packet, 12, 8, TcpPacketCodec.TCP.toLong() + tcpBytes)
            else TcpPacketCodec.words(packet, 8, 32, TcpPacketCodec.TCP.toLong() + tcpBytes)
            if (TcpPacketCodec.checksum(packet, tcpAt, tcpBytes, pseudo) != 0) return false

            var observedMss = 0
            if ((tcpFlags and TcpPacketCodec.SYN) != 0 && thl > 20) {
                var cursor = tcpAt + 20
                val end = tcpAt + thl
                while (cursor < end) {
                    val kind = TcpPacketCodec.u8(packet, cursor)
                    if (kind == 0) break
                    if (kind == 1) { cursor++; continue }
                    if (cursor + 2 > end) return false
                    val optionSize = TcpPacketCodec.u8(packet, cursor + 1)
                    if (optionSize < 2 || cursor + optionSize > end) return false
                    if (kind == 2 && optionSize == 4) {
                        observedMss = TcpPacketCodec.u16(packet, cursor + 2)
                        if (observedMss < 536) return false
                    }
                    cursor += optionSize
                }
            }

            version = family
            sourcePort = sport
            destinationPort = dport
            seq = TcpPacketCodec.u32(packet, tcpAt + 4)
            ack = TcpPacketCodec.u32(packet, tcpAt + 8)
            flags = tcpFlags
            window = TcpPacketCodec.u16(packet, tcpAt + 14)
            payloadOffset = tcpAt + thl
            payloadLength = tcpBytes - thl
            headerLength = thl
            mss = observedMss
            return true
        }
    }

    /** Immutable flow identity, constructed only when admitting a SYN. */
    data class FlowKey(
        val version: Int,
        val sourceHigh: Long,
        val sourceLow: Long,
        val destinationHigh: Long,
        val destinationLow: Long,
        val sourcePort: Int,
        val destinationPort: Int,
    ) {
        fun remoteAddress(): InetAddress {
            require(version == 4 || version == 6)
            val result = ByteArray(if (version == 4) 4 else 16)
            if (version == 4) TcpPacketCodec.writeArray(result, 0, destinationLow, 4)
            else {
                TcpPacketCodec.writeArray(result, 0, destinationHigh, 8)
                TcpPacketCodec.writeArray(result, 8, destinationLow, 8)
            }
            return InetAddress.getByAddress(result)
        }
    }

    fun keyOf(view: View): FlowKey {
        require(view.version == 4 || view.version == 6)
        return FlowKey(view.version, view.sourceHigh, view.sourceLow,
            view.destinationHigh, view.destinationLow,
            view.sourcePort, view.destinationPort)
    }

    /**
     * Creates a packet from remote peer to the TUN client.
     * SYN-ACK includes MSS; no window-scale negotiation.
     * Payload ByteBuffer position is not mutated.
     */
    fun reply(
        key: FlowKey,
        seq: Long,
        ack: Long,
        flags: Int,
        advertisedWindow: Int,
        payload: ByteBuffer,
        destination: ByteBuffer,
        mtu: Int = MAX_PACKET_BYTES,
        synMss: Int = 0,
    ): Int {
        if (key.version != 4 && key.version != 6) return 0
        if (seq !in 0..MASK || ack !in 0..MASK ||
            (flags and 0xff) != flags || advertisedWindow !in 0..65535 ||
            mtu !in 1280..MAX_PACKET_BYTES) return 0
        if (((flags and SYN) != 0) && ((flags and (FIN or RST)) != 0))
            return 0
        val options = if ((flags and SYN) != 0) 4 else 0
        if (options > 0 && synMss !in 536..1460) return 0
        val ipHeader = if (key.version == 4) 20 else 40
        val tcpHeader = 20 + options
        val payloadSize = payload.remaining()
        if (payloadSize < 0 || payloadSize > mtu - ipHeader - tcpHeader)
            return 0
        val total = ipHeader + tcpHeader + payloadSize
        if (total > destination.capacity()) return 0

        destination.clear()
        if (key.version == 4) {
            destination.put(0, 0x45.toByte())
            destination.put(1, 0)
            put16(destination, 2, total)
            put16(destination, 4, 0)
            put16(destination, 6, 0x4000)
            destination.put(8, 64)
            destination.put(9, TCP.toByte())
            put16(destination, 10, 0)
            put32(destination, 12, key.destinationLow)
            put32(destination, 16, key.sourceLow)
            put16(destination, 10, checksum(destination, 0, 20, 0))
        } else {
            destination.put(0, 0x60.toByte())
            destination.put(1, 0)
            destination.put(2, 0)
            destination.put(3, 0)
            put16(destination, 4, tcpHeader + payloadSize)
            destination.put(6, TCP.toByte())
            destination.put(7, 64)
            put64(destination, 8, key.destinationHigh)
            put64(destination, 16, key.destinationLow)
            put64(destination, 24, key.sourceHigh)
            put64(destination, 32, key.sourceLow)
        }
        val at = ipHeader
        put16(destination, at, key.destinationPort)
        put16(destination, at + 2, key.sourcePort)
        put32(destination, at + 4, seq)
        put32(destination, at + 8, ack)
        destination.put(at + 12, ((tcpHeader / 4) shl 4).toByte())
        destination.put(at + 13, flags.toByte())
        put16(destination, at + 14, advertisedWindow)
        put16(destination, at + 16, 0)
        put16(destination, at + 18, 0)
        if (options != 0) {
            destination.put(at + 20, 2)
            destination.put(at + 21, 4)
            put16(destination, at + 22, synMss)
        }
        val start = payload.position()
        for (i in 0 until payloadSize) {
            destination.put(at + tcpHeader + i, payload.get(start + i))
        }
        val pseudo = if (key.version == 4)
            words(destination, 12, 8, TCP.toLong() + tcpHeader + payloadSize)
        else words(destination, 8, 32, TCP.toLong() + tcpHeader + payloadSize)
        put16(destination, at + 16,
            checksum(destination, at, tcpHeader + payloadSize, pseudo))
        destination.position(0)
        destination.limit(total)
        return total
    }

    private fun invalidV4Destination(addr: Long): Boolean {
        val first = ((addr ushr 24) and 255).toInt()
        val second = ((addr ushr 16) and 255).toInt()
        return first == 0 || first == 127 || first >= 224 ||
            (first == 169 && second == 254)
    }
    private fun invalidV6Destination(packet: ByteBuffer, at: Int): Boolean {
        val first = u8(packet, at)
        val second = u8(packet, at + 1)
        if (first == 0xff || (first == 0xfe && (second and 0xc0) == 0x80))
            return true
        var nonzero = 0
        for (i in 0 until 16) nonzero = nonzero or u8(packet, at + i)
        if (nonzero == 0) return true
        var leadingZero = true
        for (i in 0 until 15) if (u8(packet, at + i) != 0) leadingZero = false
        return leadingZero && u8(packet, at + 15) == 1
    }

    private fun u8(b: ByteBuffer, i: Int) = b.get(i).toInt() and 255
    private fun u16(b: ByteBuffer, i: Int) =
        (u8(b, i) shl 8) or u8(b, i + 1)
    private fun u32(b: ByteBuffer, i: Int) =
        (u16(b, i).toLong() shl 16) or u16(b, i + 2).toLong()
    private fun u64(b: ByteBuffer, i: Int) =
        (u32(b, i) shl 32) or u32(b, i + 4)

    private fun put16(b: ByteBuffer, i: Int, n: Int) {
        b.put(i, (n ushr 8).toByte())
        b.put(i + 1, n.toByte())
    }
    private fun put32(b: ByteBuffer, i: Int, n: Long) {
        for (j in 0 until 4) b.put(i + j, (n ushr (24 - 8 * j)).toByte())
    }
    private fun put64(b: ByteBuffer, i: Int, n: Long) {
        for (j in 0 until 8) b.put(i + j, (n ushr (56 - 8 * j)).toByte())
    }
    private fun writeArray(a: ByteArray, i: Int, n: Long, count: Int) {
        for (j in 0 until count)
            a[i + j] = (n ushr ((count - 1 - j) * 8)).toByte()
    }
    private fun words(b: ByteBuffer, at: Int, length: Int, initial: Long): Long {
        var total = initial
        var i = at
        while (i + 1 < at + length) {
            total += u16(b, i)
            i += 2
        }
        if (i < at + length) total += u8(b, i).toLong() shl 8
        return total
    }
    private fun checksum(b: ByteBuffer, at: Int, length: Int, initial: Long): Int {
        var total = words(b, at, length, initial)
        while (total ushr 16 != 0L)
            total = (total and 65535L) + (total ushr 16)
        return (total.inv() and 65535).toInt()
    }
}
