package com.thapp.gamebooster.privileged.adb

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AdbSessionTest {
    @Test fun twoStreamsMultiplexAndAckOnlyAfterRead() {
        runBlocking {
        ServerSocket(0, 5, InetAddress.getLoopbackAddress()).use { server ->
            val failures = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
            val remote = thread(name = "fake-adbd") {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 5000
                        val input = socket.getInputStream()
                        val output = socket.getOutputStream()
                        val opened = ArrayList<Int>()
                        repeat(2) { n ->
                            val frame = AdbWire.read(input)
                            assertEquals(AdbWire.OPEN, frame.command)
                            val local = frame.arg0
                            opened += local
                            AdbWire.write(output, AdbWire.Frame(
                                AdbWire.OKAY, 101 + n, local, byteArrayOf()
                            ))
                        }
                        val uploaded = AdbWire.read(input)
                        assertEquals(AdbWire.WRTE, uploaded.command)
                        assertEquals(opened[0], uploaded.arg0)
                        assertArrayEquals("hello".toByteArray(), uploaded.payload)
                        AdbWire.write(output, AdbWire.Frame(AdbWire.OKAY, 101, opened[0], byteArrayOf()))
                        AdbWire.write(output, AdbWire.Frame(
                            AdbWire.WRTE, 102, opened[1], "world".toByteArray()
                        ))
                        val ack = AdbWire.read(input)
                        assertEquals(AdbWire.OKAY, ack.command)
                        assertEquals(opened[1], ack.arg0)
                        assertEquals(102, ack.arg1)
                    }
                } catch (e: Throwable) { failures.set(e) }
            }
            val client = Socket(InetAddress.getLoopbackAddress(), server.localPort)
            client.tcpNoDelay = true
            try {
                val session = AdbClientEngine.Session(client, 4096)
                val a = session.open("shell,v2:id")
                val b = session.open("shell,v2:echo")
                a.write("hello".toByteArray())
                assertArrayEquals("world".toByteArray(), b.read())
                session.close()
                remote.join(5000)
                assertFalse("Fake adb did not exit", remote.isAlive)
                failures.get()?.let { throw AssertionError("Fake adb failure", it) }
            } finally {
                client.close()
            }
        }
        }
    }
}
