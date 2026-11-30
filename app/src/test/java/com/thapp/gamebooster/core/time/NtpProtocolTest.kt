package com.thapp.gamebooster.core.time

import com.thapp.gamebooster.engines.session.TestAppStrings
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class NtpProtocolTest {
    private val now = 1_800_000_000_000L
    private fun request() = ByteArray(8).also { NtpProtocol.writeTimestamp(it, 0, now) }
    private fun response() = ByteArray(48).also {
        it[0] = 0x24 
        it[1] = 2
        request().copyInto(it, 24)
        NtpProtocol.writeTimestamp(it, 32, now + 20)
        NtpProtocol.writeTimestamp(it, 40, now + 25)
    }
    private fun read(packet: ByteArray) =
        NtpProtocol.validateAndReadTime(TestAppStrings, packet, packet.size, request(), now, 50)
    private fun rejected(packet: ByteArray) {
        try { read(packet); fail("Malformed NTP response accepted") }
        catch (expected: IllegalArgumentException) { }
    }

    @Test fun validServerResponseProducesBoundedEstimate() {
        assertTrue(read(response()) in now + 40..now + 60)
    }
    @Test fun mismatchedOriginCannotSetClock() {
        rejected(response().also { it[24] = (it[24].toInt() xor 1).toByte() })
    }
    @Test fun unsynchronizedServerIsRejected() {
        rejected(response().also { it[0] = 0xe4.toByte() })
    }
    @Test fun clientAndUnsupportedVersionRepliesAreRejected() {
        rejected(response().also { it[0] = 0x23 })
        rejected(response().also { it[0] = 0x14 })
    }
    @Test fun kissOfDeathAndInvalidStratumAreRejected() {
        rejected(response().also { it[1] = 0 })
        rejected(response().also { it[1] = 16 })
    }
    @Test fun truncatedReplyIsRejected() { rejected(response().copyOf(47)) }
    @Test fun impossibleServerTimesAreRejected() {
        rejected(response().also { NtpProtocol.writeTimestamp(it, 40, now - 1000) })
    }
    @Test fun extremeClockOffsetIsRejected() {
        rejected(response().also {
            NtpProtocol.writeTimestamp(it, 32, now + 172_800_000)
            NtpProtocol.writeTimestamp(it, 40, now + 172_800_005)
        })
    }
}
