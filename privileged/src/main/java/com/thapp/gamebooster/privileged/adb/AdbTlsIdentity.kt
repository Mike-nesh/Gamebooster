package com.thapp.gamebooster.privileged.adb

import android.content.Context
import android.net.ssl.SSLSockets
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.conscrypt.Conscrypt
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.Date
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/**
 * ADB uses its own self-signed peer certificates rather than PKIX roots.
 * During pairing, ownership is established by SPAKE2 using the TLS exporter;
 * after enrollment, the peer certificate must match the verified SHA-256 pin.
 * An expired self-signed ADB certificate does not invalidate those proofs.
 * Keep checking the key strength, identity pin and not-yet-valid certificates.
 */
internal fun verifyAdbServerCertificate(
    peer: X509Certificate,
    expectedServerFingerprint: ByteArray?,
) {
    val rsa = peer.publicKey as? RSAPublicKey
        ?: throw CertificateException("ADB peer must have an RSA certificate")
    if (rsa.modulus.bitLength() < 2048) {
        throw CertificateException("ADB peer key too weak")
    }
    if (expectedServerFingerprint != null) {
        require(expectedServerFingerprint.size == 32)
        val actual = MessageDigest.getInstance("SHA-256").digest(peer.encoded)
        if (!MessageDigest.isEqual(actual, expectedServerFingerprint)) {
            throw AdbServerIdentityChangedException()
        }
    }
    try {
        peer.checkValidity()
    } catch (_: CertificateExpiredException) {
        // ADB peer certificates are not public-PKI identities. The pairing
        // protocol authenticates the TLS exporter with SPAKE2 and subsequent
        // connections require the pinned certificate fingerprint.
    }
}

/**
 * ADB TLS host identity. Keeps an existing non-exportable AndroidKeyStore RSA
 * key whenever the platform can authenticate it in TLS 1.3. If explicit
 * pairing fails at hardware-backed TLS, a portable RSA key can be used; its
 * PKCS#8 is AES-GCM encrypted at rest with a non-exportable Keystore AES key.
 * Switching does not erase the original AndroidKeyStore identity or pairing.
 */
