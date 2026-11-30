package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.core.net.UdpPacketCodec
import com.thapp.gamebooster.core.net.FlowQosClass
import com.thapp.gamebooster.core.net.FlowDscpPolicy
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import com.thapp.gamebooster.core.net.DnsWireCodec
import com.thapp.gamebooster.engines.vpn.dns.DnsPacketGateway
import java.io.Closeable
import java.io.IOException
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.StandardProtocolFamily
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Local, bounded, nonblocking UDP egress relay for a future COMPLETE TUN
 * TCP/UDP transport. It never starts as part of the current BLOCK-only VPN.
 *
 * The caller must supply a trustworthy policy gate, Android
 * VpnService.protect(DatagramSocket), and a NONBLOCKING TUN reply queue.
 * Nothing forwards if the explicit readiness gate refuses startup.
 *
 * A single Selector-owning thread manages all DatagramChannels. The TUN
 * producer only copies into one of the 64 preallocated direct-buffer slots.
 * All network destination names are converted from binary IP addresses;
 * no DNS lookup and no hardcoded Wi-Fi/SoC/network interface is involved.
 */
class ProtectedUdpRelay(
    private val protectSocket: (DatagramSocket) -> Boolean,
    private val transportReady: () -> Boolean = { false },
    private val permitFlow: (UdpPacketCodec.FlowKey) -> Boolean = { false },
    private val classifyQos: (UdpPacketCodec.FlowKey) -> FlowQosClass = {
        FlowQosClass.Denied
    },
    private val limiter: UidBandwidthLimiter? = null,
    private val offerTunReply: (ByteBuffer, Int) -> Boolean = { _, _ -> false },
    private val dnsGateway: DnsPacketGateway? = null,
    private val mtu: Int = UdpPacketCodec.MAX_PACKET_BYTES,
    private val allowDscpHints: Boolean = false,
) : Closeable {
    init { require(mtu in 1280..UdpPacketCodec.MAX_PACKET_BYTES) }

    data class Snapshot(
        val running: Boolean,
        val activeFlows: Int,
        val forwardedDatagrams: Long,
        val receivedDatagrams: Long,
        val deniedDatagrams: Long,
        val droppedDatagrams: Long,
        val failedProtection: Long,
    )

    private class Slot(capacity: Int) {
        val bytes: ByteBuffer = ByteBuffer.allocateDirect(capacity)
        var length: Int = 0
    }

    private class Flow(
        val key: UdpPacketCodec.FlowKey,
        val channel: DatagramChannel,
        val selectionKey: SelectionKey,
        val qos: FlowQosClass,
        var lastUsedNanos: Long,
    ) {
        var pending: Slot? = null
        var reservedPendingBytes = 0
        val outstandingDns = DnsOutstandingTracker()
    }

    private val running = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val newPackets = ArrayBlockingQueue<Slot>(QUEUE_CAPACITY)
    private val freeSlots = ArrayBlockingQueue<Slot>(QUEUE_CAPACITY)
    private val outboundCount = AtomicLong()
    private val inboundCount = AtomicLong()
    private val deniedCount = AtomicLong()
    private val droppedCount = AtomicLong()
    private val protectFailedCount = AtomicLong()
    private val flowCount = AtomicInteger()

    @Volatile private var selector: Selector? = null
    @Volatile private var worker: Thread? = null

    init {
        repeat(QUEUE_CAPACITY) {
            check(freeSlots.offer(Slot(mtu)))
        }
    }

    /**
     * Fail closed: a UDP-only relay must not be enabled while TCP would
     * still be intercepted and broken by per-application VPN routing.
     */
    @Synchronized
    fun start(): Boolean {
        if (closed.get()) return false
        if (running.get()) return true
        if (!runCatching { transportReady() }.getOrDefault(false)) return false
        val opened = try {
            Selector.open()
        } catch (_: IOException) {
            return false
        }
        selector = opened
        running.set(true)
        worker = Thread({ eventLoop(opened) }, "gb-vpn-udp-selector").apply {
            isDaemon = true
            start()
        }
        return true
    }

    /**
     * Returns false if not permitted, not running, too large, or saturated.
     * No per-packet byte[] or ByteBuffer allocation in this producer.
     */
    fun offerTunPacket(packet: ByteBuffer, length: Int): Boolean {
        if (!running.get() || closed.get() ||
            length !in 28..mtu || length > packet.limit()) return false
        val slot = freeSlots.poll() ?: run {
            droppedCount.incrementAndGet()
            return false
        }
        slot.length = length
        slot.bytes.clear()
        for (i in 0 until length) {
            slot.bytes.put(i, packet.get(i))
        }
        if (!running.get() || closed.get() || !newPackets.offer(slot)) {
            recycle(slot)
            droppedCount.incrementAndGet()
            return false
        }
        if (closed.get() || !running.get()) {
            // If still queued, the producer owns it and must recycle.
            // Otherwise the Selector thread owns it and will recycle.
            if (newPackets.remove(slot)) recycle(slot)
            droppedCount.incrementAndGet()
            return false
        }
        runCatching { selector?.wakeup() }
        return true
    }

    fun snapshot(): Snapshot = Snapshot(
        running = running.get(),
        activeFlows = flowCount.get(),
        forwardedDatagrams = outboundCount.get(),
        receivedDatagrams = inboundCount.get(),
        deniedDatagrams = deniedCount.get(),
        droppedDatagrams = droppedCount.get(),
        failedProtection = protectFailedCount.get(),
    )

    private fun eventLoop(opened: Selector) {
        val flows = LinkedHashMap<UdpPacketCodec.FlowKey, Flow>(MAX_FLOWS)
        val view = UdpPacketCodec.View()
        val lookup = UdpPacketCodec.FlowKey()
        val recv = ByteBuffer.allocateDirect(mtu + 1)
        val reply = ByteBuffer.allocateDirect(mtu)
        val dnsPayload = ByteBuffer.allocateDirect(DnsWireCodec.MAX_MESSAGE_BYTES)
        var lastExpiryNanos = System.nanoTime()
        try {
            while (running.get()) {
                if (!runCatching { transportReady() }.getOrDefault(false)) break
                opened.select(SELECT_INTERVAL_MILLIS)
                if (!running.get() ||
                    !runCatching { transportReady() }.getOrDefault(false)) break
                drainQueue(opened, flows, view, lookup, dnsPayload, reply)
                if (!running.get()) break
                val selected = opened.selectedKeys().iterator()
                while (selected.hasNext()) {
                    val key = selected.next()
                    selected.remove()
                    if (!key.isValid) continue
                    val flow = key.attachment() as? Flow ?: continue
                    try {
                        // A packet may have been queued while the UID policy
                        // was still valid. Recheck before ANY socket write.
                        if (!runCatching { transportReady() && permitFlow(flow.key) }
                                .getOrDefault(false)) {
                            deniedCount.incrementAndGet()
                            removeFlow(flows, flow)
                            continue
                        }
                        if (key.isWritable) flushPending(flow)
                        if (key.isValid && key.isReadable) {
                            readReplies(flow, recv, reply)
                        }
                        if (key.isValid) updateInterest(flow)
                    } catch (_: IOException) {
                        droppedCount.incrementAndGet()
                        removeFlow(flows, flow)
                    } catch (_: RuntimeException) {
                        droppedCount.incrementAndGet()
                        removeFlow(flows, flow)
                    }
                }
                // A closed download budget must remove OP_READ, not
                // busy-spin on a readable socket. Revisit on Selector ticks.
                for (flow in flows.values) {
                    if (flow.selectionKey.isValid) updateInterest(flow)
                }
                val now = System.nanoTime()
                if (now - lastExpiryNanos >= EXPIRE_INTERVAL_NANOS) {
                    val iterator = flows.values.iterator()
                    while (iterator.hasNext()) {
                        val flow = iterator.next()
                        if (now - flow.lastUsedNanos >= IDLE_NANOS) {
                            closeFlow(flow)
                            iterator.remove()
                            flowCount.decrementAndGet()
                        }
                    }
                    lastExpiryNanos = now
                }
            }
        } catch (_: IOException) {
            // Closed/failed selector: shutdown closes every socket. No retry
            // with an unprotected socket is ever attempted.
        } catch (_: RuntimeException) {
            // Malformed/unsupported I/O never bypasses the TUN.
        } finally {
            running.set(false)
            flows.values.forEach(::closeFlow)
            flows.clear()
            flowCount.set(0)
            while (true) {
                val slot = newPackets.poll() ?: break
                recycle(slot)
            }
            runCatching { opened.close() }
            selector = null
        }
    }

    private fun drainQueue(
        opened: Selector,
        flows: MutableMap<UdpPacketCodec.FlowKey, Flow>,
        view: UdpPacketCodec.View,
        lookup: UdpPacketCodec.FlowKey,
        dnsPayload: ByteBuffer,
        localReply: ByteBuffer,
    ) {
        repeat(QUEUE_CAPACITY) {
            val slot = newPackets.poll() ?: return
            var retained = false
            try {
                slot.bytes.position(0)
                slot.bytes.limit(slot.length)
                if (!view.parse(slot.bytes, slot.length)) {
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                lookup.from(view)
                val permitted = runCatching {
                    running.get() && transportReady() && permitFlow(lookup)
                }.getOrDefault(false)
                if (!permitted) {
                    deniedCount.incrementAndGet()
                    return@repeat
                }
                // DNS is processed ONLY after per-flow UID/policy admission.
                // Local blocks and cache hits never open a network socket.
                var dnsQuestion: DnsWireCodec.Question? = null
                if (lookup.destinationPort == DNS_PORT) {
                    val gateway = dnsGateway
                    if (gateway == null) {
                        deniedCount.incrementAndGet()
                        return@repeat
                    }
                    if (view.payloadLength >
                        DnsWireCodec.MAX_PASSTHROUGH_MESSAGE_BYTES) {
                        droppedCount.incrementAndGet()
                        return@repeat
                    }
                    when (val result = gateway.query(
                        lookup, slot.bytes, view.payloadOffset,
                        view.payloadLength, dnsPayload,
                    )) {
                        is DnsPacketGateway.QueryDecision.LocalReply -> {
                            val encoded = UdpPacketCodec.encodeReply(
                                lookup, dnsPayload, localReply, mtu)
                            if (encoded > 0 && runCatching {
                                    offerTunReply(localReply, encoded)
                                }.getOrDefault(false)) {
                                inboundCount.incrementAndGet()
                            } else droppedCount.incrementAndGet()
                            return@repeat
                        }
                        is DnsPacketGateway.QueryDecision.Forward ->
                            dnsQuestion = result.question
                        DnsPacketGateway.QueryDecision.Reject -> {
                            droppedCount.incrementAndGet()
                            return@repeat
                        }
                    }
                }
                val flow = flows[lookup] ?: createFlow(opened, flows, lookup)
                if (flow == null) {
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                if (view.payloadLength == 0) {
                    // Nonblocking read/write APIs cannot distinguish a
                    // zero-size datagram from a would-block 0 result here.
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                if (flow.pending != null) {
                    // Do not update DNS request ownership for a packet
                    // that will NOT be transmitted on the socket.
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                // Check association BEFORE quota reservation; install
                // the new DNS owner only if the datagram has sufficient
                // credits and is actually eligible for transmission.
                if (dnsQuestion != null && !flow.outstandingDns.canRegister(dnsQuestion)) {
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                val billedUid = (flow.qos as? FlowQosClass.Limited)?.uid
                if (billedUid != null &&
                    limiter?.reserveDatagram(
                        billedUid, UidBandwidthLimiter.Direction.UPLOAD,
                        view.payloadLength) != true) {
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                if (dnsQuestion != null && !flow.outstandingDns.register(dnsQuestion)) {
                    if (billedUid != null) limiter?.refundDatagram(
                        billedUid, UidBandwidthLimiter.Direction.UPLOAD,
                        view.payloadLength)
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                flow.lastUsedNanos = System.nanoTime()
                slot.bytes.position(view.payloadOffset)
                slot.bytes.limit(view.payloadOffset + view.payloadLength)
                val sent = try {
                    flow.channel.write(slot.bytes)
                } catch (error: IOException) {
                    if (dnsQuestion != null) flow.outstandingDns.complete(dnsQuestion)
                    if (billedUid != null) limiter?.refundDatagram(
                        billedUid, UidBandwidthLimiter.Direction.UPLOAD,
                        view.payloadLength)
                    throw error
                }
                when {
                    sent == view.payloadLength -> {
                        if (billedUid != null) limiter?.commitDatagram(
                            billedUid, UidBandwidthLimiter.Direction.UPLOAD,
                            sent)
                        outboundCount.incrementAndGet()
                    }
                    sent == 0 && view.payloadLength > 0 -> {
                        flow.pending = slot
                        flow.reservedPendingBytes = view.payloadLength
                        retained = true
                        flow.selectionKey.interestOps(
                            SelectionKey.OP_READ or SelectionKey.OP_WRITE)
                    }
                    else -> {
                        if (dnsQuestion != null) flow.outstandingDns.complete(dnsQuestion)
                        if (billedUid != null) limiter?.refundDatagram(
                            billedUid, UidBandwidthLimiter.Direction.UPLOAD,
                            view.payloadLength)
                        droppedCount.incrementAndGet()
                        removeFlow(flows, flow)
                    }
                }
            } catch (_: IOException) {
                droppedCount.incrementAndGet()
                flows[lookup]?.let { removeFlow(flows, it) }
            } catch (_: RuntimeException) {
                droppedCount.incrementAndGet()
                flows[lookup]?.let { removeFlow(flows, it) }
            } finally {
                if (!retained) recycle(slot)
            }
        }
    }

    private fun createFlow(
        opened: Selector,
        flows: MutableMap<UdpPacketCodec.FlowKey, Flow>,
        lookup: UdpPacketCodec.FlowKey,
    ): Flow? {
        if (flows.size >= MAX_FLOWS) return null
        val frozen = lookup.frozen()
        var channel: DatagramChannel? = null
        return try {
            val openedChannel = DatagramChannel.open(
                if (frozen.version == 4) StandardProtocolFamily.INET
                else StandardProtocolFamily.INET6,
            )
            channel = openedChannel
            openedChannel.configureBlocking(false)
            val classification = runCatching {
                classifyQos(frozen)
            }.getOrDefault(FlowQosClass.Denied)
            when (classification) {
                FlowQosClass.Denied, FlowQosClass.Blocked -> {
                    openedChannel.close()
                    return null
                }
                FlowQosClass.Unmetered -> Unit
                is FlowQosClass.Limited -> {
                    if (limiter?.hasLimit(classification.uid) != true) {
                        openedChannel.close()
                        return null
                    }
                }
            }
            val socket = openedChannel.socket()
            // Protection MUST happen before connect: otherwise the proxy's
            // own packets may loop back through this VPN.
            if (!protectSocket(socket)) {
                protectFailedCount.incrementAndGet()
                openedChannel.close()
                return null
            }
            runCatching { socket.sendBufferSize = SOCKET_BUFFER_BYTES }
            runCatching { socket.receiveBufferSize = SOCKET_BUFFER_BYTES }
            // CS1 is only an explicit opt-in hint for a verified limited
            // UID, never for unmetered or game flows.
            FlowDscpPolicy.socketHint(classification, allowDscpHints)?.let { hint ->
                runCatching { socket.trafficClass = hint }
            }
            openedChannel.connect(
                InetSocketAddress(frozen.remoteAddress(), frozen.destinationPort))
            val registration = openedChannel.register(opened, SelectionKey.OP_READ)
            val flow = Flow(frozen, openedChannel, registration,
                classification, System.nanoTime())
            registration.attach(flow)
            flows[frozen] = flow
            flowCount.incrementAndGet()
            flow
        } catch (_: IOException) {
            runCatching { channel?.close() }
            null
        } catch (_: RuntimeException) {
            runCatching { channel?.close() }
            null
        }
    }

    private fun flushPending(flow: Flow) {
        val slot = flow.pending ?: return
        val remaining = slot.bytes.remaining()
        val written = flow.channel.write(slot.bytes)
        if (written == remaining) {
            val uid = (flow.qos as? FlowQosClass.Limited)?.uid
            if (uid != null) limiter?.commitDatagram(
                uid, UidBandwidthLimiter.Direction.UPLOAD, written)
            flow.reservedPendingBytes = 0
            flow.pending = null
            recycle(slot)
            outboundCount.incrementAndGet()
            flow.lastUsedNanos = System.nanoTime()
            updateInterest(flow)
        } else if (written != 0) {
            throw IOException("Partial UDP datagram cannot be replayed.")
        }
    }

    private fun readReplies(
        flow: Flow,
        inbound: ByteBuffer,
        reply: ByteBuffer,
    ) {
        // Limit bursts so the Selector's other flows are not starved.
        repeat(MAX_READS_PER_TICK) {
            inbound.clear()
            if (!running.get() ||
                !runCatching { transportReady() && permitFlow(flow.key) }
                    .getOrDefault(false)) {
                throw IOException("UDP flow authorization revoked.")
            }
            // Reserve the maximum datagram before any read; no partial
            // UDP reads that could truncate a datagram to fit credit.
            val uid = (flow.qos as? FlowQosClass.Limited)?.uid
            val reserved = if (uid != null) mtu + 1 else 0
            if (uid != null &&
                limiter?.reserveDatagram(
                    uid, UidBandwidthLimiter.Direction.DOWNLOAD,
                    reserved) != true) return
            val received = try {
                flow.channel.read(inbound)
            } catch (error: IOException) {
                if (uid != null) limiter?.refundDatagram(
                    uid, UidBandwidthLimiter.Direction.DOWNLOAD, reserved)
                throw error
            }
            if (uid != null) {
                limiter?.refundDatagram(
                    uid, UidBandwidthLimiter.Direction.DOWNLOAD,
                    reserved - received.coerceAtLeast(0).coerceAtMost(reserved))
                if (received > 0) limiter?.commitDatagram(
                    uid, UidBandwidthLimiter.Direction.DOWNLOAD, received)
            }
            if (received < 0) throw IOException("UDP channel closed.")
            if (received == 0) return
            if (received >= mtu) {
                droppedCount.incrementAndGet()
                return@repeat
            }
            inbound.flip()
            if (flow.key.destinationPort == DNS_PORT) {
                val gateway = dnsGateway
                val candidate = flow.outstandingDns.candidate(inbound, received)
                if (gateway == null || !gateway.response(
                        flow.key, candidate, inbound, received)) {
                    droppedCount.incrementAndGet()
                    return@repeat
                }
                if (candidate != null) flow.outstandingDns.complete(candidate)
            }
            val length = UdpPacketCodec.encodeReply(
                flow.key, inbound, reply, mtu)
            if (length == 0) {
                droppedCount.incrementAndGet()
                return@repeat
            }
            // offerTunReply must synchronously COPY the bounded packet into
            // a nonblocking queue; it must never keep the shared ByteBuffer.
            val accepted = try {
                offerTunReply(reply, length)
            } catch (_: RuntimeException) {
                false
            }
            if (accepted) {
                inboundCount.incrementAndGet()
                flow.lastUsedNanos = System.nanoTime()
            } else {
                droppedCount.incrementAndGet()
            }
        }
    }

    private fun removeFlow(
        flows: MutableMap<UdpPacketCodec.FlowKey, Flow>,
        flow: Flow,
    ) {
        if (flows.remove(flow.key) != null) {
            flowCount.decrementAndGet()
        }
        closeFlow(flow)
    }

    private fun updateInterest(flow: Flow) {
        if (!flow.selectionKey.isValid) return
        var ops = if (flow.pending != null) SelectionKey.OP_WRITE else 0
        val uid = (flow.qos as? FlowQosClass.Limited)?.uid
        val canRead = uid == null ||
            (limiter?.available(uid, UidBandwidthLimiter.Direction.DOWNLOAD)
                ?: 0) >= mtu + 1
        if (canRead) ops = ops or SelectionKey.OP_READ
        flow.selectionKey.interestOps(ops)
    }

    private fun closeFlow(flow: Flow) {
        val pending = flow.pending
        flow.pending = null
        if (pending != null) {
            val uid = (flow.qos as? FlowQosClass.Limited)?.uid
            if (uid != null && flow.reservedPendingBytes > 0)
                limiter?.refundDatagram(uid, UidBandwidthLimiter.Direction.UPLOAD,
                    flow.reservedPendingBytes)
            flow.reservedPendingBytes = 0
            recycle(pending)
        }
        flow.outstandingDns.clear()
        runCatching { flow.selectionKey.cancel() }
        runCatching { flow.channel.close() }
    }

    private fun recycle(slot: Slot) {
        slot.length = 0
        slot.bytes.clear()
        check(freeSlots.offer(slot)) { "UDP buffer ownership corrupted." }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        runCatching { selector?.wakeup() }
        val currentWorker = worker
        if (currentWorker != null && currentWorker !== Thread.currentThread()) {
            try {
                currentWorker.join(SHUTDOWN_WAIT_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private companion object {
        const val DNS_PORT = 53
        const val QUEUE_CAPACITY = 64
        const val MAX_FLOWS = 64
        const val SOCKET_BUFFER_BYTES = 64 * 1024
        const val MAX_READS_PER_TICK = 8
        const val SELECT_INTERVAL_MILLIS = 250L
        const val SHUTDOWN_WAIT_MILLIS = 1_500L
        const val IDLE_NANOS = 30_000_000_000L
        const val EXPIRE_INTERVAL_NANOS = 1_000_000_000L
    }
}
