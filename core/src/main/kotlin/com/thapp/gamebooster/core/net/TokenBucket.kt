package com.thapp.gamebooster.core.net

/**
 * A low-allocation primitive for a future TCP/UDP relay, deliberately not
 * connected to the current block-only tunnel. A monotonic nanosecond clock
 * must be supplied by its caller; it never uses wall-clock time.
 */
class TokenBucket(
    private val bytesPerSecond: Long,
    private val capacityBytes: Long = bytesPerSecond,
    startNanos: Long = 0L,
) {
    init {
        require(bytesPerSecond in 1L..(16L * 1024 * 1024))
        require(capacityBytes in 1L..(64L * 1024 * 1024))
    }
    private var credit = capacityBytes
    private var lastNanos = startNanos
    private var remainder = 0L

    @Synchronized
    fun tryConsume(bytes: Int, nowNanos: Long): Boolean {
        require(bytes >= 0)
        if (nowNanos > lastNanos) {
            val elapsed = (nowNanos - lastNanos)
                .coerceAtMost((capacityBytes / bytesPerSecond + 1L) * 1_000_000_000L)
            val seconds = elapsed / 1_000_000_000L
            val fractional = elapsed % 1_000_000_000L
            val scaled = fractional * bytesPerSecond + remainder
            val refill = seconds * bytesPerSecond + scaled / 1_000_000_000L
            remainder = scaled % 1_000_000_000L
            credit = (credit + refill).coerceAtMost(capacityBytes)
            lastNanos = nowNanos
        }
        if (bytes.toLong() > credit) return false
        credit -= bytes.toLong()
        return true
    }
}
