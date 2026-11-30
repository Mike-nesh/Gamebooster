package com.thapp.gamebooster.engines.vpn.relay

import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Desktop regression for gateway teardown: does not require a phone,
 * third-party server, VPN consent, credentials or Internet.
 */
class ProtectedLocalSocks5GatewayJvmTest {
    private val loopback = InetAddress.getByName("127.0.0.1")

    @Test fun shutdownDuringActiveTcpRelayIsSafeAndIdempotent() {
        val remote = ServerSocket(0, 1, loopback)
        remote.soTimeout = 4500
        val connected = CountDownLatch(1)
        val remoteWorker = Thread({
            try {
                remote.accept().use { peer ->
                    connected.countDown()
                    peer.soTimeout = 4000
                    try {
                        peer.getInputStream().read()
                    } catch (_: SocketTimeoutException) {
                        // An idle peer is allowed while the gateway is open.
                    }
                }
            } catch (_: Exception) {
                // A gateway teardown can close the remote endpoint.
            }
        }, "gb-socks5-jvm-echo").apply { isDaemon = true; start() }
        val gateway = ProtectedLocalSocks5Gateway({ true }, { true })
        var client: Socket? = null
        try {
            client = Socket(loopback, gateway.start())
            client.soTimeout = 4000
            val input = DataInputStream(client.getInputStream())
            val output = DataOutputStream(client.getOutputStream())
            output.write(byteArrayOf(5, 1, 2))
            output.flush()
            assertEquals(5, input.readUnsignedByte())
            assertEquals(2, input.readUnsignedByte())
            val username = gateway.credentials.username.toByteArray()
            val password = gateway.credentials.password.toByteArray()
            output.writeByte(1)
            output.writeByte(username.size)
            output.write(username)
            output.writeByte(password.size)
            output.write(password)
            output.flush()
            assertEquals(1, input.readUnsignedByte())
            assertEquals(0, input.readUnsignedByte())
            output.write(byteArrayOf(5, 1, 0, 1, 127, 0, 0, 1))
            output.writeShort(remote.localPort)
            output.flush()
            val reply = ByteArray(10)
            input.readFully(reply)
            assertEquals(0, reply[1].toInt())
            assertTrue(connected.await(3, TimeUnit.SECONDS))
            assertEquals(1L, gateway.snapshot().acceptedTcp)
            gateway.close()
            gateway.close()
            assertTrue(client.isClosed || input.read() == -1)
            assertFalse(remote.isClosed) // Gateway must not own other servers.
        } finally {
            runCatching { client?.close() }
            gateway.close()
            remote.close()
            remoteWorker.join(1200)
        }
    }

    @Test fun stopBeforeAnyRequestRejectsFutureConnections() {
        val gateway = ProtectedLocalSocks5Gateway({ true }, { true })
        val port = gateway.start()
        gateway.close()
        gateway.close()
        val connect = runCatching { Socket(loopback, port).use { } }
        assertTrue(connect.isFailure)
    }
}
