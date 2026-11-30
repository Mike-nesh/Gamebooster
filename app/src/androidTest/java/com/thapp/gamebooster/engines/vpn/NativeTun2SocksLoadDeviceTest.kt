package com.thapp.gamebooster.engines.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.thapp.gamebooster.core.net.TcpPacketCodec
import java.net.ServerSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import com.thapp.gamebooster.engines.vpn.relay.ProtectedLocalSocks5Gateway
import hev.htproxy.TProxyService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * JNI library smoke tests on physical Android, without starting or owning
 * any VPN tunnel. Native stack is packaged in DEBUG builds only.
 */
@RunWith(AndroidJUnit4::class)
class NativeTun2SocksLoadDeviceTest {
    @Test fun nativeLibraryLoadsAndRemainsIdle() {
        // JNI_OnLoad verifies that all four native methods are registered
        // against the exact upstream hev.htproxy.TProxyService name.
        assertFalse(TProxyService.TProxyIsRunning())
        assertFalse(TProxyService.TProxyIsRunning())
    }

    /**
     * Creates an isolated UNIX socketpair as a fake TUN. The native engine
     * starts and shuts down without claiming Android VPN ownership or
     * sending any packets to the phone's applications.
     */
    @Test fun nativeEngineStartsAndStopsWithPrivateConfigAndFakeTun() {
        assertFalse(TProxyService.TProxyIsRunning())
        val proxy = ProtectedLocalSocks5Gateway({ true }, { true })
        val port = proxy.start()
        val c = proxy.credentials
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val file = java.io.File.createTempFile("gb-tun2socks-", ".yml", ctx.cacheDir)
        val sockets = ParcelFileDescriptor.createReliableSocketPair()
        var started = false
        try {
            file.writeText(
                "tunnel:\n  name: tun0\n  mtu: 1500\n" +
                "  ipv4: 10.215.173.1\n  ipv6: 'fd00::1'\n" +
                "  icmp: 'off'\n" +
                "socks5:\n  address: 127.0.0.1\n  port: " + port +
                "\n  udp: 'udp'\n  username: '" + c.username +
                "'\n  password: '" + c.password + "'\n" +
                "misc:\n  max-session-count: 16\n  log-level: error\n"
            )
            assertNotEquals(0L, file.length())
            // The JNI worker owns exactly one duplicate of the mock fd.
            val ownedFd = ParcelFileDescriptor.dup(sockets[0].fileDescriptor)
                .detachFd()
            started = TProxyService.TProxyStartService(file.absolutePath, ownedFd)
            assertTrue(started)
            Thread.sleep(500)
            assertTrue("native worker exited during startup", TProxyService.TProxyIsRunning())
            assertEquals(4, TProxyService.TProxyGetStats().size)
        } finally {
            // Never leave a native relay alive if an assertion fails.
            if (started) TProxyService.TProxyStopService()
            sockets.forEach { runCatching { it.close() } }
            proxy.close()
            file.delete()
        }
        assertFalse(TProxyService.TProxyIsRunning())
    }

