package com.thapp.gamebooster.core.net

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

/** Offline fixtures only; written but NOT executed. */
class DnsWireCodecTest {
    private fun put16(out: ByteArrayOutputStream, n: Int) {
        out.write(n ushr 8); out.write(n and 255)
    }

    private fun questionBytes(
        hostname: String = "tracker.example.com",
        type: Int = DnsWireCodec.TYPE_A,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        for (label in hostname.split('.')) {
            output.write(label.length)
            output.write(label.toByteArray(Charsets.US_ASCII))
        }
        output.write(0)
        put16(output, type)
        put16(output, 1)
        return output.toByteArray()
    }

    private fun query(id: Int = 0x1234, type: Int = 1): ByteArray {
        val out = ByteArrayOutputStream()
        put16(out, id)
        put16(out, 0x0100) // standard query, RD
        put16(out, 1)
        repeat(3) { put16(out, 0) }
        out.write(questionBytes(type = type))
        return out.toByteArray()
    }

    private fun response(
        request: ByteArray,
        ttl: Int = 120,
        addr: ByteArray = byteArrayOf(203.toByte(), 0, 113, 5),
    ): ByteArray {
        val answer = ByteArrayOutputStream()
        answer.write(request[0].toInt() and 255)
        answer.write(request[1].toInt() and 255)
        put16(answer, 0x8180) // QR=1, RD=1, RA=1, success
        put16(answer, 1)
        put16(answer, 1)
        put16(answer, 0)
        put16(answer, 0)
        answer.write(request, 12, request.size - 12)
        put16(answer, 0xC00C) // pointer to QNAME
        put16(answer, if (addr.size == 4) 1 else 28)
        put16(answer, 1)
        answer.write(ttl ushr 24)
        answer.write(ttl ushr 16)
        answer.write(ttl ushr 8)
        answer.write(ttl)
        put16(answer, addr.size)
        answer.write(addr)
        return answer.toByteArray()
    }

    private fun read32(bytes: ByteBuffer, at: Int): Long =
        ((bytes.get(at).toLong() and 255) shl 24) or
            ((bytes.get(at + 1).toLong() and 255) shl 16) or
            ((bytes.get(at + 2).toLong() and 255) shl 8) or
            (bytes.get(at + 3).toLong() and 255)

