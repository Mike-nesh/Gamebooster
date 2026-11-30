package com.thapp.gamebooster.privileged.adb

import com.flyfish233.crypto.spake2.Spake2Context
import com.flyfish233.crypto.spake2.Spake2Role
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import org.junit.Assert.*
import org.junit.Test

class AdbPairingEndToEndWireTest {
    private fun exchange(correctCode: Boolean) {
        val toServer = PipedOutputStream()
        val fromClient = PipedInputStream(toServer, 32_768)
        val toClient = PipedOutputStream()
        val fromServer = PipedInputStream(toClient, 32_768)
        val exporter = ByteArray(64) { (it * 3).toByte() }
        val serverPassword = (if (correctCode) "483219" else "999999")
            .toByteArray(StandardCharsets.US_ASCII) + exporter
        val clientName = "adb pair client\u0000".toByteArray(StandardCharsets.US_ASCII)
        val serverName = "adb pair server\u0000".toByteArray(StandardCharsets.US_ASCII)
        val error = AtomicReference<Throwable?>()
        val remote = thread(name = "fake-adb-pairing-server") {
            try {
                Spake2Context(Spake2Role.Bob, serverName, clientName).use { bob ->
                    val theirs = AdbPairingProtocol.readPacket(fromClient, 0)
                    val ours = bob.generateMessage(serverPassword)
                    AdbPairingProtocol.writePacket(toClient, 0, ours)
                    val shared = bob.processMessage(theirs)
                    val key = AdbPairingProtocol.hkdfSha256(
                        shared, "adb pairing_auth aes-128-gcm key".toByteArray(), 16,
                    )
                    val encryptedClient = AdbPairingProtocol.readPacket(fromClient, 1)
                    if (correctCode) {
                        val clientInfo = AdbPairingProtocol.crypt(false, key, encryptedClient)
                        assertEquals(8192, clientInfo.size)
                        assertEquals(0, clientInfo[0].toInt())
                    }
                    val guid = ByteArray(8192)
                    guid[0] = 1
                    "known-guid-123456".toByteArray(StandardCharsets.US_ASCII)
                        .copyInto(guid, 1)
                    AdbPairingProtocol.writePacket(toClient, 1,
                        AdbPairingProtocol.crypt(true, key, guid))
                }
            } catch (failure: Throwable) {
                error.set(failure)
            } finally {
                runCatching { toClient.close() }
                runCatching { fromClient.close() }
            }
        }
        val code = "483219".toCharArray()
        try {
            if (correctCode) {
                val guid = AdbPairingProtocol.pair(
                    fromServer, toServer, code, exporter,
                    "base64-public-key test@gamebooster\u0000".toByteArray(),
                )
                assertEquals("known-guid-123456", guid)
            } else {
                try {
                    AdbPairingProtocol.pair(
                        fromServer, toServer, code, exporter,
                        "base64-public-key test@gamebooster\u0000".toByteArray(),
                    )
                    fail("Mismatched SPAKE2 code was accepted")
                } catch (_: java.security.GeneralSecurityException) { }
            }
            assertTrue(code.all { it == '\u0000' })
            assertTrue(exporter.all { it == 0.toByte() })
        } finally {
            toServer.close()
            fromServer.close()
            remote.join(5_000)
        }
        assertFalse(remote.isAlive)
        error.get()?.let { throw AssertionError("Fake ADB pairing peer failed", it) }
    }

    @Test fun completePairingExchangesAuthenticatedGuid() = exchange(true)
    @Test fun wrongCodeCannotDecryptOrAuthenticateGuid() = exchange(false)
}
