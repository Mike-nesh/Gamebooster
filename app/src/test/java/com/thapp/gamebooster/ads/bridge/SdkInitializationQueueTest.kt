package com.thapp.gamebooster.ads.bridge

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SdkInitializationQueueTest {
    @Test fun concurrentCallersWaitForTheSameInitializationCompletion() {
        val queue = SdkInitializationQueue()
        val starters = AtomicInteger()
        val callbacks = AtomicInteger()
        val joined = CountDownLatch(40)
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(40) {
                pool.execute {
                    if (queue.join { ok -> if (ok) callbacks.incrementAndGet() }) starters.incrementAndGet()
                    joined.countDown()
                }
            }
            assertTrue(joined.await(5, TimeUnit.SECONDS))
            assertEquals(1, starters.get())
            assertEquals(0, callbacks.get())
            queue.complete(true)
            assertEquals(40, callbacks.get())
            assertFalse(queue.join { if (it) callbacks.incrementAndGet() })
            assertEquals(41, callbacks.get())
        } finally { pool.shutdownNow() }
    }

    @Test fun failedInitializationNotifiesAllWaitersAndAllowsRetry() {
        val queue = SdkInitializationQueue()
        val results = mutableListOf<Boolean>()
        assertTrue(queue.join { results += it })
        assertFalse(queue.join { results += it })
        queue.complete(false)
        assertEquals(listOf(false, false), results)
        assertTrue(queue.join { results += it })
        queue.complete(true)
        assertEquals(listOf(false, false, true), results)
    }

    @Test fun throwingWaiterDoesNotHideCompletionFromOthers() {
        val queue = SdkInitializationQueue()
        var observed = false
        queue.join { error("Broken caller") }
        queue.join { observed = it }
        queue.complete(true)
        assertTrue(observed)
    }
}
