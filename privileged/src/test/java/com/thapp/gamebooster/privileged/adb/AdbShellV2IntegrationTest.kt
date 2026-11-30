package com.thapp.gamebooster.privileged.adb

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdbShellV2IntegrationTest {
    private fun record(channel: Int, text: ByteArray): ByteArray =
        ByteArray(5 + text.size).also {
            it[0] = channel.toByte()
            AdbWire.put32(it, 1, text.size)
            text.copyInto(it, 5)
        }

    @Test fun realAdbStreamDemultiplexesSplitShellRecordsAndVerifiesExit() { runBlocking {
        ServerSocket(0, 2, InetAddress.getLoopbackAddress()).use { listener ->
            val error = AtomicReference<Throwable?>()
            val server = thread(name = "gb-fake-adbd-shell-v2") {
                try {
                    listener.accept().use { remote ->
                        remote.soTimeout = 5_000
                        val incoming = remote.getInputStream()
                        val outgoing = remote.getOutputStream()
                        val open = AdbWire.read(incoming)
                        assertEquals(AdbWire.OPEN, open.command)
                        assertEquals(
                            "shell,v2,raw:echo test\u0000",
                            open.payload.toString(Charsets.UTF_8),
                        )
                        AdbWire.write(outgoing, AdbWire.Frame(
                            AdbWire.OKAY, 77, open.arg0, byteArrayOf(),
                        ))
                        val all = record(1, "first".toByteArray()) +
                            record(2, "warning".toByteArray()) +
                            record(3, byteArrayOf(9))
                        // Split inside a shell,v2 record, not at its boundary.
                        AdbWire.write(outgoing, AdbWire.Frame(
                            AdbWire.WRTE, 77, open.arg0, all.copyOfRange(0, 7),
                        ))
                        assertEquals(AdbWire.OKAY, AdbWire.read(incoming).command)
                        AdbWire.write(outgoing, AdbWire.Frame(
                            AdbWire.WRTE, 77, open.arg0, all.copyOfRange(7, all.size),
                        ))
                        assertEquals(AdbWire.OKAY, AdbWire.read(incoming).command)
                    }
                } catch (failure: Throwable) {
                    error.set(failure)
                }
            }
            Socket(InetAddress.getLoopbackAddress(), listener.localPort).use { socket ->
                socket.tcpNoDelay = true
                AdbClientEngine.Session(socket, 4096).use { adb ->
                    val result = AdbShellV2.execute(adb, "echo test", 3_000L)
                    assertEquals(9, result.exitCode)
                    assertEquals("first", result.stdout)
                    assertEquals("warning", result.stderr)
                }
            }
            server.join(5_000)
            assertFalse("Mock adbd did not shut down", server.isAlive)
            error.get()?.let { throw AssertionError("Mock adbd failure", it) }
        }
    } }
}
