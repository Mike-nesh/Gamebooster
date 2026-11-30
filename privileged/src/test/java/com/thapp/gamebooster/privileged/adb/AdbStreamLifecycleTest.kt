package com.thapp.gamebooster.privileged.adb

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdbStreamLifecycleTest {
    @Test fun remoteCloseIsFinalAndIsNeverEchoed() = runBlocking {
        ServerSocket(0, 3, InetAddress.getLoopbackAddress()).use { listener ->
            val failure = AtomicReference<Throwable?>(null)
            val worker = thread {
                try {
                    listener.accept().use { remote ->
                        val input = remote.getInputStream()
                        val output = remote.getOutputStream()
                        remote.soTimeout = 3000
                        val opened = AdbWire.read(input)
                        assertEquals(AdbWire.OPEN, opened.command)
                        AdbWire.write(output, AdbWire.Frame(AdbWire.OKAY, 42, opened.arg0, byteArrayOf()))
                        AdbWire.write(output, AdbWire.Frame(AdbWire.CLSE, 42, opened.arg0, byteArrayOf()))
                        remote.soTimeout = 600
                        try {
                            val invalid = AdbWire.read(input)
                            fail("Received unsolicited response to CLSE: " + invalid.command)
                        } catch (_: SocketTimeoutException) {
                            // ADB protocol does not allow a CLSE acknowledgement.
                        }
                    }
                } catch (t: Throwable) {
                    failure.set(t)
                }
            }
            val socket = Socket(InetAddress.getLoopbackAddress(), listener.localPort)
            try {
                val session = AdbClientEngine.Session(socket, 4096)
                val stream = session.open("shell:echo ok")
                assertNull(stream.read(2000))
                worker.join(4000)
                assertFalse(worker.isAlive)
                failure.get()?.let { throw AssertionError("Fake adbd failed", it) }
                session.close()
            } finally { socket.close() }
        }
    }

    @Test fun writesNeverExceedRemoteMaxData() = runBlocking {
        ServerSocket(0, 3, InetAddress.getLoopbackAddress()).use { listener ->
            val failure = AtomicReference<Throwable?>(null)
            val worker = thread {
                try {
                    listener.accept().use { remote ->
                        remote.soTimeout = 5000
                        val input = remote.getInputStream()
                        val output = remote.getOutputStream()
                        val open = AdbWire.read(input)
                        assertEquals(AdbWire.OPEN, open.command)
                        AdbWire.write(output, AdbWire.Frame(AdbWire.OKAY, 7, open.arg0, byteArrayOf()))
                        val bytes = ArrayList<Byte>()
                        repeat(4) {
                            val packet = AdbWire.read(input)
                            assertEquals(AdbWire.WRTE, packet.command)
                            assertTrue(packet.payload.size in 1..3)
                            packet.payload.forEach(bytes::add)
                            AdbWire.write(output, AdbWire.Frame(AdbWire.OKAY, 7, open.arg0, byteArrayOf()))
                        }
                        assertArrayEquals("helloworld!!".toByteArray(), bytes.toByteArray())
                    }
                } catch (t: Throwable) { failure.set(t) }
            }
            val socket = Socket(InetAddress.getLoopbackAddress(), listener.localPort)
            try {
                val session = AdbClientEngine.Session(socket, 3)
                session.open("shell:cat").write("helloworld!!".toByteArray())
                worker.join(5000)
                assertFalse(worker.isAlive)
                failure.get()?.let { throw AssertionError("Fake adbd failed", it) }
                session.close()
            } finally { socket.close() }
        }
    }
}
