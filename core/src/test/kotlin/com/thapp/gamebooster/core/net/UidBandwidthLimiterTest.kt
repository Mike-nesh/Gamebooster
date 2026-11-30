package com.thapp.gamebooster.core.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic JVM fixtures; no Android/Gradle/ADB/network tests executed.
 */
class UidBandwidthLimiterTest {
    private val uid = 10_021
    private val anotherUid = 10_022
    private val up = UidBandwidthLimiter.Direction.UPLOAD
    private val down = UidBandwidthLimiter.Direction.DOWNLOAD

    @Test fun sameUidFlowsShareOneUploadBucket() {
        var now = 0L
        val limiter = UidBandwidthLimiter { now }
        assertTrue(limiter.configure(uid, 16 * 1024))
        assertEquals(4096, limiter.available(uid, up))
        val a = limiter.reserve(uid, up, 3000)
        assertEquals(3000, a)
        assertTrue(limiter.settle(uid, up, a, 3000))
        // A second flow on the same UID cannot borrow unlimited credit.
        val b = limiter.reserve(uid, up, 3000)
        assertEquals(1096, b)
        assertTrue(limiter.settle(uid, up, b, b))
        assertEquals(0, limiter.available(uid, up))
        assertEquals(0, limiter.suggestedReceiveWindow(uid))
        now += 250_000_000L
        assertEquals(4096, limiter.available(uid, up))
        assertEquals(4096, limiter.suggestedReceiveWindow(uid))
        assertEquals(4096L, limiter.snapshot().uploadBytes)
    }

    @Test fun uploadDownloadAndDifferentUidsAreIndependent() {
        val limiter = UidBandwidthLimiter { 0L }
        assertTrue(limiter.configure(uid, 64 * 1024))
        assertTrue(limiter.configure(anotherUid, 16 * 1024))
        assertTrue(limiter.reserveDatagram(uid, up, 1400))
        assertTrue(limiter.commitDatagram(uid, up, 1400))
        assertEquals(16384 - 1400, limiter.available(uid, up))
        assertEquals(16384, limiter.available(uid, down))
        assertEquals(4096, limiter.available(anotherUid, up))
        assertTrue(limiter.reserveDatagram(anotherUid, down, 1000))
        limiter.refundDatagram(anotherUid, down, 1000)
        assertEquals(4096, limiter.available(anotherUid, down))
    }

    @Test fun noImplicitUnlimitedForUnconfiguredOrSystemUid() {
        val limiter = UidBandwidthLimiter { 0L }
        assertFalse(limiter.configure(9999, 16 * 1024))
        assertFalse(limiter.configure(uid, 0))
        assertFalse(limiter.configure(uid, 20 * 1024 * 1024))
        assertEquals(0, limiter.reserve(uid, up, 100))
        assertFalse(limiter.reserveDatagram(uid, down, 1))
        assertEquals(0, limiter.suggestedReceiveWindow(uid))
        assertEquals(0, limiter.snapshot().configuredUids)
    }

    @Test fun partialSocketWriteRefundsUnusedCredits() {
        val limiter = UidBandwidthLimiter { 0L }
        assertTrue(limiter.configure(uid, 16 * 1024))
        val allowed = limiter.reserve(uid, up, 1000)
        assertEquals(1000, allowed)
        assertTrue(limiter.settle(uid, up, allowed, 250))
        assertEquals(4096 - 250, limiter.available(uid, up))
        assertEquals(250L, limiter.snapshot().uploadBytes)
    }

    @Test fun udpCannotSendPartOfDatagramWhenCreditExhausted() {
        var now = 0L
        val limiter = UidBandwidthLimiter { now }
        assertTrue(limiter.configure(uid, 16 * 1024))
        assertTrue(limiter.reserveDatagram(uid, up, 4000))
        assertFalse(limiter.reserveDatagram(uid, up, 500))
        assertEquals(96, limiter.available(uid, up))
        limiter.refundDatagram(uid, up, 4000)
        assertEquals(4096, limiter.available(uid, up))
        now += 1_000_000_000L
        assertEquals(4096, limiter.available(uid, up))
    }

    @Test fun policyRevisionResetRevokesCreditsWithoutBorrowingThem() {
        var now = 0L
        val limiter = UidBandwidthLimiter { now }
        assertTrue(limiter.configure(uid, 256 * 1024))
        assertEquals(65536, limiter.available(uid, up))
        assertEquals(12345, limiter.reserve(uid, up, 12345))
        assertTrue(limiter.settle(uid, up, 12345, 12345))
        assertTrue(limiter.configure(uid, 16 * 1024))
        assertEquals(4096, limiter.available(uid, up))
        limiter.remove(uid)
        assertEquals(0, limiter.reserve(uid, up, 1))
        assertTrue(limiter.configure(uid, 16 * 1024))
        limiter.clear()
        assertEquals(0, limiter.available(uid, up))
        assertEquals(0, limiter.snapshot().configuredUids)
    }

    @Test fun timeMovesBackwardsWithoutGeneratingTokens() {
        var now = 1_000_000_000L
        val limiter = UidBandwidthLimiter { now }
        assertTrue(limiter.configure(uid, 16 * 1024))
        assertTrue(limiter.reserveDatagram(uid, up, 4096))
        now -= 500_000_000L
        assertEquals(0, limiter.available(uid, up))
        now += 500_000_000L
        assertEquals(0, limiter.available(uid, up))
        now += 100_000_000L
        assertTrue(limiter.available(uid, up) in 1638..1639)
    }
}
