package com.thapp.gamebooster.core.net

import java.io.Closeable
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Policy and accountable traffic boundary for native lwIP/tun2socks.
 *
 * Every incoming IP packet requires a current, OS-confirmed per-flow UID.
 * BLOCK is refused locally; unknown owners, unsupported protocols and spoofed
 * source addresses fail closed. ALLOW and THROTTLE share the same bounded
 * reverse-flow table. No unrestricted native forwarding is permitted.
 *
 * THROTTLE reserves one complete IP packet before sending it over the native
 * socketpair and settles ONLY after the packet has actually been written.
 * Exhaustion produces WAIT rather than packet loss: bounded per-UID queues
 * now isolate slow THROTTLE flows from ALLOW and other throttled UIDs.
 *
 * This is TUN-level IP accounting, NOT a measurement of physical TCP/QUIC
 * bytes on the underlay. Certification on Android devices remains necessary.
 */
class NativeTunPolicyGate(
    ipv4Source: ByteArray,
    ipv6Source: ByteArray,
    private val mtu: Int,
    private val ready: () -> Boolean,
    private val classifyTcp: (TcpPacketCodec.FlowKey) -> FlowQosClass,
    private val classifyUdp: (UdpPacketCodec.FlowKey) -> FlowQosClass,
    private val reserveLimited: (uid: Int, bytes: Int, upload: Boolean) -> Boolean =
        { _, _, _ -> false },
    private val elapsedMillis: () -> Long = { System.nanoTime() / 1_000_000L },
    private val limitConfigured: (uid: Int) -> Boolean = { false },
    private val completeLimited: (
        uid: Int, bytes: Int, upload: Boolean, delivered: Boolean,
    ) -> Unit = { _, _, _, _ -> },
) : Closeable {
    init { require(mtu in 1280..1500) }

    enum class Decision { FORWARD, BLOCK, WAIT, DROP }

    /** A reservation can be settled once, including across shutdown races. */
    class Ticket internal constructor(
        private val uid: Int,
        private val bytes: Int,
        private val upload: Boolean,
        private val complete: (Int, Int, Boolean, Boolean) -> Unit,
    ) {
        private val settled = AtomicBoolean(false)
        fun finish(delivered: Boolean) {
            if (settled.compareAndSet(false, true)) {
                runCatching { complete(uid, bytes, upload, delivered) }
            }
        }
    }

    data class Admission(
        val decision: Decision,
        val ticket: Ticket? = null,
        val ownerUid: Int? = null,
    )

    data class Counters(
        val allowedIngress: Long,
        val allowedReplies: Long,
        val blockedIngress: Long,
        val droppedIngress: Long,
        val droppedReplies: Long,
        val activeFlows: Int,
        val delayedIngress: Long = 0L,
        val delayedReplies: Long = 0L,
        val nativeReplyMalformed: Long = 0L,
        val nativeReplyMissingIpv4Flow: Long = 0L,
        val nativeReplyMissingIpv6Flow: Long = 0L,
        val nativeReplyExpired: Long = 0L,
        val nativeReplyNotReady: Long = 0L,
        val nativeReplyUnsupportedProtocol: Long = 0L,
        val nativeReplyTooBig: Long = 0L,
        val nativeReplyBadPreflight: Long = 0L,
        val nativeReplyBadTcp: Long = 0L,
        val nativeReplyBadUdp: Long = 0L,
        val nativeReplyFragment: Long = 0L,
        val nativeReplyIpv6Extension: Long = 0L,
        val nativeReplyMalformedIp: Long = 0L,
        val nativeReplyMalformedSample: String? = null,
        val rejectedIngressSource: Long = 0L,
        val rejectedIngressProtocol: Long = 0L,
        val rejectedIngressPolicy: Long = 0L,
    )

    private data class Flow(
        val protocol: Int,
        val version: Int,
        val sourceHigh: Long,
        val sourceLow: Long,
        val destinationHigh: Long,
        val destinationLow: Long,
        val sourcePort: Int,
        val destinationPort: Int,
    ) {
        fun reversed() = Flow(
            protocol, version, destinationHigh, destinationLow,
            sourceHigh, sourceLow, destinationPort, sourcePort,
        )
    }

    private data class Lease(val validUntil: Long, val qos: FlowQosClass)

    private val source = VpnTunSourceGuard(ipv4Source, ipv6Source)
    private val tcpView = TcpPacketCodec.View()
    private val udpView = UdpPacketCodec.View()
    private val flows = LinkedHashMap<Flow, Lease>()
    private var stopped = false
    private var allowedIngress = 0L
    private var allowedReplies = 0L
    private var blockedIngress = 0L
    private var droppedIngress = 0L
    private var droppedReplies = 0L
    private var delayedIngress = 0L
    private var delayedReplies = 0L
    private var nativeReplyMalformed = 0L
    private var nativeReplyMissingIpv4Flow = 0L
    private var nativeReplyMissingIpv6Flow = 0L
    private var nativeReplyExpired = 0L
    private var nativeReplyNotReady = 0L
    private var nativeReplyUnsupportedProtocol = 0L
    private var nativeReplyTooBig = 0L
    private var nativeReplyBadPreflight = 0L
    private var nativeReplyBadTcp = 0L
    private var nativeReplyBadUdp = 0L
    private var nativeReplyFragment = 0L
    private var nativeReplyIpv6Extension = 0L
    private var nativeReplyMalformedIp = 0L
    private var nativeReplyMalformedSample: String? = null
    private var rejectedIngressSource = 0L
    private var rejectedIngressProtocol = 0L
    private var rejectedIngressPolicy = 0L

    /**
     * A non-reserving preview used to dispatch policy-verified flows into
     * independent per-UID queues. Every queued packet is fully reclassified
     * by admitAppPacket() when it is actually sent to the native socket.
     */
    @Synchronized
    fun classifyAppForScheduling(packet: ByteBuffer, size: Int): FlowQosClass {
        if (stopped || !safeReady()) return FlowQosClass.Denied
        if (!source.accepts(packet, size)) {
            rejectedIngressSource++
            return FlowQosClass.Denied
        }
        val classified = decode(packet, size)?.second ?: run {
            rejectedIngressProtocol++
            return FlowQosClass.Denied
        }
        if (classified == FlowQosClass.Denied) rejectedIngressPolicy++
        return classified
    }

    /** No quota is consumed when peeking at an already admitted reverse flow. */
    @Synchronized
    fun classifyNativeForScheduling(packet: ByteBuffer, size: Int): FlowQosClass {
        if (stopped || !safeReady()) {
            nativeReplyNotReady++
            return FlowQosClass.Denied
        }
        val flow = reverseFlow(packet, size) ?: run {
            nativeReplyMalformed++
            return FlowQosClass.Denied
        }
        val lease = flows[flow] ?: run {
            if (flow.version == 4) nativeReplyMissingIpv4Flow++
            else nativeReplyMissingIpv6Flow++
            return FlowQosClass.Denied
        }
        if (elapsedMillis() > lease.validUntil) {
            flows.remove(flow)
            nativeReplyExpired++
            return FlowQosClass.Denied
        }
        return lease.qos
    }

    /**
     * Legacy no-I/O adapter for existing JVM tests. Real transports must use
     * admitAppPacket() and settle the returned ticket after the socket write.
     */
    fun onAppPacket(packet: ByteBuffer, size: Int): Decision =
        admitAppPacket(packet, size).let {
            it.ticket?.finish(it.decision == Decision.FORWARD)
            it.decision
        }

    @Synchronized
    fun admitAppPacket(packet: ByteBuffer, size: Int): Admission {
        if (stopped || !safeReady() || !source.accepts(packet, size))
            return rejectIngress()
        val decoded = decode(packet, size) ?: return rejectIngress()
        val (flow, qos) = decoded
        when (qos) {
            FlowQosClass.Blocked -> {
                blockedIngress++
                return Admission(Decision.BLOCK)
            }
            FlowQosClass.Denied -> return rejectIngress()
            else -> Unit
        }
        val now = elapsedMillis()
        reap(now)
        if (flows.size >= MAX_FLOWS && flow !in flows) return rejectIngress()
        val reservation = reserve(qos, size, upload = true)
        if (reservation.decision == Decision.WAIT) delayedIngress++
        if (reservation.decision != Decision.FORWARD) {
            if (reservation.decision == Decision.DROP) droppedIngress++
            return reservation
        }
        val ttl = if (flow.protocol == TCP) TCP_LEASE_MS else UDP_LEASE_MS
        flows[flow] = Lease(saturatingAdd(now, ttl), qos)
        allowedIngress++
        return reservation
    }

    /** Compatibility adapter for existing callers that do no bridge I/O. */
    fun onNativeReply(packet: ByteBuffer, size: Int): Boolean =
        admitNativeReply(packet, size).let {
            it.ticket?.finish(it.decision == Decision.FORWARD)
            it.decision == Decision.FORWARD
        }

    @Synchronized
    fun admitNativeReply(packet: ByteBuffer, size: Int): Admission {
        if (stopped || !safeReady()) return rejectReply()
        val flow = reverseFlow(packet, size) ?: return rejectReply()
        val now = elapsedMillis()
        val lease = flows[flow] ?: return rejectReply()
        if (now > lease.validUntil) {
            flows.remove(flow)
            return rejectReply()
        }
        val reservation = reserve(lease.qos, size, upload = false)
        if (reservation.decision == Decision.WAIT) delayedReplies++
        if (reservation.decision != Decision.FORWARD) {
            if (reservation.decision == Decision.DROP) droppedReplies++
            return reservation
        }
        if (!safeReady()) {
            reservation.ticket?.finish(false)
            return rejectReply()
        }
        allowedReplies++
        return reservation
    }

    @Synchronized
    fun snapshot(): Counters = Counters(
        allowedIngress, allowedReplies, blockedIngress,
        droppedIngress, droppedReplies, flows.size,
        delayedIngress, delayedReplies,
        nativeReplyMalformed, nativeReplyMissingIpv4Flow,
        nativeReplyMissingIpv6Flow, nativeReplyExpired, nativeReplyNotReady,
        nativeReplyUnsupportedProtocol, nativeReplyTooBig,
        nativeReplyBadPreflight, nativeReplyBadTcp, nativeReplyBadUdp,
        nativeReplyFragment, nativeReplyIpv6Extension, nativeReplyMalformedIp,
        nativeReplyMalformedSample,
        rejectedIngressSource, rejectedIngressProtocol, rejectedIngressPolicy,
    )

    @Synchronized
    override fun close() {
        stopped = true
        flows.clear()
    }

    private fun reverseFlow(packet: ByteBuffer, size: Int): Flow? =
        when (VpnIngressPreflight.inspect(packet, size, mtu)) {
            VpnIngressPreflight.Result.TCP ->
                if (tcpView.parse(packet, size)) tcpFlow().reversed()
                else {
                    nativeReplyBadTcp++
                    null
                }
            VpnIngressPreflight.Result.UDP ->
                if (udpView.parse(packet, size)) udpFlow().reversed()
                else {
                    nativeReplyBadUdp++
                    null
                }
            VpnIngressPreflight.Result.UNSUPPORTED_PROTOCOL -> {
                nativeReplyUnsupportedProtocol++
                null
            }
            VpnIngressPreflight.Result.TOO_BIG -> {
                nativeReplyTooBig++
                null
            }
            VpnIngressPreflight.Result.FRAGMENT -> {
                nativeReplyBadPreflight++
                nativeReplyFragment++
                null
            }
            VpnIngressPreflight.Result.IPV6_EXTENSION -> {
                nativeReplyBadPreflight++
                nativeReplyIpv6Extension++
                null
            }
            else -> {
                nativeReplyBadPreflight++
                nativeReplyMalformedIp++
                if (nativeReplyMalformedSample == null)
                    nativeReplyMalformedSample = malformedShape(packet, size)
                null
            }
        }

    /** Header geometry only. Never record source/destination or payload. */
    private fun malformedShape(packet: ByteBuffer, size: Int): String {
        val available = minOf(size.coerceAtLeast(0), packet.limit())
        fun byte(at: Int): Int = if (at in 0 until available)
            packet.get(at).toInt() and 255 else -1
        val first = byte(0)
        val version = if (first >= 0) first ushr 4 else -1
        val header = when (version) {
            4 -> (first and 15) * 4
            6 -> 40
            else -> -1
        }
        val declared = when (version) {
            4 -> if (byte(2) >= 0 && byte(3) >= 0)
                (byte(2) shl 8) or byte(3) else -1
            6 -> if (byte(4) >= 0 && byte(5) >= 0)
                40 + ((byte(4) shl 8) or byte(5)) else -1
            else -> -1
        }
        val protocol = when (version) {
            4 -> byte(9)
            6 -> byte(6)
            else -> -1
        }
        // Detect a Linux TUN packet-info prefix without recording any bytes,
        // endpoint addresses, ports, DNS names or application payload.
        val pi4 = byte(0) == 0 && byte(1) == 0 &&
            byte(2) == 8 && byte(3) == 0
        val pi6 = byte(0) == 0 && byte(1) == 0 &&
            byte(2) == 0x86 && byte(3) == 0xdd
        val shifted = byte(4)
        val innerVersion = if (shifted >= 0) shifted ushr 4 else -1
        val innerDeclared = when (innerVersion) {
            4 -> if (byte(6) >= 0 && byte(7) >= 0)
                (byte(6) shl 8) or byte(7) else -1
            6 -> if (byte(8) >= 0 && byte(9) >= 0)
                40 + ((byte(8) shl 8) or byte(9)) else -1
            else -> -1
        }
        return "v=$version,size=$size,declared=$declared,header=$header," +
            "protocol=$protocol,pi4=$pi4,pi6=$pi6,innerV=$innerVersion," +
            "innerDeclared=$innerDeclared,limit=${packet.limit()}," +
            "pos=${packet.position()}"
    }

    private fun reserve(qos: FlowQosClass, bytes: Int, upload: Boolean): Admission =
        when (qos) {
            FlowQosClass.Unmetered -> Admission(Decision.FORWARD)
            is FlowQosClass.Limited -> {
                val granted = runCatching {
                    reserveLimited(qos.uid, bytes, upload)
                }.getOrDefault(false)
                if (granted) Admission(
                    Decision.FORWARD,
                    Ticket(qos.uid, bytes, upload, completeLimited),
                    ownerUid = qos.uid,
                )
                else if (runCatching { limitConfigured(qos.uid) }
                        .getOrDefault(false) && safeReady()) {
                    Admission(Decision.WAIT, ownerUid = qos.uid)
                } else Admission(Decision.DROP, ownerUid = qos.uid)
            }
            else -> Admission(Decision.DROP)
        }

    private fun decode(packet: ByteBuffer, size: Int): Pair<Flow, FlowQosClass>? =
        when (VpnIngressPreflight.inspect(packet, size, mtu)) {
            VpnIngressPreflight.Result.TCP -> {
                if (!tcpView.parse(packet, size)) null
                else {
                    val key = TcpPacketCodec.keyOf(tcpView)
                    tcpFlow() to runCatching { classifyTcp(key) }
                        .getOrDefault(FlowQosClass.Denied)
                }
            }
            VpnIngressPreflight.Result.UDP -> {
                if (!udpView.parse(packet, size)) null
                else {
                    val key = UdpPacketCodec.FlowKey().from(udpView)
                    udpFlow() to runCatching { classifyUdp(key) }
                        .getOrDefault(FlowQosClass.Denied)
                }
            }
            else -> null
        }

    private fun tcpFlow() = Flow(
        TCP, tcpView.version, tcpView.sourceHigh, tcpView.sourceLow,
        tcpView.destinationHigh, tcpView.destinationLow,
        tcpView.sourcePort, tcpView.destinationPort,
    )

    private fun udpFlow() = Flow(
        UDP, udpView.version, udpView.sourceHigh, udpView.sourceLow,
        udpView.destinationHigh, udpView.destinationLow,
        udpView.sourcePort, udpView.destinationPort,
    )

    private fun safeReady(): Boolean =
        runCatching { ready() }.getOrDefault(false)

    private fun rejectIngress(): Admission {
        droppedIngress++
        return Admission(Decision.DROP)
    }

    private fun rejectReply(): Admission {
        droppedReplies++
        return Admission(Decision.DROP)
    }

    private fun reap(now: Long) {
        val iterator = flows.entries.iterator()
        while (iterator.hasNext()) {
            if (now > iterator.next().value.validUntil) iterator.remove()
        }
    }

    private fun saturatingAdd(now: Long, duration: Long): Long =
        if (now > Long.MAX_VALUE - duration) Long.MAX_VALUE else now + duration

    private companion object {
        const val TCP = 6
        const val UDP = 17
        const val MAX_FLOWS = 512
        const val TCP_LEASE_MS = 120_000L
        const val UDP_LEASE_MS = 30_000L
    }
}
