package com.thapp.gamebooster.engines.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.DnsWireCodec
import com.thapp.gamebooster.core.net.TcpFlowMachine
import com.thapp.gamebooster.core.net.TcpPacketCodec
import com.thapp.gamebooster.core.net.UdpPacketCodec
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real ARM/Android runtime tests of deterministic TCP/UDP/DNS/QoS codecs.
 * Does not request a VPN, modify device settings, open any network socket,
 * or pretend that these tests validate live traffic.
 */
@RunWith(AndroidJUnit4::class)
class HybridVpnWireDeviceTest {
    private val reversed = TcpPacketCodec.FlowKey(
        4, 0, 0x08080808, 0, 0x0a000001,
        443, 42000,
    )

    private fun tcpPacket(seq: Long, ack: Long, flags: Int): TcpPacketCodec.View {
        val output = ByteBuffer.allocateDirect(1500)
        val bytes = TcpPacketCodec.reply(
            reversed, seq, ack, flags, 1024,
            ByteBuffer.allocate(0), output,
            synMss = if (flags and TcpPacketCodec.SYN != 0) 1200 else 0,
        )
        assertTrue(bytes > 0)
        return TcpPacketCodec.View().also { assertTrue(it.parse(output, bytes)) }
    }

    @Test fun tcpHandshakeAcknowledgementAndRetriesWorkOnArm() {
        val machine = TcpFlowMachine(500L, 700L, 1200)
        assertTrue(machine.connected(0L))
        assertEquals(TcpFlowMachine.AppAction.REPLAY_HANDSHAKE,
            machine.onAppPacket(tcpPacket(500L, 0L, TcpPacketCodec.SYN)))
        assertTrue(machine.retransmissionDue(TcpFlowMachine.RETRANSMIT_MILLIS))
        assertTrue(machine.markRetry(TcpFlowMachine.RETRANSMIT_MILLIS))
        machine.onAppPacket(tcpPacket(501L, 701L, TcpPacketCodec.ACK))
        assertEquals(TcpFlowMachine.Phase.ESTABLISHED, machine.phase)
        // The app advertised a 1024-byte receive window. MSS 1200
        // never overrides the smaller advertised TCP window.
        assertFalse(machine.canSendRemoteData(1200))
        assertTrue(machine.canSendRemoteData(1024))
        assertTrue(machine.sentRemoteData(16, 1000L))
        machine.onAppPacket(tcpPacket(501L, 717L, TcpPacketCodec.ACK))
        assertTrue(machine.pending == null)
    }

    @Test fun tcpRefusedConnectReplyIsValidTcpRstAck() {
        val packet = ByteBuffer.allocateDirect(1500)
        val length = TcpPacketCodec.reply(
            reversed, seq = 0L, ack = 501L,
            flags = TcpPacketCodec.RST or TcpPacketCodec.ACK,
            advertisedWindow = 0, payload = ByteBuffer.allocate(0),
            destination = packet,
        )
        val parsed = TcpPacketCodec.View()
        assertTrue(parsed.parse(packet, length))
        assertTrue(parsed.flags and TcpPacketCodec.RST != 0)
        assertEquals(501L, parsed.ack)
        assertEquals(0, parsed.payloadLength)
    }

    @Test fun udpIpv4WireFormatCanBeReparsedOnDevice() {
        val buf = ByteBuffer.allocateDirect(128)
        val length = 32
        buf.put(0, 0x45)
        buf.put(2, 0); buf.put(3, length.toByte())
        buf.put(8, 64); buf.put(9, 17)
        buf.put(12, 10); buf.put(13, 1)
        buf.put(14, 1); buf.put(15, 2)
        buf.put(16, 8); buf.put(17, 8)
        buf.put(18, 8); buf.put(19, 8)
        buf.put(20, 0xA0.toByte()); buf.put(21, 0x28)
        buf.put(22, 0); buf.put(23, 53)
        buf.put(24, 0); buf.put(25, 12)
        buf.put(28, 1); buf.put(29, 2); buf.put(30, 3); buf.put(31, 4)
        // Internet checksum over the 20-byte IPv4 header.
        var sum = 0L
        for (i in 0 until 20 step 2) {
            sum += ((buf.get(i).toInt() and 255) shl 8) or
                (buf.get(i + 1).toInt() and 255)
        }
        while (sum ushr 16 != 0L) sum = (sum and 65535L) + (sum ushr 16)
        val check = (sum.inv() and 65535).toInt()
        buf.put(10, (check ushr 8).toByte())
        buf.put(11, check.toByte())
        val view = UdpPacketCodec.View()
        assertTrue(view.parse(buf, length))
        assertEquals(4, view.payloadLength)
        val flow = UdpPacketCodec.FlowKey().from(view)
        val reply = ByteBuffer.allocateDirect(1500)
        val sent = UdpPacketCodec.encodeReply(
            flow, ByteBuffer.wrap(byteArrayOf(5, 6, 7)), reply)
        assertEquals(31, sent)
        val replyView = UdpPacketCodec.View()
        assertTrue(replyView.parse(reply, sent))
        assertEquals(53, replyView.sourcePort)
        assertEquals(41000, replyView.destinationPort)
    }

    @Test fun dnsNxDomainAndSuffixMatchingRunOnDevice() {
        val rules = DnsDomainRules(true, setOf("ads.example"))
        assertTrue(rules.denies("tracker.ads.example"))
        assertFalse(rules.denies("notads.example"))
        val question = byteArrayOf(
            3, 97, 100, 115,
            7, 101, 120, 97, 109, 112, 108, 101,
            0, 0, 1, 0, 1,
        )
        val q = DnsWireCodec.Question(
            transactionId = 42,
            name = "ads.example",
            qType = DnsWireCodec.TYPE_A,
            wireQuestion = question,
            recursionDesired = true,
            cacheEligible = true,
        )
        val out = ByteBuffer.allocateDirect(512)
        val length = DnsWireCodec.writeNxDomain(q, out)
        assertEquals(12 + question.size, length)
        assertTrue(DnsWireCodec.matchesReply(q, out, 0, length))
        assertEquals(3, out.get(3).toInt() and 15)
    }

    @Test fun uidUploadAndDownloadQuotasRemainIndependent() {
        var now = 0L
        val limiter = UidBandwidthLimiter { now }
        val uid = 12345
        assertTrue(limiter.configure(uid, 8192))
        assertTrue(limiter.reserveDatagram(
            uid, UidBandwidthLimiter.Direction.UPLOAD, 1000))
        assertTrue(limiter.commitDatagram(
            uid, UidBandwidthLimiter.Direction.UPLOAD, 1000))
        assertEquals(0L, limiter.snapshot().downloadBytes)
        assertEquals(1000L, limiter.snapshot().uploadBytes)
        assertFalse(limiter.reserveDatagram(
            uid, UidBandwidthLimiter.Direction.UPLOAD, 9000))
        now = 1_000_000_000L
        assertTrue(limiter.available(
            uid, UidBandwidthLimiter.Direction.UPLOAD) > 0)
        assertTrue(limiter.reserveDatagram(
            uid, UidBandwidthLimiter.Direction.DOWNLOAD, 512))
        assertTrue(limiter.commitDatagram(
            uid, UidBandwidthLimiter.Direction.DOWNLOAD, 512))
        assertEquals(512L, limiter.snapshot().downloadBytes)
    }
}