    @Test fun parsesQueryAndProducesBoundedNxdomainWithMatchingQuestion() {
        val original = query()
        val decoded = requireNotNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(original), 0, original.size))
        assertEquals("tracker.example.com", decoded.name)
        assertEquals(0x1234, decoded.transactionId)
        assertTrue(decoded.cacheEligible)
        val output = ByteBuffer.allocateDirect(1232)
        val count = DnsWireCodec.writeNxDomain(decoded, output)
        assertEquals(original.size, count)
        assertEquals(0x81, output.get(2).toInt() and 255)
        assertEquals(3, output.get(3).toInt() and 15)
        assertEquals(0, output.get(7).toInt())
        assertTrue(DnsWireCodec.matchesReply(decoded, output, 0, count))
    }

    @Test fun cacheRewritesTransactionIdAndAllTtlsAndExpires() {
        var nowNanos = 0L
        val cache = DnsResponseCache(nanoTime = { nowNanos })
        val original = query()
        val question = requireNotNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(original), 0, original.size))
        val rawReply = response(original)
        val parsed = DnsWireCodec.positiveAnswer(
            question, ByteBuffer.wrap(rawReply), 0, rawReply.size)
        assertNotNull(parsed)
        assertEquals(120L, parsed!!.positiveMinimumTtl)
        val endpoint = DnsResponseCache.Resolver(4, 0L, 0x08080808, 53)
        assertTrue(cache.put(endpoint, question,
            ByteBuffer.wrap(rawReply), 0, rawReply.size))
        assertEquals(1, cache.size())

        nowNanos = 2_400_000_000L
        val newWire = query(id = 0x9ABC)
        val newQuestion = requireNotNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(newWire), 0, newWire.size))
        val hit = ByteBuffer.allocateDirect(1232)
        assertEquals(rawReply.size, cache.lookup(endpoint, newQuestion, hit))
        assertEquals(0x9A, hit.get(0).toInt() and 255)
        assertEquals(0xBC, hit.get(1).toInt() and 255)
        assertEquals(118L, read32(hit, parsed.ttlOffsets.single()))
        assertEquals(0, cache.lookup(
            endpoint.copy(destinationLow = 0x01010101), newQuestion, hit))
        // No answer may be reused by a different originating UDP flow.
        assertEquals(0, cache.lookup(
            endpoint.copy(sourcePort = 40000), newQuestion, hit))
        nowNanos = 121_000_000_000L
        assertEquals(0, cache.lookup(endpoint, newQuestion, hit))
        assertEquals(0, cache.size())
    }

    @Test fun rejectsForgedIdsQuestionsAndNoncacheableAnswers() {
        val q = query()
        val parsed = requireNotNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(q), 0, q.size))
        val answer = response(q)
        assertTrue(DnsWireCodec.matchesReply(parsed,
            ByteBuffer.wrap(answer), 0, answer.size))
        val wrongId = answer.clone()
        wrongId[0] = 0
        assertFalse(DnsWireCodec.matchesReply(parsed,
            ByteBuffer.wrap(wrongId), 0, wrongId.size))
        val wrongName = answer.clone()
        wrongName[14] = 'X'.code.toByte()
        assertFalse(DnsWireCodec.matchesReply(parsed,
            ByteBuffer.wrap(wrongName), 0, wrongName.size))
        val zeroTtl = response(q, ttl = 0)
        assertNull(DnsWireCodec.positiveAnswer(parsed,
            ByteBuffer.wrap(zeroTtl), 0, zeroTtl.size))
        val truncated = answer.copyOf(answer.size - 2)
        assertNull(DnsWireCodec.positiveAnswer(parsed,
            ByteBuffer.wrap(truncated), 0, truncated.size))
    }

    @Test fun txtSrvAndEdnsUseStrictUncacheablePassThrough() {
        for (qtype in listOf(16, 33, 5, 15, 65)) {
            val wire = query(type = qtype)
            assertNull(DnsWireCodec.readQuery(
                ByteBuffer.wrap(wire), 0, wire.size))
            val opaque = requireNotNull(DnsWireCodec.readQueryOpaque(
                ByteBuffer.wrap(wire), 0, wire.size))
            assertEquals(qtype, opaque.qType)
            assertFalse(opaque.cacheEligible)
            assertEquals("tracker.example.com", opaque.name)
            val result = ByteBuffer.allocateDirect(1232)
            val size = DnsWireCodec.writeNxDomain(opaque, result)
            assertEquals(wire.size, size)
            assertTrue(DnsWireCodec.matchesReply(opaque, result, 0, size))
            assertNull(DnsWireCodec.positiveAnswer(opaque, result, 0, size))
            val mismatched = result.duplicate()
            mismatched.put(1, (mismatched.get(1).toInt() xor 1).toByte())
            assertFalse(DnsWireCodec.matchesReply(opaque, mismatched, 0, size))
        }

        val edns = query().toMutableList()
        // ARCOUNT=1, append one well-formed empty OPT record.
        edns[11] = 1
        edns.addAll(listOf(
            0, 0, 41, 0x04, 0xD0, 0, 0, 0, 0, 0, 0,
        ).map { it.toByte() })
        val raw = edns.toByteArray()
        val parsed = requireNotNull(DnsWireCodec.readQueryOpaque(
            ByteBuffer.wrap(raw), 0, raw.size))
        assertFalse(parsed.cacheEligible)
    }

    @Test fun ipv6AaaaIsValidatedWithoutHardcodedUpstreamResolver() {
        val q = query(type = DnsWireCodec.TYPE_AAAA)
        val parsed = requireNotNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(q), 0, q.size))
        val ipv6 = byteArrayOf(
            0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 1,
        )
        val bytes = response(q, ttl = 45, addr = ipv6)
        assertNotNull(DnsWireCodec.positiveAnswer(
            parsed, ByteBuffer.wrap(bytes), 0, bytes.size))
    }

    @Test fun rejectsCompressedQuestionAndMalformedCounts() {
        val wire = query()
        wire[12] = 0xC0.toByte()
        assertNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(wire), 0, wire.size))
        val manyQuestions = query()
        manyQuestions[5] = 2
        assertNull(DnsWireCodec.readQuery(
            ByteBuffer.wrap(manyQuestions), 0, manyQuestions.size))
    }

    @Test fun optInBlockRulesRespectDnsLabelBoundaries() {
        val rules = DnsDomainRules(
            enabled = true, blockedDomains = setOf("Tracker.Example.COM."))
        assertTrue(rules.denies("tracker.example.com"))
        assertTrue(rules.denies("sub.tracker.example.com"))
        assertFalse(rules.denies("nottracker.example.com"))
        assertFalse(rules.denies("example.com"))
        assertFalse(DnsDomainRules(
            enabled = false, blockedDomains = rules.blocked).denies(
            "tracker.example.com"))
    }
}
