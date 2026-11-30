package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic malformed-packet regression corpus.
 * Pure JVM: no socket, VPN, network, Android device or root access.
 */
class VpnPacketFuzzRegressionTest {
    @Test fun randomTcpUdpAndDnsHeadersNeverCrashParser() {
        val rng = Random(0x360007)
        val input = ByteBuffer.allocateDirect(1500)
        val tcp = TcpPacketCodec.View()
        val udp = UdpPacketCodec.View()
        repeat(12_000) {
            input.clear()
            val size = rng.nextInt(0, 1550)
            val available = rng.nextInt(0, 1501)
            for (i in 0 until available) input.put(i, rng.nextInt(256).toByte())
            input.limit(available)
            input.position(0)
            // Reusable View.parse must not leak a prior packet's tuple if a
            // later packet is incomplete or malformed.
            val parsedTcp = tcp.parse(input, size)
            val parsedUdp = udp.parse(input, size)
            if (size > available || size < 28) {
                assertFalse(parsedTcp)
                assertFalse(parsedUdp)
            }
            val dnsStart = rng.nextInt(0, 1501)
            val dnsSize = rng.nextInt(0, 1350)
            DnsWireCodec.readQuery(input, dnsStart, dnsSize)
            VpnIngressPreflight.inspect(input, size, 1500)
        }
    }

    @Test fun randomPayloadSizesDoNotOverflowPacketEncoders() {
        val rng = Random(0x8090)
        val buffer = ByteBuffer.allocateDirect(1500)
        val tcp = TcpPacketCodec.FlowKey(
            4, 0, 0x08080808, 0, 0x0a000002, 443, 45678,
        )
        val udp = UdpPacketCodec.FlowKey()
        // No writable builder for a UDP FlowKey; use a valid IPv4 UDP
        // packet parsed from a strict minimal header.
        val ip = ByteBuffer.allocateDirect(28)
        ip.put(0, 0x45.toByte())
        ip.put(2, 0)
        ip.put(3, 28)
        ip.put(9, 17)
        ip.put(12, 10)
        ip.put(15, 2)
        ip.put(16, 8)
        ip.put(19, 8)
        ip.put(20, 0x91.toByte())
        ip.put(21, 0x20.toByte())
        ip.put(22, 0)
        ip.put(23, 53)
        ip.put(24, 0)
        ip.put(25, 8)
        // Fill IPv4 header checksum, permitted zero UDP checksum.
        var sum = 0
        for (i in 0..18 step 2) {
            sum += ((ip.get(i).toInt() and 255) shl 8) or
                (ip.get(i + 1).toInt() and 255)
        }
        while (sum ushr 16 != 0) sum = (sum and 0xffff) + (sum ushr 16)
        val headerCksum = sum.inv() and 0xffff
        ip.put(10, (headerCksum ushr 8).toByte())
        ip.put(11, headerCksum.toByte())
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(ip, 28))
        udp.from(view)
        repeat(2_000) {
            val payloadBytes = rng.nextInt(0, 1600)
            val payload = ByteBuffer.allocate(payloadBytes)
            rng.nextBytes(payload.array())
            val tcpWritten = TcpPacketCodec.reply(
                tcp, 1, 1, TcpPacketCodec.ACK, 1024,
                payload, buffer, 1280,
            )
            if (payloadBytes > 1240) assertFalse(tcpWritten > 0)
            val udpWritten = UdpPacketCodec.encodeReply(
                udp, payload, buffer, 1280,
            )
            if (payloadBytes > 1252) assertFalse(udpWritten > 0)
        }
    }
}
