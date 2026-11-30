package com.thapp.gamebooster.engines.vpn.relay

import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.FileDescriptor
import java.io.IOException

/**
 * IPC for complete TUN IP datagrams. Android's createReliableSocketPair()
 * creates SOCK_STREAM, which splits/merges IP packets on bulk traffic.
 * SOCK_SEQPACKET preserves exactly one IP datagram per read() and write().
 *
 * No socket leaves this process or bypasses the VPN policy gate.
 */
internal object NativeTunPacketPair {
    fun open(): Array<ParcelFileDescriptor> {
        val nativeSide = FileDescriptor()
        val policySide = FileDescriptor()
        var first: ParcelFileDescriptor? = null
        try {
            // API 24-29 has no public Os.fcntlInt(). Create the datagram
            // pair nonblocking from the start, on every supported API level.
            // Keep packet boundaries and avoid blocking the policy thread.
            Os.socketpair(
                OsConstants.AF_UNIX,
                OsConstants.SOCK_SEQPACKET or OsConstants.O_NONBLOCK,
                0, nativeSide, policySide,
            )
            // The native lwIP -> Android side can emit a burst much larger
            // than the default UNIX socket queue. Increase bounded kernel
            // send/receive capacity without allowing unlimited allocations.
            // Android may cap these values via wmem_max/rmem_max. These
            // setsockoptInt overloads require API 26; keep the minSdk 24
            // runtime safe even if the experimental bridge is invoked early.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                for (fd in arrayOf(nativeSide, policySide)) {
                    runCatching {
                        Os.setsockoptInt(fd, OsConstants.SOL_SOCKET,
                            OsConstants.SO_SNDBUF, 1024 * 1024)
                        Os.setsockoptInt(fd, OsConstants.SOL_SOCKET,
                            OsConstants.SO_RCVBUF, 1024 * 1024)
                    }
                }
            }
            first = ParcelFileDescriptor.dup(nativeSide)
            val second = ParcelFileDescriptor.dup(policySide)
            return arrayOf(first, second)
        } catch (error: Exception) {
            runCatching { first?.close() }
            throw IOException("Unable to create packet-preserving native TUN IPC.", error)
        } finally {
            runCatching { Os.close(nativeSide) }
            runCatching { Os.close(policySide) }
        }
    }
}
