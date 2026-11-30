package com.thapp.gamebooster.core.operation

import com.thapp.gamebooster.core.result.OperationReport
import com.thapp.gamebooster.core.result.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class BatchOutcomeEvaluatorTest {
    private fun report(
        execution: OperationReport.ExecutionOutcome = OperationReport.ExecutionOutcome.APPLIED,
        verification: VerificationStatus = VerificationStatus.APPLIED_VERIFIED,
    ) = OperationReport(
        action = "test", method = "test",
        authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
        compatibility = OperationReport.CompatibilityAssessment.UNVERIFIED,
        execution = execution, verification = verification,
        previousState = "before", newState = "after",
        reversible = false, restoration = null, error = null,
    )

    @Test fun emptyIsNotSuccess() {
        assertEquals(BatchOutcome.EMPTY, BatchOutcomeEvaluator.evaluate(emptyList()).outcome)
    }
    @Test fun verifiedCountsOnlyConfirmedReports() {
        val r = BatchOutcomeEvaluator.evaluate(listOf(report()))
        assertEquals(BatchOutcome.VERIFIED, r.outcome)
        assertEquals(1, r.verified)
    }
    @Test fun partialIsNeverFullyVerified() {
        val r = BatchOutcomeEvaluator.evaluate(listOf(report(OperationReport.ExecutionOutcome.PARTIAL)))
        assertEquals(BatchOutcome.INCOMPLETE, r.outcome)
        assertEquals(0, r.verified)
        assertEquals(1, r.appliedNotVerified)
    }
    @Test fun verificationFailureCountsAsFailure() {
        val r = BatchOutcomeEvaluator.evaluate(listOf(report(verification = VerificationStatus.FAILED)))
        assertEquals(BatchOutcome.FAILED, r.outcome)
        assertEquals(1, r.failed)
    }
    @Test fun pendingRollbackIsNotSuccess() {
        val r = BatchOutcomeEvaluator.evaluate(listOf(report(verification = VerificationStatus.ROLLBACK_PENDING)))
        assertEquals(BatchOutcome.INCOMPLETE, r.outcome)
    }
    @Test fun skippedIsNotSuccess() {
        val r = BatchOutcomeEvaluator.evaluate(listOf(report(OperationReport.ExecutionOutcome.NOT_EXECUTED,
            VerificationStatus.NOT_SUPPORTED)))
        assertEquals(BatchOutcome.EMPTY, r.outcome)
        assertEquals(1, r.skipped)
    }
    @Test fun mixedCountsCoverEveryReport() {
        val reports = listOf(
            report(), report(verification = VerificationStatus.APPLIED_NOT_VERIFIED),
            report(OperationReport.ExecutionOutcome.FAILED, VerificationStatus.FAILED),
            report(OperationReport.ExecutionOutcome.NOT_EXECUTED, VerificationStatus.REQUIRES_ROOT),
        )
        val r = BatchOutcomeEvaluator.evaluate(reports)
        assertEquals(1, r.verified)
        assertEquals(1, r.appliedNotVerified)
        assertEquals(1, r.failed)
        assertEquals(1, r.skipped)
        assertEquals(reports.size, r.verified + r.appliedNotVerified + r.failed + r.skipped)
    }
}
