package com.thapp.gamebooster.core.net

import java.net.InetAddress
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

/** Pure JVM regression: no VPN permission, network or Android device. */
class NativeTunPolicyGateTest {
    private val local4 = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
    private val remote4 = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
    private val local6 = InetAddress.getByName("fd00::1").address
    private val remote6 = InetAddress.getByName("2606:4700:4700::1111").address
    private var time = 1000L
    private var alive = true

    private fun ip4(raw: ByteArray): Long =
        raw.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 255L) }

    private fun halves(raw: ByteArray): Pair<Long, Long> {
        val b = ByteBuffer.wrap(raw)
        return b.long to b.long
    }

    private fun tcp(fromApp: Boolean = true, ipv6: Boolean = false): Pair<ByteBuffer, Int> {
        val src6 = halves(local6)
        val dst6 = halves(remote6)
        val appFlow = TcpPacketCodec.FlowKey(
            if (ipv6) 6 else 4,
            if (ipv6) src6.first else 0L,
            if (ipv6) src6.second else ip4(local4),
            if (ipv6) dst6.first else 0L,
            if (ipv6) dst6.second else ip4(remote4),
            49001, 443,
        )
        val reverse = appFlow.copy(
            sourceHigh = appFlow.destinationHigh, sourceLow = appFlow.destinationLow,
            destinationHigh = appFlow.sourceHigh, destinationLow = appFlow.sourceLow,
            sourcePort = appFlow.destinationPort, destinationPort = appFlow.sourcePort,
        )
        val packet = ByteBuffer.allocate(1500)
        val length = TcpPacketCodec.reply(
            if (fromApp) reverse else appFlow,
            140L, 250L, TcpPacketCodec.ACK, 65535,
            ByteBuffer.allocate(0), packet,
        )
        assertTrue(length > 0)
        return packet to length
    }

    /** IPv4 UDP: checksum 0 is allowed, but the IPv4 header is checksummed. */
    private fun udp(fromApp: Boolean = true, destinationPort: Int = 53): Pair<ByteBuffer, Int> {
        val result = ByteBuffer.allocate(1500)
        val src = if (fromApp) local4 else remote4
        val dst = if (fromApp) remote4 else local4
        val payload = byteArrayOf(1, 2, 3, 4)
        val length = 20 + 8 + payload.size
        result.put(0, 0x45)
        result.putShort(2, length.toShort())
        result.put(8, 64)
        result.put(9, 17)
        src.forEachIndexed { i, b -> result.put(12 + i, b) }
        dst.forEachIndexed { i, b -> result.put(16 + i, b) }
        result.putShort(20, (if (fromApp) 49002 else destinationPort).toShort())
        result.putShort(22, (if (fromApp) destinationPort else 49002).toShort())
        result.putShort(24, (8 + payload.size).toShort())
        payload.forEachIndexed { i, b -> result.put(28 + i, b) }
        var sum = 0
        for (offset in 0 until 20 step 2) {
            sum += ((result.get(offset).toInt() and 255) shl 8) or
                (result.get(offset + 1).toInt() and 255)
        }
        while (sum ushr 16 != 0) sum = (sum and 0xffff) + (sum ushr 16)
        result.putShort(10, (sum.inv() and 0xffff).toShort())
        result.limit(length)
        return result to length
    }

    private fun gate(
        tcp: FlowQosClass = FlowQosClass.Unmetered,
        udp: FlowQosClass = FlowQosClass.Unmetered,
        reserve: (Int, Int, Boolean) -> Boolean = { _, _, _ -> false },
    ) = NativeTunPolicyGate(
        local4, local6, 1500, { alive }, { tcp }, { udp },
        reserveLimited = reserve, elapsedMillis = { time },
    )

    @Test fun tcpOnlyAdmittedForwardAndReverseAreAuthorized() {
        val gate = gate()
        val (app, n) = tcp()
        val (reply, m) = tcp(fromApp = false)
        assertFalse(gate.onNativeReply(reply, m)) // no unsolicited traffic
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, gate.onAppPacket(app, n))
        assertTrue(gate.onNativeReply(reply, m))
        assertEquals(1L, gate.snapshot().allowedIngress)
        assertEquals(1L, gate.snapshot().allowedReplies)
        gate.close()
        assertFalse(gate.onNativeReply(reply, m))
        assertEquals(NativeTunPolicyGate.Decision.DROP, gate.onAppPacket(app, n))
    }

    @Test fun blocksOnlyAuthenticatedBlockedPacketsAndDropsUnknown() {
        val (app, size) = tcp()
        val blocked = gate(tcp = FlowQosClass.Blocked)
        assertEquals(NativeTunPolicyGate.Decision.BLOCK, blocked.onAppPacket(app, size))
        assertEquals(0, blocked.snapshot().activeFlows)
        assertEquals(1L, blocked.snapshot().blockedIngress)
        val denied = gate(tcp = FlowQosClass.Denied)
        assertEquals(NativeTunPolicyGate.Decision.DROP, denied.onAppPacket(app, size))
    }

    @Test fun spoofedSourceAndModifiedPacketsNeverReachNative() {
        val gate = gate()
        val (app, size) = tcp()
        app.put(12, 11) // wrong Android-assigned TUN IPv4 source
        assertEquals(NativeTunPolicyGate.Decision.DROP, gate.onAppPacket(app, size))
        val (normal, n) = tcp()
        normal.put(20, (normal.get(20).toInt() xor 1).toByte())
        assertEquals(NativeTunPolicyGate.Decision.DROP, gate.onAppPacket(normal, n))
        assertEquals(0, gate.snapshot().activeFlows)
    }

    @Test fun udpRequiresPerDirectionAdmittedFlowsAndExpires() {
        val gate = gate()
        val (app, n) = udp()
        val (reply, m) = udp(fromApp = false)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, gate.onAppPacket(app, n))
        assertTrue(gate.onNativeReply(reply, m))
        val (unrelated, u) = udp(fromApp = false, destinationPort = 54)
        assertFalse(gate.onNativeReply(unrelated, u))
        time += 30_001
        assertFalse(gate.onNativeReply(reply, m))
        assertEquals(0, gate.snapshot().activeFlows)
    }

    @Test fun throttleDefaultsFailClosedAndChargesBothDirections() {
        val app = tcp()
        val blocked = gate(tcp = FlowQosClass.Limited(10500))
        assertEquals(NativeTunPolicyGate.Decision.DROP,
            blocked.onAppPacket(app.first, app.second))
        val calls = mutableListOf<Boolean>()
        val metered = gate(tcp = FlowQosClass.Limited(10500),
            reserve = { uid, bytes, upload ->
                assertEquals(10500, uid)
                assertTrue(bytes > 0)
                calls.add(upload)
                true
            })
        assertEquals(NativeTunPolicyGate.Decision.FORWARD,
            metered.onAppPacket(app.first, app.second))
        val reply = tcp(fromApp = false)
        assertTrue(metered.onNativeReply(reply.first, reply.second))
        assertEquals(listOf(true, false), calls)
    }

    @Test fun diagnosticCountersSeparateUntrustedSourceFromPolicyAndMalformedPackets() {
        val (packet, size) = tcp()
        val denied = gate(tcp = FlowQosClass.Denied)
        assertEquals(FlowQosClass.Denied, denied.classifyAppForScheduling(packet, size))
        assertEquals(1L, denied.snapshot().rejectedIngressPolicy)
        assertEquals(0L, denied.snapshot().rejectedIngressSource)

        packet.put(12, 11) // forged TUN source: deny before decoding ownership
        assertEquals(FlowQosClass.Denied, denied.classifyAppForScheduling(packet, size))
        assertEquals(1L, denied.snapshot().rejectedIngressSource)

        val (malformed, malformedBytes) = tcp()
        malformed.put(9, 1) // unsupported protocol + inconsistent checksum
        assertEquals(FlowQosClass.Denied,
            denied.classifyAppForScheduling(malformed, malformedBytes))
        assertEquals(1L, denied.snapshot().rejectedIngressProtocol)
    }

    @Test fun ipv6ReplyAndRevocationRejectsNewTraffic() {
        val gate = gate()
        val (app, n) = tcp(ipv6 = true)
        val (reply, m) = tcp(fromApp = false, ipv6 = true)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, gate.onAppPacket(app, n))
        assertTrue(gate.onNativeReply(reply, m))
        alive = false
        assertFalse(gate.onNativeReply(reply, m))
        assertEquals(NativeTunPolicyGate.Decision.DROP, gate.onAppPacket(app, n))
    }
}
