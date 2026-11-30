package com.thapp.gamebooster.engines.vpn

import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.DnsResponseCache
import com.thapp.gamebooster.core.net.DnsWireCodec
import com.thapp.gamebooster.core.net.UdpPacketCodec
import com.thapp.gamebooster.engines.vpn.dns.DnsPacketGateway
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM DNS selector-logic fixtures. Not executed. */
class DnsPacketGatewayTest {
    private fun put16(b: ByteBuffer, at: Int, value: Int) {
        b.put(at, (value ushr 8).toByte())
        b.put(at + 1, value.toByte())
    }

    private fun checksum(b: ByteBuffer, at: Int, size: Int): Int {
        var total = 0L
        for (p in at until at + size step 2) {
            total += ((b.get(p).toInt() and 255) shl 8) or
                (b.get(p + 1).toInt() and 255)
        }
        while (total ushr 16 != 0L)
            total = (total and 65535) + (total ushr 16)
        return (total.inv() and 65535).toInt()
    }

    private fun dnsQuery(id: Int = 0x1234): ByteArray {
        val o = ByteArrayOutputStream()
        o.write(id ushr 8); o.write(id)
        o.write(1); o.write(0) // RD query
        o.write(0); o.write(1) // QDCOUNT
        repeat(6) { o.write(0) }
        for (label in listOf("tracker", "example", "com")) {
            o.write(label.length)
            o.write(label.toByteArray(Charsets.US_ASCII))
        }
        o.write(0)
        o.write(0); o.write(1) // QTYPE=A
        o.write(0); o.write(1) // QCLASS=IN
        return o.toByteArray()
    }

    private fun flowAndWire(dns: ByteArray): Pair<UdpPacketCodec.FlowKey, ByteBuffer> {
        val packet = ByteBuffer.allocateDirect(1500)
        val total = 20 + 8 + dns.size
        packet.put(0, 0x45.toByte())
        put16(packet, 2, total)
        packet.put(8, 64)
        packet.put(9, 17)
        packet.put(12, 10)
        packet.put(13, 0)
        packet.put(14, 0)
        packet.put(15, 2)
        packet.put(16, 8)
        packet.put(17, 8)
        packet.put(18, 8)
        packet.put(19, 8)
        put16(packet, 10, checksum(packet, 0, 20))
        put16(packet, 20, 44550)
        put16(packet, 22, 53)
        put16(packet, 24, 8 + dns.size)
        for (i in dns.indices) packet.put(28 + i, dns[i])
        packet.limit(total)
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(packet, total))
        return UdpPacketCodec.FlowKey().from(view).frozen() to
            ByteBuffer.wrap(dns)
    }

    @Test fun blockedDomainProducesLocalNxdomainWithoutNetworkAccess() {
        val gateway = DnsPacketGateway(
            DnsDomainRules(true, setOf("tracker.example.com")))
        val dns = dnsQuery()
        val (flow, queryBuffer) = flowAndWire(dns)
        val out = ByteBuffer.allocateDirect(1232)
        val result = gateway.query(flow, queryBuffer, 0, dns.size, out)
        assertTrue(result is DnsPacketGateway.QueryDecision.LocalReply)
        assertEquals(3, out.get(3).toInt() and 15)
        assertEquals(1L, gateway.snapshot().deniedDomains)
        assertEquals(0L, gateway.snapshot().forwardedQueries)
    }

    @Test fun allowedQueryUsesOriginalResolverThenValidatedCache() {
        var now = 0L
        val gateway = DnsPacketGateway(
            cache = DnsResponseCache(nanoTime = { now }))
        val dns = dnsQuery()
        val (flow, queryBuffer) = flowAndWire(dns)
        val reply = ByteBuffer.allocateDirect(1232)
        val decision = gateway.query(flow, queryBuffer, 0, dns.size, reply)
        assertTrue(decision is DnsPacketGateway.QueryDecision.Forward)
        val request = (decision as DnsPacketGateway.QueryDecision.Forward).question

        val wire = ByteArrayOutputStream()
        wire.write(0x12); wire.write(0x34)
        wire.write(0x81); wire.write(0x80)
        wire.write(0); wire.write(1)
        wire.write(0); wire.write(1)
        repeat(4) { wire.write(0) }
        wire.write(dns, 12, dns.size - 12)
        wire.write(0xC0); wire.write(0x0C)
        wire.write(0); wire.write(1)
        wire.write(0); wire.write(1)
        wire.write(0); wire.write(0); wire.write(0); wire.write(60)
        wire.write(0); wire.write(4)
        wire.write(198); wire.write(51); wire.write(100); wire.write(5)
        val response = wire.toByteArray()
        assertTrue(gateway.response(
            flow, request, ByteBuffer.wrap(response), response.size))

        now = 2_000_000_000L
        val second = dnsQuery(0xFF00)
        val cached = gateway.query(
            flow, ByteBuffer.wrap(second), 0, second.size, reply)
        assertTrue(cached is DnsPacketGateway.QueryDecision.LocalReply)
        assertEquals(0xff, reply.get(0).toInt() and 255)
        assertEquals(0x00, reply.get(1).toInt() and 255)
        assertEquals(1L, gateway.snapshot().cacheHits)
    }

    @Test fun txtAndSrvPassThroughWithoutCacheOrPolicyBypass() {
        for (kind in listOf(16, 33)) {
            val dns = dnsQuery()
            dns[dns.size - 3] = kind.toByte()
            val (flow, packet) = flowAndWire(dns)
            val gateway = DnsPacketGateway()
            val output = ByteBuffer.allocateDirect(1232)
            val allowed = gateway.query(flow, packet, 0, dns.size, output)
            assertTrue(allowed is DnsPacketGateway.QueryDecision.Forward)
            val question = (allowed as DnsPacketGateway.QueryDecision.Forward).question
            assertFalse(question.cacheEligible)
            val reply = dns.copyOf()
            reply[2] = 0x81.toByte()
            reply[3] = 0x80.toByte()
            assertTrue(gateway.response(
                flow, question, ByteBuffer.wrap(reply), reply.size))
            assertEquals(0L, gateway.snapshot().cacheHits)

            gateway.updateRules(DnsDomainRules(true, setOf("example.com")))
            val denied = gateway.query(
                flow, packet, 0, dns.size, output)
            assertTrue(denied is DnsPacketGateway.QueryDecision.LocalReply)
            assertEquals(3, output.get(3).toInt() and 15)
        }
    }

    @Test fun unmatchedReplyAndLivePolicyChangeCannotBypassFilter() {
        val gateway = DnsPacketGateway()
        val dns = dnsQuery()
        val (flow, buffer) = flowAndWire(dns)
        val decision = gateway.query(
            flow, buffer, 0, dns.size, ByteBuffer.allocateDirect(1232))
        val outstanding =
            (decision as DnsPacketGateway.QueryDecision.Forward).question
        gateway.updateRules(DnsDomainRules(
            enabled = true, blockedDomains = setOf("tracker.example.com")))
        assertFalse(gateway.response(
            flow, outstanding, ByteBuffer.wrap(dns), dns.size))
    }
}
