package com.thapp.gamebooster.engines.safetest

import com.thapp.gamebooster.presentation.AppStrings
import com.thapp.gamebooster.R

import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Singleton
class SafeTestTimer @Inject constructor(private val strings: AppStrings, dispatcherProvider: DispatcherProvider) {
    private val scope = CoroutineScope(SupervisorJob() + dispatcherProvider.default)
    private val lock = Any()
    private val jobs = linkedMapOf<String, Job>()

    fun scheduleRollback(ticketId: String, timeoutMillis: Long, onElapsed: () -> Unit) {
        require(ticketId.isNotBlank())
        require(timeoutMillis > 0L)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            delay(timeoutMillis)
            val claimed = synchronized(lock) { jobs.remove(ticketId) != null }
            if (claimed) onElapsed()
        }
        synchronized(lock) {
            check(ticketId !in jobs) { strings.get(R.string.lowlevel_message_a_pending_timer_cannot_be_replaced_29) }
            jobs[ticketId] = job
        }
        job.start()
    }

    fun scheduleRollback(timeoutMillis: Long, onElapsed: () -> Unit) {
        scheduleRollback(UUID.randomUUID().toString(), timeoutMillis, onElapsed)
    }

    fun confirm(ticketId: String): Boolean = cancel(ticketId)

    fun cancel(ticketId: String): Boolean {
        val job = synchronized(lock) { jobs.remove(ticketId) } ?: return false
        job.cancel()
        return true
    }

    fun confirm() { latestTicket()?.let { confirm(it) } }
    fun cancel() { latestTicket()?.let { cancel(it) } }
    fun isPending(): Boolean = synchronized(lock) { jobs.isNotEmpty() }
    fun isPending(ticketId: String): Boolean = synchronized(lock) { ticketId in jobs }
    private fun latestTicket(): String? = synchronized(lock) { jobs.keys.lastOrNull() }
}
