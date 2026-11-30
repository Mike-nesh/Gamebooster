package com.thapp.gamebooster.engines.vpn

import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.engines.vpn.relay.NativeTunPacketPair
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Ensures native TUN IPC never merges or splits datagrams on real Android. */
@RunWith(AndroidJUnit4::class)
class NativeTunPacketPairDeviceTest {
    @Test fun nativeIpcPreservesThreeDifferentIpFrameSizesInEachDirection() {
        val pair = NativeTunPacketPair.open()
        try {
            for ((writer, reader) in listOf(0 to 1, 1 to 0)) {
                val sizes = intArrayOf(65, 1490, 211)
                for ((index, size) in sizes.withIndex()) {
                    val packet = ByteArray(size) { ((it + 19 * index) and 255).toByte() }
                    packet[0] = 0x45
                    assertEquals(size, Os.write(pair[writer].fileDescriptor, packet, 0, size))
                }
                val received = ByteArray(1600)
                for ((index, size) in sizes.withIndex()) {
                    val actual = Os.read(pair[reader].fileDescriptor, received, 0, received.size)
                    assertEquals("One syscall must return one complete datagram", size, actual)
                    for (i in 0 until size) {
                        val expected = if (i == 0) 0x45.toByte()
                            else ((i + 19 * index) and 255).toByte()
                        assertEquals("Frame content must not be merged or truncated", expected, received[i])
                    }
                }
            }
        } finally {
            pair.forEach { runCatching { it.close() } }
        }
    }
}
