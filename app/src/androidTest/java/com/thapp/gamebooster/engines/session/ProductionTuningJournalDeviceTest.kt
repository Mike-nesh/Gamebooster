package com.thapp.gamebooster.engines.session

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the production journal in an isolated cache directory, never real settings. */
@RunWith(AndroidJUnit4::class)
class ProductionTuningJournalDeviceTest {
    @Test fun newStoreCannotOverwriteCorruptJournalBeforeFirstRead() = fixture { context, directory ->
        val file = File(directory, "tuning-recovery.v1")
        val corrupt = byteArrayOf(0, 0, 0, 99, 12, 34)
        file.writeBytes(corrupt)
        val store = TuningJournalStore(context)
        try {
            store.save(emptyList())
            fail("A new store overwrote an unread corrupt journal")
        } catch (_: IllegalStateException) {
            assertArrayEquals(corrupt, file.readBytes())
            assertNotNull(store.corruptionReport())
        }
    }

    @Test fun originalValueSurvivesStoreRestartAndAtomicBackupRecovery() = fixture { context, directory ->
        val entries = listOf(TuningEntry("min_refresh_rate", "60.0", "90.0", 7))
        TuningJournalStore(context).save(entries)
        assertEquals(entries, TuningJournalStore(context).load())
        val file = File(directory, "tuning-recovery.v1")
        file.copyTo(File(directory, "tuning-recovery.v1.bak"))
        file.writeBytes(byteArrayOf(1, 2))
        val recovered = TuningJournalStore(context)
        assertEquals(entries, recovered.load())
        recovered.save(emptyList())
        assertEquals(emptyList<TuningEntry>(), TuningJournalStore(context).load())
    }

    private fun fixture(test: (ContextWrapper, File) -> Unit) {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(app.cacheDir, "journal-test-${UUID.randomUUID()}")
        check(directory.mkdirs())
        val context = object : ContextWrapper(app) {
            override fun getNoBackupFilesDir(): File = directory
        }
        try { test(context, directory) } finally { directory.deleteRecursively() }
    }
}
