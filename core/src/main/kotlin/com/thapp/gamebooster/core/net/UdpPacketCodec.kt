package com.thapp.gamebooster.core.net

import java.net.InetAddress
import java.nio.ByteBuffer

/**
 * Strict IPv4/IPv6 UDP packet codec, pure Kotlin/JVM (API 24-compatible).
 *
 * Only unfragmented IPv4 and IPv6 with UDP as the immediate Next Header are
 * supported. IPv6 extension chains, jumbograms, multicast and malformed
 * checksums are deliberately rejected, never interpreted as another flow.
 *
 * Parsing mutates a reusable [View] without allocating an object per packet.
 * The generated packet is a proper IP/UDP datagram for writing to Android TUN.
 */
object UdpPacketCodec {
    const val MAX_PACKET_BYTES = 1500
    private const val UDP = 17

    class View {
        var version: Int = 0
            private set
        var sourceHigh: Long = 0
            private set
        var sourceLow: Long = 0
            private set
        var destinationHigh: Long = 0
            private set
        var destinationLow: Long = 0
            private set
        var sourcePort: Int = 0
            private set
        var destinationPort: Int = 0
            private set
        var payloadOffset: Int = 0
            private set
        var payloadLength: Int = 0
            private set
        var udpLength: Int = 0
            private set

        fun parse(packet: ByteBuffer, length: Int): Boolean {
            version = 0
            if (length !in 28..UdpPacketCodec.MAX_PACKET_BYTES || length > packet.limit()) return false
            val family = (UdpPacketCodec.u8(packet, 0) ushr 4) and 15
            val udpOffset: Int
            val ipPayloadBytes: Int
            if (family == 4) {
                val headerLength = (UdpPacketCodec.u8(packet, 0) and 15) * 4
                if (headerLength !in 20..60 ||
                    length < headerLength + 8 ||
                    UdpPacketCodec.u8(packet, 9) != UdpPacketCodec.UDP) return false
                val totalBytes = UdpPacketCodec.u16(packet, 2)
                if (totalBytes < headerLength + 8 || totalBytes != length ||
                    totalBytes > UdpPacketCodec.MAX_PACKET_BYTES) return false
                // An IP header must be internally valid before
                // translating its UDP payload to a protected socket.
                if (UdpPacketCodec.checksum(packet, 0, headerLength, 0L) != 0)
                    return false
                // Mask includes both MF and fragment offset; DF is allowed.
                if ((UdpPacketCodec.u16(packet, 6) and 0x3fff) != 0) return false
                val destination = UdpPacketCodec.u32(packet, 16)
                if (UdpPacketCodec.invalidV4Destination(destination)) return false
                sourceHigh = 0
                sourceLow = UdpPacketCodec.u32(packet, 12)
                destinationHigh = 0
                destinationLow = destination
                udpOffset = headerLength
                ipPayloadBytes = totalBytes - headerLength
            } else if (family == 6) {
                if (length < 48 || UdpPacketCodec.u8(packet, 6) != UdpPacketCodec.UDP) return false
                val payloadBytes = UdpPacketCodec.u16(packet, 4)
                if (payloadBytes < 8 || 40 + payloadBytes != length ||
                    40 + payloadBytes > UdpPacketCodec.MAX_PACKET_BYTES) return false
                if (UdpPacketCodec.invalidV6Destination(packet, 24)) return false
                sourceHigh = UdpPacketCodec.u64(packet, 8)
                sourceLow = UdpPacketCodec.u64(packet, 16)
                destinationHigh = UdpPacketCodec.u64(packet, 24)
                destinationLow = UdpPacketCodec.u64(packet, 32)
                udpOffset = 40
                ipPayloadBytes = payloadBytes
            } else return false

            if (ipPayloadBytes < 8) return false
            val udpBytes = UdpPacketCodec.u16(packet, udpOffset + 4)
            if (udpBytes < 8 || udpBytes != ipPayloadBytes) return false
            val srcPort = UdpPacketCodec.u16(packet, udpOffset)
            val dstPort = UdpPacketCodec.u16(packet, udpOffset + 2)
            if (srcPort == 0 || dstPort == 0) return false

            val storedChecksum = UdpPacketCodec.u16(packet, udpOffset + 6)
            // IPv4 legally permits a missing UDP checksum; IPv6 does not.
            if (family == 6 && storedChecksum == 0) return false
            if (storedChecksum != 0) {
                val seed = if (family == 4)
                    UdpPacketCodec.words(packet, 12, 8, UdpPacketCodec.UDP.toLong() + udpBytes)
                else
                    UdpPacketCodec.words(packet, 8, 32, UdpPacketCodec.UDP.toLong() + udpBytes)
                if (UdpPacketCodec.checksum(packet, udpOffset, udpBytes, seed) != 0) return false
            }
            version = family
            sourcePort = srcPort
            destinationPort = dstPort
            payloadOffset = udpOffset + 8
            payloadLength = udpBytes - 8
            udpLength = udpBytes
            return true
        }
    }

