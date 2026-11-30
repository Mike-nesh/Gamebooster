package com.thapp.gamebooster.infrastructure.ipc

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Process
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface NativeProtocolSupport {
    data class GbmdV2(val telemetry: GbmdCodec.Diagnostics) : NativeProtocolSupport
    data object LegacyV1Only : NativeProtocolSupport
    data object Unavailable : NativeProtocolSupport
}

/**
 * One request per authenticated Unix socket.
 *
 * GB/v1 remains for ping/status/shutdown; GBMD/v2 exposes only
 * ReadDiagnostics. No mutating command is retried or downgraded.
 */
@Singleton
class LocalSocketClientAdapter @Inject constructor() {
    private val nextSequence = AtomicLong(1L)

    suspend fun ping(): BinaryProtocolCodec.Reply =
        legacyRequest(BinaryProtocolCodec.PING)

    suspend fun status(): BinaryProtocolCodec.Reply =
        legacyRequest(BinaryProtocolCodec.STATUS)

    suspend fun shutdownByUserAction(): BinaryProtocolCodec.Reply =
        legacyRequest(BinaryProtocolCodec.SHUTDOWN)

    suspend fun readDiagnostics(subsystemId: Int): GbmdCodec.Diagnostics =
        withContext(Dispatchers.IO) {
            require(subsystemId in GbmdCodec.MIN_SUBSYSTEM_ID..GbmdCodec.MAX_SUBSYSTEM_ID)
            val sequence = sequence()
            withAuthorizedSocket { socket ->
                val output = DataOutputStream(socket.outputStream)
                val input = DataInputStream(socket.inputStream)
                output.write(GbmdCodec.diagnosticRequest(subsystemId, sequence))
                output.flush()
                val reply = GbmdCodec.readFrom(input)
                GbmdCodec.decodeDiagnostics(reply, subsystemId, sequence)
            }
        }

    /**
     * Read-only feature probe. A legacy server closes on GBMD magic.
     * Only EOF/reset followed by valid GB/v1 status permits legacy mode;
     * a CRC, sequence, or other protocol failure never downgrades.
     */
    suspend fun probeProtocol(): NativeProtocolSupport = withContext(Dispatchers.IO) {
        try {
            NativeProtocolSupport.GbmdV2(readDiagnostics(11))
        } catch (_: EOFException) {
            if (legacyStatusAlive()) NativeProtocolSupport.LegacyV1Only
            else NativeProtocolSupport.Unavailable
        } catch (_: SocketException) {
            if (legacyStatusAlive()) NativeProtocolSupport.LegacyV1Only
            else NativeProtocolSupport.Unavailable
        } catch (error: IOException) {
            // Some OEM LocalSocket implementations emit IOException rather
            // than SocketException on a legacy daemon's rejected GBMD frame.
            // Never downgrade a corrupted GBMD packet or arbitrary I/O error.
            if (error.message?.contains("Connection reset", ignoreCase = true) == true &&
                legacyStatusAlive()) NativeProtocolSupport.LegacyV1Only
            else throw error
        }
    }

    private suspend fun legacyStatusAlive(): Boolean =
        runCatching { status().successful }.getOrDefault(false)

    private suspend fun legacyRequest(operation: Int): BinaryProtocolCodec.Reply =
        withContext(Dispatchers.IO) {
            withAuthorizedSocket { socket ->
                val output = DataOutputStream(socket.outputStream)
                val input = DataInputStream(socket.inputStream)
                BinaryProtocolCodec.writeFramed(
                    output, BinaryProtocolCodec.request(operation))
                BinaryProtocolCodec.decodeResponse(
                    BinaryProtocolCodec.readFramed(input), operation)
            }
        }

    private fun <T> withAuthorizedSocket(operation: (LocalSocket) -> T): T {
        val socket = LocalSocket()
        try {
            socket.connect(LocalSocketAddress(
                "gamebooster_master_v1_${Process.myUid()}",
                LocalSocketAddress.Namespace.ABSTRACT,
            ))
            socket.soTimeout = 3000
            val peer = socket.peerCredentials
            check(peer.pid > 0 && (peer.uid == 0 || peer.uid == 2000)) {
                "Native daemon must be owned by verified root or shell."
            }
            return socket.use(operation)
        } finally {
            runCatching { socket.close() }
        }
    }

    private fun sequence(): Long = nextSequence.getAndUpdate {
        if (it >= GbmdCodec.MAX_SEQUENCE) 1L else it + 1L
    }
}
