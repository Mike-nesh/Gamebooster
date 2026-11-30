package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** App-facing IP/TCP packets must contain exactly the advertised IP length. */
class TcpPacketExactLengthTest {
    @Test fun ipv4RejectsTrailingBytesEvenIfTcpChecksumIsValid() {
        val key = TcpPacketCodec.FlowKey(
            4, 0, 0x08080808, 0, 0x0a000002, 443, 50000)
        checkPaddingRejected(key)
    }

    @Test fun ipv6RejectsTrailingBytesEvenIfTcpChecksumIsValid() {
        val key = TcpPacketCodec.FlowKey(
            6, 0x20010db800000000L, 1, 0xfd00000000000000UL.toLong(),
            2, 443, 50000)
        checkPaddingRejected(key)
    }

    private fun checkPaddingRejected(key: TcpPacketCodec.FlowKey) {
        val encoded = ByteBuffer.allocateDirect(1500)
        val size = TcpPacketCodec.reply(
            key, 40, 41, TcpPacketCodec.ACK, 32768,
            ByteBuffer.wrap(byteArrayOf(9, 8, 7)), encoded)
        assertTrue(size > 0)
        assertTrue(TcpPacketCodec.View().parse(encoded, size))
        encoded.limit(size + 1)
        encoded.put(size, 0x42.toByte())
        assertFalse(TcpPacketCodec.View().parse(encoded, size + 1))
    }
}
