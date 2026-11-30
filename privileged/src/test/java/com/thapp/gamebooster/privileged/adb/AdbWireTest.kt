package com.thapp.gamebooster.privileged.adb

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import kotlin.random.Random
import org.junit.Assert.*
import org.junit.Test

class AdbWireTest {
    @Test fun roundTripAllFramesAndPartialReads() {
        val packets = listOf(
            AdbWire.Frame(AdbWire.CNXN, AdbWire.VERSION, 4096, "host::\u0000".toByteArray()),
            AdbWire.Frame(AdbWire.OPEN, 2, 0, "shell:id\u0000".toByteArray()),
            AdbWire.Frame(AdbWire.OKAY, 2, 4, byteArrayOf()),
            AdbWire.Frame(AdbWire.WRTE, 2, 4, ByteArray(4096) { (it % 253).toByte() }),
            AdbWire.Frame(AdbWire.CLSE, 2, 4, byteArrayOf()),
        )
        val wire = ByteArrayOutputStream()
        packets.forEach { AdbWire.write(wire, it) }
        val stream = ByteArrayInputStream(wire.toByteArray())
        for (expected in packets) {
            val actual = AdbWire.read(stream)
            assertEquals(expected.command, actual.command)
            assertEquals(expected.arg0, actual.arg0)
            assertEquals(expected.arg1, actual.arg1)
            assertArrayEquals(expected.payload, actual.payload)
        }
    }

    @Test fun rejectsCorruptChecksumAndMagicAndOversizedLength() {
        val frame = AdbWire.encode(AdbWire.Frame(AdbWire.WRTE, 1, 2, byteArrayOf(1, 2, 3)))
        for (index in intArrayOf(20, 24)) {
            val invalid = frame.clone()
            invalid[index] = (invalid[index].toInt() xor 0x55).toByte()
            assertThrows(IOException::class.java) { AdbWire.read(ByteArrayInputStream(invalid)) }
        }
        val oversized = frame.clone()
        AdbWire.put32(oversized, 12, Int.MAX_VALUE)
        assertThrows(IOException::class.java) { AdbWire.read(ByteArrayInputStream(oversized)) }
    }

    @Test fun rejectsTruncatedAndFuzzedPackets() {
        val random = Random(1234)
        repeat(200) {
            val bytes = ByteArray(random.nextInt(0, 23)).also(random::nextBytes)
            assertThrows(IOException::class.java) { AdbWire.read(ByteArrayInputStream(bytes)) }
        }
    }

    @Test fun adbRsaKeyUsesCorrectMontgomeryLayout() {
        val pub = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
            .generateKeyPair().public as RSAPublicKey
        // The ADB wire format requires exponent 65537.
        assertEquals(65537, pub.publicExponent.toInt())
        val text = AdbPublicKeyCodec.encode(pub)
        val raw = Base64.getDecoder().decode(text.substringBefore(' '))
        assertEquals(524, raw.size)
        assertEquals(64, AdbWire.get32(raw, 0))
        assertEquals(65537, AdbWire.get32(raw, 520))
        assertEquals(pub.modulus.and(java.math.BigInteger.valueOf(255)).toInt(), raw[8].toInt() and 255)
    }
}
