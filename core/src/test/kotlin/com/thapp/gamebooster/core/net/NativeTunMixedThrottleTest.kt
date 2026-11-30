package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

/**
 * Deterministic offline regression for a mixed, verified native VPN scope.
 * These tests do NOT claim real Android UID lookup or underlay correctness.
 */
class NativeTunMixedThrottleTest {
    private val tunV4 = byteArrayOf(10, 215.toByte(), 173.toByte(), 1)
    private val tunV6 = ByteArray(16).also { it[0] = 0xfd.toByte(); it[15] = 1 }
    private val remoteV4 = byteArrayOf(93, 184.toByte(), 216.toByte(), 34)
    private val uid = 10542
    private var nanos = 3_000_000_000L
    private var authorized = true

    private fun ip(bytes: ByteArray): Long =
        bytes.fold(0L) { n, b -> (n shl 8) or (b.toLong() and 255L) }

    private fun tcp(
        dstPort: Int, toApp: Boolean = false, payloadBytes: Int = 0,
    ): Pair<ByteBuffer, Int> {
        val app = TcpPacketCodec.FlowKey(
            4, 0, ip(tunV4), 0, ip(remoteV4), 49152, dstPort,
        )
        val reversed = app.copy(
            sourceHigh = app.destinationHigh, sourceLow = app.destinationLow,
            destinationHigh = app.sourceHigh, destinationLow = app.sourceLow,
            sourcePort = app.destinationPort, destinationPort = app.sourcePort,
        )
        val out = ByteBuffer.allocate(1500)
        val length = TcpPacketCodec.reply(
            if (toApp) app else reversed,
            400L, 250L, TcpPacketCodec.ACK, 65535,
            ByteBuffer.wrap(ByteArray(payloadBytes) { 0x55.toByte() }),
            out,
        )
        assertTrue(length > 0)
        return out to length
    }

    private fun setup(limiter: UidBandwidthLimiter): NativeTunPolicyGate =
        NativeTunPolicyGate(
            tunV4, tunV6, 1500,
            ready = { authorized },
            classifyTcp = { key ->
                when (key.destinationPort) {
                    80 -> FlowQosClass.Blocked
                    443 -> FlowQosClass.Unmetered
                    8443 -> FlowQosClass.Limited(uid)
                    else -> FlowQosClass.Denied
                }
            },
            classifyUdp = { FlowQosClass.Denied },
            reserveLimited = { owner, bytes, upload ->
                limiter.reserveDatagram(
                    owner,
                    if (upload) UidBandwidthLimiter.Direction.UPLOAD
                    else UidBandwidthLimiter.Direction.DOWNLOAD,
                    bytes,
                )
            },
            limitConfigured = limiter::hasLimit,
            completeLimited = { owner, bytes, upload, delivered ->
                val direction = if (upload) UidBandwidthLimiter.Direction.UPLOAD
                else UidBandwidthLimiter.Direction.DOWNLOAD
                if (delivered) limiter.commitDatagram(owner, direction, bytes)
                else limiter.refundDatagram(owner, direction, bytes)
            },
            elapsedMillis = { nanos / 1_000_000L },
        )

    @Test fun mixedBlockAllowAndThrottleUseIndependentVerifiedPolicies() {
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        val gate = setup(limiter)
        val blocked = tcp(80)
        assertEquals(NativeTunPolicyGate.Decision.BLOCK,
            gate.admitAppPacket(blocked.first, blocked.second).decision)
        assertEquals(0, gate.snapshot().activeFlows)

        val allowed = tcp(443)
        val unrestricted = gate.admitAppPacket(allowed.first, allowed.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, unrestricted.decision)
        assertNull(unrestricted.ticket)

        val limited = tcp(8443, payloadBytes = 960)
        val quota = gate.admitAppPacket(limited.first, limited.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, quota.decision)
        assertNotNull(quota.ticket)
        assertEquals(0L, limiter.snapshot().uploadBytes)
        quota.ticket!!.finish(true)
        assertEquals(limited.second.toLong(), limiter.snapshot().uploadBytes)

        val rejected = tcp(9999)
        assertEquals(NativeTunPolicyGate.Decision.DROP,
            gate.admitAppPacket(rejected.first, rejected.second).decision)
        assertEquals(2, gate.snapshot().activeFlows)
        assertEquals(1L, gate.snapshot().blockedIngress)
    }

    @Test fun exhaustedQuotaWaitsThenResumesInsteadOfSilentlyDroppingTcp() {
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        val gate = setup(limiter)
        val packet = tcp(8443, payloadBytes = 1360)
        repeat(2) {
            val admitted = gate.admitAppPacket(packet.first, packet.second)
            assertEquals(NativeTunPolicyGate.Decision.FORWARD, admitted.decision)
            admitted.ticket!!.finish(true)
        }
        val stalled = gate.admitAppPacket(packet.first, packet.second)
        assertEquals(NativeTunPolicyGate.Decision.WAIT, stalled.decision)
        assertEquals(0L, gate.snapshot().droppedIngress)
        assertEquals(1L, gate.snapshot().delayedIngress)
        nanos += 2_000_000_000L
        val resumed = gate.admitAppPacket(packet.first, packet.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, resumed.decision)
        resumed.ticket!!.finish(true)
        assertEquals(3L * packet.second, limiter.snapshot().uploadBytes)
    }

