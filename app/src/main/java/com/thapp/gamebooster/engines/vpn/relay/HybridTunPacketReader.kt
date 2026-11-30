package com.thapp.gamebooster.engines.vpn.relay

import android.os.ParcelFileDescriptor
import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Dedicated bounded reader of an established Android VpnService TUN.
 *
 * The file descriptor is duplicated; the VpnService owns the original.
 * All decoding/forwarding is delegated to HybridVpnTransportCoordinator.
 * No packets may escape when the transport/policy gate is false, and
 * no retries are made over the ordinary network on any failure.
 *
 * The current BLOCK-only production service DOES NOT instantiate this.
 */
class HybridTunPacketReader(
    tunnel: ParcelFileDescriptor,
    private val mtu: Int,
    private val transportReady: () -> Boolean,
    private val acceptPacket: (ByteBuffer, Int) -> Boolean,
    private val onStoppedUnexpectedly: (IOException) -> Unit,
) : Closeable {
    init { require(mtu in 1280..1500) }

    data class Snapshot(
        val running: Boolean,
        val offeredPackets: Long,
        val rejectedPackets: Long,
        val oversizedPackets: Long,
        val receivedBytes: Long,
    )

    private val descriptor = ParcelFileDescriptor.dup(tunnel.fileDescriptor)
    private val closed = AtomicBoolean(false)
    private val started = AtomicBoolean(false)
    private val running = AtomicBoolean(false)
    private val offeredPackets = AtomicLong()
    private val rejectedPackets = AtomicLong()
    private val oversizedPackets = AtomicLong()
    private val receivedBytes = AtomicLong()
    @Volatile private var worker: Thread? = null

    @Synchronized
    fun start(): Boolean {
        if (started.get() || closed.get() ||
            !runCatching { transportReady() }.getOrDefault(false)) return false
        started.set(true)
        running.set(true)
        return try {
            worker = Thread(::readLoop, "gb-vpn-hybrid-tun-reader").apply {
                isDaemon = true
                start()
            }
            true
        } catch (_: RuntimeException) {
            running.set(false)
            close()
            false
        }
    }

    private fun readLoop() {
        // One extra byte detects TUN packets exceeding the negotiated MTU.
        // A too-large read is dropped, never forwarded as a truncated IP.
        val inputBuffer = ByteBuffer.allocateDirect(mtu + 1)
        var failure: IOException? = null
        try {
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { stream ->
                val channel = stream.channel
                while (!closed.get()) {
                    if (!runCatching { transportReady() }.getOrDefault(false)) {
                        failure = IOException("VPN policy or transport readiness revoked.")
                        break
                    }
                    inputBuffer.clear()
                    val length = channel.read(inputBuffer)
                    if (length < 0) {
                        failure = IOException("TUN file descriptor reached EOF.")
                        break
                    }
                    if (length == 0) continue
                    receivedBytes.addAndGet(length.toLong())
                    if (length > mtu) {
                        oversizedPackets.incrementAndGet()
                        continue
                    }
                    inputBuffer.position(0)
                    inputBuffer.limit(length)
                    if (runCatching { acceptPacket(inputBuffer, length) }
                            .getOrDefault(false)) {
                        offeredPackets.incrementAndGet()
                    } else {
                        rejectedPackets.incrementAndGet()
                    }
                }
            }
        } catch (error: IOException) {
            if (!closed.get()) failure = error
        } catch (error: RuntimeException) {
            if (!closed.get()) {
                failure = IOException("TUN reader encountered an invalid state.", error)
            }
        } finally {
            running.set(false)
            runCatching { descriptor.close() }
            if (!closed.get()) {
                val cause = failure ?: IOException("TUN reader stopped unexpectedly.")
                runCatching { onStoppedUnexpectedly(cause) }
            }
        }
    }

    fun snapshot(): Snapshot = Snapshot(
        running.get(), offeredPackets.get(), rejectedPackets.get(),
        oversizedPackets.get(), receivedBytes.get(),
    )

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        running.set(false)
        // Closing the duplicate unblocks its blocking TUN read.
        runCatching { descriptor.close() }
        worker?.interrupt()
        val t = worker
        if (t != null && t !== Thread.currentThread()) {
            try {
                t.join(SHUTDOWN_JOIN_MILLIS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private companion object {
        const val SHUTDOWN_JOIN_MILLIS = 1_000L
    }
}
