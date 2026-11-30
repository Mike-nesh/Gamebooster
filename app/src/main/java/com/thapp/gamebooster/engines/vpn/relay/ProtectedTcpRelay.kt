package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.core.net.TcpFlowMachine
import com.thapp.gamebooster.core.net.TcpPacketCodec
import com.thapp.gamebooster.core.net.FlowQosClass
import com.thapp.gamebooster.core.net.FlowDscpPolicy
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Bounded TCP bridge for a FUTURE full per-app VPN transport.
 *
 * Every external SocketChannel.socket() must be protected by VpnService
 * BEFORE connect. TUN TCP reliability is implemented as a conservative,
 * stop-and-wait single-segment protocol. This is not optimized for bulk
 * transfers or declared production ready until on-device tests pass.
 *
 * The production BLOCK-only tunnel does not instantiate this class.
 * transportReady and permitFlow default to DENY; no bypass on failure.
 */
class ProtectedTcpRelay(
    private val protectSocket: (Socket) -> Boolean,
    private val transportReady: () -> Boolean = { false },
    private val permitFlow: (TcpPacketCodec.FlowKey) -> Boolean = { false },
    private val classifyQos: (TcpPacketCodec.FlowKey) -> FlowQosClass = {
        FlowQosClass.Denied
    },
    private val limiter: UidBandwidthLimiter? = null,
    private val offerTunReply: (ByteBuffer, Int) -> Boolean = { _, _ -> false },
    private val mtu: Int = TcpPacketCodec.MAX_PACKET_BYTES,
    private val allowDscpHints: Boolean = false,
) : Closeable {
    init { require(mtu in MIN_IPV6_MTU..TcpPacketCodec.MAX_PACKET_BYTES) }

    data class Snapshot(
        val active: Boolean,
        val connections: Int,
        val opened: Long,
        val blocked: Long,
        val dropped: Long,
        val upstreamBytes: Long,
        val downstreamBytes: Long,
        val retransmissions: Long,
        val failedProtection: Long,
    )

    private class Slot(size: Int) {
        val data = ByteBuffer.allocateDirect(size)
        var length = 0
    }

    private class Flow(
        val id: TcpPacketCodec.FlowKey,
        val channel: SocketChannel,
        val selection: SelectionKey,
        val machine: TcpFlowMachine,
        val qos: FlowQosClass,
        val toRemote: ByteBuffer,
        val fromRemote: ByteBuffer,
        var lastActivityNanos: Long,
    ) {
        var acceptedClientBytes = 0
        var serverDataHeld = false
        var sawRemoteEof = false
        var advertisedWindow = MAX_TCP_RECEIVE_WINDOW
        var lastWindowUpdateNanos = 0L
    }

    private val active = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val waiting = ArrayBlockingQueue<Slot>(QUEUE_DEPTH)
    private val free = ArrayBlockingQueue<Slot>(QUEUE_DEPTH)
    private val connections = AtomicInteger(0)
    private val opened = AtomicLong()
    private val blocked = AtomicLong()
    private val dropped = AtomicLong()
    private val upstreamBytes = AtomicLong()
    private val downstreamBytes = AtomicLong()
    private val retransmissions = AtomicLong()
    private val failedProtection = AtomicLong()
    @Volatile private var selector: Selector? = null
    @Volatile private var thread: Thread? = null

    init {
        repeat(QUEUE_DEPTH) { check(free.offer(Slot(mtu))) }
    }

    /** Caller must ensure full UDP, TCP, consent, VIP, and policy readiness. */
    @Synchronized
    fun start(): Boolean {
        if (closed.get()) return false
        if (active.get()) return true
        // Preconditions precede active=true; the old ready() tested
        // active.get() and made every legitimate cold start impossible.
        if (!runCatching { transportReady() }.getOrDefault(false)) return false
        val openedSelector = try {
            Selector.open()
        } catch (_: IOException) {
            return false
        }
        selector = openedSelector
        active.set(true)
        thread = Thread({ runSelector(openedSelector) }, "gb-vpn-tcp-selector")
            .apply { isDaemon = true; start() }
        return true
    }

    /**
     * Nonblocking producer. Never send TUN bytes to the network here.
     * The selector thread owns every SocketChannel.
     */
    fun offerTunPacket(buffer: ByteBuffer, length: Int): Boolean {
        if (!active.get() || closed.get() ||
            length !in MIN_IPV4_TCP_PACKET_BYTES..mtu || length > buffer.limit()) return false
        val slot = free.poll() ?: run {
            dropped.incrementAndGet()
            return false
        }
        slot.length = length
        slot.data.clear()
        for (i in 0 until length) slot.data.put(i, buffer.get(i))
        if (closed.get() || !active.get() || !waiting.offer(slot)) {
            recycleSlot(slot)
            dropped.incrementAndGet()
            return false
        }
        runCatching { selector?.wakeup() }
        return true
    }

    private fun recycleSlot(slot: Slot) {
        slot.length = 0
        slot.data.clear()
        free.offer(slot)
    }

    fun snapshot(): Snapshot = Snapshot(
        active.get(), connections.get(), opened.get(), blocked.get(),
        dropped.get(), upstreamBytes.get(), downstreamBytes.get(),
        retransmissions.get(), failedProtection.get())

    private fun ready(): Boolean =
        active.get() && !closed.get() &&
            runCatching { transportReady() }.getOrDefault(false)

    private fun runSelector(openedSelector: Selector) {
        val flows = LinkedHashMap<TcpPacketCodec.FlowKey, Flow>(MAX_FLOWS)
        val view = TcpPacketCodec.View()
        val reply = ByteBuffer.allocateDirect(mtu)
        val noPayload = ByteBuffer.allocateDirect(0)
        val random = SecureRandom()
        try {
            while (active.get()) {
                if (!ready()) break
                openedSelector.select(SELECT_MILLIS)
                if (!ready()) break
                drainIncoming(openedSelector, flows, view, reply, noPayload, random)
                val iterator = openedSelector.selectedKeys().iterator()
                while (iterator.hasNext()) {
                    val selected = iterator.next()
                    iterator.remove()
                    if (!selected.isValid) continue
                    val flow = selected.attachment() as? Flow ?: continue
                    try {
                        if (!runCatching { permitFlow(flow.id) }
                                .getOrDefault(false)) {
                            removeFlow(flows, flow)
                            blocked.incrementAndGet()
                            continue
                        }
                        when {
                            selected.isConnectable -> finishConnect(flow, reply, noPayload)
                            else -> {
                                if (selected.isWritable) writeToRemote(flow, reply, noPayload)
                                if (selected.isValid && selected.isReadable)
                                    readFromRemote(flow, reply, noPayload)
                            }
                        }
                        if (flow.machine.canRetire()) removeFlow(flows, flow)
                        else if (selected.isValid) updateInterest(flow)
                    } catch (_: IOException) {
                        // A remote refused/failed connection must not leave
                        // the app retrying SYN indefinitely. A RST-ACK is
                        // safe only after this exact flow passed OS UID
                        // ownership and a still-current allow policy.
                        refuseFailedConnect(flow, reply, noPayload)
                        removeFlow(flows, flow)
                        dropped.incrementAndGet()
                    } catch (_: RuntimeException) {
                        removeFlow(flows, flow)
                        dropped.incrementAndGet()
                    }
                }
                val nowMillis = System.nanoTime() / NANOS_PER_MILLISECOND
                val nowNano = System.nanoTime()
                val expire = flows.values.iterator()
                while (expire.hasNext()) {
                    val flow = expire.next()
                    if (!ready() ||
                        nowNano - flow.lastActivityNanos > IDLE_NANOS ||
                        !checkRetransmission(flow, nowMillis, reply, noPayload)) {
                        closeFlow(flow)
                        expire.remove()
                        connections.decrementAndGet()
                    } else if (flow.selection.isValid) {
                        // A TUN queue that was temporarily full may have
                        // prevented our first send of a pending segment.
                        if (flow.serverDataHeld && flow.machine.pending == null)
                            transmitHeldData(flow, reply)
                        if (flow.sawRemoteEof && !flow.serverDataHeld)
                            transmitRemoteFin(flow, reply, noPayload, nowMillis)
                        if (flow.qos is FlowQosClass.Limited &&
                            flow.advertisedWindow == 0 &&
                            flow.acceptedClientBytes == 0 &&
                            (flow.machine.phase == TcpFlowMachine.Phase.ESTABLISHED ||
                                flow.machine.phase == TcpFlowMachine.Phase.CLIENT_HALF_CLOSED) &&
                            clientWindow(flow) > 0 &&
                            nowNano - flow.lastWindowUpdateNanos >=
                                WINDOW_UPDATE_INTERVAL_NANOS) {
                            // Zero-window probes are not enough for timely
                            // resume: proactively advertise the refill.
                            sendAck(flow, reply, noPayload)
                        }
                        updateInterest(flow)
                    }
                }
            }
        } catch (_: IOException) {
            // Fatal selector failure must close all protected sockets.
        } catch (_: RuntimeException) {
            // Unsafe state never triggers unprotected retry.
        } finally {
            active.set(false)
            flows.values.forEach(::closeFlow)
            flows.clear()
            connections.set(0)
            while (true) recycleSlot(waiting.poll() ?: break)
            runCatching { openedSelector.close() }
            selector = null
        }
    }

    private fun refuseFailedConnect(
        flow: Flow,
        reply: ByteBuffer,
        empty: ByteBuffer,
    ) {
        if (flow.machine.phase != TcpFlowMachine.Phase.CONNECTING ||
            !ready() ||
            !runCatching { permitFlow(flow.id) }.getOrDefault(false)) return
        val written = TcpPacketCodec.reply(
            flow.id,
            seq = 0L,
            ack = flow.machine.clientNext,
            flags = TcpPacketCodec.RST or TcpPacketCodec.ACK,
            advertisedWindow = 0,
            payload = empty,
            destination = reply,
            mtu = mtu,
        )
        if (written > 0) enqueueReply(reply, written)
    }

    private fun drainIncoming(
        selector: Selector,
        flows: MutableMap<TcpPacketCodec.FlowKey, Flow>,
        view: TcpPacketCodec.View,
        reply: ByteBuffer,
        empty: ByteBuffer,
        random: SecureRandom,
    ) {
        repeat(QUEUE_DEPTH) {
            val slot = waiting.poll() ?: return
            var currentFlow: Flow? = null
            try {
                if (!ready()) return@repeat
                slot.data.position(0)
                slot.data.limit(slot.length)
                if (!view.parse(slot.data, slot.length)) {
                    dropped.incrementAndGet()
                    return@repeat
                }
                val existing = findFlow(flows, view)
                currentFlow = existing
                if (existing == null) {
                    if ((view.flags and TcpPacketCodec.SYN) == 0 ||
                        (view.flags and (TcpPacketCodec.ACK or TcpPacketCodec.FIN or TcpPacketCodec.RST)) != 0 ||
                        view.payloadLength != 0 ||
                        flows.size >= MAX_FLOWS) {
                        blocked.incrementAndGet()
                        return@repeat
                    }
                    val flowId = TcpPacketCodec.keyOf(view)
                    if (!runCatching { permitFlow(flowId) }.getOrDefault(false)) {
                        blocked.incrementAndGet()
                        return@repeat
                    }
                    createFlow(selector, flows, view, flowId, random)
                    return@repeat
                }
                if (!runCatching { permitFlow(existing.id) }.getOrDefault(false)) {
                    removeFlow(flows, existing)
                    blocked.incrementAndGet()
                    return@repeat
                }
                existing.lastActivityNanos = System.nanoTime()
                val oldPending = existing.machine.pending
                val action = existing.machine.onAppPacket(view)
                // A valid peer ACK of the one outstanding data segment frees
                // the read buffer and allows reading the next remote segment.
                if (oldPending?.kind == TcpFlowMachine.PendingKind.PAYLOAD &&
                    existing.machine.pending == null &&
                    existing.serverDataHeld) {
                    existing.serverDataHeld = false
                    existing.fromRemote.clear()
                }
                when (action) {
                    TcpFlowMachine.AppAction.IGNORE -> Unit
                    TcpFlowMachine.AppAction.CLOSE -> {
                        removeFlow(flows, existing)
                        return@repeat
                    }
                    TcpFlowMachine.AppAction.REPLAY_HANDSHAKE -> {
                        sendPending(existing, reply, empty)
                    }
                    TcpFlowMachine.AppAction.SEND_ACK ->
                        sendAck(existing, reply, empty)
                    TcpFlowMachine.AppAction.SHUTDOWN_REMOTE_OUTPUT -> {
                        runCatching { existing.channel.socket().shutdownOutput() }
                        sendAck(existing, reply, empty)
                    }
                    TcpFlowMachine.AppAction.FORWARD_DATA -> {
                        if (view.payloadLength > existing.toRemote.capacity()) {
                            removeFlow(flows, existing)
                            dropped.incrementAndGet()
                            return@repeat
                        }
                        existing.toRemote.clear()
                        for (i in 0 until view.payloadLength) {
                            existing.toRemote.put(
                                i, slot.data.get(view.payloadOffset + i))
                        }
                        existing.toRemote.position(0)
                        existing.toRemote.limit(view.payloadLength)
                        existing.acceptedClientBytes = view.payloadLength
                        writeToRemote(existing, reply, empty)
                    }
                }
                if (existing.machine.canRetire()) {
                    removeFlow(flows, existing)
                } else if (existing.selection.isValid) updateInterest(existing)
            } catch (_: IOException) {
                currentFlow?.let { removeFlow(flows, it) }
                dropped.incrementAndGet()
            } catch (_: RuntimeException) {
                currentFlow?.let { removeFlow(flows, it) }
                dropped.incrementAndGet()
            } finally {
                recycleSlot(slot)
            }
        }
    }

    private fun findFlow(
        flows: Map<TcpPacketCodec.FlowKey, Flow>,
        packet: TcpPacketCodec.View,
    ): Flow? {
        // The table is capped at 48 entries. Scan without allocating a
        // FlowKey for every packet on the TUN hot path.
        for (flow in flows.values) {
            val k = flow.id
            if (k.version == packet.version &&
                k.sourceHigh == packet.sourceHigh &&
                k.sourceLow == packet.sourceLow &&
                k.destinationHigh == packet.destinationHigh &&
                k.destinationLow == packet.destinationLow &&
                k.sourcePort == packet.sourcePort &&
                k.destinationPort == packet.destinationPort) return flow
        }
        return null
    }

    private fun createFlow(
        selector: Selector,
        flows: MutableMap<TcpPacketCodec.FlowKey, Flow>,
        packet: TcpPacketCodec.View,
        id: TcpPacketCodec.FlowKey,
        random: SecureRandom,
    ) {
        var channel: SocketChannel? = null
        var inserted = false
        try {
            val openChannel = SocketChannel.open()
            channel = openChannel
            openChannel.configureBlocking(false)
            val socket = openChannel.socket()
            if (!protectSocket(socket)) {
                failedProtection.incrementAndGet()
                openChannel.close()
                return
            }
            runCatching { socket.tcpNoDelay = true }
            runCatching { socket.sendBufferSize = TCP_SOCKET_BUFFER_BYTES }
            runCatching { socket.receiveBufferSize = TCP_SOCKET_BUFFER_BYTES }
            val ipSize = if (id.version == IPV4_VERSION) IPV4_HEADER_BYTES else IPV6_HEADER_BYTES
            val mss = minOf(
                packet.mss.takeIf { it >= MIN_TCP_MSS_BYTES } ?: DEFAULT_TCP_MSS_BYTES,
                mtu - ipSize - TCP_HEADER_BYTES)
            val classification = runCatching {
                classifyQos(id)
            }.getOrDefault(FlowQosClass.Denied)
            when (classification) {
                FlowQosClass.Denied, FlowQosClass.Blocked -> {
                    openChannel.close()
                    blocked.incrementAndGet()
                    return
                }
                FlowQosClass.Unmetered -> Unit
                is FlowQosClass.Limited -> {
                    if (limiter?.hasLimit(classification.uid) != true) {
                        openChannel.close()
                        blocked.incrementAndGet()
                        return
                    }
                }
            }
            FlowDscpPolicy.socketHint(classification, allowDscpHints)?.let { hint ->
                runCatching { socket.trafficClass = hint }
            }
            val machine = TcpFlowMachine(
                clientInitialSeq = packet.seq,
                serverInitialSeq = random.nextInt().toLong() and 0xffff_ffffL,
                clientMss = mss,
            )
            val connected = openChannel.connect(
                InetSocketAddress(id.remoteAddress(), id.destinationPort))
            val registration = openChannel.register(
                selector, if (connected) SelectionKey.OP_READ else SelectionKey.OP_CONNECT)
            val flow = Flow(
                id, openChannel, registration, machine, classification,
                ByteBuffer.allocateDirect(mtu),
                ByteBuffer.allocateDirect(mtu),
                System.nanoTime(),
            )
            registration.attach(flow)
            flows[id] = flow
            inserted = true
            connections.incrementAndGet()
            opened.incrementAndGet()
            if (connected) finishConnect(flow, ByteBuffer.allocateDirect(mtu),
                ByteBuffer.allocateDirect(0))
        } catch (_: IOException) {
            if (inserted && flows.remove(id) != null)
                connections.decrementAndGet()
            runCatching { channel?.close() }
            dropped.incrementAndGet()
        } catch (_: RuntimeException) {
            if (inserted && flows.remove(id) != null)
                connections.decrementAndGet()
            runCatching { channel?.close() }
            dropped.incrementAndGet()
        }
    }

    private fun finishConnect(
        flow: Flow,
        reply: ByteBuffer,
        empty: ByteBuffer,
    ) {
        if (!flow.channel.finishConnect()) return
        if (flow.machine.connected(System.nanoTime() / NANOS_PER_MILLISECOND)) {
            sendPending(flow, reply, empty)
        }
        updateInterest(flow)
    }

    private fun writeToRemote(
        flow: Flow,
        reply: ByteBuffer,
        empty: ByteBuffer,
    ) {
        if (flow.acceptedClientBytes == 0) return
        if (!flow.channel.isConnected) return
        val wanted = flow.toRemote.remaining()
        val allowed = reserve(flow, UidBandwidthLimiter.Direction.UPLOAD, wanted)
        if (allowed <= 0) return
        val previousLimit = flow.toRemote.limit()
        flow.toRemote.limit(flow.toRemote.position() + allowed)
        val accepted = try {
            flow.channel.write(flow.toRemote)
        } catch (error: IOException) {
            refund(flow, UidBandwidthLimiter.Direction.UPLOAD, allowed, 0)
            throw error
        } finally {
            flow.toRemote.limit(previousLimit)
        }
        refund(flow, UidBandwidthLimiter.Direction.UPLOAD, allowed, accepted.coerceAtLeast(0))
        if (accepted < 0) throw IOException("TCP upstream closed.")
        if (flow.toRemote.hasRemaining()) return
        val bytes = flow.acceptedClientBytes
        flow.acceptedClientBytes = 0
        flow.toRemote.clear()
        if (flow.machine.forwardedClientData(bytes)) {
            upstreamBytes.addAndGet(bytes.toLong())
            if (flow.machine.consumeRemoteShutdownRequest()) {
                flow.channel.socket().shutdownOutput()
            }
            sendAck(flow, reply, empty)
        }
    }

    private fun readFromRemote(
        flow: Flow,
        reply: ByteBuffer,
        empty: ByteBuffer,
    ) {
        if (!flow.channel.isConnected ||
            flow.machine.pending != null || flow.serverDataHeld ||
            flow.sawRemoteEof) return
        if (flow.machine.phase != TcpFlowMachine.Phase.ESTABLISHED &&
            flow.machine.phase != TcpFlowMachine.Phase.CLIENT_HALF_CLOSED) return
        val bytes = minOf(
            flow.machine.clientMss, flow.machine.advertisedClientWindow,
            mtu - (if (flow.id.version == IPV4_VERSION) MIN_IPV4_TCP_PACKET_BYTES else MIN_IPV6_TCP_PACKET_BYTES))
        if (bytes < 1) return
        val allowed = reserve(flow, UidBandwidthLimiter.Direction.DOWNLOAD, bytes)
        if (allowed <= 0) return
        flow.fromRemote.clear()
        flow.fromRemote.limit(allowed)
        val received = try {
            flow.channel.read(flow.fromRemote)
        } catch (error: IOException) {
            refund(flow, UidBandwidthLimiter.Direction.DOWNLOAD, allowed, 0)
            throw error
        }
        refund(flow, UidBandwidthLimiter.Direction.DOWNLOAD, allowed,
            received.coerceAtLeast(0))
        if (received < 0) {
            flow.sawRemoteEof = true
            transmitRemoteFin(flow, reply, empty,
                System.nanoTime() / NANOS_PER_MILLISECOND)
            return
        }
        if (received == 0) return
        flow.fromRemote.flip()
        flow.serverDataHeld = true
        transmitHeldData(flow, reply)
    }

    private fun transmitHeldData(flow: Flow, reply: ByteBuffer) {
        if (!flow.serverDataHeld || flow.machine.pending != null) return
        val size = flow.fromRemote.remaining()
        if (!flow.machine.canSendRemoteData(size)) return
        val written = TcpPacketCodec.reply(
            flow.id, flow.machine.serverNext, flow.machine.clientNext,
            TcpPacketCodec.ACK or TcpPacketCodec.PSH,
            clientWindow(flow),
            flow.fromRemote, reply, mtu)
        if (written > 0 && enqueueReply(reply, written)) {
            flow.machine.sentRemoteData(size, System.nanoTime() / NANOS_PER_MILLISECOND)
            downstreamBytes.addAndGet(size.toLong())
        }
    }

    private fun transmitRemoteFin(
        flow: Flow, reply: ByteBuffer, empty: ByteBuffer, nowMillis: Long,
    ) {
        if (!flow.sawRemoteEof || !flow.machine.canSendRemoteFin()) return
        val length = TcpPacketCodec.reply(
            flow.id, flow.machine.serverNext, flow.machine.clientNext,
            TcpPacketCodec.FIN or TcpPacketCodec.ACK, 0,
            empty, reply, mtu)
        if (length > 0 && enqueueReply(reply, length)) {
            flow.machine.sentRemoteFin(nowMillis)
        }
    }

    private fun sendAck(flow: Flow, reply: ByteBuffer, empty: ByteBuffer) {
        val window = clientWindow(flow)
        val length = TcpPacketCodec.reply(
            flow.id, flow.machine.serverNext, flow.machine.clientNext,
            TcpPacketCodec.ACK, window, empty, reply, mtu)
        if (length > 0 && enqueueReply(reply, length)) {
            flow.advertisedWindow = window
            flow.lastWindowUpdateNanos = System.nanoTime()
        } else dropped.incrementAndGet()
    }

    private fun sendPending(
        flow: Flow, reply: ByteBuffer, empty: ByteBuffer,
    ): Boolean {
        val flight = flow.machine.pending ?: return false
        val payload = if (flight.kind == TcpFlowMachine.PendingKind.PAYLOAD)
            flow.fromRemote else empty
        val flags = when (flight.kind) {
            TcpFlowMachine.PendingKind.SYN ->
                TcpPacketCodec.SYN or TcpPacketCodec.ACK
            TcpFlowMachine.PendingKind.PAYLOAD ->
                TcpPacketCodec.PSH or TcpPacketCodec.ACK
            TcpFlowMachine.PendingKind.FIN ->
                TcpPacketCodec.FIN or TcpPacketCodec.ACK
        }
        val mss = if (flight.kind == TcpFlowMachine.PendingKind.SYN) {
            mtu - (if (flow.id.version == IPV4_VERSION) IPV4_HEADER_BYTES else IPV6_HEADER_BYTES) - TCP_HEADER_BYTES
        } else 0
        val length = TcpPacketCodec.reply(
            flow.id, flight.seq, flow.machine.clientNext, flags,
            clientWindow(flow),
            payload, reply, mtu, synMss = mss)
        if (length > 0 && enqueueReply(reply, length)) {
            flow.advertisedWindow = clientWindow(flow)
            flow.lastWindowUpdateNanos = System.nanoTime()
            return true
        }
        return false
    }

    private fun checkRetransmission(
        flow: Flow, nowMillis: Long, reply: ByteBuffer, empty: ByteBuffer,
    ): Boolean {
        if (!flow.machine.retransmissionDue(nowMillis)) return true
        // Never burn a retry while the bounded TUN reply queue is full.
        // Otherwise a congested local queue consumes all retry attempts
        // without a single retransmission reaching the Android TCP client.
        val outstanding = flow.machine.pending ?: return true
        if (outstanding.attempts >= TcpFlowMachine.MAX_RETRIES) return false
        if (sendPending(flow, reply, empty)) {
            if (!flow.machine.markRetry(nowMillis)) return false
            retransmissions.incrementAndGet()
        }
        return true
    }

    private fun enqueueReply(reply: ByteBuffer, length: Int): Boolean =
        runCatching { offerTunReply(reply, length) }.getOrDefault(false)

    private fun clientWindow(flow: Flow): Int {
        if (flow.acceptedClientBytes > 0) return 0
        val binding = flow.qos
        return if (binding is FlowQosClass.Limited)
            limiter?.suggestedReceiveWindow(binding.uid) ?: 0
        else MAX_TCP_RECEIVE_WINDOW
    }

    private fun quotaAvailable(
        flow: Flow, direction: UidBandwidthLimiter.Direction,
    ): Boolean {
        val binding = flow.qos
        return if (binding is FlowQosClass.Limited)
            (limiter?.available(binding.uid, direction) ?: 0) > 0
        else true
    }

    private fun reserve(
        flow: Flow,
        direction: UidBandwidthLimiter.Direction,
        wanted: Int,
    ): Int {
        val binding = flow.qos
        return when (binding) {
            FlowQosClass.Denied, FlowQosClass.Blocked -> 0
            FlowQosClass.Unmetered -> wanted
            is FlowQosClass.Limited ->
                limiter?.reserve(binding.uid, direction, wanted) ?: 0
        }
    }

    private fun refund(
        flow: Flow,
        direction: UidBandwidthLimiter.Direction,
        reserved: Int,
        actual: Int,
    ) {
        val binding = flow.qos
        if (binding is FlowQosClass.Limited &&
            limiter?.settle(binding.uid, direction, reserved, actual) != true)
            throw IOException("TCP bandwidth policy was revoked.")
    }

    private fun updateInterest(flow: Flow) {
        if (!flow.selection.isValid) return
        if (!flow.channel.isConnected) {
            flow.selection.interestOps(SelectionKey.OP_CONNECT)
            return
        }
        var ops = 0
        if (flow.acceptedClientBytes > 0 &&
            quotaAvailable(flow, UidBandwidthLimiter.Direction.UPLOAD))
            ops = ops or SelectionKey.OP_WRITE
        if (!flow.serverDataHeld && !flow.sawRemoteEof &&
            flow.machine.pending == null &&
            flow.machine.advertisedClientWindow > 0 &&
            quotaAvailable(flow, UidBandwidthLimiter.Direction.DOWNLOAD) &&
            (flow.machine.phase == TcpFlowMachine.Phase.ESTABLISHED ||
             flow.machine.phase == TcpFlowMachine.Phase.CLIENT_HALF_CLOSED)) {
            ops = ops or SelectionKey.OP_READ
        }
        flow.selection.interestOps(ops)
    }

    private fun removeFlow(
        flows: MutableMap<TcpPacketCodec.FlowKey, Flow>, flow: Flow,
    ) {
        if (flows.remove(flow.id) != null) connections.decrementAndGet()
        closeFlow(flow)
    }

    private fun closeFlow(flow: Flow) {
        flow.machine.close()
        runCatching { flow.selection.cancel() }
        runCatching { flow.channel.close() }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        active.set(false)
        runCatching { selector?.wakeup() }
        val runner = thread
        if (runner != null && runner !== Thread.currentThread()) {
            try {
                runner.join(SHUTDOWN_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private companion object {
        // Packet framing and bounded TCP socket sizes.
        const val MIN_IPV6_MTU = 1_280
        const val MAX_TCP_RECEIVE_WINDOW = 65_535
        const val MIN_IPV4_TCP_PACKET_BYTES = 40
        const val MIN_IPV6_TCP_PACKET_BYTES = 60
        const val IPV4_VERSION = 4
        const val IPV4_HEADER_BYTES = 20
        const val IPV6_HEADER_BYTES = 40
        const val TCP_HEADER_BYTES = 20
        const val MIN_TCP_MSS_BYTES = 536
        const val DEFAULT_TCP_MSS_BYTES = 1_460
        const val TCP_SOCKET_BUFFER_BYTES = 64 * 1_024
        const val NANOS_PER_MILLISECOND = 1_000_000L

        const val MAX_FLOWS = 48
        const val QUEUE_DEPTH = 64
        const val IDLE_NANOS = 60_000_000_000L
        const val SELECT_MILLIS = 200L
        const val WINDOW_UPDATE_INTERVAL_NANOS = 200_000_000L
        const val SHUTDOWN_MILLIS = 1_500L
    }
}