    /**
     * A mutable lookup key is used on the Selector owner thread. Only a
     * frozen copy is inserted into a flow map. Do not mutate a stored key.
     */
    class FlowKey {
        var version: Int = 0
            private set
        var sourceHigh: Long = 0
            private set
        var sourceLow: Long = 0
            private set
        var destinationHigh: Long = 0
            private set
        var destinationLow: Long = 0
            private set
        var sourcePort: Int = 0
            private set
        var destinationPort: Int = 0
            private set

        fun from(view: View): FlowKey {
            require(view.version == 4 || view.version == 6)
            version = view.version
            sourceHigh = view.sourceHigh
            sourceLow = view.sourceLow
            destinationHigh = view.destinationHigh
            destinationLow = view.destinationLow
            sourcePort = view.sourcePort
            destinationPort = view.destinationPort
            return this
        }

        fun frozen(): FlowKey = FlowKey().also {
            it.version = version
            it.sourceHigh = sourceHigh
            it.sourceLow = sourceLow
            it.destinationHigh = destinationHigh
            it.destinationLow = destinationLow
            it.sourcePort = sourcePort
            it.destinationPort = destinationPort
        }

        /** Allocates an InetAddress only when opening a *new* UDP flow. */
        fun remoteAddress(): InetAddress {
            require(version == 4 || version == 6)
            val bytes = ByteArray(if (version == 4) 4 else 16)
            if (version == 4) {
                UdpPacketCodec.storeWord(bytes, 0, destinationLow, 4)
            } else {
                UdpPacketCodec.storeWord(bytes, 0, destinationHigh, 8)
                UdpPacketCodec.storeWord(bytes, 8, destinationLow, 8)
            }
            return InetAddress.getByAddress(bytes)
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is FlowKey) return false
            return version == other.version &&
                sourceHigh == other.sourceHigh &&
                sourceLow == other.sourceLow &&
                destinationHigh == other.destinationHigh &&
                destinationLow == other.destinationLow &&
                sourcePort == other.sourcePort &&
                destinationPort == other.destinationPort
        }

