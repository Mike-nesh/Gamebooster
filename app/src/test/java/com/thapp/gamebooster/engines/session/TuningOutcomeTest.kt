package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.core.result.VerificationStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class TuningOutcomeTest {
    @Test fun failedReadsDoNotProveIncompatibility() {
        assertEquals(VerificationStatus.FAILED, TuningOutcome(false, false, "No se pudo leer").verification)
        assertEquals(VerificationStatus.AUTHORIZATION_DENIED, TuningOutcome(false, false, "SecurityException",
            authorizationDenied = true).verification)
        assertEquals(VerificationStatus.NOT_SUPPORTED, TuningOutcome(false, false, "Panel sin 90 Hz",
            unsupported = true).verification)
        assertEquals(VerificationStatus.ROLLBACK_PENDING, TuningOutcome(false, true, "Restore pendiente",
            failed = true).verification)
        assertEquals(VerificationStatus.VERIFIED, TuningOutcome(true, false, "Readback confirmado").verification)
    }
}
