package com.thapp.gamebooster.infrastructure.security

import android.content.Context
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ads.security.AppTamperReport
import com.thapp.gamebooster.ads.security.HostsVerificationResult
import com.thapp.gamebooster.ads.security.HostsVerifier
import com.thapp.gamebooster.ads.security.InstallerChecker
import com.thapp.gamebooster.ads.security.IntegrityVerdict
import com.thapp.gamebooster.ads.security.SignatureVerifier
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.time.ClockTrustSource
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs
import kotlinx.coroutines.withContext

@Singleton
class TamperGuard @Inject constructor(
    @ApplicationContext private val context: Context,
    private val installerChecker: InstallerChecker,
    private val signatureVerifier: SignatureVerifier,
    private val playIntegrityAdapter: PlayIntegrityAdapter,
    private val hostsVerifier: HostsVerifier,
    private val trustedClock: TrustedClockNtp,
    private val instrumentation: ProcessInstrumentationDetector,
    private val dispatcherProvider: DispatcherProvider,
) {
    suspend fun evaluate(
        syncClockIfNeeded: Boolean = true,
        checkHosts: Boolean = true,
        forceRefresh: Boolean = false,
    ): AppTamperReport = withContext(dispatcherProvider.io) {
        val timeReading = if (syncClockIfNeeded)
            trustedClock.nowTrustedOrSync()
        else trustedClock.readNow()

        val driftExceeded = timeReading.source == ClockTrustSource.NTP_ANCHORED &&
            abs(timeReading.systemClockDriftMillis) > VIP_MAX_CLOCK_DRIFT_MILLIS
        val clockTampered = timeReading.isClockTampered || driftExceeded
        val clockOk = timeReading.source == ClockTrustSource.NTP_ANCHORED && !clockTampered

        val installer = installerChecker.check()
        val signature = signatureVerifier.verify(forceRefresh = forceRefresh)
        val basicIntegrity = playIntegrityAdapter.verifyLocalDiagnostic(forceRefresh)
        val hosts = if (checkHosts) {
            hostsVerifier.verify(forceRefresh = forceRefresh)
        } else {
            HostsVerificationResult(
                hostsReadable = true,
                adDomainsBlocked = false,
                blockedDomains = emptyList(),
                evaluatedAtMillis = System.currentTimeMillis(),
                details = context.getString(R.string.storage_message_skipped_during_this_check_118),
            )
        }

        val instrumentationDetected = instrumentation.isDebuggerOrInstrumentationDetected()
        val signatureOk = signature.hasValidSignature
        val basicOk = basicIntegrity.passesBasicCheck
        val hostsClean = !hosts.adDomainsBlocked
        val installerOk = installer.isTrustedForCurrentBuild

        val verdict = TamperVerdictPolicy.evaluate(
            signatureValid = signatureOk,
            basicIntegrityVerified = basicOk,
            hostsClean = hostsClean,
            clockTrusted = clockOk,
            clockTampered = clockTampered,
        )

        val reasons = buildList {
            if (!signatureOk) add(signature.details)
            if (!basicOk) add(basicIntegrity.details)
            if (!hostsClean) add(hosts.details)
            if (!clockOk) {
                if (clockTampered) {
                    add(context.getString(R.string
                        .storage_message_clock_discrepancy_detected_more_than_5_minutes_from_ntp_119))
                } else {
                    add(context.getString(R.string
                        .storage_message_the_ntp_clock_has_not_synced_yet_connect_to_the_interne_120))
                }
            }
            if (!installerOk) add(installer.details)
            if (instrumentationDetected) {
                add(context.getString(R.string
                    .storage_message_a_debugger_or_instrumentation_is_attached_to_the_proces_121))
            }
            if (verdict == IntegrityVerdict.OK) {
                add(context.getString(R.string
                    .storage_message_app_integrity_verified_original_apk_clean_hosts_file_an_122))
            }
        }

        AppTamperReport(
            verdict = verdict,
            isUntampered = signatureOk && basicOk && !clockTampered,
            canGrantVipReward = verdict == IntegrityVerdict.OK,
            isSignatureValid = signatureOk,
            isInstallerTrusted = installerOk,
            isBasicIntegrityMet = basicOk,
            isClockTrusted = clockOk,
            isClockTampered = clockTampered,
            isHostsClean = if (checkHosts && hosts.hostsReadable) hostsClean else null,
            blockedHostsDomains = hosts.blockedDomains,
            debuggerOrFridaDetected = instrumentationDetected,
            evaluatedAtMillis = timeReading.timeMillis,
            summary = reasons.joinToString(" "),
        )
    }

    companion object {
        const val VIP_MAX_CLOCK_DRIFT_MILLIS = 5L * 60L * 1000L
    }
}
