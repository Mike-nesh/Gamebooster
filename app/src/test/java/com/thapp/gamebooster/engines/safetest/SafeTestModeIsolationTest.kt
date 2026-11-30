package com.thapp.gamebooster.engines.safetest

import com.thapp.gamebooster.engines.session.TestAppStrings
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeTestModeIsolationTest {
    private val dispatchers = object : DispatcherProvider {
        override val default: CoroutineDispatcher = Dispatchers.Default
        override val io: CoroutineDispatcher = Dispatchers.Default
        override val main: CoroutineDispatcher = Dispatchers.Default
    }
    private fun create(): Pair<SafeTestMode, SafeTestTimer> {
        val timer = SafeTestTimer(TestAppStrings, dispatchers)
        return SafeTestMode(TestAppStrings, timer, dispatchers) to timer
    }
    @Test fun confirmingOneLeavesAnotherPending() {
        val (mode, timer) = create()
        mode.begin("size", "Resolution", { "not called" }, 60_000L)
        mode.begin("angle", "Driver", { "not called" }, 60_000L)
        val tickets = mode.pendingTests.value
        try {
            assertEquals(2, tickets.size)
            assertTrue(mode.confirm(tickets.first().ticketId))
            assertEquals(1, mode.pendingTests.value.size)
            assertTrue(timer.isPending(tickets.last().ticketId))
        } finally { tickets.forEach { mode.confirm(it.ticketId) } }
    }
    @Test fun dismissDoesNotDiscardPendingRecovery() {
        val (mode, _) = create()
        mode.begin("size", "Resolution", { "not called" }, 60_000L)
        val ticket = mode.pendingTests.value.single().ticketId
        try {
            mode.cancel()
            mode.reset()
            assertEquals(1, mode.pendingTests.value.size)
        } finally { mode.confirm(ticket) }
    }
    @Test fun repeatedActionGetsIndependentTickets() {
        val (mode, _) = create()
        mode.begin("same", "First", { "not called" }, 60_000L)
        mode.begin("same", "Second", { "not called" }, 60_000L)
        val tickets = mode.pendingTests.value
        try { assertEquals(2, tickets.map { it.ticketId }.toSet().size) }
        finally { tickets.forEach { mode.confirm(it.ticketId) } }
    }
    @Test fun expirationRunsItsCallbackOnce() {
        val (mode, _) = create()
        val completed = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger(0)
        mode.begin("expiry", "Expiry test", {
            calls.incrementAndGet()
            completed.countDown()
            "callback only; no device operation"
        }, 25L)
        assertTrue(completed.await(5, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, calls.get())
        assertTrue(mode.pendingTests.value.isEmpty())
    }
}
