package com.thapp.gamebooster.infrastructure.ipc

import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GbmdCodecTest {
    private fun read(bytes: ByteArray) =
        GbmdCodec.readFrom(DataInputStream(ByteArrayInputStream(bytes)))

    private inline fun <reified T : Throwable> rejects(block: () -> Unit) {
        try {
            block()
            fail("Expected exception ${T::class.java.simpleName}")
        } catch (error: Throwable) {
            if (error !is T) throw error
        }
    }

    @Test fun ieeeCrc32MatchesNativeReference() {
        val crc = CRC32()
        crc.update("123456789".toByteArray(Charsets.US_ASCII))
        assertEquals(0xCBF43926L, crc.value)
    }

    @Test fun exactLittleEndianHeaderAndCrc() {
        val bytes = GbmdCodec.diagnosticRequest(11, 0x01020304)
        assertEquals(24, bytes.size)
        assertArrayEquals(byteArrayOf(
            0x47, 0x42, 0x4d, 0x44, 2, 0, 11, 0, 1, 0,
            0, 0, 4, 3, 2, 1, 0, 0, 0, 0,
        ), bytes.copyOfRange(0, 20))
        val crc = CRC32()
        crc.update(bytes, 0, bytes.size - 4)
        val stored = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            .getInt(bytes.size - 4).toLong() and GbmdCodec.MAX_SEQUENCE
        assertEquals(crc.value, stored)

        val parsed = read(bytes)
        assertEquals(0, parsed.flags)
        assertEquals(11, parsed.subsystemId)
        assertEquals(1, parsed.opcode)
        assertEquals(0x01020304L, parsed.sequence)
        assertTrue(parsed.payload.isEmpty())
    }

    @Test fun responseParsesExact19BytesAndMatchesSequence() {
        val payload = ByteArray(19)
        payload[0] = 0
        payload[1] = 2 // Running
        payload[2] = 1 // Supported
        ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            .putLong(3, 1234L).putLong(11, 21L)
        val wire = GbmdCodec.encode(GbmdCodec.Packet(
            GbmdCodec.RESPONSE_FLAG, 11, 1, 99L, payload))
        val packet = read(wire)
        val diagnostics = GbmdCodec.decodeDiagnostics(packet, 11, 99L)
        assertTrue(diagnostics.successful)
        assertTrue(diagnostics.supported == true)
        assertEquals(2, diagnostics.state)
        assertEquals(1234L, diagnostics.cycles)
        assertEquals(21L, diagnostics.errors)
        rejects<GbmdCodec.ProtocolViolation> {
            GbmdCodec.decodeDiagnostics(packet, 11, 100L)
        }
        rejects<GbmdCodec.ProtocolViolation> {
            GbmdCodec.decodeDiagnostics(packet, 10, 99L)
        }
    }

    @Test fun policyDenialHasOnlyStatusByte() {
        val packet = read(GbmdCodec.encode(GbmdCodec.Packet(
            GbmdCodec.RESPONSE_FLAG, 6, 1, 7L, byteArrayOf(4))))
        val diagnostics = GbmdCodec.decodeDiagnostics(packet, 6, 7L)
        assertFalse(diagnostics.successful)
        assertEquals("insufficient-privilege", diagnostics.statusText)
        assertEquals(null, diagnostics.cycles)
        rejects<GbmdCodec.ProtocolViolation> {
            GbmdCodec.decodeDiagnostics(
                GbmdCodec.Packet(0, 6, 1, 7L, byteArrayOf(4)), 6, 7L)
        }
        rejects<GbmdCodec.ProtocolViolation> {
            GbmdCodec.decodeDiagnostics(
                GbmdCodec.Packet(0x80, 6, 1, 7L, byteArrayOf(4, 0)), 6, 7L)
        }
    }

    @Test fun oversizeRejectedBeforeAllocatingUntrustedBody() {
        val headerOnly = GbmdCodec.diagnosticRequest(11, 7L)
            .copyOfRange(0, GbmdCodec.HEADER_BYTES)
        // 65537 little-endian: reject immediately, no body to read.
        headerOnly[16] = 1
        headerOnly[17] = 0
        headerOnly[18] = 1
        headerOnly[19] = 0
        rejects<GbmdCodec.ProtocolViolation> { read(headerOnly) }
        val negativeLength = headerOnly.clone()
        negativeLength[19] = 0x80.toByte()
        rejects<GbmdCodec.ProtocolViolation> { read(negativeLength) }
        rejects<IllegalArgumentException> {
            GbmdCodec.encode(GbmdCodec.Packet(
                0, 11, 1, 1L, ByteArray(GbmdCodec.MAX_PAYLOAD_BYTES + 1)))
        }
    }

    @Test fun crcCorruptionAndTruncationRejected() {
        val wire = GbmdCodec.diagnosticRequest(11, 77L)
        val bad = wire.clone()
        bad[23] = (bad[23].toInt() xor 1).toByte()
        rejects<GbmdCodec.ProtocolViolation> { read(bad) }
        rejects<EOFException> { read(wire.copyOfRange(0, 21)) }
        val reserved = wire.clone()
        reserved[10] = 1
        rejects<GbmdCodec.ProtocolViolation> { read(reserved) }
        val magic = wire.clone()
        magic[0] = 'X'.code.toByte()
        rejects<GbmdCodec.ProtocolViolation> { read(magic) }
    }

    @Test fun maxSizeRoundTripAndByteOrder() {
        val payload = ByteArray(GbmdCodec.MAX_PAYLOAD_BYTES) {
            (it and 0xff).toByte()
        }
        val encoded = GbmdCodec.encode(GbmdCodec.Packet(
            0, 17, 0xfffe, GbmdCodec.MAX_SEQUENCE, payload))
        assertEquals(20 + 65_536 + 4, encoded.size)
        val decoded = read(encoded)
        assertEquals(17, decoded.subsystemId)
        assertEquals(65_534, decoded.opcode)
        assertEquals(GbmdCodec.MAX_SEQUENCE, decoded.sequence)
        assertArrayEquals(payload, decoded.payload)
    }
}
