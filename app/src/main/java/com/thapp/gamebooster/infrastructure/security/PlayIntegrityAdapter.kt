package com.thapp.gamebooster.infrastructure.security

import com.thapp.gamebooster.ads.bridge.PlayIntegritySdkBridge
import com.thapp.gamebooster.ads.security.PlayIntegrityResult
import com.thapp.gamebooster.ads.security.PlayIntegrityVerifier
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlayIntegrityAdapter @Inject constructor(
    private val sdk: PlayIntegritySdkBridge,
    private val verifier: PlayIntegrityVerifier,
) {
    suspend fun requestToken(requestHash: String): String =
        sdk.requestToken(requestHash)

    suspend fun verifyLocalDiagnostic(forceRefresh: Boolean = false): PlayIntegrityResult =
        verifier.verifyBasicIntegrity(forceRefresh)
}
