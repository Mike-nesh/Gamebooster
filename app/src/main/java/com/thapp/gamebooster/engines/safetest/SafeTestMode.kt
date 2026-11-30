package com.thapp.gamebooster.engines.safetest

import com.thapp.gamebooster.R

import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import java.util.UUID
import com.thapp.gamebooster.presentation.AppStrings
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface SafeTestState {
    data object Idle : SafeTestState
    data class Active(
        val actionId: String,
        val actionLabel: String,
        val startedAtMillis: Long,
        val deadlineMillis: Long,
        val ticketId: String = actionId,
    ) : SafeTestState {
        fun remainingMillis(nowMillis: Long): Long = (deadlineMillis - nowMillis).coerceAtLeast(0L)
    }
    
    data class RollbackExecuted(val actionId: String, val reason: String, val executedAtMillis: Long) : SafeTestState
    data class Confirmed(val actionId: String, val confirmedAtMillis: Long) : SafeTestState
}

@Singleton
class SafeTestMode @Inject constructor(private val strings: AppStrings, 
    private val safeTestTimer: SafeTestTimer,
    dispatcherProvider: DispatcherProvider,
) {
    private data class Pending(val active: SafeTestState.Active, val rollback: suspend () -> String)
    private val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.default)
    private val registry = PendingRollbackRegistry<Pending>(strings)
    private val stateLock = Any()
    private val mutableState = MutableStateFlow<SafeTestState>(SafeTestState.Idle)
    val state: StateFlow<SafeTestState> = mutableState.asStateFlow()
    private val mutablePending = MutableStateFlow<List<SafeTestState.Active>>(emptyList())
    val pendingTests: StateFlow<List<SafeTestState.Active>> = mutablePending.asStateFlow()

    fun begin(actionId: String, actionLabel: String, onRollback: suspend () -> String, windowMillis: Long =
        DEFAULT_WINDOW_MILLIS) {
        require(actionId.isNotBlank())
        require(windowMillis in 1L..MAX_WINDOW_MILLIS)
        val now = System.currentTimeMillis()
        val ticket = UUID.randomUUID().toString()
        val active = SafeTestState.Active(actionId, actionLabel, now, now + windowMillis, ticket)
        synchronized(stateLock) {
            registry.register(ticket, Pending(active, onRollback))
            publish(active)
            safeTestTimer.scheduleRollback(ticket, windowMillis) { expire(ticket) }
        }
    }

    private fun expire(ticketId: String) {
        val entry = synchronized(stateLock) {
            val claimed = registry.take(ticketId) ?: return
            publish(null)
            claimed
        }
        scope.launch {
            val result = try {
                strings.get(R.string.policy_message_recovery_callback_completed_verify_the_setting_1_s_17,
                    entry.rollback())
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                strings.get(R.string.policy_message_recovery_callback_failed_1_s_manual_review_required_18,
                    exception.message ?: exception.javaClass.simpleName)
            }
            synchronized(stateLock) {
                publish(SafeTestState.RollbackExecuted(entry.active.actionId, result, System.currentTimeMillis()))
            }
        }
    }

    fun confirm() {
        val ticket = (mutableState.value as? SafeTestState.Active)?.ticketId ?: return
        confirm(ticket)
    }

    fun confirm(ticketId: String): Boolean = synchronized(stateLock) {
        val entry = registry.take(ticketId) ?: return@synchronized false
        safeTestTimer.confirm(ticketId)
        publish(SafeTestState.Confirmed(entry.active.actionId, System.currentTimeMillis()))
        true
    }

    fun cancel() = synchronized(stateLock) { publish(null) }
    fun reset() = cancel()

    private fun publish(event: SafeTestState?) {
        val active = registry.snapshot().values.map { it.active }.sortedBy { it.deadlineMillis }
        mutablePending.value = active
        mutableState.value = active.firstOrNull() ?: event ?: SafeTestState.Idle
    }

    companion object {
        const val DEFAULT_WINDOW_MILLIS = 5 * 60 * 1000L
        const val MAX_WINDOW_MILLIS = 24 * 60 * 60 * 1000L
    }
}
