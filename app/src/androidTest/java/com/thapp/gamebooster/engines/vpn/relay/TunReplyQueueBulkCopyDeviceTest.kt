package com.thapp.gamebooster.engines.vpn.relay

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.DataInputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Exact-byte regression for bounded TUN writer bulk copy, no VPN permission. */
@RunWith(AndroidJUnit4::class)
class TunReplyQueueBulkCopyDeviceTest {
    @Test fun bulkCopyPreservesOffsetsBytesCallerStateAndCallback() {
        val fds = ParcelFileDescriptor.createPipe()
        val pool = Executors.newSingleThreadExecutor()
        val errors = AtomicReference<Throwable?>()
        val callbacks = AtomicInteger()
        val writer = TunReplyQueue(fds[1], 1400, { errors.set(it) })
        try {
            val original = ByteArray(1400) { ((it * 73 + 17) and 255).toByte() }
            val heap = ByteBuffer.wrap(original, 17, 1200)
            assertEquals(17, heap.position())
            assertEquals(1217, heap.limit())
            assertTrue(writer.offer(heap, 1200) {
                if (it) callbacks.incrementAndGet()
            })
            assertEquals(17, heap.position())
            assertEquals(1217, heap.limit())

            val direct = ByteBuffer.allocateDirect(1400)
            direct.put(original)
            direct.flip()
            direct.position(93)
            assertTrue(writer.offer(direct, 950) {
                if (it) callbacks.incrementAndGet()
            })
            assertEquals(93, direct.position())
            assertEquals(1400, direct.limit())
            val read = pool.submit<Pair<ByteArray, ByteArray>> {
                DataInputStream(ParcelFileDescriptor.AutoCloseInputStream(fds[0])).use {
                    val one = ByteArray(1200)
                    val two = ByteArray(950)
                    it.readFully(one)
                    it.readFully(two)
                    one to two
                }
            }
            val (first, second) = read.get(6, TimeUnit.SECONDS)
            assertArrayEquals(original.copyOfRange(17, 1217), first)
            assertArrayEquals(original.copyOfRange(93, 1043), second)
            val deadline = android.os.SystemClock.elapsedRealtime() + 2000L
            while (callbacks.get() < 2 &&
                android.os.SystemClock.elapsedRealtime() < deadline) Thread.sleep(10)
            assertEquals(2, callbacks.get())
            assertNull("Unexpected TUN writer failure", errors.get())
            assertEquals(2L, writer.packetsWritten())
            assertEquals(0L, writer.packetsDropped())
        } finally {
            writer.close()
            fds.forEach { runCatching { it.close() } }
            pool.shutdownNow()
        }
    }
}
