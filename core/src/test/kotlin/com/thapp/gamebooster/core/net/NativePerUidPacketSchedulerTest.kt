package com.thapp.gamebooster.core.net

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class NativePerUidPacketSchedulerTest {
    private val uidA = 10100
    private val uidB = 10200
    private val uidC = 10300

    private fun bytes(tag: Int): ByteArray = byteArrayOf(tag.toByte(), 7, 9)

    @Test
    fun throttledUidCannotHoldAnotherUidBehindItsEmptyQuota() {
        val scheduler = NativePerUidPacketScheduler(1500)
        repeat(8) {
            assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
                scheduler.offer(uidA, bytes(it), 3))
        }
        assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
            scheduler.offer(uidB, bytes(99), 3))
        val saturated = scheduler.next()!!
        assertEquals(uidA, saturated.uid)
        // A remains blocked; no dequeue/credit. The next eligible UID
        // gets its turn immediately instead of waiting for A's budget.
        val b = scheduler.next()!!
        assertEquals(uidB, b.uid)
        assertEquals(99, b.data[0].toInt() and 255)
        assertTrue(scheduler.complete(b))
        val stillA = scheduler.next()!!
        assertSame(saturated, stillA)
        assertEquals(8, scheduler.snapshot().queuedPackets)
    }

    @Test
    fun roundRobinIsFairAndPreservesFifoWithinEachUid() {
        val scheduler = NativePerUidPacketScheduler(1500)
        repeat(3) { i ->
            assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
                scheduler.offer(uidA, bytes(i), 3))
            assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
                scheduler.offer(uidB, bytes(10 + i), 3))
            assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
                scheduler.offer(uidC, bytes(20 + i), 3))
        }
        val expected = listOf(
            uidA to 0, uidB to 10, uidC to 20,
            uidA to 1, uidB to 11, uidC to 21,
            uidA to 2, uidB to 12, uidC to 22,
        )
        expected.forEach { (uid, tag) ->
            val packet = scheduler.next()!!
            assertEquals(uid, packet.uid)
            assertEquals(tag, packet.data[0].toInt() and 255)
            assertTrue(scheduler.complete(packet))
        }
        assertNull(scheduler.next())
        assertEquals(9L, scheduler.snapshot().completedPackets)
    }

    @Test
    fun aBlockedHeadDoesNotReorderItsOwnLaterSegments() {
        val scheduler = NativePerUidPacketScheduler(1500)
        scheduler.offer(uidA, bytes(1), 3)
        scheduler.offer(uidA, bytes(2), 3)
        scheduler.offer(uidB, bytes(3), 3)
        val first = scheduler.next()!!
        assertSame(first, scheduler.next()!!.let {
            assertEquals(uidB, it.uid)
            scheduler.next()
        })
        assertTrue(scheduler.complete(first))
        assertEquals(uidB, scheduler.next()!!.uid)
        assertEquals(2, scheduler.next()!!.data[0].toInt() and 255)
    }

    @Test
    fun memoryAndUidCapsAreEnforcedWithoutEvictingAcceptedTcp() {
        val scheduler = NativePerUidPacketScheduler(
            1500, maxPerUid = 2, maxPackets = 3, maxUids = 2)
        assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
            scheduler.offer(uidA, bytes(1), 3))
        assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
            scheduler.offer(uidA, bytes(2), 3))
        assertEquals(NativePerUidPacketScheduler.Submit.FULL,
            scheduler.offer(uidA, bytes(3), 3))
        assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
            scheduler.offer(uidB, bytes(4), 3))
        assertEquals(NativePerUidPacketScheduler.Submit.FULL,
            scheduler.offer(uidC, bytes(5), 3))
        assertEquals(NativePerUidPacketScheduler.Submit.FULL,
            scheduler.offer(uidB, bytes(6), 3))
        assertEquals(3, scheduler.snapshot().queuedPackets)
        assertEquals(3L, scheduler.snapshot().rejectedPackets)
        assertEquals(3, scheduler.snapshot().peakQueuedPackets)
    }

    @Test
    fun sourceArrayCannotMutateEnqueuedIpDatagram() {
        val scheduler = NativePerUidPacketScheduler(1500)
        val source = bytes(22)
        assertEquals(NativePerUidPacketScheduler.Submit.ACCEPTED,
            scheduler.offer(uidA, source, source.size))
        source[0] = 0
        assertEquals(22, scheduler.next()!!.data[0].toInt() and 255)
        assertEquals(NativePerUidPacketScheduler.Submit.INVALID,
            scheduler.offer(5, source, source.size))
        assertEquals(NativePerUidPacketScheduler.Submit.INVALID,
            scheduler.offer(uidA, ByteArray(1501), 1501))
        assertEquals(NativePerUidPacketScheduler.Submit.INVALID,
            scheduler.offer(uidA, source, source.size + 1))
    }

    @Test
    fun expiryIsReportedWithoutSilentlyDiscardingPackets() {
        var now = 1000L
        val scheduler = NativePerUidPacketScheduler(1500, nowMillis = { now })
        scheduler.offer(uidA, bytes(1), 3)
        val first = scheduler.next()!!
        now += 16_000L
        assertEquals(16_000L, scheduler.ageMillis(first))
        assertEquals(1, scheduler.snapshot().queuedPackets)
        assertSame(first, scheduler.next())
        scheduler.close()
        assertNull(scheduler.next())
        assertEquals(0, scheduler.snapshot().queuedPackets)
        assertEquals(NativePerUidPacketScheduler.Submit.CLOSED,
            scheduler.offer(uidA, bytes(2), 3))
    }

    @Test
    fun concurrentProducersCannotOverflowOneUidOrGlobalCapacity() {
        val scheduler = NativePerUidPacketScheduler(1500,
            maxPerUid = 16, maxPackets = 32, maxUids = 4)
        val ready = CountDownLatch(1)
        val done = CountDownLatch(8)
        val accepted = AtomicInteger()
        val errors = AtomicInteger()
        repeat(8) { worker ->
            Thread {
                try {
                    ready.await()
                    repeat(120) {
                        val result = scheduler.offer(
                            listOf(uidA, uidB, uidC)[worker % 3],
                            bytes(worker), 3)
                        when (result) {
                            NativePerUidPacketScheduler.Submit.ACCEPTED ->
                                accepted.incrementAndGet()
                            NativePerUidPacketScheduler.Submit.FULL -> Unit
                            else -> errors.incrementAndGet()
                        }
                    }
                } catch (_: Exception) {
                    errors.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }.start()
        }
        ready.countDown()
        assertTrue(done.await(5, TimeUnit.SECONDS))
        assertEquals(0, errors.get())
        assertEquals(accepted.get(), scheduler.snapshot().queuedPackets)
        assertTrue(scheduler.snapshot().queuedPackets <= 32)
        assertTrue(scheduler.snapshot().activeUids <= 3)
        var drained = 0
        while (true) {
            val packet = scheduler.next() ?: break
            assertTrue(scheduler.complete(packet))
            drained++
        }
        assertEquals(accepted.get(), drained)
    }
}
