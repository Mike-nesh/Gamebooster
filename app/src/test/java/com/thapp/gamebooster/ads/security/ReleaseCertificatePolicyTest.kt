package com.thapp.gamebooster.ads.security

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseCertificatePolicyTest {
    @Test fun missingOrPlaceholderConfigurationNeverAcceptsCertificate() {
        val certificate = "AB".repeat(32)
        assertFalse(ReleaseCertificatePolicy.matches(certificate, ""))
        assertFalse(ReleaseCertificatePolicy.matches(certificate, "REPLACE_WITH_OFFICIAL_SHA256"))
        assertFalse(ReleaseCertificatePolicy.matches(certificate, "AB".repeat(31)))
    }

    @Test fun normalizedExactCertificateMatchesButDifferentCertificateDoesNot() {
        val configured = List(32) { "ab" }.joinToString(":")
        assertTrue(ReleaseCertificatePolicy.matches("AB".repeat(32), configured))
        assertFalse(ReleaseCertificatePolicy.matches("CD".repeat(32), configured))
    }

    @Test fun playServicesIsNotThePlayStoreInstaller() {
        assertFalse(InstallerChecker.isPlayStoreInstaller("com.google.android.gms"))
        assertFalse(InstallerChecker.isPlayStoreInstaller(null))
        assertFalse(InstallerChecker.isPlayStoreInstaller("com.amazon.venezia"))
        assertTrue(InstallerChecker.isPlayStoreInstaller("com.android.vending"))
    }
}
