package com.thapp.gamebooster.ads.security

import com.thapp.gamebooster.R

import com.thapp.gamebooster.ads.bridge.PlayIntegritySdkBridge
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class BasicIntegrityStatus {
    MEETS_BASIC_INTEGRITY,
    SDK_NOT_INCLUDED,
    PLAY_SERVICES_UNAVAILABLE,
    SERVER_VERIFICATION_REQUIRED,
    FAILED_VERIFICATION,
}

data class PlayIntegrityResult(
    val status: BasicIntegrityStatus,
    val passesBasicCheck: Boolean,
    val evaluatedAtMillis: Long,
    val details: String,
)

@Singleton
class PlayIntegrityVerifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val signatureVerifier: SignatureVerifier,
    private val playIntegritySdkBridge: PlayIntegritySdkBridge,
    private val dispatcherProvider: DispatcherProvider,
) {
    private val mutex = Mutex()
    @Volatile private var cachedResult: PlayIntegrityResult? = null

    suspend fun verifyBasicIntegrity(forceRefresh: Boolean = false): PlayIntegrityResult =
        withContext(dispatcherProvider.io) {
            mutex.withLock {
                val now = System.currentTimeMillis()
                cachedResult?.let {
                    if (!forceRefresh && (now - it.evaluatedAtMillis) in 0 until CACHE_TTL_MILLIS) {
                        return@withLock it
                    }
                }
                val signature = signatureVerifier.verify(forceRefresh)
                val status = when {
                    !signature.hasValidSignature -> BasicIntegrityStatus.FAILED_VERIFICATION
                    !playIntegritySdkBridge.isSdkAvailable -> BasicIntegrityStatus.SDK_NOT_INCLUDED
                    else -> BasicIntegrityStatus.SERVER_VERIFICATION_REQUIRED
                }

                PlayIntegrityResult(
                    status = status,
                    passesBasicCheck = false,
                    evaluatedAtMillis = now,
                    details = if (!signature.hasValidSignature) signature.details else
                        context.getString(R.string
                            .device_message_this_local_diagnostic_cannot_validate_play_integrity_to_71) +
                            context.getString(R.string
                                .device_message_rewardbackend_verifies_reward_verdicts_on_the_server_lo_72),
                ).also { cachedResult = it }
            }
        }

    companion object {
        const val CACHE_TTL_MILLIS = 24L * 60L * 60L * 1000L
    }
}
