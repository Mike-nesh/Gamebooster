package com.thapp.gamebooster

import android.net.ssl.SSLSockets
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetAddress
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Purely ephemeral mutual TLS 1.3 on loopback: no device state is modified. */
@RunWith(AndroidJUnit4::class)
class SoftwareTlsClientCapabilityDeviceTest {
    @Test
    fun ephemeralRsaSoftwareClientCanMutuallyAuthenticateTls13() {
        assumeTrue(Build.VERSION.SDK_INT >= 31)
        val serverCert = HeldCertificate.Builder().commonName("server").rsa2048().build()
        val clientCert = HeldCertificate.Builder().commonName("client").rsa2048().build()
        fun makeContext(local: HeldCertificate, trusted: HeldCertificate): SSLContext {
            val password = "ephemeral".toCharArray()
            val store = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("mutual-test", local.keyPair.private, password,
                    arrayOf<Certificate>(local.certificate))
            }
            val km = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
                .apply { init(store, password) }
            password.fill('\u0000')
            val pin = MessageDigest.getInstance("SHA-256").digest(trusted.certificate.encoded)
            val tm = object : X509TrustManager {
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                private fun validate(chain: Array<out X509Certificate>?) {
                    val actualCert = chain?.firstOrNull()
                        ?: throw CertificateException("No mutual TLS certificate")
                    val hash = MessageDigest.getInstance("SHA-256").digest(actualCert.encoded)
                    if (!MessageDigest.isEqual(pin, hash))
                        throw CertificateException("Mutual TLS certificate pin mismatch")
                }
                override fun checkServerTrusted(
                    chain: Array<out X509Certificate>?, authType: String?,
                ) = validate(chain)
                override fun checkClientTrusted(
                    chain: Array<out X509Certificate>?, authType: String?,
                ) = validate(chain)
            }
            return SSLContext.getInstance("TLS").apply {
                init(km.keyManagers, arrayOf(tm), SecureRandom())
            }
        }
        val label = "adb-label\u0000"
        val serverContext = makeContext(serverCert, clientCert)
        val clientContext = makeContext(clientCert, serverCert)
        val listen = serverContext.serverSocketFactory.createServerSocket(
            0, 2, InetAddress.getLoopbackAddress(),
        ) as SSLServerSocket
        listen.enabledProtocols = arrayOf("TLSv1.3")
        listen.needClientAuth = true
        listen.soTimeout = 8_000
        val peerExport = AtomicReference<ByteArray?>()
        val peerFailure = AtomicReference<Throwable?>()
        val server = kotlin.concurrent.thread(name = "gb-ephemeral-software-tls") {
            try {
                (listen.accept() as SSLSocket).use { socket ->
                    socket.soTimeout = 8_000
                    socket.useClientMode = false
                    socket.enabledProtocols = arrayOf("TLSv1.3")
                    socket.startHandshake()
                    peerExport.set(SSLSockets.exportKeyingMaterial(socket, label, null, 64))
                }
            } catch (error: Throwable) {
                peerFailure.set(error)
            }
        }
        try {
            (clientContext.socketFactory.createSocket(
                InetAddress.getLoopbackAddress(), listen.localPort,
            ) as SSLSocket).use { socket ->
                socket.soTimeout = 8_000
                socket.useClientMode = true
                socket.enabledProtocols = arrayOf("TLSv1.3")
                socket.startHandshake()
                val localExport = SSLSockets.exportKeyingMaterial(socket, label, null, 64)
                assertNotNull(localExport)
                assertEquals(64, localExport!!.size)
                server.join(8_000)
                assertFalse("Server TLS handshake did not complete", server.isAlive)
                peerFailure.get()?.let { throw AssertionError("Server TLS error", it) }
                assertArrayEquals(localExport, peerExport.get())
            }
        } finally {
            listen.close()
            server.join(2_000)
        }
    }
}
