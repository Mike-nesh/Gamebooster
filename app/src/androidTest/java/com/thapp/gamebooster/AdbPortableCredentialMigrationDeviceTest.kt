package com.thapp.gamebooster

import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.privileged.adb.EncryptedAdbTlsCredential
import java.io.ByteArrayInputStream
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Date
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device certificate migration regression test.
 * Renews only an existing expired/expiring X.509 wrapper and verifies that the
 * AES-GCM-encrypted PKCS#8 and established public-key identity stay unchanged.
 * Never deletes the user's ADB pairing, encryption key, or other app data.
 */
@RunWith(AndroidJUnit4::class)
class AdbPortableCredentialMigrationDeviceTest {
    @Test fun renewsExistingCertificateWithoutChangingEncryptedRsaIdentity() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences(
            "gb_adb_tls_portable_credential_v1", Context.MODE_PRIVATE,
        )
        val oldEncoded = prefs.getString("certificate", null)
        val oldCiphertext = prefs.getString("encrypted_pkcs8", null)
        val oldIv = prefs.getString("iv", null)
        assumeTrue(!oldEncoded.isNullOrBlank() && !oldCiphertext.isNullOrBlank() &&
            !oldIv.isNullOrBlank())
        val factory = CertificateFactory.getInstance("X.509")
        val oldCert = factory.generateCertificate(ByteArrayInputStream(
            Base64.decode(oldEncoded, Base64.NO_WRAP),
        )) as X509Certificate

        val current = EncryptedAdbTlsCredential(context).loadOrCreate()
        current.certificate.checkValidity(Date())
        assertTrue("Portable client certificate must last beyond 24h",
            current.certificate.notAfter.time > System.currentTimeMillis() + 2L * 365 * 86_400_000L)
        assertArrayEquals(oldCert.publicKey.encoded, current.certificate.publicKey.encoded)
        assertEquals(oldCiphertext, prefs.getString("encrypted_pkcs8", null))
        assertEquals(oldIv, prefs.getString("iv", null))
    }
}
