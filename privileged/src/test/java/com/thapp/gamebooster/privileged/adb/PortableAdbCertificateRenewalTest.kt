package com.thapp.gamebooster.privileged.adb

import java.security.KeyPairGenerator
import java.security.cert.CertificateNotYetValidException
import java.util.Date
import okhttp3.tls.HeldCertificate
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PortableAdbCertificateRenewalTest {
    private val day = 86_400_000L
    private val now = System.currentTimeMillis()
    private val keyPair by lazy {
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }

    @Test fun newlyIssuedPortableAdbCertSurvivesDefaultOneDayExpiry() {
        val cert = issuePortableAdbCertificate(keyPair, now)
        cert.checkValidity(Date(now + 7 * day))
        assertFalse(portableAdbCertificateNeedsRenewal(cert, now))
        assertArrayEquals(keyPair.public.encoded, cert.publicKey.encoded)
    }

    @Test fun existingExpiredCertCanBeReissuedWithSameRsaPublicIdentity() {
        val expiredCert = HeldCertificate.Builder()
            .commonName("Gamebooster ADB TLS")
            .keyPair(keyPair)
            .validityInterval(now - 9 * day, now - 8 * day)
            .build().certificate
        assertTrue(portableAdbCertificateNeedsRenewal(expiredCert, now))
        val renewed = issuePortableAdbCertificate(keyPair, now)
        renewed.checkValidity(Date(now))
        assertArrayEquals(expiredCert.publicKey.encoded, renewed.publicKey.encoded)
        assertFalse(portableAdbCertificateNeedsRenewal(renewed, now))
    }

    @Test fun nearExpiryCertGetsRenewedBeforeTheNextFailure() {
        val expiring = HeldCertificate.Builder()
            .keyPair(keyPair)
            .validityInterval(now - day, now + 2 * day)
            .build().certificate
        assertTrue(portableAdbCertificateNeedsRenewal(expiring, now))
    }

    @Test fun futureDatedCertificateIsNotSilentlyAccepted() {
        val future = HeldCertificate.Builder()
            .keyPair(keyPair)
            .validityInterval(now + day, now + 6 * day)
            .build().certificate
        assertThrows(CertificateNotYetValidException::class.java) {
            portableAdbCertificateNeedsRenewal(future, now)
        }
    }
}
