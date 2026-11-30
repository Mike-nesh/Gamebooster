package com.thapp.gamebooster.core.net

/**
 * A deliberately small, deterministic TCP sequence/window controller for
 * an app-facing local VPN proxy. Remote TCP reliability is provided by the
 * protected SocketChannel's kernel stack; toward the TUN app we must still
 * implement ACKs, FIN, and bounded retransmission ourselves.
 *
 * One outbound segment at a time, no SACK or window scale negotiation.
 * This is conservative (not a throughput-optimized production TCP stack).
 * All methods belong to the relay Selector thread.
 */
class TcpFlowMachine(
    clientInitialSeq: Long,
    serverInitialSeq: Long,
    val clientMss: Int,
) {
    init {
        require(clientInitialSeq in 0..MAX_SEQ)
        require(serverInitialSeq in 0..MAX_SEQ)
        require(clientMss in 536..1460)
    }

    enum class Phase {
        CONNECTING, HANDSHAKE, ESTABLISHED,
        CLIENT_HALF_CLOSED, SERVER_HALF_CLOSED,
        BOTH_HALF_CLOSED, CLOSED,
    }

    enum class AppAction {
        IGNORE, SEND_ACK, FORWARD_DATA, SHUTDOWN_REMOTE_OUTPUT,
        CLOSE, REPLAY_HANDSHAKE,
    }

    enum class PendingKind { SYN, PAYLOAD, FIN }

    data class Pending(
        val kind: PendingKind,
        val seq: Long,
        val bytes: Int,
        var sentAtMillis: Long,
        var attempts: Int,
    ) {
        val endExclusive: Long get() = TcpPacketCodec.increment(seq, bytes)
    }

    private val clientIsn = clientInitialSeq
    private val serverIsn = serverInitialSeq
    var phase: Phase = Phase.CONNECTING
        private set
    var clientNext = TcpPacketCodec.increment(clientInitialSeq, 1)
        private set
    var serverNext = TcpPacketCodec.increment(serverInitialSeq, 1)
        private set
    var advertisedClientWindow = 65535
        private set
    var clientWritePending = false
        private set
    var pending: Pending? = null
        private set
    private var serverFinAcked = false
    private var clientFinAfterData = false
    private var shutdownRemoteOutputPending = false

    /**
     * Handshake is only sent after successful remote connect, so a blocked
     * or unavailable external peer never receives a fake established link.
     */
    fun connected(nowMillis: Long): Boolean {
        if (phase != Phase.CONNECTING) return false
        phase = Phase.HANDSHAKE
        pending = Pending(PendingKind.SYN, serverIsn, 1, nowMillis, 0)
        return true
    }

    /** Inbound packet already passed TCP checksum and flow tuple validation. */
    fun onAppPacket(packet: TcpPacketCodec.View): AppAction {
        if (phase == Phase.CLOSED) return AppAction.CLOSE
        if ((packet.flags and TcpPacketCodec.RST) != 0) {
            // A stale/out-of-window RST must not terminate a healthy flow.
            // A stricter exact-sequence policy is intentional for this
            // stop-and-wait transport: it never buffers out-of-order data.
            if (packet.seq != clientNext) return AppAction.IGNORE
            phase = Phase.CLOSED
            pending = null
            return AppAction.CLOSE
        }
        if (phase == Phase.CONNECTING) return AppAction.IGNORE
        if (phase == Phase.HANDSHAKE) {
            if ((packet.flags and TcpPacketCodec.SYN) != 0 &&
                packet.seq == clientIsn && packet.payloadLength == 0)
                return AppAction.REPLAY_HANDSHAKE
            if ((packet.flags and TcpPacketCodec.ACK) == 0 ||
                packet.ack != serverNext || packet.seq != clientNext)
                return AppAction.IGNORE
            pending = null
            phase = Phase.ESTABLISHED
            advertisedClientWindow = packet.window
        } else {
            if ((packet.flags and TcpPacketCodec.SYN) != 0 ||
                (packet.flags and TcpPacketCodec.ACK) == 0)
                return AppAction.IGNORE
            // Reordered or stale segments must not release an outstanding
            // downstream packet (even if the ACK number appears valid).
            // Re-ACK data/FIN so the client can recover from lost ACKs.
            if (packet.seq != clientNext) {
                return if (packet.payloadLength > 0 ||
                    (packet.flags and TcpPacketCodec.FIN) != 0)
                    AppAction.SEND_ACK else AppAction.IGNORE
            }
            // Drop an ACK that advertises sequence numbers never sent.
            if (TcpPacketCodec.afterOrEqual(packet.ack, serverNext) &&
                packet.ack != serverNext) return AppAction.IGNORE
            advertisedClientWindow = packet.window
            pending?.let { flight ->
                if (packet.ack == flight.endExclusive) {
                    pending = null
                    if (flight.kind == PendingKind.FIN) serverFinAcked = true
                }
            }
        }
        if (packet.payloadLength > 0) {
            if (packet.seq != clientNext || clientWritePending ||
                phase == Phase.CLIENT_HALF_CLOSED ||
                phase == Phase.BOTH_HALF_CLOSED ||
                packet.payloadLength > clientMss)
                return AppAction.SEND_ACK
            // HTTP and other clients may piggyback FIN on their final
            // payload. Preserve FIN but acknowledge it only after all
            // payload bytes have been accepted by the protected socket.
            clientFinAfterData =
                (packet.flags and TcpPacketCodec.FIN) != 0
            clientWritePending = true
            return AppAction.FORWARD_DATA
        }
        if ((packet.flags and TcpPacketCodec.FIN) != 0) {
            if (packet.seq != clientNext || clientWritePending)
                return AppAction.SEND_ACK
            if (phase == Phase.CLIENT_HALF_CLOSED ||
                phase == Phase.BOTH_HALF_CLOSED)
                return AppAction.SEND_ACK
            clientNext = TcpPacketCodec.increment(clientNext, 1)
            phase = if (phase == Phase.SERVER_HALF_CLOSED)
                Phase.BOTH_HALF_CLOSED else Phase.CLIENT_HALF_CLOSED
            return AppAction.SHUTDOWN_REMOTE_OUTPUT
        }
        return AppAction.IGNORE
    }

    /** Never acknowledge TUN-to-remote bytes until SocketChannel accepted all. */
    fun forwardedClientData(byteCount: Int): Boolean {
        if (!clientWritePending || byteCount !in 1..clientMss ||
            phase == Phase.CLOSED) return false
        clientNext = TcpPacketCodec.increment(clientNext, byteCount)
        clientWritePending = false
        if (clientFinAfterData) {
            clientNext = TcpPacketCodec.increment(clientNext, 1)
            phase = if (phase == Phase.SERVER_HALF_CLOSED)
                Phase.BOTH_HALF_CLOSED else Phase.CLIENT_HALF_CLOSED
            clientFinAfterData = false
            shutdownRemoteOutputPending = true
        }
        return true
    }

    fun consumeRemoteShutdownRequest(): Boolean {
        val due = shutdownRemoteOutputPending
        shutdownRemoteOutputPending = false
        return due
    }

    fun canSendRemoteData(byteCount: Int): Boolean =
        (phase == Phase.ESTABLISHED || phase == Phase.CLIENT_HALF_CLOSED) &&
            pending == null && byteCount > 0 &&
            byteCount <= minOf(clientMss, advertisedClientWindow)

    /** Commit only AFTER the packet is copied into the bounded TUN queue. */
    fun sentRemoteData(byteCount: Int, nowMillis: Long): Boolean {
        if (!canSendRemoteData(byteCount)) return false
        pending = Pending(PendingKind.PAYLOAD, serverNext, byteCount,
            nowMillis, 0)
        serverNext = TcpPacketCodec.increment(serverNext, byteCount)
        return true
    }

    fun canSendRemoteFin(): Boolean =
        (phase == Phase.ESTABLISHED || phase == Phase.CLIENT_HALF_CLOSED) &&
            pending == null

    fun sentRemoteFin(nowMillis: Long): Boolean {
        if (!canSendRemoteFin()) return false
        pending = Pending(PendingKind.FIN, serverNext, 1, nowMillis, 0)
        serverNext = TcpPacketCodec.increment(serverNext, 1)
        phase = if (phase == Phase.CLIENT_HALF_CLOSED)
            Phase.BOTH_HALF_CLOSED else Phase.SERVER_HALF_CLOSED
        return true
    }

    fun acknowledgedServerFin(): Boolean = serverFinAcked

    fun canRetire(): Boolean =
        phase == Phase.BOTH_HALF_CLOSED && serverFinAcked &&
            !clientWritePending && pending == null

    /** Fail closed on an unacknowledged packet after bounded retries. */
    fun retransmissionDue(nowMillis: Long): Boolean {
        val flight = pending ?: return false
        // Exponential backoff avoids terminating slow or lossy networks
        // after a series of fixed 800 ms timers. Attempts remain bounded.
        val interval = RETRANSMIT_MILLIS *
            (1L shl flight.attempts.coerceIn(0, MAX_RETRIES))
        return nowMillis >= flight.sentAtMillis &&
            nowMillis - flight.sentAtMillis >= interval
    }

    /** Returns false after the last retry; caller must close the connection. */
    fun markRetry(nowMillis: Long): Boolean {
        val flight = pending ?: return false
        if (flight.attempts >= MAX_RETRIES) return false
        flight.attempts++
        flight.sentAtMillis = nowMillis
        return true
    }

    fun close() {
        phase = Phase.CLOSED
        pending = null
        clientWritePending = false
        clientFinAfterData = false
        shutdownRemoteOutputPending = false
    }

    companion object {
        const val MAX_SEQ = 0xffff_ffffL
        const val RETRANSMIT_MILLIS = 800L
        const val MAX_RETRIES = 5
    }
}
