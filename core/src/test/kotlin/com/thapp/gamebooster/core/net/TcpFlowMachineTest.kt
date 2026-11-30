package com.thapp.gamebooster.core.net

import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic sequence/ACK/retry tests, no Android networking. */
class TcpFlowMachineTest {
    private val inverted = TcpPacketCodec.FlowKey(
        4, 0, 0x08080404L, 0, 0x0a000002L, 443, 52000,
    )

    private fun clientPacket(
        seq: Long, ack: Long, flags: Int,
        payload: ByteBuffer = ByteBuffer.allocate(0),
    ): TcpPacketCodec.View {
        val raw = ByteBuffer.allocateDirect(1500)
        val len = TcpPacketCodec.reply(
            inverted, seq, ack, flags, 16_384, payload, raw,
            synMss = if (flags and TcpPacketCodec.SYN != 0) 1200 else 0)
        assertTrue(len > 0)
        return TcpPacketCodec.View().also {
            assertTrue(it.parse(raw, len))
        }
    }

    @Test fun handshakeAndSingleSegmentAcknowledgementsAreCoherent() {
        val machine = TcpFlowMachine(100, 500, 1200)
        assertEquals(TcpFlowMachine.Phase.CONNECTING, machine.phase)
        assertFalse(machine.canSendRemoteData(1))
        assertTrue(machine.connected(1_000))
        assertEquals(TcpFlowMachine.Phase.HANDSHAKE, machine.phase)
        assertEquals(101L, machine.clientNext)
        assertEquals(501L, machine.serverNext)
        assertEquals(TcpFlowMachine.PendingKind.SYN, machine.pending?.kind)

        val duplicateSyn = clientPacket(100, 0, TcpPacketCodec.SYN)
        assertEquals(TcpFlowMachine.AppAction.REPLAY_HANDSHAKE,
            machine.onAppPacket(duplicateSyn))
        val handshakeAck = clientPacket(101, 501, TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.IGNORE,
            machine.onAppPacket(handshakeAck))
        assertNull(machine.pending)
        assertEquals(TcpFlowMachine.Phase.ESTABLISHED, machine.phase)

        val upload = clientPacket(101, 501,
            TcpPacketCodec.ACK or TcpPacketCodec.PSH,
            ByteBuffer.wrap(byteArrayOf(1, 2, 3, 4)))
        assertEquals(TcpFlowMachine.AppAction.FORWARD_DATA,
            machine.onAppPacket(upload))
        assertEquals(101L, machine.clientNext)
        assertFalse(machine.canSendRemoteData(0))
        // No premature ACK before protected SocketChannel accepted bytes.
        assertTrue(machine.forwardedClientData(4))
        assertEquals(105L, machine.clientNext)
        assertTrue(machine.canSendRemoteData(4))
        assertTrue(machine.sentRemoteData(4, 2_000))
        assertEquals(505L, machine.serverNext)
        assertEquals(TcpFlowMachine.PendingKind.PAYLOAD, machine.pending?.kind)

        // ACK of an unsent byte must not release the in-flight segment.
        val impossibleAck = clientPacket(105, 506, TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.IGNORE,
            machine.onAppPacket(impossibleAck))
        assertNotNull(machine.pending)
        val completeAck = clientPacket(105, 505, TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.IGNORE,
            machine.onAppPacket(completeAck))
        assertNull(machine.pending)
    }

    @Test fun finHandshakeAndRetryBudgetAreBounded() {
        val machine = TcpFlowMachine(0xffff_fffeL, 700, 1200)
        assertTrue(machine.connected(0))
        assertTrue(machine.retransmissionDue(800))
        repeat(TcpFlowMachine.MAX_RETRIES) {
            assertTrue(machine.markRetry(800L * (it + 1)))
        }
        assertFalse(machine.markRetry(5_000L))

        val ack = clientPacket(0xffff_ffffL, 701, TcpPacketCodec.ACK)
        machine.onAppPacket(ack)
        assertEquals(TcpFlowMachine.Phase.ESTABLISHED, machine.phase)

        val fin = clientPacket(0xffff_ffffL, 701,
            TcpPacketCodec.FIN or TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.SHUTDOWN_REMOTE_OUTPUT,
            machine.onAppPacket(fin))
        assertEquals(0L, machine.clientNext) // wraparound
        assertTrue(machine.canSendRemoteFin())
        assertTrue(machine.sentRemoteFin(10_000L))
        assertEquals(TcpFlowMachine.Phase.BOTH_HALF_CLOSED, machine.phase)
        assertFalse(machine.canRetire())
        val finAck = clientPacket(0L, 702, TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.IGNORE,
            machine.onAppPacket(finAck))
        assertTrue(machine.acknowledgedServerFin())
        assertTrue(machine.canRetire())
    }

