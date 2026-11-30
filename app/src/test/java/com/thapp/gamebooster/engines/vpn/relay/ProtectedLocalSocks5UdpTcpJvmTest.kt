package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.core.net.DnsDomainRules
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SOCKS5 FWD UDP (command 0x05) regression using authenticated TCP transport.
 * All traffic remains on localhost. No VPN, privileges or public network.
 */
class ProtectedLocalSocks5UdpTcpJvmTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    private fun connected(gateway: ProtectedLocalSocks5Gateway): Socket {
        val client = Socket(loopback, gateway.start())
        client.soTimeout = 4000
        val out = DataOutputStream(client.getOutputStream())
        val input = DataInputStream(client.getInputStream())
        out.write(byteArrayOf(5, 1, 2))
        assertEquals(5, input.readUnsignedByte())
        assertEquals(2, input.readUnsignedByte())
        val username = gateway.credentials.username.toByteArray(Charsets.US_ASCII)
        val password = gateway.credentials.password.toByteArray(Charsets.US_ASCII)
        out.writeByte(1)
        out.writeByte(username.size)
        out.write(username)
        out.writeByte(password.size)
        out.write(password)
        out.flush()
        assertEquals(1, input.readUnsignedByte())
        assertEquals(0, input.readUnsignedByte())
        // FWD UDP with 0.0.0.0:0, fully bound to this authenticated TCP.
        out.write(byteArrayOf(5, 5, 0, 1, 0, 0, 0, 0, 0, 0))
        out.flush()
        val reply = ByteArray(10)
        input.readFully(reply)
        assertEquals(0, reply[1].toInt())
        return client
    }

    private fun sendFrame(client: Socket, ip: ByteArray, port: Int, payload: ByteArray) {
        val out = DataOutputStream(client.getOutputStream())
        out.writeShort(payload.size)
        out.writeByte(4 + ip.size + 2)
        out.writeByte(if (ip.size == 4) 1 else 4)
        out.write(ip)
        out.writeShort(port)
        out.write(payload)
        out.flush()
    }

    private fun readFrame(client: Socket): Pair<Int, ByteArray> {
        val input = DataInputStream(client.getInputStream())
        val size = input.readUnsignedShort()
        val header = input.readUnsignedByte()
        val family = input.readUnsignedByte()
        val ip = ByteArray(if (family == 1) 4 else 16)
        input.readFully(ip)
        assertEquals(ip.size + 6, header)
        val port = input.readUnsignedShort()
        assertTrue(size in 1..1500)
        val payload = ByteArray(size)
        input.readFully(payload)
        return port to payload
    }

    @Test fun authenticatedUdpInTcpTransportsDataBothWays() {
        val echo = DatagramSocket(0, loopback)
        echo.soTimeout = 4500
        val worker = Thread({
            try {
                val received = DatagramPacket(ByteArray(128), 128)
                echo.receive(received)
                echo.send(DatagramPacket(received.data,
                    received.length, received.socketAddress))
            } catch (_: Exception) {
                // The finally block may close the echo during test failure.
            }
        }, "gb-udp-tcp-echo").apply { isDaemon = true; start() }
        var protectedUdp = 0
        val gateway = ProtectedLocalSocks5Gateway(
            { true }, { protectedUdp++; true })
        try {
            connected(gateway).use { client ->
                val data = byteArrayOf(13, 21, 34, 55, 89)
                sendFrame(client, loopback.address, echo.localPort, data)
                val (port, reply) = readFrame(client)
                assertEquals(echo.localPort, port)
                assertArrayEquals(data, reply)
                assertEquals(1, protectedUdp)
                assertTrue(gateway.snapshot().forwardedUdpPackets >= 2L)
            }
        } finally {
            gateway.close()
            echo.close()
            worker.join(1200)
        }
    }

    @Test fun blockedDnsUsesAuthenticatedTcpWithoutExternalSocket() {
        var attemptedUdp = 0
        val gateway = ProtectedLocalSocks5Gateway(
            { true }, { attemptedUdp++; true },
            { DnsDomainRules(true, listOf("example.com")) })
        try {
            connected(gateway).use { client ->
                val dnsQuery = byteArrayOf(
                    0x42, 0x37, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0,
                    7, 101, 120, 97, 109, 112, 108, 101,
                    3, 99, 111, 109, 0, 0, 1, 0, 1,
                )
                sendFrame(client, byteArrayOf(8, 8, 8, 8), 53, dnsQuery)
                val (port, reply) = readFrame(client)
                assertEquals(53, port)
                assertEquals(3, reply[3].toInt() and 15)
                assertEquals(0, attemptedUdp)
                assertEquals(1L, gateway.snapshot().blockedDns)
            }
        } finally {
            gateway.close()
        }
    }

    @Test fun malformedUdpFrameTerminatesAuthenticatedControlChannel() {
        val gateway = ProtectedLocalSocks5Gateway({ true }, { true })
        try {
            connected(gateway).use { client ->
                val output = DataOutputStream(client.getOutputStream())
                // Frame claims IPv4 header of nine bytes (must be ten).
                output.write(byteArrayOf(0, 4, 9, 1))
                output.flush()
                assertEquals(-1, client.getInputStream().read())
            }
        } finally {
            gateway.close()
        }
    }
}
