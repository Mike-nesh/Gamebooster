package com.thapp.gamebooster.privileged.adb

import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class AdbShellV2Test {
    private fun frame(channel: Int, bytes: ByteArray): ByteArray {
        val packet = ByteArray(5 + bytes.size)
        packet[0] = channel.toByte()
        AdbWire.put32(packet, 1, bytes.size)
        bytes.copyInto(packet, 5)
        return packet
    }

    @Test fun stdoutStderrAndExitSurviveArbitraryTcpChunkBoundaries() {
        val wire = frame(1, "stdout".toByteArray()) +
            frame(2, "error".toByteArray()) + frame(3, byteArrayOf(7))
        val decoder = AdbShellV2.Decoder(512)
        for (b in wire) decoder.feed(byteArrayOf(b))
        assertTrue(decoder.hasExited)
        assertEquals(7, decoder.result().exitCode)
        assertEquals("stdout", decoder.result().stdout)
        assertEquals("error", decoder.result().stderr)
    }

    @Test fun zeroByteOutputWithFourByteExitCodeIsValid() {
        val decoder = AdbShellV2.Decoder(256)
        decoder.feed(frame(3, byteArrayOf(0, 0, 0, 0)))
        assertEquals(0, decoder.result().exitCode)
        assertEquals("", decoder.result().stdout)
    }

    @Test fun noExitNeverReportsSuccess() {
        val decoder = AdbShellV2.Decoder(128)
        decoder.feed(frame(1, "ok".toByteArray()))
        try {
            decoder.result()
            fail("Truncated shell output accepted")
        } catch (_: IOException) {}
    }

    @Test fun oversizedReplyIsRejectedWithoutUnboundedBufferGrowth() {
        val decoder = AdbShellV2.Decoder(128)
        try {
            decoder.feed(frame(1, ByteArray(129)))
            fail("Oversized output accepted")
        } catch (_: IOException) {}
    }

    @Test fun unexpectedChannelFailsClosed() {
        val decoder = AdbShellV2.Decoder(128)
        try {
            decoder.feed(frame(17, byteArrayOf(1)))
            fail("Unknown output accepted")
        } catch (_: IOException) {}
    }

    @Test fun invalidExitPayloadFailsClosed() {
        val decoder = AdbShellV2.Decoder(128)
        try {
            decoder.feed(frame(3, byteArrayOf(0, 0)))
            fail("Invalid exit status accepted")
        } catch (_: IOException) {}
    }
}

