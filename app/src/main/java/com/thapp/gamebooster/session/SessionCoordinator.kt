package com.thapp.gamebooster.session

import com.thapp.gamebooster.R

import android.content.Context
import android.os.SystemClock
import com.thapp.gamebooster.engines.session.SessionTuningEngine
import com.thapp.gamebooster.session.extras.GameSessionExtras
import com.thapp.gamebooster.engines.resource.ResourceEfficiencyEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

@Singleton
class SessionCoordinator @Inject constructor(@param:ApplicationContext private val context: Context,
    private val sessions: GameSessionManager, private val tuning: SessionTuningEngine,
    private val resources: ResourceEfficiencyEngine, private val recovery: SessionRecovery,
    private val gameExtras: GameSessionExtras,
    private val runtime: SessionRuntimeObserver) {
    private val gate = SessionLifecycleGate()
    val generation = gate.generation
    private val mutableRecoveryMessage = MutableStateFlow("")
    val recoveryMessage = mutableRecoveryMessage.asStateFlow()
    suspend fun hasPendingRecovery(): Boolean =
        tuning.pending() || recovery.pending() || gameExtras.pending()
    suspend fun <T> runSession(pkg: String, label: String, block: suspend () -> T): T = withContext(Dispatchers.IO) {
        gate.begin { generation ->
            check(context.packageManager.getLaunchIntentForPackage(pkg) != null) { context.getString(R.string
                .access_message_the_game_is_not_installed_or_cannot_be_opened_33) }
            if (recovery.pending()) mutableRecoveryMessage.value = recovery.restore()
            check(!recovery.pending()) { context.getString(R.string
                .access_message_previous_recovery_pending_open_settings_1_s_34, mutableRecoveryMessage.value) }
            if (tuning.pending() && (tuning.sessionPackage() != pkg || sessions.sessionState
                .value == SessionState.Idle)) {
                tuning.restore(); check(!tuning.pending()) { context.getString(R.string
                    .access_message_restore_pending_settings_before_opening_another_session_35) }
            }
            val currentGame = when (val current = sessions.sessionState.value) {
                is SessionState.Active -> current.packageName
                is SessionState.Ending -> current.packageName
                SessionState.Idle -> null
            }
            if (gameExtras.pending() && (currentGame == null || currentGame != pkg)) {
                // Do not start another game's session while the previous
                // DND/VPN ownership is still unresolved.
                gameExtras.restore()
                check(!gameExtras.pending()) {
                    "La recuperación de No molestar o VPN temporal sigue pendiente."
                }
            }
            try {
                sessions.startOrResumeSession(pkg, label)
                runtime.began(generation)
                check(GameSessionService.start(context)) { context.getString(R.string
                    .access_message_android_did_not_allow_the_session_service_to_start_36) }
                block()
            } catch (error: Exception) {
                withContext(NonCancellable) {
                    runtime.restoring(generation)
                    sessions.stopSessionNow()
                    tuning.invalidateMeasurements()
                    try {
                        tuning.restore()
                    } catch (recoveryError: Exception) {
                        if (recoveryError !== error) error.addSuppressed(recoveryError)
                        mutableRecoveryMessage.value = context.getString(R.string
                            .access_message_recovery_pending_1_s_the_record_was_retained_37, recoveryError.message)
                    } finally {
                        try {
                            gameExtras.restore()
                        } finally {
                            resources.onGameSessionEnded()
                            // Journals are left intact until verified restore.
                            val pending = try { hasPendingRecovery() }
                                catch (_: Exception) { true }
                            runtime.completed(generation, pending)
                        }
                    }
                }
                throw error
            }
        }
    }
    suspend fun finish(expected: Long, onlyIfIdle: Boolean = false, after: suspend () -> Unit = {}): Boolean =
        finishInternal(expected, onlyIfIdle, false, after = after)
    suspend fun recoverNow(allowLegacyDns: Boolean = false, allowLegacyDnd: Boolean = false): Boolean =
        finishInternal(null, false, allowLegacyDns, allowLegacyDnd = allowLegacyDnd) {}
    suspend fun recoverOnStartup(timeoutMillis: Long = STOP_BUDGET) {
        // finishInternal already restores extras while holding the lifecycle gate.
        // A rejected startup generation must not touch a newly started game.
        finishInternal(0L, true, false, budgetMillis = timeoutMillis) {}
    }
    private suspend fun finishInternal(expected: Long?, onlyIfIdle: Boolean, allowLegacyDns: Boolean,
        allowLegacyDnd: Boolean = false, budgetMillis: Long = STOP_BUDGET,
        after: suspend () -> Unit): Boolean = withContext(Dispatchers.IO + NonCancellable) {
        require(budgetMillis > 0L)
        val requestedAt = SystemClock.elapsedRealtime()
        mutableRecoveryMessage.value = context.getString(R.string
            .access_message_waiting_for_the_operation_and_restoring_settings_38)
        try {
            kotlinx.coroutines.withTimeout(budgetMillis) {
                gate.finishIfCurrent(
                    expected = expected,
                    onlyIfIdle = onlyIfIdle,
                    isIdle = { sessions.sessionState.value == SessionState.Idle },
                    invalidateMeasurements = tuning::invalidateMeasurements,
                ) {
                    val finishingGeneration = gate.generation.value
                    runtime.restoring(finishingGeneration)
                    try {
                        sessions.stopSessionNow()
                        try {
                            val remaining = (budgetMillis - (SystemClock.elapsedRealtime() - requestedAt))
                                .coerceAtLeast(1L)
                            tuning.restore(timeoutMillis = remaining)
                            mutableRecoveryMessage.value = recovery.restore(allowLegacyDns, allowLegacyDnd)
                            if (hasPendingRecovery()) mutableRecoveryMessage.value = context.getString(R.string
                                .access_message_recovery_pending_1_s_39, mutableRecoveryMessage.value)
                        } finally {
                            try { gameExtras.restore() } finally { resources.onGameSessionEnded() }
                        }
                        val pending = try { hasPendingRecovery() }
                            catch (_: Exception) { true }
                        runtime.completed(finishingGeneration, pending)
                        after()
                    } catch (error: Exception) {
                        runtime.completed(finishingGeneration, true)
                        throw error
                    }
                }
            }
        } catch (_: TimeoutCancellationException) {
            mutableRecoveryMessage.value = context.getString(R.string
                .access_message_stop_pending_the_deadline_expired_while_waiting_or_rest_40)
            false
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (error: Exception) {
            mutableRecoveryMessage.value = context.getString(R.string
                .access_message_recovery_pending_1_s_the_records_were_retained_41, error.message)
            false
        }
    }
    suspend fun monitor(expected: Long, block: suspend () -> Unit) = gate.ifCurrent(expected, block)
    private companion object { const val STOP_BUDGET = 12_000L }
}