    @Test fun payloadAndFinAreAcknowledgedOnlyAfterProtectedWrite() {
        val machine = TcpFlowMachine(10, 20, 1200)
        assertTrue(machine.connected(0))
        machine.onAppPacket(clientPacket(11, 21, TcpPacketCodec.ACK))
        val last = clientPacket(
            11, 21, TcpPacketCodec.ACK or TcpPacketCodec.PSH or TcpPacketCodec.FIN,
            ByteBuffer.wrap(byteArrayOf(11, 22, 33)))
        assertEquals(TcpFlowMachine.AppAction.FORWARD_DATA,
            machine.onAppPacket(last))
        assertEquals(11L, machine.clientNext) // Not acknowledged yet.
        assertFalse(machine.consumeRemoteShutdownRequest())
        assertTrue(machine.forwardedClientData(3))
        assertEquals(15L, machine.clientNext) // Three bytes plus FIN.
        assertEquals(TcpFlowMachine.Phase.CLIENT_HALF_CLOSED, machine.phase)
        assertTrue(machine.consumeRemoteShutdownRequest())
        assertFalse(machine.consumeRemoteShutdownRequest())
        assertEquals(TcpFlowMachine.AppAction.SEND_ACK,
            machine.onAppPacket(last)) // Duplicate never written twice.
    }

    @Test fun staleAndOutOfOrderAcksNeverReleaseInflightData() {
        val machine = TcpFlowMachine(100, 500, 1200)
        assertTrue(machine.connected(0))
        machine.onAppPacket(clientPacket(101, 501, TcpPacketCodec.ACK))
        assertTrue(machine.sentRemoteData(8, 100))
        assertEquals(509L, machine.serverNext)

        // An ACK number alone is insufficient: its sequence must be current.
        val staleAck = clientPacket(100, 509, TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.IGNORE,
            machine.onAppPacket(staleAck))
        assertNotNull(machine.pending)
        val aheadAck = clientPacket(102, 509, TcpPacketCodec.ACK)
        assertEquals(TcpFlowMachine.AppAction.IGNORE,
            machine.onAppPacket(aheadAck))
        assertNotNull(machine.pending)

        // Out-of-order application data must elicit duplicate ACK, not be
        // forwarded or advance server acknowledgement.
        val aheadData = clientPacket(103, 501,
            TcpPacketCodec.PSH or TcpPacketCodec.ACK,
            ByteBuffer.wrap(byteArrayOf(1, 2)))
        assertEquals(TcpFlowMachine.AppAction.SEND_ACK,
            machine.onAppPacket(aheadData))
        assertEquals(101L, machine.clientNext)
        assertFalse(machine.clientWritePending)
        assertNotNull(machine.pending)

        machine.onAppPacket(clientPacket(101, 509, TcpPacketCodec.ACK))
        assertNull(machine.pending)
    }

    @Test fun bogusRstCannotTerminateFlowAndValidRstCan() {
        val machine = TcpFlowMachine(100, 500, 1200)
        machine.connected(0)
        machine.onAppPacket(clientPacket(101, 501, TcpPacketCodec.ACK))
        assertEquals(TcpFlowMachine.AppAction.IGNORE, machine.onAppPacket(
            clientPacket(102, 501, TcpPacketCodec.RST or TcpPacketCodec.ACK)))
        assertEquals(TcpFlowMachine.Phase.ESTABLISHED, machine.phase)
        assertEquals(TcpFlowMachine.AppAction.CLOSE, machine.onAppPacket(
            clientPacket(101, 501, TcpPacketCodec.RST or TcpPacketCodec.ACK)))
        assertEquals(TcpFlowMachine.Phase.CLOSED, machine.phase)
    }

    @Test fun retransmissionUsesBoundedExponentialBackoff() {
        val machine = TcpFlowMachine(20, 900, 1200)
        machine.connected(0)
        assertFalse(machine.retransmissionDue(799))
        assertTrue(machine.retransmissionDue(800))
        assertTrue(machine.markRetry(800))
        assertFalse(machine.retransmissionDue(2399))
        assertTrue(machine.retransmissionDue(2400))
        assertTrue(machine.markRetry(2400))
        assertFalse(machine.retransmissionDue(5599))
        assertTrue(machine.retransmissionDue(5600))
        assertTrue(machine.markRetry(5600))
        assertFalse(machine.retransmissionDue(11999))
        assertTrue(machine.retransmissionDue(12000))
        // No unbounded retries or negative timer overflow.
        repeat(TcpFlowMachine.MAX_RETRIES - 3) {
            assertTrue(machine.markRetry(12000L + it))
        }
        assertFalse(machine.markRetry(30000))
    }

    @Test fun rstImmediatelyClosesAndForbidsFurtherTraffic() {
        val machine = TcpFlowMachine(20, 300, 1200)
        machine.connected(0)
        machine.onAppPacket(clientPacket(21, 301, TcpPacketCodec.ACK))
        assertEquals(TcpFlowMachine.AppAction.CLOSE, machine.onAppPacket(
            clientPacket(21, 301, TcpPacketCodec.ACK or TcpPacketCodec.RST)))
        assertEquals(TcpFlowMachine.Phase.CLOSED, machine.phase)
        assertFalse(machine.canSendRemoteData(1))
    }
}
