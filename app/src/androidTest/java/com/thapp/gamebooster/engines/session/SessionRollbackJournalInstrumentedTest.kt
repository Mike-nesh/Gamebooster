package com.thapp.gamebooster.engines.session

import android.util.AtomicFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An on-device, isolated FILE-BACKED rollback test with a SYNTHETIC
 * transport. No Android Settings, Root, ADB, sysfs or real game data
 * are written. Never run until explicit "pruébalo" authorization.
 */
@RunWith(AndroidJUnit4::class)
class SessionRollbackJournalInstrumentedTest {
    @Test
    fun journalSurvivesControllerRestartAndIsClearedOnlyAfterVerifiedReadback() =
        runBlocking {
            assumeTrue(
                "Explicit on-device rollback simulation opt-in required",
                InstrumentationRegistry.getArguments()
                    .getString("gbValidateRollbackJournal") == "true",
            )
            val context = InstrumentationRegistry.getInstrumentation()
                .targetContext.applicationContext
            val directory = File(context.cacheDir, "gb_rollback_test_${UUID.randomUUID()}")
            check(directory.mkdirs())
            try {
                val path = File(directory, "isolated-journal.bin")
                val journal = IsolatedFileJournal(path)
                val virtual = SyntheticTuningTransport(journal)
                val tx = TuningTransaction(journal, virtual) { id, _ ->
                    "test-res-$id"
                }
                assertTrue(tx.apply(
                    listOf("min_refresh_rate" to "90.0"), boot = 7).verified)
                assertEquals("90.0", virtual.values["min_refresh_rate"])
                assertTrue(
                    "Original value must be on disk before any synthetic write",
                    path.isFile && journal.load().single().before == "60.0",
                )
                assertEquals(1, virtual.writes)

                // Reconstruct the journal object from the same AtomicFile path.
                val restoredJournal = IsolatedFileJournal(path)
                virtual.journal = restoredJournal
                virtual.blockRestoringOriginal = true
                val interrupted = TuningTransaction(restoredJournal, virtual) { id, _ ->
                    "test-res-$id"
                }
                val firstTry = interrupted.restore(boot = 7)
                assertTrue(firstTry.pending)
                assertFalse(firstTry.verified)
                assertEquals("90.0", virtual.values["min_refresh_rate"])
                assertEquals(
                    "Failed readback/write must retain the durable journal",
                    1, IsolatedFileJournal(path).load().size,
                )

                virtual.blockRestoringOriginal = false
                val retry = TuningTransaction(IsolatedFileJournal(path), virtual) { id, _ ->
                    "test-res-$id"
                }
                val result = retry.restore(boot = 7)
                assertTrue(result.verified)
                assertFalse(result.pending)
                assertEquals("60.0", virtual.values["min_refresh_rate"])
                assertTrue(IsolatedFileJournal(path).load().isEmpty())
            } finally {
                // Isolated cache fixture only. Never touch the real
                // TuningJournalStore in noBackupFilesDir.
                directory.deleteRecursively()
            }
        }

    private class IsolatedFileJournal(path: File) : TuningJournal {
        private val atomic = AtomicFile(path)

        @Synchronized
        override fun load(): List<TuningEntry> {
            if (!atomic.baseFile.exists()) return emptyList()
            return DataInputStream(atomic.openRead()).use { input ->
                require(input.readInt() == 1)
                val count = input.readInt()
                require(count in 0..128)
                List(count) {
                    TuningEntry(input.readUTF(), input.readUTF(),
                        input.readUTF(), input.readInt())
                }.also { require(input.read() == -1) }
            }
        }

        @Synchronized
        override fun save(entries: List<TuningEntry>) {
            require(entries.size <= 128)
            val stream = atomic.startWrite()
            try {
                val output = DataOutputStream(stream)
                output.writeInt(1)
                output.writeInt(entries.size)
                entries.forEach {
                    output.writeUTF(it.key)
                    output.writeUTF(it.before)
                    output.writeUTF(it.requested)
                    output.writeInt(it.boot)
                }
                output.flush()
                stream.fd.sync()
                atomic.finishWrite(stream)
            } catch (error: Exception) {
                atomic.failWrite(stream)
                throw error
            }
            check(load() == entries) { "Atomic journal readback mismatched" }
        }
    }

    private class SyntheticTuningTransport(
        var journal: IsolatedFileJournal,
    ) : TuningTransport {
        val values = mutableMapOf("min_refresh_rate" to "60.0")
        var writes = 0
        var blockRestoringOriginal = false

        override suspend fun read(key: String): String? = values[key]

        override suspend fun write(key: String, value: String): Boolean {
            // Each synthetic write is preceded by a durable snapshot.
            require(journal.load().any {
                it.key == key && it.before == "60.0"
            }) { "No durable journal before mutation" }
            if (blockRestoringOriginal && value == "60.0") return false
            values[key] = value
            writes++
            return values[key] == value
        }
    }
}
