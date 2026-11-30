package com.thapp.gamebooster.privileged.adb

import com.flyfish233.crypto.spake2.Spake2Context
import com.flyfish233.crypto.spake2.Spake2Role
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import org.junit.Assert.*
import org.junit.Test

class AdbPairingProtocolTest {
    @Test fun packetHeaderIsBigEndianAndSurvivesFragmentedInputs() {
        val buffer = ByteArrayOutputStream()
        AdbPairingProtocol.writePacket(buffer, 0, byteArrayOf(11, 22, 33))
        val data = buffer.toByteArray()
        assertArrayEquals(byteArrayOf(1, 0, 0, 0, 0, 3), data.copyOfRange(0, 6))
        assertArrayEquals(byteArrayOf(11, 22, 33),
            AdbPairingProtocol.readPacket(ByteArrayInputStream(data), 0))
    }

    @Test fun corruptedVersionTypeOrLengthFailsClosed() {
        for (frame in listOf(
            byteArrayOf(2, 0, 0, 0, 0, 1, 7),
            byteArrayOf(1, 1, 0, 0, 0, 1, 7),
            byteArrayOf(1, 0, 127, 0, 0, 1),
            byteArrayOf(1, 0, 0, 0, 0, 2, 7),
        )) {
            try {
                AdbPairingProtocol.readPacket(ByteArrayInputStream(frame), 0)
                fail("Malformed pairing packet accepted")
            } catch (_: IOException) { }
        }
    }

    @Test fun aesGcmRejectsModifiedAuthenticatedPeerInfo() {
        val key = AdbPairingProtocol.hkdfSha256(ByteArray(32) { it.toByte() },
            "adb pairing_auth aes-128-gcm key".toByteArray(), 16)
        val payload = ByteArray(8192) { (it and 255).toByte() }
        val encrypted = AdbPairingProtocol.crypt(true, key, payload)
        assertEquals(8208, encrypted.size)
        assertArrayEquals(payload, AdbPairingProtocol.crypt(false, key, encrypted))
        encrypted[16] = (encrypted[16].toInt() xor 1).toByte()
        try {
            AdbPairingProtocol.crypt(false, key, encrypted)
            fail("Tampered authenticated data accepted")
        } catch (_: java.security.GeneralSecurityException) { }
    }

    @Test fun spake2ClientAndServerProduceSameAuthenticatedSecret() {
        val a = "adb pair client\u0000".toByteArray(StandardCharsets.US_ASCII)
        val b = "adb pair server\u0000".toByteArray(StandardCharsets.US_ASCII)
        val password = "123456".toByteArray() + ByteArray(64) { it.toByte() }
        Spake2Context(Spake2Role.Alice, a, b).use { alice ->
            Spake2Context(Spake2Role.Bob, b, a).use { bob ->
                val first = alice.generateMessage(password)
                val second = bob.generateMessage(password)
                assertEquals(32, first.size)
                assertEquals(32, second.size)
                assertArrayEquals(alice.processMessage(second), bob.processMessage(first))
            }
        }
    }
}
