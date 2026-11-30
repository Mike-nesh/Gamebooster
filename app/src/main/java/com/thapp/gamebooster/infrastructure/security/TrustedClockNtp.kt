package com.thapp.gamebooster.infrastructure.security

import com.thapp.gamebooster.core.time.NtpSyncResult
import com.thapp.gamebooster.core.time.TrustedClock
import com.thapp.gamebooster.core.time.TrustedTimeReading
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TrustedClockNtp @Inject constructor(
    private val trustedClock: TrustedClock,
) {
    suspend fun synchronize(): NtpSyncResult = trustedClock.synchronize()

    suspend fun nowTrustedOrSync(): TrustedTimeReading = trustedClock.nowTrustedOrSync()

    fun readNow(): TrustedTimeReading = trustedClock.readNow()
}
