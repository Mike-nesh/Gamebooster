package com.thapp.gamebooster

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.privileged.adb.EncryptedAdbTlsCredential
import java.security.KeyStore
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Uses its own app-private test namespace, never the user's ADB certificate,
 * pairing GUID, pinned ADB server, or pairing code.
 */
@RunWith(AndroidJUnit4::class)
class AdbPortableTlsStorageDeviceTest {
    @Test
    fun rsaCredentialSurvivesReloadAndPrivateKeyIsEncryptedAtRest() {
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val suffix = "_test_android"
        val prefs = context.getSharedPreferences(
            "gb_adb_tls_portable_credential_v1$suffix", 0,
        )
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val wrapAlias = "gb_adb_tls_portable_wrap_v1$suffix"
        try {
            val generated = EncryptedAdbTlsCredential(context, suffix).loadOrCreate()
            assertNotNull(generated.certificate)
            assertTrue(generated.certificate.publicKey.algorithm == "RSA")
            assertNotNull(generated.privateKey.encoded)
            assertNotNull(prefs.getString("encrypted_pkcs8", null))
            assertNotNull(prefs.getString("iv", null))
            assertNotNull(prefs.getString("certificate", null))
            val wrappingKey = KeyStore.getInstance("AndroidKeyStore")
                .apply { load(null) }.getKey(wrapAlias, null)
            assertNotNull(wrappingKey)
            assertNull("AndroidKeyStore wrapping key must not be exportable",
                wrappingKey.encoded)
            val loaded = EncryptedAdbTlsCredential(context, suffix).loadOrCreate()
            assertArrayEquals(generated.certificate.encoded, loaded.certificate.encoded)
            assertArrayEquals(generated.privateKey.encoded, loaded.privateKey.encoded)
        } finally {
            // Only remove test-owned state; production ADB identities are untouched.
            prefs.edit().clear().commit()
            runCatching {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .deleteEntry(wrapAlias)
            }
        }
    }
}
