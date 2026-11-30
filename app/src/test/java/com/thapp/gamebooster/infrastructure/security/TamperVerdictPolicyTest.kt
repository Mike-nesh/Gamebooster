package com.thapp.gamebooster.infrastructure.security

import com.thapp.gamebooster.ads.security.IntegrityVerdict
import org.junit.Assert.assertEquals
import org.junit.Test

class TamperVerdictPolicyTest {
    @Test
    fun incompleteIntegrityMustRemainUnknown() {
        assertEquals(IntegrityVerdict.UNKNOWN, TamperVerdictPolicy.evaluate(
            false, true, true, true, false,
        ))
        assertEquals(IntegrityVerdict.UNKNOWN, TamperVerdictPolicy.evaluate(
            true, false, true, true, false,
        ))
    }

    @Test
    fun clockAndHostsVerdictsRetainLegacyOrder() {
        assertEquals(IntegrityVerdict.AD_BLOCKED, TamperVerdictPolicy.evaluate(
            true, true, false, false, true,
        ))
        assertEquals(IntegrityVerdict.TAMPERED, TamperVerdictPolicy.evaluate(
            true, true, true, false, true,
        ))
        assertEquals(IntegrityVerdict.CLOCK_UNTRUSTED, TamperVerdictPolicy.evaluate(
            true, true, true, false, false,
        ))
        assertEquals(IntegrityVerdict.OK, TamperVerdictPolicy.evaluate(
            true, true, true, true, false,
        ))
    }
}
