package com.thapp.gamebooster

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.privileged.adb.AdbRsaIdentity
import java.security.KeyStore
import java.security.Signature
import java.security.SecureRandom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Verify Android Keystore RSA signing against a real device provider. */
@RunWith(AndroidJUnit4::class)
class AdbRsaIdentityDeviceTest {
    @Test
    fun persistentRsa2048IdentitySignsAdbChallengeWithoutExportingPrivateKey() {
        val identity = AdbRsaIdentity()
        val originalPublicKey = identity.publicKeyText()
        assertArrayEquals(originalPublicKey, AdbRsaIdentity().publicKeyText())
        assertTrue(originalPublicKey.toString(Charsets.UTF_8).endsWith("\u0000"))

        val nonce = ByteArray(20).also { SecureRandom().nextBytes(it) }
        val signature = identity.signAdbAuthToken(nonce)
        assertEquals(256, signature.size)

        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val certificate = requireNotNull(store.getCertificate("gb_adb_host_rsa_2048_v1"))
        assertEquals(2048, (certificate.publicKey as java.security.interfaces.RSAPublicKey)
            .modulus.bitLength())
        val digestInfo = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        ) + nonce
        val verifier = Signature.getInstance("NONEwithRSA").apply {
            initVerify(certificate.publicKey)
            update(digestInfo)
        }
        assertTrue("ADB AUTH signature must verify", verifier.verify(signature))
        nonce.fill(0)
        signature.fill(0)
    }
}
