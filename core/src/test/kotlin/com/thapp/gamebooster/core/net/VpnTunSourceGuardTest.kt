package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Written ahead of the requested final testing phase. No Android device. */
class VpnTunSourceGuardTest {
    private val localV4 = byteArrayOf(10, 14, 23, 1)
    private val localV6 = byteArrayOf(
        0xfd.toByte(), 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, 0, 0, 0, 1,
    )
    private val guard = VpnTunSourceGuard(localV4, localV6)

    private fun ipv4(source: ByteArray): ByteBuffer =
        ByteBuffer.allocate(40).also {
            it.put(0, 0x45)
            for (i in 0..3) it.put(i + 12, source[i])
        }

    private fun ipv6(source: ByteArray): ByteBuffer =
        ByteBuffer.allocate(60).also {
            it.put(0, 0x60)
            for (i in 0..15) it.put(i + 8, source[i])
        }

    @Test fun acceptsOnlyAssignedIpv4AndIpv6Sources() {
        assertTrue(guard.accepts(ipv4(localV4), 40))
        assertTrue(guard.accepts(ipv6(localV6), 60))
        assertFalse(guard.accepts(ipv4(byteArrayOf(10, 14, 23, 2)), 40))
        val wrongV6 = localV6.copyOf().also { it[15] = 2 }
        assertFalse(guard.accepts(ipv6(wrongV6), 60))
    }

    @Test fun constructorCopiesSourcesAgainstCallerMutation() {
        val ipv4 = localV4.copyOf()
        val ipv6 = localV6.copyOf()
        val instance = VpnTunSourceGuard(ipv4, ipv6)
        ipv4.fill(0)
        ipv6.fill(0)
        assertTrue(instance.accepts(ipv4(localV4), 40))
        assertTrue(instance.accepts(ipv6(localV6), 60))
    }

    @Test fun rejectsUnknownTruncatedOrMalformedInput() {
        val unsupported = ByteBuffer.allocate(40).also { it.put(0, 0x70) }
        assertFalse(guard.accepts(unsupported, 40))
        assertFalse(guard.accepts(ByteBuffer.allocate(16), 16))
        assertFalse(guard.accepts(ipv6(localV6), 39))
        val shifted = ipv4(localV4).also { it.position(1) }
        assertFalse(guard.accepts(shifted, 40))
        assertFalse(guard.accepts(ipv4(localV4), 41))
    }

    @Test fun rejectsInvalidBuilderSourceArrays() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            VpnTunSourceGuard(byteArrayOf(1, 2, 3), localV6)
        }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            VpnTunSourceGuard(localV4, ByteArray(16))
        }
    }
}
