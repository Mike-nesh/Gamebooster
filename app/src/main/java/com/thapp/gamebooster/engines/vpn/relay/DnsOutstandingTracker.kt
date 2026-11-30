package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.core.net.DnsWireCodec
import java.nio.ByteBuffer

/**
 * A protected UDP socket is a 5-tuple, not a single DNS request.
 * Android's resolver can pipeline A and AAAA with different transaction IDs
 * on that one socket. Keep a bounded, expiring association for each request.
 *
 * Selector-thread ownership only: callers never access this from TUN workers.
 */
internal class DnsOutstandingTracker(
    private val maximum: Int = DEFAULT_MAXIMUM,
    private val lifetimeNanos: Long = DEFAULT_LIFETIME_NANOS,
) {
    init {
        require(maximum in MIN_MAXIMUM..MAX_MAXIMUM)
        require(lifetimeNanos > 0L)
    }

    private data class Pending(
        val question: DnsWireCodec.Question,
        val sinceNanos: Long,
    )

    private val waiting = LinkedHashMap<Int, Pending>(maximum)

    fun canRegister(question: DnsWireCodec.Question, nowNanos: Long = System.nanoTime()): Boolean {
        expire(nowNanos)
        return question.transactionId !in waiting && waiting.size < maximum
    }

    fun register(question: DnsWireCodec.Question, nowNanos: Long = System.nanoTime()): Boolean {
        if (!canRegister(question, nowNanos)) return false
        waiting[question.transactionId] = Pending(question, nowNanos)
        return true
    }

    /** Returns only the candidate; the DNS gateway must still verify exact question and flags. */
    fun candidate(
        reply: ByteBuffer,
        bytes: Int,
        nowNanos: Long = System.nanoTime(),
    ): DnsWireCodec.Question? {
        expire(nowNanos)
        if (bytes < 2 || bytes > reply.limit()) return null
        val id = ((reply.get(0).toInt() and BYTE_MASK) shl BYTE_SHIFT) or
            (reply.get(1).toInt() and BYTE_MASK)
        return waiting[id]?.question
    }

    fun complete(question: DnsWireCodec.Question): Boolean {
        val current = waiting[question.transactionId] ?: return false
        if (current.question != question) return false
        waiting.remove(question.transactionId)
        return true
    }

    fun expire(nowNanos: Long = System.nanoTime()) {
        val iterator = waiting.values.iterator()
        while (iterator.hasNext()) {
            val elapsed = nowNanos - iterator.next().sinceNanos
            if (elapsed < 0L || elapsed >= lifetimeNanos) iterator.remove()
        }
    }

    fun clear() = waiting.clear()

    val size: Int get() = waiting.size

    private companion object {
        const val DEFAULT_MAXIMUM = 16
        const val DEFAULT_LIFETIME_NANOS = 5_000_000_000L
        const val MIN_MAXIMUM = 1
        const val MAX_MAXIMUM = 64
        const val BYTE_MASK = 0xff
        const val BYTE_SHIFT = 8
    }
}
