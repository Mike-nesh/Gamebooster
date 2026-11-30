package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.core.net.DnsWireCodec
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsOutstandingTrackerTest {
    private fun query(id: Int, type: Int) = DnsWireCodec.Question(
        transactionId = id, name = "example.com", qType = type,
        wireQuestion = byteArrayOf(7, 101, 120, 97, 109, 112, 108, 101,
            3, 99, 111, 109, 0, 0, type.toByte(), 0, 1),
        recursionDesired = true, cacheEligible = true,
    )

    private fun replyFor(id: Int): ByteBuffer = ByteBuffer.allocate(12).apply {
        put(0, (id ushr 8).toByte())
        put(1, id.toByte())
    }

    @Test fun aAndAaaaMayBeOutstandingTogetherAndCompleteOutOfOrder() {
        val tracker = DnsOutstandingTracker()
        val a = query(0x1280, DnsWireCodec.TYPE_A)
        val aaaa = query(0x1281, DnsWireCodec.TYPE_AAAA)
        assertTrue(tracker.register(a, nowNanos = 100))
        assertTrue(tracker.register(aaaa, nowNanos = 101))
        assertEquals(2, tracker.size)
        assertEquals(aaaa, tracker.candidate(replyFor(0x1281), 12, nowNanos = 102))
        assertTrue(tracker.complete(aaaa))
        assertEquals(a, tracker.candidate(replyFor(0x1280), 12, nowNanos = 103))
        assertTrue(tracker.complete(a))
        assertEquals(0, tracker.size)
    }

    @Test fun limitsMemoryAndRejectsDuplicateOrUnsolicitedId() {
        val tracker = DnsOutstandingTracker(maximum = 2)
        val a = query(1, DnsWireCodec.TYPE_A)
        assertTrue(tracker.register(a, nowNanos = 100))
        assertFalse(tracker.register(query(1, DnsWireCodec.TYPE_AAAA), nowNanos = 101))
        assertTrue(tracker.register(query(2, DnsWireCodec.TYPE_AAAA), nowNanos = 102))
        assertFalse(tracker.register(query(3, DnsWireCodec.TYPE_A), nowNanos = 103))
        assertNull(tracker.candidate(replyFor(777), 12, nowNanos = 104))
        assertEquals(2, tracker.size)
        assertTrue(tracker.complete(a))
        assertFalse(tracker.complete(a))
        assertTrue(tracker.register(query(3, DnsWireCodec.TYPE_A), nowNanos = 105))
    }

    @Test fun expiresStaleQueriesAndRejectsShortOrPastResponses() {
        val tracker = DnsOutstandingTracker(maximum = 2, lifetimeNanos = 50)
        val q = query(5, DnsWireCodec.TYPE_A)
        assertTrue(tracker.register(q, nowNanos = 100))
        assertNull(tracker.candidate(replyFor(5), 1, nowNanos = 110))
        assertEquals(q, tracker.candidate(replyFor(5), 12, nowNanos = 149))
        assertNull(tracker.candidate(replyFor(5), 12, nowNanos = 150))
        assertEquals(0, tracker.size)
        assertTrue(tracker.register(q, nowNanos = 200))
        assertNull(tracker.candidate(replyFor(5), 12, nowNanos = 199))
    }
}
