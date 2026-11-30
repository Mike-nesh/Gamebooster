package com.thapp.gamebooster.core.result

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationReportVerificationTest {
    private fun verified() = OperationReport(
        action = "test", method = "test",
        authorizationRequirement = OperationReport.AuthorizationRequirement.NORMAL,
        compatibility = OperationReport.CompatibilityAssessment.SUPPORTED,
        execution = OperationReport.ExecutionOutcome.APPLIED,
        verification = VerificationStatus.APPLIED_VERIFIED,
        previousState = "before", newState = "after",
        reversible = false, restoration = null, error = null,
    )
    @Test fun confirmedSupportedReportIsVerified() {
        assertTrue(verified().wasVerified)
        assertFalse(verified().needsUserAttention)
    }
    @Test fun partialReportIsNotVerified() {
        val r = verified().copy(execution = OperationReport.ExecutionOutcome.PARTIAL)
        assertFalse(r.wasVerified)
        assertTrue(r.needsUserAttention)
    }
    @Test fun unverifiedWriteNeedsAttention() {
        val r = verified().copy(verification = VerificationStatus.APPLIED_NOT_VERIFIED)
        assertFalse(r.wasVerified)
        assertTrue(r.needsUserAttention)
    }
    @Test fun unsupportedCompatibilityCannotVerify() {
        val r = verified().copy(compatibility = OperationReport.CompatibilityAssessment.UNVERIFIED)
        assertFalse(r.wasVerified)
        assertTrue(r.needsUserAttention)
    }
    @Test fun pendingAndFailedRollbackNeedAttention() {
        assertTrue(verified().copy(verification = VerificationStatus.ROLLBACK_PENDING).needsUserAttention)
        assertTrue(verified().copy(verification = VerificationStatus.ROLLBACK_FAILED).needsUserAttention)
    }
    @Test fun missingPrivilegeNeedsAttention() {
        val r = OperationReport.notExecuted("test", "test", "Root required", verificationStatus =
            VerificationStatus.REQUIRES_ROOT)
        assertFalse(r.wasVerified)
        assertTrue(r.needsUserAttention)
    }
}
