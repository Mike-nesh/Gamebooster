package com.thapp.gamebooster.infrastructure.security

import com.thapp.gamebooster.ads.security.IntegrityVerdict

object TamperVerdictPolicy {
    fun evaluate(
        signatureValid: Boolean,
        basicIntegrityVerified: Boolean,
        hostsClean: Boolean,
        clockTrusted: Boolean,
        clockTampered: Boolean,
    ): IntegrityVerdict = when {
        !signatureValid -> IntegrityVerdict.UNKNOWN
        !basicIntegrityVerified -> IntegrityVerdict.UNKNOWN
        !hostsClean -> IntegrityVerdict.AD_BLOCKED
        !clockTrusted -> if (clockTampered) IntegrityVerdict.TAMPERED else IntegrityVerdict.CLOCK_UNTRUSTED
        else -> IntegrityVerdict.OK
    }
}