    @Test fun refusedNativeWriteRefundsTheWholeDatagramOnce() {
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        val gate = setup(limiter)
        val packet = tcp(8443, payloadBytes = 1000)
        val refused = gate.admitAppPacket(packet.first, packet.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, refused.decision)
        val ticket = requireNotNull(refused.ticket)
        ticket.finish(false)
        ticket.finish(true)
        assertEquals(0L, limiter.snapshot().uploadBytes)
        val available = limiter.available(uid, UidBandwidthLimiter.Direction.UPLOAD)
        assertEquals(4096, available)
    }

    @Test fun downloadIsDebitedOnlyAfterRealTunWriterConfirmation() {
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        val gate = setup(limiter)
        val app = tcp(8443)
        val reply = tcp(8443, toApp = true, payloadBytes = 1000)
        assertEquals(NativeTunPolicyGate.Decision.DROP,
            gate.admitNativeReply(reply.first, reply.second).decision)
        val ingress = gate.admitAppPacket(app.first, app.second)
        ingress.ticket!!.finish(true)
        val queued = gate.admitNativeReply(reply.first, reply.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, queued.decision)
        assertEquals(0L, limiter.snapshot().downloadBytes)
        queued.ticket!!.finish(false) // failed TUN enqueue or short write
        assertEquals(4096,
            limiter.available(uid, UidBandwidthLimiter.Direction.DOWNLOAD))
        val delivered = gate.admitNativeReply(reply.first, reply.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, delivered.decision)
        delivered.ticket!!.finish(true)
        assertEquals(reply.second.toLong(), limiter.snapshot().downloadBytes)
    }

    @Test fun separateUidsDoNotShareTheRateAccountOrGainFallbackAllow() {
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        val gate = setup(limiter)
        val packet = tcp(8443)
        val admission = gate.admitAppPacket(packet.first, packet.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, admission.decision)
        admission.ticket!!.finish(true)
        limiter.remove(uid)
        assertEquals(NativeTunPolicyGate.Decision.DROP,
            gate.admitAppPacket(packet.first, packet.second).decision)
    }

    @Test fun independentUidAccountsCannotBorrowAnotherAppsCredits() {
        val secondUid = uid + 1
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        assertTrue(limiter.configure(secondUid, 1024))
        val gate = NativeTunPolicyGate(
            tunV4, tunV6, 1500, ready = { authorized },
            classifyTcp = { key ->
                when (key.destinationPort) {
                    8443 -> FlowQosClass.Limited(uid)
                    9443 -> FlowQosClass.Limited(secondUid)
                    else -> FlowQosClass.Denied
                }
            },
            classifyUdp = { FlowQosClass.Denied },
            reserveLimited = { owner, bytes, upload ->
                limiter.reserveDatagram(owner,
                    if (upload) UidBandwidthLimiter.Direction.UPLOAD
                    else UidBandwidthLimiter.Direction.DOWNLOAD, bytes)
            },
            limitConfigured = limiter::hasLimit,
            completeLimited = { owner, bytes, upload, delivered ->
                val direction = if (upload)
                    UidBandwidthLimiter.Direction.UPLOAD
                else UidBandwidthLimiter.Direction.DOWNLOAD
                if (delivered) limiter.commitDatagram(owner, direction, bytes)
                else limiter.refundDatagram(owner, direction, bytes)
            },
        )
        val slow = tcp(8443, payloadBytes = 1360)
        repeat(2) {
            val attempt = gate.admitAppPacket(slow.first, slow.second)
            assertEquals(NativeTunPolicyGate.Decision.FORWARD, attempt.decision)
            attempt.ticket!!.finish(true)
        }
        assertEquals(NativeTunPolicyGate.Decision.WAIT,
            gate.admitAppPacket(slow.first, slow.second).decision)
        val other = tcp(9443, payloadBytes = 1360)
        val unaffected = gate.admitAppPacket(other.first, other.second)
        assertEquals(NativeTunPolicyGate.Decision.FORWARD, unaffected.decision)
        unaffected.ticket!!.finish(true)
        assertEquals(slow.second * 2L + other.second,
            limiter.snapshot().uploadBytes)
        assertEquals(2,
            limiter.snapshot().configuredUids)
    }

    @Test fun revocationBlocksEvenAdmittedReverseFlowsAndStopsQuotaAccounting() {
        val limiter = UidBandwidthLimiter { nanos }
        assertTrue(limiter.configure(uid, 1024))
        val gate = setup(limiter)
        val app = tcp(8443)
        val reply = tcp(8443, toApp = true)
        gate.admitAppPacket(app.first, app.second).ticket!!.finish(true)
        authorized = false
        assertEquals(NativeTunPolicyGate.Decision.DROP,
            gate.admitNativeReply(reply.first, reply.second).decision)
        gate.close()
        assertEquals(NativeTunPolicyGate.Decision.DROP,
            gate.admitAppPacket(app.first, app.second).decision)
    }
}
