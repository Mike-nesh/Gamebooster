package com.thapp.gamebooster.privileged.adb

import java.security.cert.CertificateException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbTlsServerIdentityTest {
    @Test
    fun recognizesTypedServerIdentityMismatch() {
        assertTrue(AdbServerIdentityChangedException().hasChangedAdbServerIdentity())
    }

    @Test
    fun recognizesMismatchWithinTlsAndProviderWrappers() {
        val provider = IllegalStateException("Trust manager failed",
            AdbServerIdentityChangedException())
        val handshake = SSLHandshakeException("TLS handshake refused")
            .apply { initCause(provider) }

        assertTrue(handshake.hasChangedAdbServerIdentity())
    }

    @Test
    fun recognizesLegacyCertificateExceptionFromTlsProvider() {
        val handshake = SSLHandshakeException("Handshake failed").apply {
            initCause(CertificateException(ADB_SERVER_IDENTITY_CHANGED))
        }

        assertTrue(handshake.hasChangedAdbServerIdentity())
    }

    @Test
    fun doesNotMisclassifyUnrelatedTlsFailures() {
        val expired = SSLHandshakeException("Certificate expired")
            .apply { initCause(CertificateException("Not valid yet")) }
        val noConnection = IllegalStateException("Not paired")

        assertFalse(expired.hasChangedAdbServerIdentity())
        assertFalse(noConnection.hasChangedAdbServerIdentity())
    }
}
