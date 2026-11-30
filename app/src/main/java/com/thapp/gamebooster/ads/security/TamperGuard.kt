package com.thapp.gamebooster.ads.security

import com.thapp.gamebooster.infrastructure.security.TamperGuard as InfrastructureTamperGuard
import javax.inject.Inject
import javax.inject.Singleton

typealias TamperReport = AppTamperReport

@Singleton
class TamperGuard @Inject constructor(
    private val guard: InfrastructureTamperGuard,
) {
    suspend fun evaluate(
        syncClockIfNeeded: Boolean = true,
        checkHosts: Boolean = true,
        forceRefresh: Boolean = false,
    ): AppTamperReport = guard.evaluate(syncClockIfNeeded, checkHosts, forceRefresh)

    companion object {
        const val VIP_MAX_CLOCK_DRIFT_MILLIS = InfrastructureTamperGuard.VIP_MAX_CLOCK_DRIFT_MILLIS
    }
}
