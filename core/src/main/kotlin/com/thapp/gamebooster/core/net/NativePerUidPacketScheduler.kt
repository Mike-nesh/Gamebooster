package com.thapp.gamebooster.core.net

import java.io.Closeable
import java.util.ArrayDeque
import java.util.LinkedHashMap

/**
 * Bounded round-robin worklist for policy-verified THROTTLE packets.
 *
 * ALLOW and BLOCK do not enter these queues: a UID whose token bucket is
 * empty cannot hold the Android TUN reader (or the native reply reader).
 *
 * One scheduler instance is used for each direction. Entries from a UID
 * remain in FIFO order, but successive polls rotate among active UIDs.
 * Workers must call complete() only after delivery, or after permanently
 * rejecting the packet; WAIT does not remove or reorder it.
 *
 * All packets are private copies. Capacity is bounded independently per UID
 * and globally, preventing an untrusted app from exhausting process memory.
 * Overflow is reported to the owner; TCP must never be silently discarded.
 */
class NativePerUidPacketScheduler(
    private val mtu: Int,
    private val maxPerUid: Int = 32,
    private val maxPackets: Int = 256,
    private val maxUids: Int = UidBandwidthLimiter.MAX_UIDS,
    private val nowMillis: () -> Long = { System.nanoTime() / 1_000_000L },
) : Closeable {
    init {
        require(mtu in 1280..1500)
        require(maxPerUid in 1..256)
        require(maxPackets in 1..4096)
        require(maxUids in 1..256)
    }

    enum class Submit { ACCEPTED, FULL, CLOSED, INVALID }

    class Packet internal constructor(
        val uid: Int,
        val data: ByteArray,
        val queuedAtMillis: Long,
    ) {
        val size: Int get() = data.size
    }

    data class Snapshot(
        val queuedPackets: Int,
        val activeUids: Int,
        val acceptedPackets: Long,
        val completedPackets: Long,
        val rejectedPackets: Long,
        val peakQueuedPackets: Int,
        val closed: Boolean,
    )

    private val queues = LinkedHashMap<Int, ArrayDeque<Packet>>()
    private val roundRobin = ArrayDeque<Int>()
    private var count = 0
    private var closed = false
    private var accepted = 0L
    private var completed = 0L
    private var rejected = 0L
    private var peak = 0

    @Synchronized
    fun offer(uid: Int, data: ByteArray, size: Int): Submit {
        if (closed) return Submit.CLOSED
        if (uid < UidBandwidthLimiter.FIRST_APP_UID ||
            size !in 1..mtu || size > data.size) return Submit.INVALID
        val existing = queues[uid]
        if (count >= maxPackets ||
            (existing?.size ?: 0) >= maxPerUid ||
            (existing == null && queues.size >= maxUids)) {
            rejected++
            return Submit.FULL
        }
        val queue = existing ?: ArrayDeque<Packet>().also {
            queues[uid] = it
            roundRobin.addLast(uid)
        }
        queue.addLast(Packet(uid, data.copyOf(size), nowMillis()))
        count++
        accepted++
        peak = maxOf(peak, count)
        return Submit.ACCEPTED
    }

    /**
     * Returns the head of the next UID. The head stays queued while waiting
     * for credits, so no later packet from that UID can jump ahead of it.
     */
    @Synchronized
    fun next(): Packet? {
        if (closed || roundRobin.isEmpty()) return null
        val uid = roundRobin.removeFirst()
        roundRobin.addLast(uid)
        return queues[uid]?.peekFirst()
    }

    /** Once only, from the single worker that owns this scheduler. */
    @Synchronized
    fun complete(packet: Packet): Boolean {
        if (closed) return false
        val queue = queues[packet.uid] ?: return false
        if (queue.peekFirst() !== packet) return false
        queue.removeFirst()
        count--
        completed++
        if (queue.isEmpty()) {
            queues.remove(packet.uid)
            roundRobin.remove(packet.uid)
        }
        return true
    }

    /** Expiry never silently evicts TCP; caller must terminate on expiry. */
    fun ageMillis(packet: Packet): Long =
        (nowMillis() - packet.queuedAtMillis).coerceAtLeast(0)

    @Synchronized
    fun snapshot(): Snapshot = Snapshot(
        count, queues.size, accepted, completed, rejected, peak, closed,
    )

    @Synchronized
    override fun close() {
        closed = true
        count = 0
        queues.clear()
        roundRobin.clear()
    }
}
