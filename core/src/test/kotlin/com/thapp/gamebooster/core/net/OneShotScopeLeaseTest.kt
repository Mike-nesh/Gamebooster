package com.thapp.gamebooster.core.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class OneShotScopeLeaseTest {
    private data class Scope(val revision: Long, val allowed: Set<String>)

    @Test fun fabricatedEqualValueCannotConsumeTicket() {
        val lease = OneShotScopeLease<Scope>()
        val authentic = Scope(1L, setOf("com.example.one"))
        val forged = authentic.copy()
        lease.publish(authentic)
        assertFalse(lease.consume(forged))
        assertTrue(lease.consume(authentic))
        assertFalse(lease.consume(authentic))
    }

    @Test fun latestPreparedScopeReplacesStaleScope() {
        val lease = OneShotScopeLease<Scope>()
        val old = Scope(1L, setOf("com.example.old"))
        val current = Scope(2L, setOf("com.example.current"))
        lease.publish(old)
        lease.publish(current)
        assertFalse(lease.consume(old))
        assertTrue(lease.consume(current))
    }

    @Test fun revokeDiscardsUninstalledScope() {
        val lease = OneShotScopeLease<Scope>()
        val candidate = Scope(1L, setOf("com.example.one"))
        lease.publish(candidate)
        lease.revoke()
        assertFalse(lease.consume(candidate))
    }

    @Test fun concurrentInstallOnlyOneCanConsume() {
        val lease = OneShotScopeLease<Scope>()
        val plan = Scope(1L, setOf("com.example.one"))
        lease.publish(plan)
        val gate = CountDownLatch(1)
        val done = CountDownLatch(16)
        val winners = AtomicInteger()
        repeat(16) {
            thread {
                try {
                    gate.await()
                    if (lease.consume(plan)) winners.incrementAndGet()
                } finally {
                    done.countDown()
                }
            }
        }
        gate.countDown()
        done.await()
        assertTrue(winners.get() == 1)
    }
}
