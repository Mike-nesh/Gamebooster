package com.thapp.gamebooster.engines.session

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionSafetyTest {
    private class Journal : TuningJournal {
        var entries = emptyList<TuningEntry>()
        override fun load() = entries
        override fun save(entries: List<TuningEntry>) { this.entries = entries.toList() }
    }

    @Test fun ignoredSecondWriteRollsBackFirstAndReportsFailure() = runTest {
        val journal = Journal()
        val values = mutableMapOf("peak_refresh_rate" to "60", "min_refresh_rate" to "60")
        val restores = mutableListOf<String>()
        val transport = object : TuningTransport {
            override suspend fun read(key: String) = values[key]
            override suspend fun write(key: String, value: String): Boolean {
                assertTrue(journal.entries.any { it.key == key && it.before == "60" })
                if (key == "peak_refresh_rate") values[key] = value
                return true // The fake driver ignores min_refresh_rate, despite reporting success.
            }
            override suspend fun restore(entry: TuningEntry): Boolean {
                restores += entry.key; values[entry.key] = entry.before; return true
            }
        }
        val result = TuningTransaction(journal, transport, TransactionTestText::resolve).apply(values.keys.map {
            it to "120" }, 1)
        assertFalse(result.verified)
        assertTrue(result.failed)
        assertFalse(result.pending)
        assertEquals(listOf("peak_refresh_rate"), restores)
        assertTrue(values.values.all { it == "60" })
        assertTrue(journal.entries.isEmpty())
    }

    @Test fun missingNodePreventsSnapshotAndEveryWrite() = runTest {
        val journal = Journal()
        val transport = object : TuningTransport {
            override suspend fun read(key: String): String? = null
            override suspend fun write(key: String, value: String): Boolean = error("Unexpected write")
        }
        val result = TuningTransaction(journal, transport, TransactionTestText::resolve).apply(
            listOf("/sys/devices/system/cpu/cpufreq/policy99/scaling_governor" to "schedutil"), 1)
        assertFalse(result.verified)
        assertFalse(result.pending)
        assertTrue(journal.entries.isEmpty())
    }

    @Test fun retiredSettingsOnlyRestoreFromHistoricEntries() = runTest {
        for ((key, before, requested) in listOf(
            Triple("/proc/sys/vm/swappiness", "60", "100"),
            Triple("/proc/sys/net/ipv4/tcp_fastopen", "1", "3"),
            Triple("/sys/block/sda/queue/read_ahead_kb", "128", "512"),
            Triple("wm:density", "reset", "300"),
            Triple("idle:com.example.game", "0", "1"),
            Triple("/proc/sys/kernel/panic", "0", "5"))) {
            val journal = Journal()
            var current = requested
            val transport = object : TuningTransport {
                override suspend fun read(key: String) = current
                override suspend fun write(key: String, value: String): Boolean = error("New application forbidden")
                override suspend fun restore(entry: TuningEntry): Boolean { current = entry.before; return true }
            }
            val tx = TuningTransaction(journal, transport, TransactionTestText::resolve)
            assertTrue(key, runCatching { tx.apply(listOf(key to requested), 1) }.isFailure)
            journal.entries = listOf(TuningEntry(key, before, requested, 1))
            assertTrue(key, tx.restore(1).verified)
            assertEquals(before, current)
            assertTrue(journal.entries.isEmpty())
        }
    }
}
