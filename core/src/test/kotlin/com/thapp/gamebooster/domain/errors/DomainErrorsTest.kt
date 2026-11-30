package com.thapp.gamebooster.domain.errors

import org.junit.Assert.assertEquals
import org.junit.Test

class DomainErrorsTest {
    @Test
    fun keepsTypedFailureEvidence() {
        val permission = PermissionDeniedException("WRITE_SECURE_SETTINGS")
        val verification = VerificationRejectedException("old", "unexpected")
        val rollback = RollbackRequiredException("snapshot-1")
        assertEquals("WRITE_SECURE_SETTINGS", permission.permission)
        assertEquals("old", verification.expected)
        assertEquals("snapshot-1", rollback.snapshotId)
    }
}
