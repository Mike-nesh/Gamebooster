package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SnapshotRestoreReportFactoryTest {
    private fun report(found: Boolean, restored: Boolean, summary: String) =
        SnapshotRestoreReportFactory.create(found, restored, summary) { it.toString() }

    @Test fun incompleteRestoreIsNeverReportedAsAppliedSuccess() {
        val report = report(true, false, "DNS pendiente")
        assertEquals(OperationReport.ExecutionOutcome.PARTIAL, report.execution)
        assertEquals(VerificationStatus.FAILED, report.verification)
        assertFalse(report.wasVerified)
        assertTrue(report.needsUserAttention)
        assertNotNull(report.error)
    }
    @Test fun verifiedRestoreSucceedsOnlyWhenSnapshotExists() {
        assertTrue(report(true, true, "Restaurado").wasVerified)
        assertFalse(report(false, true, "Ausente").wasVerified)
    }
    @Test fun noSnapshotMeansNoExecution() {
        assertEquals(OperationReport.ExecutionOutcome.NOT_EXECUTED,
            report(false, false, "Sin instantánea").execution)
    }
}
