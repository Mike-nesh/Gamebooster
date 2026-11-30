package com.thapp.gamebooster.session

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class SessionDebouncer(
    private val coroutineScope: CoroutineScope,
    private val delayMillis: Long = DEFAULT_DELAY_MILLIS,
) {

    private var pendingJob: Job? = null

    fun schedule(
        onDelayFinished: () -> Unit,
    ) {
        pendingJob?.cancel()

        pendingJob = coroutineScope.launch {
            delay(delayMillis)
            onDelayFinished()
        }
    }

    fun cancel() {
        pendingJob?.cancel()
        pendingJob = null
    }

    fun isPending(): Boolean {
        return pendingJob?.isActive == true
    }

    private companion object {
        const val DEFAULT_DELAY_MILLIS = 7_000L
    }
}
