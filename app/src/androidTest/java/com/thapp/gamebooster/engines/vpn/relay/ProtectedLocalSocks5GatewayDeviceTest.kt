package com.thapp.gamebooster.engines.vpn.relay

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.core.net.DnsDomainRules
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Real loopback SOCKS5 protocol tests; no VPN consent or external endpoint. */
@RunWith(AndroidJUnit4::class)
class ProtectedLocalSocks5GatewayDeviceTest {
    private val local = InetAddress.getByName("127.0.0.1")

    private fun auth(g: ProtectedLocalSocks5Gateway, port: Int,
                     password: String = g.credentials.password): Socket {
        val sock = Socket(local, port)
        sock.soTimeout = 5000
        val output = DataOutputStream(sock.getOutputStream())
        val input = DataInputStream(sock.getInputStream())
        output.write(byteArrayOf(5, 1, 2))
        output.flush()
        assertEquals(5, input.readUnsignedByte())
        assertEquals(2, input.readUnsignedByte())
        val user = g.credentials.username.toByteArray()
        val pass = password.toByteArray()
        output.writeByte(1)
        output.writeByte(user.size)
        output.write(user)
        output.writeByte(pass.size)
        output.write(pass)
        output.flush()
        assertEquals(1, input.readUnsignedByte())
        assertEquals(if (password == g.credentials.password) 0 else 1,
            input.readUnsignedByte())
        return sock
    }

    private fun request(sock: Socket, cmd: Int, ip: InetAddress, port: Int): Pair<Int,Int> {
        val out = DataOutputStream(sock.getOutputStream())
        out.writeByte(5)
        out.writeByte(cmd)
        out.writeByte(0)
        out.writeByte(if (ip.address.size == 4) 1 else 4)
        out.write(ip.address)
        out.writeShort(port)
        out.flush()
        val data = ByteArray(10)
        DataInputStream(sock.getInputStream()).readFully(data)
        assertEquals(5, data[0].toInt())
        assertEquals(1, data[3].toInt())
        return (data[1].toInt() and 255) to
            (((data[8].toInt() and 255) shl 8) or (data[9].toInt() and 255))
    }

    @Test fun rejectsUnauthorizedClientAndUnauthenticatedMethod() {
        val g = ProtectedLocalSocks5Gateway({ true }, { true })
        val port = g.start()
        try {
            auth(g, port, "incorrect-secret").use { }
            Socket(local, port).use { s ->
                s.soTimeout = 5000
                s.getOutputStream().write(byteArrayOf(5, 1, 0))
                val result = ByteArray(2)
                DataInputStream(s.getInputStream()).readFully(result)
                assertArrayEquals(byteArrayOf(5, -1), result)
            }
            assertTrue(g.snapshot().deniedConnections > 0)
        } finally {
            g.close()
        }
    }

    @Test fun authenticatedTcpConnectTransportsBytes() {
        val echo = ServerSocket(0, 1, local)
        echo.soTimeout = 6000
        val worker = Thread {
            try {
                echo.accept().use { socket ->
                    socket.soTimeout = 5000
                    val payload = ByteArray(5)
                    DataInputStream(socket.getInputStream()).readFully(payload)
                    socket.getOutputStream().write(payload)
                }
            } finally {
                echo.close()
            }
        }.apply { isDaemon = true; start() }
        val bound = AtomicInteger()
        val g = ProtectedLocalSocks5Gateway(
            { bound.incrementAndGet(); true }, { true })
        try {
            auth(g, g.start()).use { client ->
                assertEquals(0, request(client, 1, local, echo.localPort).first)
                val bytes = byteArrayOf(1, 2, 3, 4, 5)
                client.getOutputStream().write(bytes)
                val received = ByteArray(bytes.size)
                DataInputStream(client.getInputStream()).readFully(received)
                assertArrayEquals(bytes, received)
            }
            assertEquals(1, bound.get())
            assertEquals(1L, g.snapshot().acceptedTcp)
            // The echo may reach the client before its relay worker updates
            // the byte counter. Wait for accounting, not for network I/O.
            val deadline = android.os.SystemClock.elapsedRealtime() + 1500L
            while (g.snapshot().forwardedTcpBytes < 10L &&
                android.os.SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(10)
            }
            assertTrue("TCP forward+reverse bytes must be accounted",
                g.snapshot().forwardedTcpBytes >= 10L)
        } finally {
            g.close()
            runCatching { echo.close() }
            worker.join(1000)
        }
    }

