package com.thapp.gamebooster.engines.session

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TuningTransactionTest {
    @Test fun corruptJournalNeverAllowsWritesOrClaimsRecovery() = runTest {
        val journal = object : TuningJournal {
            override fun load() = emptyList<TuningEntry>()
            override fun save(entries: List<TuningEntry>) = error("Must not overwrite corrupt journal")
            override fun corruptionReport() = "Invalid data"
        }
        val transport = object : TuningTransport {
            override suspend fun read(key: String): String? = error("Must not read")
            override suspend fun write(key: String, value: String): Boolean = error("Must not write")
        }
        val tx = TuningTransaction(journal, transport, TransactionTestText::resolve)
        assertTrue(tx.apply(listOf("peak_refresh_rate" to "90.0"), 8).pending)
        assertFalse(tx.restore(8).verified)
    }

    @Test fun reportsContainTheActualReadbackStates() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j)
        val outcome = TuningTransaction(j, t, TransactionTestText::resolve).apply(listOf(
            "min_refresh_rate" to "90.0"), 8)
        assertEquals("min_refresh_rate=60.0", outcome.previousState)
        assertEquals("min_refresh_rate=90.0", outcome.newState)
        assertTrue(outcome.verified)
    }
    @Test fun angleExternalChangePreservesBothListsAndJournal() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        val packages = "angle_gl_driver_selection_pkgs"
        val drivers = "angle_gl_driver_selection_values"
        t.values[packages] = "com.example.game"
        t.values[drivers] = "native"
        j.entries = listOf(TuningEntry(packages, t.values.getValue(packages), "com.example.game", 8),
            TuningEntry(drivers, t.values.getValue(drivers), "angle", 8))
        t.values[packages] = "com.example.game"; t.values[drivers] = "angle"
        assertEquals(2, j.entries.size)
        t.values[packages] = "com.example.other"
        t.writes.clear()
        assertTrue(tx.restore(8).pending)
        assertTrue(t.writes.isEmpty())
        assertEquals("angle", t.values[drivers])
        assertEquals(2, j.entries.size)
    }

    @Test fun angleFailedRestoreKeepsPairUntilRetry() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        val packages = "angle_gl_driver_selection_pkgs"
        val drivers = "angle_gl_driver_selection_values"
        t.values[packages] = "null"; t.values[drivers] = "null"
        j.entries = listOf(TuningEntry(packages, t.values.getValue(packages), "com.example.game", 8),
            TuningEntry(drivers, t.values.getValue(drivers), "angle", 8))
        t.values[packages] = "com.example.game"; t.values[drivers] = "angle"
        t.denied = packages
        assertTrue(tx.restore(8).pending)
        assertEquals(2, j.entries.size)
        t.denied = null
        assertTrue(tx.restore(8).verified)
        assertEquals("null", t.values[packages])
        assertEquals("null", t.values[drivers])
        assertTrue(j.entries.isEmpty())
    }

    @Test fun journalExistsBeforeEveryWriteAndOriginalAbsenceRestores() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        assertTrue(tx.apply(listOf("peak_refresh_rate" to "90.0", "min_refresh_rate" to "90.0"), 8).verified)
        assertEquals(2, j.entries.size)
        assertTrue(tx.restore(8).verified)
        assertEquals("null", t.values["peak_refresh_rate"])
        assertEquals("60.0", t.values["min_refresh_rate"])
        assertTrue(j.entries.isEmpty())
    }
    @Test fun partialWriteFailureRollsBackSuccessfulWrites() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        t.denied = "min_refresh_rate"
        val result = tx.apply(listOf("peak_refresh_rate" to "90.0", "min_refresh_rate" to "90.0"), 8)
        assertFalse(result.verified); assertFalse(result.pending)
        assertEquals("null", t.values["peak_refresh_rate"])
        assertTrue(j.entries.isEmpty())
    }
    @Test fun diskFailurePreventsAllWrites() = runTest {
        val j = TransactionJournal(); j.fail = true; val t = TransactionTransport(j)
        try { TuningTransaction(j, t, TransactionTestText::resolve).apply(listOf("peak_refresh_rate" to "90"),
            8); fail() } catch (_: IllegalStateException) { }
        assertTrue(t.writes.isEmpty())
    }
    @Test fun missingReadPreventsMutation() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); t.offline = true
        assertFalse(TuningTransaction(j, t, TransactionTestText::resolve).apply(listOf(
            "peak_refresh_rate" to "90"), 8).verified)
        assertTrue(t.writes.isEmpty()); assertTrue(j.entries.isEmpty())
    }
    @Test fun processRestartRecoversSameJournal() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j)
        TuningTransaction(j, t, TransactionTestText::resolve).apply(listOf("peak_refresh_rate" to "90"), 8)
        assertTrue(TuningTransaction(j, t, TransactionTestText::resolve).restore(8).verified)
        assertEquals("null", t.values["peak_refresh_rate"])
    }
    @Test fun offlineRecoveryPreservesJournalForRetry() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        tx.apply(listOf("peak_refresh_rate" to "90"), 8); t.offline = true
        assertTrue(tx.restore(8).pending); assertEquals(1, j.entries.size)
        t.offline = false; assertTrue(tx.restore(8).verified)
    }
    @Test fun userChangesAreNotOverwrittenDuringRecovery() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        tx.apply(listOf("peak_refresh_rate" to "90"), 8); t.values["peak_refresh_rate"] = "120"
        assertTrue(tx.restore(8).verified); assertEquals("120", t.values["peak_refresh_rate"])
    }
    @Test fun oldBootKernelValuesAreNotReplayed() = runTest {
        val key = "/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"
        val j = TransactionJournal(); j.entries = listOf(TuningEntry(key, "performance", "schedutil", 8))
        val t = TransactionTransport(j); t.values[key] = "powersave"
        assertTrue(TuningTransaction(j, t, TransactionTestText::resolve).restore(9).verified)
        assertTrue(t.writes.isEmpty()); assertEquals("powersave", t.values[key])
    }
    @Test fun repeatedApplyDoesNotLoseOriginalSnapshot() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j); val tx = TuningTransaction(j, t,
            TransactionTestText::resolve)
        tx.apply(listOf("peak_refresh_rate" to "90"), 8)
        assertFalse(tx.apply(listOf("peak_refresh_rate" to "120"), 8).verified)
        assertEquals("null", j.entries.single().before)
    }
    @Test fun alreadyMatchingValueIsNeverClaimedAsOwned() = runTest {
        val j = TransactionJournal(); val t = TransactionTransport(j)
        assertTrue(TuningTransaction(j, t, TransactionTestText::resolve).apply(listOf(
            "min_refresh_rate" to "60"), 8).verified)
        assertTrue(j.entries.isEmpty()); assertTrue(t.writes.isEmpty())
    }
    @Test fun unknownBootPreservesKernelRecoveryUntilIdentityReturns() = runTest {
        val key = "/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"
        val j = TransactionJournal(); j.entries = listOf(TuningEntry(key, "performance", "schedutil", 8))
        val t = TransactionTransport(j); t.values[key] = "schedutil"
        val tx = TuningTransaction(j, t, TransactionTestText::resolve)
        val result = tx.restore(-1)
        assertFalse(result.verified); assertTrue(result.pending)
        assertEquals(1, j.entries.size); assertTrue(t.writes.isEmpty())
        assertTrue(tx.restore(8).verified); assertEquals("performance", t.values[key])
    }
    @Test fun unknownRecordedBootAlsoPreservesKernelJournal() = runTest {
        val key = "/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"
        val j = TransactionJournal(); j.entries = listOf(TuningEntry(key, "performance", "schedutil", -1))
        val t = TransactionTransport(j); t.values[key] = "schedutil"
        assertTrue(TuningTransaction(j, t, TransactionTestText::resolve).restore(10).pending)
        assertEquals(1, j.entries.size); assertTrue(t.writes.isEmpty())
    }

    @Test fun exceptionAfterWriteAttemptsImmediateRecovery() = runTest {
        val j = TransactionJournal(); val base = TransactionTransport(j)
        var failOnce = true
        val transport = object : TuningTransport by base {
            override suspend fun write(key: String, value: String): Boolean {
                val success = base.write(key, value)
                if (key == "min_refresh_rate" && failOnce) { failOnce = false; error("transport failed after write") }
                return success
            }
        }
        val result = TuningTransaction(j, transport, TransactionTestText::resolve).apply(listOf(
            "peak_refresh_rate" to "90", "min_refresh_rate" to "90"), 8)
        assertFalse(result.verified); assertFalse(result.pending)
        assertEquals("null", base.values["peak_refresh_rate"])
        assertEquals("60.0", base.values["min_refresh_rate"])
        assertTrue(j.entries.isEmpty())
    }
    @Test fun oneFailedRestoreDoesNotSkipIndependentEntries() = runTest {
        val j = TransactionJournal(); val base = TransactionTransport(j)
        TuningTransaction(j, base, TransactionTestText::resolve).apply(listOf("peak_refresh_rate" to "90",
            "min_refresh_rate" to "90"), 8)
        val transport = object : TuningTransport by base {
            override suspend fun read(key: String): String? {
                if (key == "min_refresh_rate") error("temporary read failure")
                return base.read(key)
            }
        }
        val result = TuningTransaction(j, transport, TransactionTestText::resolve).restore(8)
        assertTrue(result.pending)
        assertEquals("null", base.values["peak_refresh_rate"])
        assertEquals(listOf("min_refresh_rate"), j.entries.map { it.key })
    }

    @Test fun corruptedJournalReportsPendingInsteadOfSilentEmpty() = runTest {
        val journal = object : TuningJournal {
            override fun load() = emptyList<TuningEntry>()
            override fun save(entries: List<TuningEntry>) = Unit
            override fun corruptionReport() = "EOFException: cabecera truncada"
        }
        val transport = object : TuningTransport {
            override suspend fun read(key: String): String? = "null"
            override suspend fun write(key: String, value: String): Boolean = true
        }
        val result = TuningTransaction(journal, transport, TransactionTestText::resolve).restore(8)
        assertTrue(result.pending)
        assertFalse(result.verified)
        assertTrue(result.detail.contains("corrupto"))
    }
}
