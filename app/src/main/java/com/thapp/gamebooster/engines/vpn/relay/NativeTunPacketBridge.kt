package com.thapp.gamebooster.engines.vpn.relay

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import com.thapp.gamebooster.core.net.FlowQosClass
import com.thapp.gamebooster.core.net.NativePerUidPacketScheduler
import com.thapp.gamebooster.core.net.NativeTunPolicyGate
import com.thapp.gamebooster.engines.vpn.PacketRefuser
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Fail-closed bridge between Android TUN and the Debug native lwIP engine.
 *
 * ALLOW and BLOCK are handled without waiting for any THROTTLE UID's tokens.
 * Each direction owns a bounded, FIFO-per-UID round-robin scheduler for only
 * verified THROTTLE traffic. Reader threads never wait for quota replenishment.
 * Limited flows are authenticated again immediately before their actual I/O.
 *
 * Overload drops only the new limited packet (counted; TCP may retransmit),
 * never another UID's queued bytes. Expired limited packets are dropped rather
 * than stopping every captured application. The source-set Release backend
 * remains disabled until physical-device certification.
 */
internal class NativeTunPacketBridge(
    tunnel: ParcelFileDescriptor,
    private val mtu: Int,
    private val gate: NativeTunPolicyGate,
    private val ready: () -> Boolean,
    private val startNative: (Int) -> Boolean,
    private val stopNative: () -> Unit,
    private val fatal: (IOException) -> Unit,
    private val onCloseStep: (String) -> Unit = {},
) : Closeable {
    init { require(mtu in 1280..1500) }

    data class Stats(
        val active: Boolean,
        val forwardedToNative: Long,
        val deliveredToAndroid: Long,
        val refusedLocally: Long,
        val dropped: Long,
        val shapedUploadBytes: Long = 0L,
        val shapedDownloadBytes: Long = 0L,
        val limitedUidCount: Int = 0,
        val delayedIngress: Long = 0L,
        val delayedReplies: Long = 0L,
        val pendingUploadPackets: Int = 0,
        val pendingDownloadPackets: Int = 0,
        val pendingUploadUids: Int = 0,
        val pendingDownloadUids: Int = 0,
        val queueOverflows: Long = 0L,
        val inspectedBytes: Long = 0L,
        val forwardedBytes: Long = 0L,
        val deliveredBytes: Long = 0L,
        val ingressDenied: Long = 0L,
        val nativeRepliesDenied: Long = 0L,
        val allowedReplyQueueDrops: Long = 0L,
        val nativeWriteBackpressureRetries: Long = 0L,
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

    private val closed = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val failureSent = AtomicBoolean(false)
    private val nativeWriteLock = Any()
    private val tunnelReader = ParcelFileDescriptor.dup(tunnel.fileDescriptor)
    private val tunWriter = TunReplyQueue(tunnel, mtu, ::fail)
    private val pair = try {
        // Must use SOCK_SEQPACKET: Android's reliable socket pair is a
        // SOCK_STREAM and splits large IP datagrams at arbitrary offsets.
        NativeTunPacketPair.open()
    } catch (error: Throwable) {
        runCatching { tunWriter.close() }
        runCatching { tunnelReader.close() }
        throw error
    }
    private val upload = NativePerUidPacketScheduler(mtu)
    private val download = NativePerUidPacketScheduler(mtu)
    private val toNative = AtomicLong()
    private val toAndroid = AtomicLong()
    private val inspected = AtomicLong()
    private val forwarded = AtomicLong()
    private val delivered = AtomicLong()
    private val localRefusals = AtomicLong()
    private val dropped = AtomicLong()
    private val ingressDenied = AtomicLong()
    private val nativeRepliesDenied = AtomicLong()
    private val allowedReplyQueueDrops = AtomicLong()
    private val overflow = AtomicLong()
    private val nativeWriteBackpressureRetries = AtomicLong()
    @Volatile private var reader: Thread? = null
    @Volatile private var nativeReplies: Thread? = null
    @Volatile private var uploadWorker: Thread? = null
    @Volatile private var downloadWorker: Thread? = null

    @Synchronized
    fun start(): Boolean {
        // The packet-preserving socket pair is created O_NONBLOCK on API 24+.
        // On API 30+ we can additionally reassert it via public fcntlInt().
        if (closed.get() || running.get() || !safeReady()) return false
        val nativeFd = try {
            // The native engine owns a duplicate, never Android's TUN FD.
            ParcelFileDescriptor.dup(pair[0].fileDescriptor).detachFd()
        } catch (_: Exception) {
            close()
            return false
        }
        val ok = try { startNative(nativeFd) } catch (_: Exception) { false }
        if (!ok) {
            runCatching { ParcelFileDescriptor.adoptFd(nativeFd).close() }
            close()
            return false
        }
        running.set(true)
        return try {
            if (android.os.Build.VERSION.SDK_INT >=
                android.os.Build.VERSION_CODES.R) {
                val flags = Os.fcntlInt(pair[1].fileDescriptor, OsConstants.F_GETFL, 0)
                Os.fcntlInt(pair[1].fileDescriptor, OsConstants.F_SETFL,
                    flags or OsConstants.O_NONBLOCK)
            }

            uploadWorker = Thread(::drainUploads, "gb-native-uid-upload").apply {
                isDaemon = true
                start()
            }
            downloadWorker = Thread(::drainDownloads, "gb-native-uid-download").apply {
                isDaemon = true
                start()
            }
            reader = Thread(::readFromTun, "gb-native-policy-ingress").apply {
                isDaemon = true
                start()
            }
            nativeReplies = Thread(::readNativeReplies, "gb-native-policy-egress").apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: Exception) {
            close()
            false
        }
    }

    fun stats(): Stats {
        val admission = gate.snapshot()
        val up = upload.snapshot()
        val down = download.snapshot()
        return Stats(
            active = running.get() && !closed.get() &&
                tunWriter.isOperational() && workersRunning(),
            forwardedToNative = toNative.get(),
            deliveredToAndroid = toAndroid.get(),
            refusedLocally = localRefusals.get(),
            dropped = dropped.get(),
            delayedIngress = admission.delayedIngress,
            delayedReplies = admission.delayedReplies,
            pendingUploadPackets = up.queuedPackets,
            pendingDownloadPackets = down.queuedPackets,
            pendingUploadUids = up.activeUids,
            pendingDownloadUids = down.activeUids,
            queueOverflows = overflow.get(),
            inspectedBytes = inspected.get(),
            forwardedBytes = forwarded.get(),
            deliveredBytes = delivered.get(),
            nativeWriteBackpressureRetries = nativeWriteBackpressureRetries.get(),
            nativeReplyMalformed = admission.nativeReplyMalformed,
            nativeReplyMissingIpv4Flow = admission.nativeReplyMissingIpv4Flow,
            nativeReplyMissingIpv6Flow = admission.nativeReplyMissingIpv6Flow,
            nativeReplyExpired = admission.nativeReplyExpired,
            nativeReplyNotReady = admission.nativeReplyNotReady,
            nativeReplyUnsupportedProtocol = admission.nativeReplyUnsupportedProtocol,
            nativeReplyTooBig = admission.nativeReplyTooBig,
            nativeReplyBadPreflight = admission.nativeReplyBadPreflight,
            nativeReplyBadTcp = admission.nativeReplyBadTcp,
            nativeReplyBadUdp = admission.nativeReplyBadUdp,
            nativeReplyFragment = admission.nativeReplyFragment,
            nativeReplyIpv6Extension = admission.nativeReplyIpv6Extension,
            nativeReplyMalformedIp = admission.nativeReplyMalformedIp,
            nativeReplyMalformedSample = admission.nativeReplyMalformedSample,
            rejectedIngressSource = admission.rejectedIngressSource,
            rejectedIngressProtocol = admission.rejectedIngressProtocol,
            rejectedIngressPolicy = admission.rejectedIngressPolicy,
            ingressDenied = ingressDenied.get(),
            nativeRepliesDenied = nativeRepliesDenied.get(),
            allowedReplyQueueDrops = allowedReplyQueueDrops.get(),
        )
    }

    private fun workersRunning(): Boolean =
        reader?.isAlive == true && nativeReplies?.isAlive == true &&
            uploadWorker?.isAlive == true && downloadWorker?.isAlive == true

    /**
     * Keep draining Android TUN even if a limited UID is at zero credit.
     * ALLOW writes directly and BLOCK is refused locally. Only THROTTLE
     * is copied into a bounded UID queue for later round-robin delivery.
     */
    private fun readFromTun() {
        val packet = ByteArray(mtu + 1)
        val localReply = ByteBuffer.allocateDirect(mtu)
        try {
            while (safeRunning()) {
                if (!poll(tunnelReader, OsConstants.POLLIN)) continue
                val n = Os.read(tunnelReader.fileDescriptor, packet, 0, packet.size)
                if (n <= 0) throw IOException("Android TUN was closed.")
                inspected.addAndGet(n.toLong())
                if (n > mtu) {
                    dropped.incrementAndGet()
                    continue
                }
                val buffer = ByteBuffer.wrap(packet, 0, n)
                when (val qos = gate.classifyAppForScheduling(buffer, n)) {
                    is FlowQosClass.Limited -> queueLimited(upload, qos.uid, packet, n)
                    FlowQosClass.Unmetered -> {
                        val admission = gate.admitAppPacket(buffer, n)
                        if (admission.decision ==
                            NativeTunPolicyGate.Decision.FORWARD &&
                            admission.ticket == null) {
                            writeToNative(packet, n)
                        } else {
                            // Policy or ownership changed between preview and
                            // actual admission. Never promote to unrestricted.
                            admission.ticket?.finish(false)
                            dropped.incrementAndGet()
                        }
                    }
                    FlowQosClass.Blocked -> {
                        if (gate.admitAppPacket(buffer, n).decision ==
                            NativeTunPolicyGate.Decision.BLOCK) {
                            offerLocalRefusal(buffer, n, localReply)
                        } else dropped.incrementAndGet()
                    }
                    FlowQosClass.Denied -> {
                        ingressDenied.incrementAndGet()
                        dropped.incrementAndGet()
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) fail(IOException("Native TUN ingress stopped.", error))
        }
    }

    private fun offerLocalRefusal(
        packet: ByteBuffer, n: Int, reply: ByteBuffer,
    ) {
        reply.clear()
        val length = PacketRefuser.refusal(packet, n, reply)
        if (length > 0 && safeRunning() &&
            tunWriter.offer(reply, length) { delivered ->
                if (delivered) localRefusals.incrementAndGet()
                else dropped.incrementAndGet()
            }) return
        dropped.incrementAndGet()
    }

    private fun readNativeReplies() {
        val packet = ByteArray(mtu + 1)
        try {
            while (safeRunning()) {
                if (!poll(pair[1], OsConstants.POLLIN)) continue
                val n = Os.read(pair[1].fileDescriptor, packet, 0, packet.size)
                if (n <= 0) throw IOException("Native reply socket closed.")
                if (n > mtu) {
                    dropped.incrementAndGet()
                    continue
                }
                val buffer = ByteBuffer.wrap(packet, 0, n)
                when (val qos = gate.classifyNativeForScheduling(buffer, n)) {
                    is FlowQosClass.Limited -> queueLimited(download, qos.uid, packet, n)
                    FlowQosClass.Unmetered -> {
                        val admission = gate.admitNativeReply(buffer, n)
                        if (admission.decision ==
                            NativeTunPolicyGate.Decision.FORWARD &&
                            admission.ticket == null) {
                            if (!offerTun(packet, n, null)) {
                                allowedReplyQueueDrops.incrementAndGet()
                                dropped.incrementAndGet()
                            }
                        } else {
                            admission.ticket?.finish(false)
                            dropped.incrementAndGet()
                        }
                    }
                    else -> {
                        nativeRepliesDenied.incrementAndGet()
                        dropped.incrementAndGet()
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) fail(IOException("Native TUN egress stopped.", error))
        }
    }

    /**
     * A full per-UID queue drops ONLY newly arriving traffic from that UID.
     * TCP retransmission is allowed to recover naturally; no unrestricted
     * forwarding, unbounded allocation or global shutdown occurs here.
     */
    private fun queueLimited(
        scheduler: NativePerUidPacketScheduler,
        uid: Int, data: ByteArray, n: Int,
    ) {
        when (scheduler.offer(uid, data, n)) {
            NativePerUidPacketScheduler.Submit.ACCEPTED -> Unit
            NativePerUidPacketScheduler.Submit.FULL -> {
                overflow.incrementAndGet()
                dropped.incrementAndGet()
            }
            NativePerUidPacketScheduler.Submit.CLOSED,
            NativePerUidPacketScheduler.Submit.INVALID ->
                if (!closed.get()) dropped.incrementAndGet()
        }
    }

    private fun drainUploads() {
        val localReply = ByteBuffer.allocateDirect(mtu)
        var stalledUids = 0
        try {
            while (safeRunning()) {
                val packet = upload.next()
                if (packet == null) {
                    stalledUids = 0
                    Thread.sleep(SCHEDULER_IDLE_MS)
                    continue
                }
                if (upload.ageMillis(packet) > MAX_QUEUED_MS) {
                    // Only this UID's timed-out frame is discarded.
                    upload.complete(packet)
                    stalledUids = 0
                    dropped.incrementAndGet()
                    continue
                }
                val admission = gate.admitAppPacket(
                    ByteBuffer.wrap(packet.data), packet.size)
                when (admission.decision) {
                    NativeTunPolicyGate.Decision.WAIT -> {
                        if (admission.ownerUid != packet.uid)
                            throw IOException("Native upload ownership changed.")
                        stalledUids = backoffAfterFullRotation(
                            upload, stalledUids + 1)
                    }
                    NativeTunPolicyGate.Decision.FORWARD -> {
                        if (admission.ownerUid != packet.uid ||
                            admission.ticket == null) {
                            admission.ticket?.finish(false)
                            throw IOException("Native upload UID policy changed.")
                        }
                        writeToNative(packet.data, packet.size, admission.ticket)
                        upload.complete(packet)
                        stalledUids = 0
                    }
                    NativeTunPolicyGate.Decision.BLOCK -> {
                        offerLocalRefusal(
                            ByteBuffer.wrap(packet.data), packet.size, localReply)
                        upload.complete(packet)
                        stalledUids = 0
                    }
                    NativeTunPolicyGate.Decision.DROP -> {
                        // Revocation, expired flow or malformed packet: deny
                        // this frame, never pass it to an unrelated UID.
                        upload.complete(packet)
                        stalledUids = 0
                        dropped.incrementAndGet()
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) fail(IOException("Native per-UID upload stopped.", error))
        }
    }

    private fun drainDownloads() {
        var stalledUids = 0
        try {
            while (safeRunning()) {
                val packet = download.next()
                if (packet == null) {
                    stalledUids = 0
                    Thread.sleep(SCHEDULER_IDLE_MS)
                    continue
                }
                if (download.ageMillis(packet) > MAX_QUEUED_MS) {
                    download.complete(packet)
                    stalledUids = 0
                    dropped.incrementAndGet()
                    continue
                }
                val admission = gate.admitNativeReply(
                    ByteBuffer.wrap(packet.data), packet.size)
                when (admission.decision) {
                    NativeTunPolicyGate.Decision.WAIT -> {
                        if (admission.ownerUid != packet.uid)
                            throw IOException("Native download ownership changed.")
                        stalledUids = backoffAfterFullRotation(
                            download, stalledUids + 1)
                    }
                    NativeTunPolicyGate.Decision.FORWARD -> {
                        if (admission.ownerUid != packet.uid ||
                            admission.ticket == null) {
                            admission.ticket?.finish(false)
                            throw IOException("Native download UID policy changed.")
                        }
                        if (offerTun(packet.data, packet.size, admission.ticket)) {
                            download.complete(packet)
                            stalledUids = 0
                        } else {
                            admission.ticket?.finish(false)
                            if (!tunWriter.isOperational())
                                throw IOException("Android TUN writer stopped.")
                            // The writer is busy. Retain this UID's head and
                            // try all OTHER UIDs before sleeping.
                            stalledUids = backoffAfterFullRotation(
                                download, stalledUids + 1)
                        }
                    }
                    else -> {
                        download.complete(packet)
                        stalledUids = 0
                        dropped.incrementAndGet()
                    }
                }
            }
        } catch (error: Exception) {
            if (!closed.get()) fail(IOException("Native per-UID download stopped.", error))
        }
    }

    /** Back off only after all active THROTTLE UIDs had a turn. */
    private fun backoffAfterFullRotation(
        scheduler: NativePerUidPacketScheduler,
        stalled: Int,
    ): Int {
        if (stalled < scheduler.snapshot().activeUids.coerceAtLeast(1))
            return stalled
        Thread.sleep(SCHEDULER_RETRY_MS)
        return 0
    }

    private fun writeToNative(
        data: ByteArray, n: Int,
        ticket: NativeTunPolicyGate.Ticket? = null,
    ) {
        try {
            if (!safeRunning()) throw IOException("Native VPN authorization revoked.")
            val deadline = android.os.SystemClock.elapsedRealtime() +
                MAX_NATIVE_BACKPRESSURE_MS
            while (true) {
                if (!safeRunning()) throw IOException("Native VPN authorization revoked.")
                // The SOCK_SEQPACKET peer is nonblocking. EAGAIN signifies
                // a temporarily full peer queue, not a dead native engine.
                // Release the lock while waiting: other allowed flows and
                // bounded per-UID workers can still make progress.
                val written = synchronized(nativeWriteLock) {
                    if (!safeRunning())
                        throw IOException("Native VPN authorization revoked.")
                    try {
                        Os.write(pair[1].fileDescriptor, data, 0, n)
                    } catch (error: ErrnoException) {
                        when (error.errno) {
                            OsConstants.EAGAIN, OsConstants.EINTR -> -1
                            else -> throw error
                        }
                    }
                }
                if (written == n) break
                if (written >= 0)
                    throw IOException("Partial native IP packet write.")
                nativeWriteBackpressureRetries.incrementAndGet()
                if (android.os.SystemClock.elapsedRealtime() >= deadline)
                    throw IOException("Native packet socket stayed congested.")
                // Bounded POLLOUT wait. Never spin or grant bypass traffic.
                poll(pair[1], OsConstants.POLLOUT)
            }
            ticket?.finish(true)
            toNative.incrementAndGet()
            forwarded.addAndGet(n.toLong())
        } catch (error: Exception) {
            ticket?.finish(false)
            throw IOException("Native TUN output refused packet.", error)
        }
    }

    /**
     * Callback performs the final quota settlement only AFTER the actual
     * serialized write to Android's TUN descriptor.
     */
    private fun offerTun(
        data: ByteArray, n: Int,
        ticket: NativeTunPolicyGate.Ticket?,
    ): Boolean =
        tunWriter.offer(ByteBuffer.wrap(data, 0, n), n,
            lowPriority = ticket != null) { delivered ->
            ticket?.finish(delivered)
            if (delivered) {
                toAndroid.incrementAndGet()
                this.delivered.addAndGet(n.toLong())
            } else dropped.incrementAndGet()
        }

    private fun poll(fd: ParcelFileDescriptor, mask: Int): Boolean {
        val descriptor = StructPollfd().apply {
            this.fd = fd.fileDescriptor
            events = mask.toShort()
        }
        val result = Os.poll(arrayOf(descriptor), POLL_MS)
        if (result <= 0) return false
        if ((descriptor.revents.toInt() and
                (OsConstants.POLLERR or OsConstants.POLLHUP or OsConstants.POLLNVAL)) != 0)
            throw IOException("Native TUN descriptor disconnected.")
        return (descriptor.revents.toInt() and mask) != 0
    }

    private fun safeReady(): Boolean =
        runCatching { ready() }.getOrDefault(false)

    private fun safeRunning(): Boolean =
        running.get() && !closed.get() && safeReady()

    private fun fail(error: IOException) {
        if (closed.get() || !failureSent.compareAndSet(false, true)) return
        close()
        runCatching { fatal(error) }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching { onCloseStep("bridge_close_begin") }
        running.set(false)
        upload.close()
        download.close()
        gate.close()
        runCatching { onCloseStep("bridge_close_after_gate") }
        runCatching { tunnelReader.close() }
        runCatching { onCloseStep("bridge_close_after_tun_reader") }
        // Native needs its SOCK_SEQPACKET peer alive to complete graceful
        // teardown. Closing this peer first caused TProxyStopService to
        // deadlock on Samsung Android 17 after a real TCP SYN/SYN-ACK.
        runCatching { stopNative() }
        runCatching { onCloseStep("bridge_close_after_native_stop") }
        pair.forEachIndexed { index, fd ->
            runCatching { fd.close() }
            runCatching { onCloseStep("bridge_close_after_pair_$index") }
        }
        runCatching { tunWriter.close() }
        runCatching { onCloseStep("bridge_close_after_tun_writer") }
        reader?.interrupt()
        nativeReplies?.interrupt()
        uploadWorker?.interrupt()
        downloadWorker?.interrupt()
        // No blocking joins on a VPN lifecycle callback or a reader thread.
    }

    private companion object {
        const val POLL_MS = 250
        const val SCHEDULER_IDLE_MS = 10L
        const val SCHEDULER_RETRY_MS = 10L
        const val MAX_QUEUED_MS = 90_000L
        const val MAX_NATIVE_BACKPRESSURE_MS = 2_500L
    }
}