    @Test fun udpAssociateForwardsDatagramBidirectionally() {
        val echoPackets = AtomicInteger()
        val echo = DatagramSocket(0, local)
        echo.soTimeout = 6000
        val worker = Thread {
            val raw = ByteArray(64)
            try {
                val packet = DatagramPacket(raw, raw.size)
                echo.receive(packet)
                echoPackets.incrementAndGet()
                echo.send(DatagramPacket(packet.data, packet.length, packet.socketAddress))
            } finally {
                echo.close()
            }
        }.apply { isDaemon = true; start() }
        val bound = AtomicInteger()
        val g = ProtectedLocalSocks5Gateway({ true }, { bound.incrementAndGet(); true })
        try {
            auth(g, g.start()).use { tcp ->
                val (code, udpPort) = request(tcp, 3,
                    InetAddress.getByName("0.0.0.0"), 0)
                assertEquals(0, code)
                assertTrue(udpPort > 0)
                DatagramSocket(0, local).use { client ->
                    client.soTimeout = 5000
                    val payload = byteArrayOf(11,22,33,44)
                    val header = byteArrayOf(0,0,0,1,127,0,0,1,
                        (echo.localPort ushr 8).toByte(),echo.localPort.toByte())
                    val data = header + payload
                    client.send(DatagramPacket(data, data.size,
                        InetSocketAddress(local, udpPort)))
                    val reply = DatagramPacket(ByteArray(64), 64)
                    try {
                        client.receive(reply)
                    } catch (timeout: java.net.SocketTimeoutException) {
                        throw AssertionError(
                            "UDP associate reply timeout: forwarded=" +
                                g.snapshot().forwardedUdpPackets +
                                ",echoReceived=" + echoPackets.get() +
                                ",protected=" + bound.get(),
                            timeout,
                        )
                    }
                    assertEquals(14, reply.length)
                    assertArrayEquals(payload, reply.data.copyOfRange(10,14))
                }
                // Keep the authenticated TCP association alive while checking
                // asynchronous accounting; closing it cancels the UDP worker.
                assertEquals(1, bound.get())
                val deadline = android.os.SystemClock.elapsedRealtime() + 2_000L
                while (g.snapshot().forwardedUdpPackets < 2L &&
                    android.os.SystemClock.elapsedRealtime() < deadline) {
                    Thread.sleep(10L)
                }
                assertTrue("UDP forward and reply must both be counted",
                    g.snapshot().forwardedUdpPackets >= 2L)
            }
        } finally {
            g.close()
            runCatching { echo.close() }
            worker.join(1000)
        }
    }

    @Test fun dnsBlockCreatesNxDomainLocallyWithoutEgress() {
        val bound = AtomicInteger()
        val g = ProtectedLocalSocks5Gateway(
            { true }, { bound.incrementAndGet(); true },
            { DnsDomainRules(true, listOf("example.com")) })
        try {
            auth(g, g.start()).use { tcp ->
                val (code, port) = request(tcp, 3,
                    InetAddress.getByName("0.0.0.0"), 0)
                assertEquals(0, code)
                DatagramSocket(0, local).use { client ->
                    client.soTimeout = 5000
                    val dns = byteArrayOf(0x42,0x37,1,0,0,1,0,0,0,0,0,0,
                        7,101,120,97,109,112,108,101,3,99,111,109,
                        0,0,28,0,1)
                    val pkt = byteArrayOf(0,0,0,1,8,8,8,8,0,53) + dns
                    client.send(DatagramPacket(pkt,pkt.size,
                        InetSocketAddress(local,port)))
                    val reply = DatagramPacket(ByteArray(128),128)
                    client.receive(reply)
                    assertEquals(3,reply.data[13].toInt() and 15)
                    assertEquals(0,bound.get())
                }
                // Keep the control connection open until the confirmed
                // blocked-response accounting becomes visible.
                val countedDeadline = android.os.SystemClock.elapsedRealtime() + 2_000L
                while (g.snapshot().blockedDns < 1L &&
                    android.os.SystemClock.elapsedRealtime() < countedDeadline) {
                    Thread.sleep(10L)
                }
                assertEquals(1L,g.snapshot().blockedDns)
            }
        } finally {
            g.close()
        }
    }
}