    /**
     * Injects a real checksummed IPv4 TCP SYN into a UNIX SOCK_SEQPACKET
     * fake TUN, and requires a SYN-ACK returned by native lwIP via this
     * project's authenticated SOCKS5 relay. No Android VPN is established.
     */
    @Test fun nativeLwipAndAuthenticatedSocks5CompleteTcpHandshake() {
        assertFalse(TProxyService.TProxyIsRunning())
        val ip = NetworkInterface.getByName("wlan0")?.inetAddresses
            ?.toList()?.filterIsInstance<Inet4Address>()
            ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
            ?: return // No physical Wi-Fi on this test device.
        val remote = ServerSocket(0, 1, InetAddress.getByName("0.0.0.0"))
        val accepted = AtomicBoolean(false)
        val remoteThread = Thread({
            try {
                remote.soTimeout = 7000
                remote.accept().use {
                    accepted.set(true)
                    it.soTimeout = 5000
                    Thread.sleep(600)
                }
            } catch (_: Exception) {
            }
        }, "gb-native-test-physical-echo").apply { isDaemon = true; start() }
        val gateway = ProtectedLocalSocks5Gateway({ true }, { true })
        val proxyPort = gateway.start()
        val creds = gateway.credentials
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val cfg = java.io.File.createTempFile("gb-tun2socks-e2e-", ".yml", ctx.cacheDir)
        val pair = ParcelFileDescriptor.createReliableSocketPair()
        var started = false
        try {
            cfg.writeText(
                "tunnel:\n  name: tun0\n  mtu: 1500\n" +
                "  ipv4: 10.215.173.1\n  ipv6: 'fd00::1'\n" +
                "socks5:\n  address: 127.0.0.1\n  port: " + proxyPort +
                "\n  udp: 'udp'\n  username: '" + creds.username +
                "'\n  password: '" + creds.password + "'\n" +
                "misc:\n  max-session-count: 16\n  log-level: error\n"
            )
            val nativeFd = ParcelFileDescriptor.dup(pair[0].fileDescriptor).detachFd()
            started = TProxyService.TProxyStartService(cfg.absolutePath, nativeFd)
            assertTrue(started)
            Thread.sleep(220)
            assertTrue(TProxyService.TProxyIsRunning())
            fun ip32(bytes: ByteArray): Long = bytes.fold(0L) { value, b ->
                (value shl 8) or (b.toLong() and 255L)
            }
            val clientIp = ip32(byteArrayOf(10, 215.toByte(), 173.toByte(), 1))
            val key = TcpPacketCodec.FlowKey(
                4, 0, ip32(ip.address), 0, clientIp, remote.localPort, 49231)
            val raw = ByteBuffer.allocateDirect(1500)
            val size = TcpPacketCodec.reply(key, 4242L, 0L, TcpPacketCodec.SYN,
                65535, ByteBuffer.allocate(0), raw, synMss = 1200)
            assertTrue(size > 40)
            val bytes = ByteArray(size) { raw.get(it) }
            assertEquals(size, Os.write(pair[1].fileDescriptor, bytes, 0, size))
            val deadline = android.os.SystemClock.elapsedRealtime() + 6000L
            var synAck = false
            var remoteSeq = 0L
            val recv = ByteArray(1500)
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                val fd = StructPollfd().apply {
                    this.fd = pair[1].fileDescriptor
                    this.events = OsConstants.POLLIN.toShort()
                }
                if (Os.poll(arrayOf(fd), 600) <= 0) continue
                val n = Os.read(pair[1].fileDescriptor, recv, 0, recv.size)
                if (n < 40) continue
                val view = TcpPacketCodec.View()
                if (!view.parse(ByteBuffer.wrap(recv), n)) continue
                if (view.destinationPort == 49231 &&
                    view.sourcePort == remote.localPort &&
                    (view.flags and (TcpPacketCodec.SYN or TcpPacketCodec.ACK)) ==
                    (TcpPacketCodec.SYN or TcpPacketCodec.ACK)) {
                    synAck = true
                    remoteSeq = view.seq
                    break
                }
            }
            assertTrue("native-to-SOCKS5 IPv4 TCP SYN/SYN-ACK failed", synAck)
            // Complete the TCP three-way handshake from the emulated app.
            // Without the final ACK lwIP must not open the SOCKS5 CONNECT.
            val ackSize = TcpPacketCodec.reply(key, 4243L,
                TcpPacketCodec.increment(remoteSeq, 1), TcpPacketCodec.ACK,
                65535, ByteBuffer.allocate(0), raw)
            assertEquals(ackSize, Os.write(pair[1].fileDescriptor,
                ByteArray(ackSize) { raw.get(it) }, 0, ackSize))
            // lwIP may send SYN-ACK before the downstream SOCKS5
            // CONNECT has been completed. Wait for actual egress.
            val connectDeadline = android.os.SystemClock.elapsedRealtime() + 5000L
            while (gateway.snapshot().acceptedTcp == 0L &&
                android.os.SystemClock.elapsedRealtime() < connectDeadline) {
                Thread.sleep(50)
            }
            assertTrue("SOCKS5 did not connect to physical endpoint",
                gateway.snapshot().acceptedTcp >= 1L)
        } finally {
            if (started) TProxyService.TProxyStopService()
            pair.forEach { runCatching { it.close() } }
            gateway.close()
            cfg.delete()
            remote.close()
            remoteThread.join(1000)
        }
        assertFalse(TProxyService.TProxyIsRunning())
    }

    @Test fun nativeStatisticsAreAvailableWithoutStartingTunnel() {
        assertFalse(TProxyService.TProxyIsRunning())
        val counters = TProxyService.TProxyGetStats()
        assertEquals(4, counters.size)
        assertTrue(counters.all { it >= 0L })
        assertFalse(TProxyService.TProxyIsRunning())
    }
}