        override fun hashCode(): Int {
            var hash = version
            hash = 31 * hash + sourceHigh.hashCode()
            hash = 31 * hash + sourceLow.hashCode()
            hash = 31 * hash + destinationHigh.hashCode()
            hash = 31 * hash + destinationLow.hashCode()
            hash = 31 * hash + sourcePort
            hash = 31 * hash + destinationPort
            return hash
        }
    }

    /**
     * A UDP response sent by a connected, protected socket is wrapped with
     * the original TUN flow's inverse source/destination addresses and ports.
     * Returns 0 if the packet cannot fit without IP fragmentation.
     */
    fun encodeReply(
        flow: FlowKey,
        payload: ByteBuffer,
        destination: ByteBuffer,
        mtu: Int = MAX_PACKET_BYTES,
    ): Int {
        if (flow.version != 4 && flow.version != 6) return 0
        if (mtu !in 1280..MAX_PACKET_BYTES) return 0
        val payloadLength = payload.remaining()
        val header = if (flow.version == 4) 20 else 40
        val resultLength = header + 8 + payloadLength
        if (resultLength > mtu || resultLength > destination.capacity() ||
            payloadLength < 0) return 0

        destination.clear()
        if (flow.version == 4) {
            destination.put(0, 0x45.toByte())
            destination.put(1, 0)
            put16(destination, 2, resultLength)
            put16(destination, 4, 0)
            put16(destination, 6, 0x4000) // do not fragment
            destination.put(8, 64)
            destination.put(9, UDP.toByte())
            put16(destination, 10, 0)
            put32(destination, 12, flow.destinationLow)
            put32(destination, 16, flow.sourceLow)
            put16(destination, 10, checksum(destination, 0, 20, 0))
        } else {
            destination.put(0, 0x60.toByte())
            destination.put(1, 0)
            destination.put(2, 0)
            destination.put(3, 0)
            put16(destination, 4, 8 + payloadLength)
            destination.put(6, UDP.toByte())
            destination.put(7, 64)
            put64(destination, 8, flow.destinationHigh)
            put64(destination, 16, flow.destinationLow)
            put64(destination, 24, flow.sourceHigh)
            put64(destination, 32, flow.sourceLow)
        }

        put16(destination, header, flow.destinationPort)
        put16(destination, header + 2, flow.sourcePort)
        put16(destination, header + 4, 8 + payloadLength)
        put16(destination, header + 6, 0)
        val offset = payload.position()
        for (i in 0 until payloadLength) {
            destination.put(header + 8 + i, payload.get(offset + i))
        }
        val pseudo = if (flow.version == 4)
            words(destination, 12, 8, UDP.toLong() + 8 + payloadLength)
        else
            words(destination, 8, 32, UDP.toLong() + 8 + payloadLength)
        val computed = checksum(destination, header, 8 + payloadLength, pseudo)
        put16(destination, header + 6, if (computed == 0) 0xffff else computed)
        destination.position(0)
        destination.limit(resultLength)
        return resultLength
    }

    private fun invalidV4Destination(value: Long): Boolean {
        val first = ((value ushr 24) and 255).toInt()
        val second = ((value ushr 16) and 255).toInt()
        return first == 0 || first == 127 || first >= 224 ||
            (first == 169 && second == 254)
    }

    private fun invalidV6Destination(packet: ByteBuffer, at: Int): Boolean {
        val first = u8(packet, at)
        val second = u8(packet, at + 1)
        if (first == 0xff || (first == 0xfe && (second and 0xc0) == 0x80)) return true
        var nonzero = 0
        for (i in 0 until 16) nonzero = nonzero or u8(packet, at + i)
        if (nonzero == 0) return true // unspecified
        var prefixZero = true
        for (i in 0 until 15) if (u8(packet, at + i) != 0) prefixZero = false
        return prefixZero && u8(packet, at + 15) == 1 // loopback
    }

    private fun u8(b: ByteBuffer, at: Int): Int = b.get(at).toInt() and 0xff

    private fun u16(b: ByteBuffer, at: Int): Int =
        (u8(b, at) shl 8) or u8(b, at + 1)

    private fun u32(b: ByteBuffer, at: Int): Long =
        (u16(b, at).toLong() shl 16) or u16(b, at + 2).toLong()

    private fun u64(b: ByteBuffer, at: Int): Long =
        (u32(b, at) shl 32) or u32(b, at + 4)

    private fun put16(b: ByteBuffer, at: Int, number: Int) {
        b.put(at, (number ushr 8).toByte())
        b.put(at + 1, number.toByte())
    }

    private fun put32(b: ByteBuffer, at: Int, number: Long) {
        for (i in 0 until 4) {
            b.put(at + i, (number ushr ((3 - i) * 8)).toByte())
        }
    }

    private fun put64(b: ByteBuffer, at: Int, number: Long) {
        for (i in 0 until 8) {
            b.put(at + i, (number ushr ((7 - i) * 8)).toByte())
        }
    }

    private fun storeWord(out: ByteArray, at: Int, number: Long, count: Int) {
        for (i in 0 until count) {
            out[at + i] = (number ushr ((count - 1 - i) * 8)).toByte()
        }
    }

    private fun words(b: ByteBuffer, at: Int, length: Int, start: Long): Long {
        var result = start
        val end = at + length
        var i = at
        while (i + 1 < end) {
            result += u16(b, i).toLong()
            i += 2
        }
        if (i < end) result += (u8(b, i).toLong() shl 8)
        return result
    }

    private fun checksum(b: ByteBuffer, at: Int, length: Int, start: Long): Int {
        var total = words(b, at, length, start)
        while ((total ushr 16) != 0L) {
            total = (total and 0xffffL) + (total ushr 16)
        }
        return (total.inv() and 0xffffL).toInt()
    }
}
