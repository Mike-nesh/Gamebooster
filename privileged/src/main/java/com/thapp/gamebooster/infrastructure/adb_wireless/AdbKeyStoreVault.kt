package com.thapp.gamebooster.infrastructure.adb_wireless

import android.content.Context
import android.util.Base64
import com.thapp.gamebooster.privileged.adb.AdbTlsIdentity
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Native ADB pairing state: stores only the public GUID, server pin and
 * selected identity mode. The default RSA key stays in AndroidKeyStore;
 * OEM-compatible fallback PKCS#8 is AES-GCM wrapped with a Keystore AES key
 * in a separate app-private credential store. No pairing code is saved.
 */
@Singleton
class AdbKeyStoreVault @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    val identity: AdbTlsIdentity by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AdbTlsIdentity(context)
    }
    private val prefs by lazy {
        context.getSharedPreferences("gb_native_adb_tls_v1", Context.MODE_PRIVATE)
    }

    fun ensureReady() {
        identity.certificate()
    }

    fun pairedGuid(): String? = prefs.getString("paired_guid", null)

    /** A port is a hint only: always verify TLS and shell UID before restoring state. */
    fun lastVerifiedConnectionPort(): Int? = prefs.getInt("last_verified_port", -1)
        .takeIf { it in 1024..65535 && !pairedGuid().isNullOrBlank() &&
            pinnedServerFingerprint() != null }

    @Synchronized
    fun rememberVerifiedConnectionPort(port: Int) {
        require(port in 1024..65535)
        check(!pairedGuid().isNullOrBlank() && pinnedServerFingerprint() != null) {
            "Cannot cache a port before authenticated TLS and shell identity"
        }
        check(prefs.edit().putInt("last_verified_port", port).commit()) {
            "Unable to save verified ADB connection port"
        }
    }

    fun pinnedServerFingerprint(): ByteArray? {
        val encoded = prefs.getString("server_sha256", null) ?: return null
        return runCatching { Base64.decode(encoded, Base64.NO_WRAP) }
            .getOrNull()?.takeIf { it.size == 32 }
    }

    /** Only after SPAKE2 and encrypted ADB_DEVICE_GUID have succeeded. */
    @Synchronized
    fun completePairing(guid: String) {
        require(guid.length in 8..128 && guid.all {
            it.isLetterOrDigit() || it == '_' || it == '-' || it == '.'
        })
        // The previous identity/pin are kept unless pairing completed fully.
        // Store the selected TLS key mode and server GUID in one atomic commit.
        check(prefs.edit().putString("paired_guid", guid)
            .putBoolean("portable_tls_identity", identity.usingPortableCredential())
            .remove("server_sha256")
            .remove("last_verified_port").commit()) {
            "Unable to persist verified ADB pairing"
        }
    }

    /** TOFU after PAKE and a successful uid=2000 response, never before. */
    @Synchronized
    fun pinVerifiedServer(fingerprint: ByteArray) {
        require(fingerprint.size == 32)
        check(!pairedGuid().isNullOrEmpty()) { "ADB pairing must succeed first" }
        val current = pinnedServerFingerprint()
        if (current != null) {
            check(java.security.MessageDigest.isEqual(current, fingerprint)) {
                "ADB server pin mismatch"
            }
            return
        }
        check(prefs.edit().putString(
            "server_sha256",
            Base64.encodeToString(fingerprint, Base64.NO_WRAP),
        ).commit()) { "Unable to persist ADB server pin" }
    }
}
