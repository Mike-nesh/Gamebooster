package com.thapp.gamebooster.infrastructure.ipc

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BinaryProtocolCodecTest {
    @Test
    fun pingIsEncodedAsClosedFourByteMessage() {
        val request = BinaryProtocolCodec.request(BinaryProtocolCodec.PING)
        assertEquals(listOf(71, 66, 1, 1), request.map { it.toInt() })
    }

    @Test
    fun frameRoundTripsNetworkLengthHeader() {
        val bytes = ByteArrayOutputStream()
        val payload = BinaryProtocolCodec.request(BinaryProtocolCodec.STATUS)
        BinaryProtocolCodec.writeFramed(DataOutputStream(bytes), payload)
        val restored = BinaryProtocolCodec.readFramed(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
        assertTrue(restored.contentEquals(payload))
    }

    @Test(expected = IllegalArgumentException::class)
    fun oversizedFrameIsRejectedBeforeAllocation() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).writeInt(BinaryProtocolCodec.MAX_FRAME_BYTES + 1)
        BinaryProtocolCodec.readFramed(DataInputStream(ByteArrayInputStream(bytes.toByteArray())))
    }

    @Test(expected = IllegalArgumentException::class)
    fun replyOperationMustMatchRequest() {
        BinaryProtocolCodec.decodeResponse(byteArrayOf(71, 66, 1, 2, 0), BinaryProtocolCodec.PING)
    }

    @Test
    fun validResponseReportsStatus() {
        val decoded = BinaryProtocolCodec.decodeResponse(
            byteArrayOf(71, 66, 1, 1, 0) + "pong".toByteArray(),
            BinaryProtocolCodec.PING,
        )
        assertTrue(decoded.successful)
        assertEquals("pong", decoded.message)
    }
}
