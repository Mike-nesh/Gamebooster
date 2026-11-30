package com.thapp.gamebooster.monitor

import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class FrameProbeGate @Inject constructor() {
    private val mutex = Mutex()
    private val requests = AtomicInteger(0)
    val measurementActive: Boolean get() = requests.get() > 0
    suspend fun <T> measurement(block: suspend () -> T): T {
        requests.incrementAndGet()
        try { return mutex.withLock { block() } } finally { requests.decrementAndGet() }
    }
    suspend fun <T> overlay(block: suspend () -> T): T? {
        if (measurementActive || !mutex.tryLock()) return null
        try { if (measurementActive) return null; return block() } finally { mutex.unlock() }
    }
}
