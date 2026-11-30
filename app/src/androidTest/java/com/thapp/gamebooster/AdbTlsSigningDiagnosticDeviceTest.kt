package com.thapp.gamebooster

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.privileged.adb.AdbTlsIdentity
import java.security.KeyStore
import java.security.Signature
import java.security.PrivateKey
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Read-only cryptographic capability check for the existing ADB TLS key.
 * Does NOT generate, rotate, export, or erase keys, nor contact adbd.
 */
@RunWith(AndroidJUnit4::class)
class AdbTlsSigningDiagnosticDeviceTest {
    private fun existingKey(): Pair<PrivateKey, java.security.PublicKey> {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        val cert = AdbTlsIdentity().certificate()
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = requireNotNull(store.getKey("gb_adb_tls_rsa_pss_v1", null) as? PrivateKey)
        return privateKey to cert.publicKey
    }

    private fun signAndVerify(algorithm: String) {
        val (privateKey, publicKey) = existingKey()
        val data = "Gamebooster device-local signing test".toByteArray(Charsets.UTF_8)
        val signer = Signature.getInstance(algorithm)
        signer.initSign(privateKey)
        signer.update(data)
        val signature = signer.sign()
        val verifier = Signature.getInstance(algorithm)
        verifier.initVerify(publicKey)
        verifier.update(data)
        assertTrue("$algorithm did not verify using existing Keystore identity", verifier.verify(signature))
        signature.fill(0)
    }

    @Test fun existingTlsKeySignsRsaPkcs1Sha256() = signAndVerify("SHA256withRSA")

    @Test fun existingTlsKeySignsRsaPssSha256() = signAndVerify("SHA256withRSA/PSS")
}
