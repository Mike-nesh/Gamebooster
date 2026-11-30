package com.thapp.gamebooster.engines.vpn.policy

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import com.thapp.gamebooster.core.net.VpnTransportReadiness
import com.thapp.gamebooster.engines.whitelist.NeverOptimizeList
import com.thapp.gamebooster.session.profile.GameProfileRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Prepares a PROSPECTIVE THROTTLE budget from durable DataStore rules.
 *
 * Android's app-scoped VPN will capture all protocols of each selected
 * package. This planner DOES NOT configure VpnService.Builder, authenticate
 * the owner UID of any packet, start a proxy or turn on THROTTLE.
 *
 * Shared UID and partially visible package identities are rejected.
 * A future policy verifier must bind the same UID to each TCP/UDP flow
 * and validate the exact established allowlist before using Limited(uid).
 */
@Singleton
class ThrottleBudgetPlanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val rules: AppNetPolicyRepository,
    private val games: GameProfileRepository,
    private val exclusions: NeverOptimizeList,
) {
    data class Candidate(
        val mutationRevision: Long,
        val capturedPackages: Set<String>,
        val bytesPerSecondByUid: Map<Int, Int>,
    )

    suspend fun prepareCandidate(): Candidate? {
        val atStart = rules.currentMutationRevision()
        val stored = rules.snapshot()
        val protectedPackages = games.allProfiles()
            .mapTo(hashSetOf()) { it.packageName }
            .also { it.add(context.packageName) }
        val selected = linkedSetOf<String>()
        val rates = linkedMapOf<Int, Int>()
        val packageManager = context.packageManager

        val candidates = stored.values
            .asSequence()
            .filter { it.policy == AppNetPolicy.THROTTLE }
            .filter { AppNetRule.isValidPackage(it.packageName) }
            .filter {
                it.packageName !in protectedPackages &&
                    !exclusions.isExempt(it.packageName)
            }
            .sortedBy { it.packageName }
            .take(MAX_CANDIDATES)
            .toList()

        for (rule in candidates) {
            val rate = rule.limitBytesPerSecond ?: continue
            if (rate !in UidBandwidthLimiter.MIN_RATE..
                    UidBandwidthLimiter.MAX_RATE) continue
            val info = try {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(rule.packageName, 0)
            } catch (_: PackageManager.NameNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
            val uid = info.uid
            if (uid < UidBandwidthLimiter.FIRST_APP_UID ||
                packageManager.checkPermission(
                    Manifest.permission.INTERNET, rule.packageName,
                ) != PackageManager.PERMISSION_GRANTED) continue
            val owners = runCatching {
                packageManager.getPackagesForUid(uid)?.toSet()
            }.getOrNull() ?: continue
            // We do not take the first package of a shared UID.
            if (owners != setOf(rule.packageName)) continue
            if (owners.any {
                    it in protectedPackages || exclusions.isExempt(it)
                }) continue
            selected.add(rule.packageName)
            rates[uid] = rate
        }
        if (selected.isEmpty() ||
            atStart != rules.currentMutationRevision()) return null
        return Candidate(atStart, selected.toSet(), rates.toMap())
    }

    /**
     * Populate budget accounts ONLY for a separately verified,
     * instrumented, exact-allowlist transport. Creating these accounts
     * does NOT grant flow permission. On failure, purge all quotas.
     */
    fun installBudgets(
        candidate: Candidate,
        exactEstablishedAllowlist: Set<String>,
        readiness: VpnTransportReadiness,
        limiter: UidBandwidthLimiter,
    ): Boolean {
        // Budget preparation happens before any forwarding session.
        // A rejected/replaced plan must never retain earlier UID credit.
        limiter.clear()
        if (!readiness.canForwardNetworkTraffic ||
            candidate.mutationRevision != rules.currentMutationRevision() ||
            candidate.capturedPackages != exactEstablishedAllowlist ||
            candidate.capturedPackages.isEmpty() ||
            candidate.bytesPerSecondByUid.size != candidate.capturedPackages.size ||
            candidate.bytesPerSecondByUid.size > MAX_CANDIDATES) {
            return false
        }
        limiter.clear()
        for ((uid, rate) in candidate.bytesPerSecondByUid) {
            if (!limiter.configure(uid, rate)) {
                limiter.clear()
                return false
            }
        }
        return true
    }

    private companion object {
        const val MAX_CANDIDATES = 128
    }
}
