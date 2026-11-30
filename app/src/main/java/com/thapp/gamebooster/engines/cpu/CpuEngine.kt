package com.thapp.gamebooster.engines.cpu

import javax.inject.Inject
import javax.inject.Singleton

data class CpuPerformanceReport(
    val adpfSupported: Boolean,
    val sessionActive: Boolean
)

@Singleton
class CpuEngine @Inject constructor(
    private val adpfController: AdpfController
) {
    fun getStatus(): CpuPerformanceReport {
        return CpuPerformanceReport(
            adpfSupported = adpfController.isSupported,
            sessionActive = adpfController.isSessionActive
        )
    }

    fun optimizeForGame(
        tids: IntArray,
        targetFps: Int
    ): Boolean {
        if (!adpfController.isSupported) return false
        if (tids.isEmpty()) return false
        if (targetFps <= 0) return false

        val targetDurationNanos = 1_000_000_000L / targetFps
        return adpfController.createSession(
            tids = tids,
            targetDurationNanos = targetDurationNanos
        )
    }

    fun reportFrame(actualDurationNanos: Long) {
        adpfController.reportActualWorkDuration(actualDurationNanos)
    }

    fun updateTargetFps(targetFps: Int): Boolean {
        if (!adpfController.isSessionActive) return false
        if (targetFps <= 0) return false

        val targetDurationNanos = 1_000_000_000L / targetFps
        adpfController.updateTargetWorkDuration(targetDurationNanos)
        return true
    }

    fun restore() {
        adpfController.closeSession()
    }
}
