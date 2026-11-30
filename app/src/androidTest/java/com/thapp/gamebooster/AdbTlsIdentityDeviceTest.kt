package com.thapp.gamebooster

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.privileged.adb.AdbTlsIdentity
import java.security.KeyStore
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verify the existing non-exportable hardware identity and TLS initialization.
 * OEM TLS 1.3 handshake interoperability is exercised separately with a
 * software client (SoftwareTlsClientCapabilityDeviceTest) and encrypted
 * credential persistence (AdbPortableTlsStorageDeviceTest).
 */
@RunWith(AndroidJUnit4::class)
class AdbTlsIdentityDeviceTest {
    @Test
    fun keystoreCertificateAndPrivateKeyArePersistentAndTlsContextInitializes() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        val identity = AdbTlsIdentity()
        val first = identity.certificate()
        first.checkValidity()
        assertEquals("RSA", first.publicKey.algorithm)
        assertTrue((first.publicKey as RSAPublicKey).modulus.bitLength() >= 2048)
        val digest = MessageDigest.getInstance("SHA-256").digest(first.encoded)
        assertArrayEquals(digest, MessageDigest.getInstance("SHA-256")
            .digest(AdbTlsIdentity().certificate().encoded))
        val key = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            .getKey("gb_adb_tls_rsa_pss_v1", null)
        assertNotNull(key)
        assertNull("AndroidKeystore private key must not be exportable", key.encoded)
        val context = identity.sslContext(null)
        assertNotNull(context.socketFactory)
        assertTrue(context.supportedSSLParameters.protocols.contains("TLSv1.3"))
    }
}
