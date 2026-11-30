package com.thapp.gamebooster.privileged.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdbSyncClientTest {
    @Test fun signedBinaryPushUsesOneMultiplexedSyncStreamAndChecksRemoteAck() { runBlocking {
        val bytes = ByteArray(32_769) { (it % 239).toByte() }
        val file = File.createTempFile("gb-sync-test", ".bin").also {
            it.writeBytes(bytes)
        }
        val destination = "/data/local/tmp/gamebooster_adb_12345/.gb_masterd_test.pending"
        val mode = "$destination,33216".toByteArray(StandardCharsets.US_ASCII)
        val expectedLength = (8 + mode.size) + (8 + 16_384) * 2 + 9 + 8
        try {
            ServerSocket(0, 2, InetAddress.getLoopbackAddress()).use { listener ->
                val failure = AtomicReference<Throwable?>()
                val fakeAdbd = thread(name = "gb-sync-fake-adbd") {
                    try {
                        listener.accept().use { peer ->
                            peer.soTimeout = 8_000
                            val input = peer.getInputStream()
                            val output = peer.getOutputStream()
                            val open = AdbWire.read(input)
                            assertEquals(AdbWire.OPEN, open.command)
                            assertEquals("sync:\u0000",
                                open.payload.toString(StandardCharsets.UTF_8))
                            AdbWire.write(output, AdbWire.Frame(
                                AdbWire.OKAY, 83, open.arg0, byteArrayOf(),
                            ))
                            val buffer = ByteArrayOutputStream()
                            while (buffer.size() < expectedLength) {
                                val data = AdbWire.read(input)
                                assertEquals(AdbWire.WRTE, data.command)
                                buffer.write(data.payload)
                                AdbWire.write(output, AdbWire.Frame(
                                    AdbWire.OKAY, 83, open.arg0, byteArrayOf(),
                                ))
                            }
                            val raw = ByteArrayInputStream(buffer.toByteArray())
                            fun section(expected: String): Int {
                                val tag = ByteArray(4)
                                assertEquals(4, raw.read(tag))
                                assertEquals(expected,
                                    tag.toString(StandardCharsets.US_ASCII))
                                val len = ByteArray(4)
                                assertEquals(4, raw.read(len))
                                return AdbWire.get32(len, 0)
                            }
                            val filenameSize = section("SEND")
                            assertEquals(mode.size, filenameSize)
                            val filename = ByteArray(filenameSize)
                            assertEquals(filenameSize, raw.read(filename))
                            assertArrayEquals(mode, filename)
                            val received = ByteArrayOutputStream()
                            while (received.size() < bytes.size) {
                                val n = section("DATA")
                                assertTrue(n in 1..16_384)
                                val piece = ByteArray(n)
                                assertEquals(n, raw.read(piece))
                                received.write(piece)
                            }
                            assertArrayEquals(bytes, received.toByteArray())
                            assertTrue(section("DONE") > 0)
                            assertEquals(-1, raw.read())
                            AdbWire.write(output, AdbWire.Frame(
                                AdbWire.WRTE, 83, open.arg0,
                                "OKAY".toByteArray(StandardCharsets.US_ASCII) +
                                    ByteArray(4),
                            ))
                            assertEquals(AdbWire.OKAY, AdbWire.read(input).command)
                        }
                    } catch (t: Throwable) {
                        failure.set(t)
                    }
                }
                Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { socket ->
                    AdbClientEngine.Session(socket, 4_096).use { session ->
                        AdbSyncClient().push(session, file, destination, 15_000)
                    }
                }
                fakeAdbd.join(8_000)
                assertFalse("fake ADB daemon hung", fakeAdbd.isAlive)
                failure.get()?.let { throw AssertionError("fake ADB sync failed", it) }
            }
        } finally {
            file.delete()
        }
    } }
}
