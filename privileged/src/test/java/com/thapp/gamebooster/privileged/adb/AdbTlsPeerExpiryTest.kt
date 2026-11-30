package com.thapp.gamebooster.privileged.adb

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Principal
import java.security.PublicKey
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal
import org.junit.Assert.assertThrows
import org.junit.Test

class AdbTlsPeerExpiryTest {
    private val rsa2048 by lazy {
        KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().public
    }

    @Test fun expiredAdbSelfSignedCertificateCanProceedToSpake2() {
        val cert = StubCertificate(rsa2048, expired = true)
        verifyAdbServerCertificate(cert, null)
    }

    @Test fun expiredAdbCertificateIsStillProtectedByVerifiedSha256Pin() {
        val cert = StubCertificate(rsa2048, expired = true)
        val pin = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        verifyAdbServerCertificate(cert, pin)
        assertThrows(AdbServerIdentityChangedException::class.java) {
            verifyAdbServerCertificate(cert, ByteArray(32) { 0x7F.toByte() })
        }
    }

    @Test fun notYetValidCertificateIsRejected() {
        assertThrows(CertificateNotYetValidException::class.java) {
            verifyAdbServerCertificate(StubCertificate(rsa2048, notYetValid = true), null)
        }
    }

    @Test fun weakPeerKeyIsStillRejected() {
        val weak = KeyPairGenerator.getInstance("RSA")
            .apply { initialize(1024) }.generateKeyPair().public
        assertThrows(CertificateException::class.java) {
            verifyAdbServerCertificate(StubCertificate(weak), null)
        }
    }

    private class StubCertificate(
        private val key: PublicKey,
        private val expired: Boolean = false,
        private val notYetValid: Boolean = false,
    ) : X509Certificate() {
        override fun checkValidity() {
            if (expired) throw CertificateExpiredException("ADB local certificate expired")
            if (notYetValid) throw CertificateNotYetValidException("ADB local certificate not yet valid")
        }

        override fun checkValidity(date: Date) = checkValidity()
        override fun getPublicKey(): PublicKey = key
        override fun getEncoded(): ByteArray = key.encoded
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = X500Principal("CN=Android ADB")
        override fun getSubjectDN(): Principal = X500Principal("CN=Android ADB")
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(0)
        override fun getTBSCertificate(): ByteArray = byteArrayOf(1)
        override fun getSignature(): ByteArray = byteArrayOf(1)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun verify(key: PublicKey) = Unit
        override fun verify(key: PublicKey, sigProvider: String) = Unit
        override fun toString(): String = "Stub ADB test certificate"
        override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
        override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
        override fun getExtensionValue(oid: String): ByteArray? = null
        override fun hasUnsupportedCriticalExtension(): Boolean = false
    }
}
