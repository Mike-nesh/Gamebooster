package com.thapp.gamebooster.session

import com.thapp.gamebooster.compat.model.AuthorizationMode
import com.thapp.gamebooster.engines.session.SessionTuningEngine
import com.thapp.gamebooster.infrastructure.ipc.LocalSocketClientAdapter
import com.thapp.gamebooster.infrastructure.ipc.NativeProtocolSupport
import com.thapp.gamebooster.monitor.SystemMonitor
import com.thapp.gamebooster.privileged.AuthorizationManager
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

/**
 * Session-side read-only bridge to the already-running daemon.
 *
 * Never starts or deploys a daemon, re-prompts for root, opens wireless ADB,
 * launches a game, applies an optimization, or writes a rollback record.
 * SessionCoordinator alone orchestrates restoration of persistent journals.
 */
@Singleton
class SessionRuntimeObserver @Inject constructor(
    private val authorization: AuthorizationManager,
    private val socket: LocalSocketClientAdapter,
    private val systemMonitor: SystemMonitor,
    private val tuning: SessionTuningEngine,
    private val recovery: SessionRecovery,
) {
    private val evidence = SessionRuntimeEvidence()
    val state: StateFlow<SessionRuntimeRecord> = evidence.record

    fun began(generation: Long): Boolean = evidence.began(generation)

    suspend fun inspect(generation: Long) {
        if (state.value.generation != generation ||
            state.value.phase != SessionRuntimePhase.ACTIVE) return

        // Refresh against cached ROOT evidence only, never probe su or request
        // a superuser dialog from an automatically started session.
        val channel = try {
            authorization.refresh(
                probeRoot = false,
            ).mode
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            AuthorizationMode.NORMAL
        }

        // The existing SystemMonitor samples public-API / passive metrics.
        // A sampling error must not terminate the game or its recovery.
        val capturedAt = try {
            systemMonitor.captureSnapshot().capturedAtMillis
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }

        var link = NativeDiagnosticsLink.NOT_REQUESTED
        var status: Int? = null
        var cycles: Long? = null
        var errors: Long? = null
        if (channel == AuthorizationMode.ROOT_DIRECT ||
            channel in setOf(AuthorizationMode.SHELL_LEGACY, AuthorizationMode.SHELL_TLS)) {
            try {
                when (val available = socket.probeProtocol()) {
                    is NativeProtocolSupport.GbmdV2 -> {
                        link = NativeDiagnosticsLink.GBMD_V2
                        status = available.telemetry.status
                        cycles = available.telemetry.cycles
                        errors = available.telemetry.errors
                    }
                    NativeProtocolSupport.LegacyV1Only ->
                        link = NativeDiagnosticsLink.LEGACY_V1
                    NativeProtocolSupport.Unavailable ->
                        link = NativeDiagnosticsLink.UNAVAILABLE
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Invalid GBMD CRC or an identity mismatch stays unavailable;
                // no automatic retry of another privileged operation.
                link = NativeDiagnosticsLink.UNAVAILABLE
            }
        }

        // Fail closed on an unreadable journal or an incomplete restore.
        val pending = try {
            tuning.pending() || recovery.pending()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            true
        }
        evidence.observed(
            generation = generation,
            channel = channel,
            link = link,
            telemetryStatus = status,
            cycles = cycles,
            errors = errors,
            capturedAtMillis = capturedAt,
            pendingRecovery = pending,
        )
    }

    /**
     * Periodic read-only public metrics, bounded by the calling service.
     * Unavailable sensors are recorded as unknown, never used as a reason
     * to escalate privileges or apply performance changes.
     */
    fun capturePassiveSnapshot(generation: Long) {
        if (state.value.generation != generation ||
            state.value.phase != SessionRuntimePhase.ACTIVE) return
        try {
            evidence.captured(
                generation, systemMonitor.captureSnapshot().capturedAtMillis)
        } catch (_: Exception) {
            // OEM/SELinux restrictions are not fatal to the game.
        }
    }

    fun restoring(generation: Long) {
        evidence.restoring(generation)
    }

    fun completed(generation: Long, recoveryPending: Boolean) {
        evidence.completed(generation, recoveryPending)
    }
}