class AdbTlsIdentity(private val appContext: Context? = null) {
    private val alias = "gb_adb_tls_rsa_pss_v1"
    private val portableCredential by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext?.let(::EncryptedAdbTlsCredential)
    }
    private val pairingPrefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext?.getSharedPreferences("gb_native_adb_tls_v1", Context.MODE_PRIVATE)
    }
    @Volatile private var portableExplicitRetry = false

    /** Reuse a prior fallback decision only during an explicit user pairing. */
    fun beginExplicitPairingAttempt() {
        if (pairingPrefs?.getBoolean("portable_pair_preferred", false) == true &&
            !usingPortableCredential()
        ) {
            checkNotNull(portableCredential).loadOrCreate()
            portableExplicitRetry = true
        }
    }

    /** Only after explicit user pairing and a hardware TLS handshake failure. */
    fun tryPortableIdentityForExplicitPairing() {
        check(appContext != null) { "A user-initiated pairing context is required" }
        checkNotNull(portableCredential).loadOrCreate()
        check(pairingPrefs?.edit()?.putBoolean("portable_pair_preferred", true)?.commit() == true) {
            "Unable to store ADB TLS provider compatibility selection"
        }
        portableExplicitRetry = true
    }

    /** Persist only alongside a fully authenticated SPAKE2 GUID. */
    fun usingPortableCredential(): Boolean = portableExplicitRetry ||
        pairingPrefs?.getBoolean("portable_tls_identity", false) == true

    /** Failed pairing must not replace the identity used by an existing session. */
    fun endExplicitPairingAttempt() {
        portableExplicitRetry = false
    }

    @Synchronized
    fun certificate(): X509Certificate {
        if (usingPortableCredential()) {
            return checkNotNull(portableCredential).loadOrCreate().certificate
        }
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!store.containsAlias(alias)) {
            val now = System.currentTimeMillis()
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setKeySize(2048)
                .setDigests(
                    KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384,
                    KeyProperties.DIGEST_SHA512,
                )
                .setSignaturePaddings(
                    KeyProperties.SIGNATURE_PADDING_RSA_PSS,
                    KeyProperties.SIGNATURE_PADDING_RSA_PKCS1,
                )
                .setCertificateSubject(X500Principal("CN=Gamebooster ADB TLS,O=Android"))
                .setCertificateSerialNumber(BigInteger.valueOf(1))
                .setCertificateNotBefore(Date(now - 86_400_000L))
                .setCertificateNotAfter(Date(now + 10L * 365 * 86_400_000L))
                .setUserAuthenticationRequired(false)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
                .apply { initialize(spec) }.generateKeyPair()
        }
        return store.getCertificate(alias) as? X509Certificate
            ?: throw CertificateException("ADB TLS identity has no X509 certificate")
    }

    fun publicKeyText(): ByteArray {
        val rsa = certificate().publicKey as RSAPublicKey
        return (AdbPublicKeyCodec.encode(rsa) + "\u0000").toByteArray(Charsets.UTF_8)
    }

    private fun keyManager(): X509ExtendedKeyManager = object : X509ExtendedKeyManager() {
        // Never present an RSA Keystore identity when TLS requests EC or another
        // incompatible certificate algorithm. This matters on OEM TLS providers.
        override fun getClientAliases(keyType: String?, issuers: Array<out java.security.Principal>?):
            Array<String>? =
            if (keyType?.contains("RSA", ignoreCase = true) == true) arrayOf(alias) else null

        override fun chooseClientAlias(
            keyType: Array<out String>?, issuers: Array<out java.security.Principal>?,
            socket: java.net.Socket?,
        ): String? =
            if (keyType?.any { it.contains("RSA", ignoreCase = true) } == true) alias else null

        override fun chooseEngineClientAlias(
            keyType: Array<out String>?, issuers: Array<out java.security.Principal>?,
            engine: SSLEngine?,
        ): String? =
            if (keyType?.any { it.contains("RSA", ignoreCase = true) } == true) alias else null

        override fun getServerAliases(keyType: String?, issuers: Array<out java.security.Principal>?):
            Array<String>? = if (keyType?.contains("RSA") == true) arrayOf(alias) else null

        override fun chooseServerAlias(
            keyType: String?, issuers: Array<out java.security.Principal>?,
            socket: java.net.Socket?,
        ): String? = if (keyType?.contains("RSA") == true) alias else null

        override fun chooseEngineServerAlias(
            keyType: String?, issuers: Array<out java.security.Principal>?,
            engine: SSLEngine?,
        ): String? = if (keyType?.contains("RSA") == true) alias else null

        override fun getCertificateChain(aliasRequested: String?): Array<X509Certificate>? =
            if (aliasRequested == alias) arrayOf(certificate()) else null

        override fun getPrivateKey(aliasRequested: String?): PrivateKey? =
            if (aliasRequested != alias) null
            else if (usingPortableCredential()) {
                checkNotNull(portableCredential).loadOrCreate().privateKey
            } else {
                KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
                    .getKey(alias, null) as PrivateKey
            }
    }

    /**
     * Null fingerprint is ONLY permitted during the explicit one-time PAKE
     * (or the immediately subsequent first enrollment) on device loopback.
     * Every later connection must compare SHA256 of the actual TLS peer cert.
     */
    fun sslContext(expectedServerFingerprint: ByteArray?): SSLContext {
        require(Build.VERSION.SDK_INT >= 30)
        require(expectedServerFingerprint == null || expectedServerFingerprint.size == 32)
        certificate()
        val manager = object : X509TrustManager {
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            override fun checkClientTrusted(
                chain: Array<out X509Certificate>?, authType: String?,
            ) { throw CertificateException("ADB TLS context is client-only") }

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>?, authType: String?,
            ) {
                val peer = chain?.firstOrNull()
                    ?: throw CertificateException("ADB peer did not provide a certificate")
                verifyAdbServerCertificate(peer, expectedServerFingerprint)
                // For initial pairing only: no PKIX trust anchor exists.
                // The completed TLS exporter-bound SPAKE2 exchange authenticates this peer.
            }
        }
        // Android 11 (API 30) lacks the public TLS exporter. Conscrypt supplies it.
        val ctx = if (Build.VERSION.SDK_INT == 30)
            SSLContext.getInstance("TLS", Conscrypt.newProvider())
        else SSLContext.getInstance("TLS")
        ctx.init(arrayOf(keyManager()), arrayOf(manager), SecureRandom())
        return ctx
    }

    fun exporter(ssl: SSLSocket): ByteArray {
        require(ssl.session.protocol == "TLSv1.3")
        // sizeof("adb-label") in AOSP includes the terminating NUL.
        val label = "adb-label\u0000"
        val bytes = when {
            Conscrypt.isConscrypt(ssl) ->
                Conscrypt.exportKeyingMaterial(ssl, label, null, 64)
            Build.VERSION.SDK_INT >= 31 -> {
                check(SSLSockets.isSupportedSocket(ssl))
                SSLSockets.exportKeyingMaterial(ssl, label, null, 64)
            }
            else -> error("TLS exporter unavailable for this socket provider")
        }
        require(bytes != null && bytes.size == 64) { "ADB TLS exporter unavailable" }
        return bytes
    }
}
