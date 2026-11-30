package com.thapp.gamebooster.engines.vpn.policy

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.infrastructure.ipc.LocalSocketClientAdapter
import com.thapp.gamebooster.privileged.AuthorizationManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException

/**
 * Optional GBMD diagnostics for net subsystem ID 09.
 * Neither Root nor ADB is elevated here; an already-authorized channel
 * is required. The subsystem currently may not be registered and must be
 * reported as unavailable rather than inventing RX/TX or dropped bytes.
 *
 * No writes, no session notification opcode, no Wi-Fi power-save mutation.
 */
sealed interface NetDaemonObservation {
    data object NotAuthorized : NetDaemonObservation
    data object NotRunning : NetDaemonObservation
    data class Unavailable(val status: Int) : NetDaemonObservation
    data class Counters(
        val cycles: Long,
        val errors: Long,
    ) : NetDaemonObservation
}

@Singleton
class NetworkDaemonDiagnosticsBridge @Inject constructor(
    private val channels: AuthorizationManager,
    private val socket: LocalSocketClientAdapter,
) {
    suspend fun readOnlySnapshot(): NetDaemonObservation {
        val mode = try {
            channels.refresh(
                probeRoot = false,
            ).mode
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return NetDaemonObservation.NotAuthorized
        }
        if (mode !in setOf(AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS) &&
            mode != AuthorizationMode.ROOT_DIRECT) {
            return NetDaemonObservation.NotAuthorized
        }
        val diagnostics = try {
            socket.readDiagnostics(NET_SUBSYSTEM_ID)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return NetDaemonObservation.NotRunning
        }
        if (!diagnostics.successful)
            return NetDaemonObservation.Unavailable(diagnostics.status)
        // Property access across module boundaries cannot be smart-cast
        // reliably. An Elvis-bound local is a definite non-null Long.
        val safeCycles: Long = diagnostics.cycles
            ?: return NetDaemonObservation.Unavailable(6)
        val safeErrors: Long = diagnostics.errors
            ?: return NetDaemonObservation.Unavailable(6)
        return NetDaemonObservation.Counters(
            cycles = safeCycles,
            errors = safeErrors,
        )
    }

    private companion object { const val NET_SUBSYSTEM_ID = 9 }
}
