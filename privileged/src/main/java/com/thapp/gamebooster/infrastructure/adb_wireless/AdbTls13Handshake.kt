package com.thapp.gamebooster.infrastructure.adb_wireless

import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.thapp.gamebooster.privileged.adb.AdbClientEngine
import com.thapp.gamebooster.privileged.adb.AdbPairingProtocol
import com.thapp.gamebooster.privileged.adb.AdbShellV2
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import javax.inject.Inject
import javax.inject.Singleton
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Fully native ADB pairing and reconnection, without adb.exe or Kadb.
 * Pairing is explicit and password-authenticated by SPAKE2 bound to TLS 1.3.
 */
@Singleton
class AdbTls13Handshake @Inject constructor(
    private val vault: AdbKeyStoreVault,
    private val engine: AdbClientEngine,
) {
    @Volatile private var lastAttempt = 0L
    @Volatile private var allowInitialEnrollmentUntil = 0L
    private val identityOperation = Mutex()

    suspend fun pairWithCode(port: Int, code: CharArray): Boolean = try {
        identityOperation.withLock {
            withContext(Dispatchers.IO) { pairWithCodeLocked(port, code) }
        }
    } finally {
        // Also erase input when validation fails or cancellation occurs while queued.
        code.fill('\u0000')
    }

    private fun pairWithCodeLocked(port: Int, code: CharArray): Boolean {
        // A new attempt cannot inherit enrollment authority from an earlier attempt.
        allowInitialEnrollmentUntil = 0L
        require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        require(port in 1024..65535 && code.size == 6 &&
            code.all { it in '0'..'9' })
        val identity = vault.identity
        try {
            val now = SystemClock.elapsedRealtime()
            synchronized(this@AdbTls13Handshake) {
                check(lastAttempt == 0L || now - lastAttempt >= 1_500L) {
                    "Pairing attempts are rate-limited"
                }
                lastAttempt = now
            }
            identity.beginExplicitPairingAttempt()
            vault.ensureReady()
            val guid = try {
                pairOnce(port, code)
            } catch (handshake: javax.net.ssl.SSLHandshakeException) {
                // Some OEM TLS stacks cannot sign a TLS client CertificateVerify
                // with AndroidKeyStore RSA. Use an AES-GCM-wrapped software key
                // only during explicitly requested pairing, never silently for
                // a previously paired ADB session.
                if (identity.usingPortableCredential()) throw handshake
                identity.tryPortableIdentityForExplicitPairing()
                try {
                    pairOnce(port, code)
                } catch (retryFailure: Exception) {
                    retryFailure.addSuppressed(handshake)
                    throw retryFailure
                }
            }
            vault.completePairing(guid)
            // Pin enrollment is allowed only directly after a completed
            // TLS-exporter-bound PAKE, not after a rejected pairing attempt.
            allowInitialEnrollmentUntil = SystemClock.elapsedRealtime() + 120_000L
            return true
        } finally {
            identity.endExplicitPairingAttempt()
            code.fill('\u0000')
        }
    }

    private fun pairOnce(port: Int, code: CharArray): String {
        val socket = Socket()
        var ssl: SSLSocket? = null
        var phase = "TCP"
        try {
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 10_000
            socket.connect(InetSocketAddress("127.0.0.1", port), 5_000)
            phase = "TLS_SETUP"
            // AOSP permits an untrusted certificate ONLY here, during explicit
            // PAKE pairing: its TLS exporter is included in the SPAKE2 secret.
            ssl = vault.identity.sslContext(null).socketFactory
                .createSocket(socket, "localhost", port, true) as SSLSocket
            ssl.enabledProtocols = arrayOf("TLSv1.3")
            ssl.tcpNoDelay = true
            ssl.soTimeout = 10_000
            ssl.useClientMode = true
            phase = "TLS_HANDSHAKE"
            ssl.startHandshake()
            if (ssl.session.protocol != "TLSv1.3") {
                throw IOException("ADB pairing TLS 1.3 required")
            }
            phase = "TLS_EXPORTER"
            val exporter = vault.identity.exporter(ssl)
            phase = "SPAKE2_PEER_INFO"
            return AdbPairingProtocol.pair(
                ssl.inputStream, ssl.outputStream, code, exporter,
                vault.identity.publicKeyText(),
            )
        } catch (error: Exception) {
            // No one-time code, session secrets, certificate or peer data in logs.
            Log.w("GameBoosterAdbPairing", "Stage=" + phase +
                " cause=" + error.javaClass.simpleName)
            throw error
        } finally {
            runCatching { ssl?.close() }
            runCatching { socket.close() }
        }
    }

    /**
     * Reuses one authenticated TLS ADB stream. Pins the server only after
     * an immediately post-SPAKE2, loopback-only uid=2000 proof.
     * Subsequent connections require the stored fingerprint.
     */
    suspend fun connectSession(port: Int): AdbClientEngine.Session =
        identityOperation.withLock { withContext(Dispatchers.IO) {
            require(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            require(port in 1024..65535)
            vault.ensureReady()
            check(!vault.pairedGuid().isNullOrBlank()) { "ADB pairing required" }
            val pin = vault.pinnedServerFingerprint()
            val enrolling = pin == null && allowInitialEnrollmentUntil > 0 &&
                SystemClock.elapsedRealtime() < allowInitialEnrollmentUntil
            if (pin == null && !enrolling)
                throw SecurityException("ADB STLS server has not been enrolled")
            val ctx = vault.identity.sslContext(pin)
            val session = engine.connectPairedTls(port, ctx, pin)
            if (enrolling) {
                try {
                    val proof = AdbShellV2.execute(session, "id -u", 5_000L)
                    if (proof.exitCode != 0 || proof.stdout.trim() != "2000")
                        throw SecurityException("ADB server did not prove shell uid")
                    vault.pinVerifiedServer(session.serverCertificateSha256
                        ?: throw SecurityException("Missing ADB server certificate"))
                    allowInitialEnrollmentUntil = 0L
                } catch (failure: Exception) {
                    session.close()
                    throw failure
                }
            }
            session
        } }

    /** Do not suppress the cause; the UI must explain authorization failures. */
    suspend fun verifiedShellConnection(port: Int): Boolean = withContext(Dispatchers.IO) {
        connectSession(port).use { session ->
            val result = AdbShellV2.execute(session, "id -u", 5_000L)
            result.exitCode == 0 && result.stdout.trim() == "2000"
        }
    }

    suspend fun verifiedLegacyShellConnection(port: Int): Boolean =
        identityOperation.withLock {
            withContext(Dispatchers.IO) {
                require(Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                    "Legacy ADB RSA is limited to Android 7–10"
                }
                require(port in 1024..65535)
                engine.connectLegacyLoopback(port, 5_000).use { session ->
                    val result = AdbShellV2.execute(session, "id -u", 5_000L)
                    result.exitCode == 0 && result.stdout.trim() == "2000"
                }
            }
        }

    fun connectionBlocker(): String? {
        if (vault.pairedGuid().isNullOrBlank()) {
            return "No hay un emparejamiento ADB validado. Vincula el teléfono con un código."
        }
        if (vault.pinnedServerFingerprint() == null &&
            SystemClock.elapsedRealtime() >= allowInitialEnrollmentUntil
        ) {
            return "La ventana de autorización TLS inicial caducó. " +
                "Genera un nuevo código de vinculación, empareja de nuevo y conecta " +
                "en los dos minutos siguientes."
        }
        return null
    }
}
