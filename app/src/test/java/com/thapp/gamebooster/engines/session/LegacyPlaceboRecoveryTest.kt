package com.thapp.gamebooster.engines.session

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class LegacyPlaceboRecoveryTest {
    @Test fun legacyPlaceboCanOnlyBeRestoredNotAppliedAgain() = runTest {
        val key = "/proc/sys/net/ipv4/tcp_low_latency"
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        j.entries = listOf(TuningEntry(key, "0", "1", 8))
        t.values[key] = "1"
        try {
            tx.apply(listOf(key to "1"), 8)
            fail("A legacy placebo must not be applied")
        } catch (_: IllegalArgumentException) { }
        assertTrue(t.writes.isEmpty())
        assertTrue(tx.restore(8).verified)
        assertEquals("0", t.values[key])
    }
}
