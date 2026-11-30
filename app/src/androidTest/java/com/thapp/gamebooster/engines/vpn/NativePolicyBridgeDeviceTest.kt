package com.thapp.gamebooster.engines.vpn

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.net.FlowQosClass
import com.thapp.gamebooster.core.net.NativeTunPolicyGate
import com.thapp.gamebooster.core.net.TcpPacketCodec
import com.thapp.gamebooster.engines.vpn.relay.NativeTunPacketBridge
import com.thapp.gamebooster.engines.vpn.relay.ProtectedLocalSocks5Gateway
import hev.htproxy.TProxyService
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises TUN -> policy gate -> native lwIP -> policy gate -> fake TUN.
 * No Android VPN is created and no real app's network is captured. The
 * test injects an explicit ALLOW callback instead of fabricating a UID.
 */
@RunWith(AndroidJUnit4::class)
class NativePolicyBridgeDeviceTest {
    private fun stage(label: String) {
        android.util.Log.i("GBNativeBridgeTest", label)
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        File(dir, "vpn-native-bridge-stage.txt").appendText(label + "\n")
    }

    private val localV4 = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
    private val localV6 = ByteArray(16).also {
        it[0] = 0xfd.toByte()
        it[15] = 1
    }

    private fun ip(bytes: ByteArray): Long =
        bytes.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 255L) }

    @Test fun nativeTcpSynAckTraversesUidPolicyBoundary() {
        // Native bridge uses Os.fcntlInt (API 30). Legacy VPN remains
        // available on older Android versions.
        org.junit.Assume.assumeTrue(
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R)
        stage("01_before_native_idle_check")
        assertFalse(TProxyService.TProxyIsRunning())
        stage("02_native_idle_confirmed")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val proxy = ProtectedLocalSocks5Gateway({ true }, { true })
        val port = proxy.start()
        stage("03_socks5_gateway_started")
        val secret = proxy.credentials
        val config = File.createTempFile("gb-native-bridge-", ".yml", context.cacheDir)
        val tun = ParcelFileDescriptor.createReliableSocketPair()
        val fault = AtomicReference<Throwable?>(null)
        var bridge: NativeTunPacketBridge? = null
        try {
            config.writeText(
                "tunnel:\n  name: tun0\n  mtu: 1500\n" +
                "  ipv4: 10.215.173.1\n  ipv6: 'fd00::1'\n  icmp: 'off'\n" +
                "socks5:\n  address: 127.0.0.1\n  port: $port\n" +
                "  udp: 'tcp'\n  username: '${secret.username}'\n" +
                "  password: '${secret.password}'\n" +
                "misc:\n  max-session-count: 16\n  log-level: error\n"
            )
            val guard = NativeTunPolicyGate(
                localV4, localV6, 1500,
                ready = { true },
                classifyTcp = { FlowQosClass.Unmetered },
                classifyUdp = { FlowQosClass.Denied },
            )
            stage("04_before_bridge_create")
            bridge = NativeTunPacketBridge(
                tun[0], 1500, guard,
                ready = { true },
                startNative = { fd ->
                    TProxyService.TProxyStartService(config.absolutePath, fd)
                },
                stopNative = { TProxyService.TProxyStopService() },
                fatal = { fault.set(it) },
                onCloseStep = ::stage,
            )
            stage("05_before_bridge_start")
            assertTrue("Native bridge failed startup", bridge.start())
            stage("06_bridge_started")
            Thread.sleep(150)
            assertTrue("Native engine stopped", TProxyService.TProxyIsRunning())

            val remoteIp = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
            val reverseKey = TcpPacketCodec.FlowKey(
                4, 0, ip(remoteIp), 0, ip(localV4), 443, 49153)
            val packet = ByteBuffer.allocate(1500)
            val size = TcpPacketCodec.reply(
                reverseKey, 300L, 0L, TcpPacketCodec.SYN,
                65535, ByteBuffer.allocate(0), packet,
                synMss = 1200)
            assertTrue(size > 40)
            val bytes = ByteArray(size) { packet.get(it) }
            stage("07_before_fake_tun_syn")
            assertEquals(size, Os.write(tun[1].fileDescriptor, bytes, 0, size))
            stage("08_fake_tun_syn_written")

            val deadline = android.os.SystemClock.elapsedRealtime() + 5000L
            var received = false
            val reply = ByteArray(1501)
            while (android.os.SystemClock.elapsedRealtime() < deadline) {
                val fd = StructPollfd().apply {
                    this.fd = tun[1].fileDescriptor
                    events = OsConstants.POLLIN.toShort()
                }
                if (Os.poll(arrayOf(fd), 500) <= 0) continue
                val count = Os.read(tun[1].fileDescriptor, reply, 0, reply.size)
                if (count < 40) continue
                val view = TcpPacketCodec.View()
                if (view.parse(ByteBuffer.wrap(reply, 0, count), count) &&
                    view.sourcePort == 443 && view.destinationPort == 49153 &&
                    (view.flags and (TcpPacketCodec.SYN or TcpPacketCodec.ACK)) ==
                    (TcpPacketCodec.SYN or TcpPacketCodec.ACK)) {
                    received = true
                    break
                }
            }
            stage("09_synack_found=" + received)
            assertTrue("Native SYN/ACK must pass the reverse-flow policy", received)
            assertTrue(bridge.stats().forwardedToNative >= 1L)
            // The queue records delivery in its callback after the reader can
            // already observe the TUN datagram. Wait for that real callback.
            val accountingDeadline = android.os.SystemClock.elapsedRealtime() + 2_000L
            while (bridge.stats().deliveredToAndroid < 1L &&
                android.os.SystemClock.elapsedRealtime() < accountingDeadline) {
                Thread.sleep(10L)
            }
            assertTrue("Native TUN writer callback must confirm delivery",
                bridge.stats().deliveredToAndroid >= 1L)
            assertEquals(null, fault.get())
        } finally {
            stage("10_before_bridge_close")
            bridge?.close()
            stage("11_bridge_closed")
            tun.forEach { runCatching { it.close() } }
            runCatching { TProxyService.TProxyStopService() }
            stage("12_before_gateway_close")
            proxy.close()
            config.delete()
            stage("13_after_gateway_close")
        }
        assertFalse(TProxyService.TProxyIsRunning())
    }
}
