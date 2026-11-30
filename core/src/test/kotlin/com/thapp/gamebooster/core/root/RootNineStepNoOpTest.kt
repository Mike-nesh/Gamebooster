package com.thapp.gamebooster.core.root

import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import com.thapp.gamebooster.engines.session.TuningEntry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RootNineStepNoOpTest {
    private val path = "/sys/devices/system/cpu/cpufreq/policy0/scaling_governor"

    @Test fun alreadyAppliedIsVerifiedWithoutWritingOrOverwritingRecoveryJournal() = runBlocking {
        var writes = 0
        var saves = 0
        val saved = listOf(TuningEntry(path, "powersave", "schedutil", 3))
        val store = object : RootSnapshotStore {
            override fun load(): List<TuningEntry> = saved
            override fun save(entries: List<TuningEntry>) { saves++ }
        }
        val driver = driver("schedutil") { writes++ }
        val result = RootNineStepExecutor(driver, store).executeTransaction(
            "CPU governor", "root readback", listOf(NodeMutationRequest(path, "schedutil")),
        )
        assertEquals(OperationReport.ExecutionOutcome.NOT_EXECUTED, result.report.execution)
        assertEquals(VerificationStatus.VERIFIED, result.report.verification)
        assertTrue(result.report.newState.contains("Sin cambios"))
        assertEquals(0, writes)
        assertEquals(0, saves)
    }

    @Test fun changedValueIsAppliedAndVerifiedWithReadback() = runBlocking {
        var saves = 0
        var writes = 0
        var current = "powersave"
        val store = object : RootSnapshotStore {
            override fun load(): List<TuningEntry> = emptyList()
            override fun save(entries: List<TuningEntry>) { saves++ }
        }
        val driver = driver("powersave") { writes++ }
        // Use mutable driver so readback sees the new kernel value.
        val realDriver = object : RootNodeDriver by driver {
            override suspend fun read(path: String): String = current
            override suspend fun write(path: String, value: String): Boolean {
                writes++
                current = value
                return true
            }
        }
        val result = RootNineStepExecutor(realDriver, store).executeTransaction(
            "CPU governor", "root readback", listOf(NodeMutationRequest(path, "schedutil")),
        )
        assertEquals(OperationReport.ExecutionOutcome.APPLIED, result.report.execution)
        assertEquals(VerificationStatus.APPLIED_VERIFIED, result.report.verification)
        assertEquals(1, writes)
        assertEquals(1, saves)
    }

    private fun driver(value: String, onWrite: () -> Unit) = object : RootNodeDriver {
        override suspend fun exists(path: String) = true
        override suspend fun read(path: String): String = value
        override suspend fun write(path: String, value: String): Boolean { onWrite(); return true }
        override suspend fun listDirectories(parentPath: String, prefix: String) = emptyList<String>()
        override suspend fun pidOf(packageName: String): Int? = null
        override fun deviceCodeName() = "test"
        override fun deviceModel() = "test"
        override fun isCharging() = false
        override fun bootId() = 3
    }
}
