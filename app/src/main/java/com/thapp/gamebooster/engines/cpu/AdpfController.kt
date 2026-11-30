package com.thapp.gamebooster.engines.cpu

import com.thapp.gamebooster.infrastructure.system_apis.AdpfHintSessionAdapter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AdpfController @Inject constructor(
    private val adapter: AdpfHintSessionAdapter,
) {
    val isSupported: Boolean get() = adapter.isSupported

    val isSessionActive: Boolean get() = adapter.isSessionActive

    fun createSession(tids: IntArray, targetDurationNanos: Long): Boolean =
        adapter.createSession(tids, targetDurationNanos)

    fun reportActualWorkDuration(actualDurationNanos: Long) {
        adapter.reportActualWorkDuration(actualDurationNanos)
    }

    fun updateTargetWorkDuration(targetDurationNanos: Long) {
        adapter.updateTargetDuration(targetDurationNanos)
    }

    fun closeSession() {
        adapter.closeSession()
    }
}
