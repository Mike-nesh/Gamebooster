package com.thapp.gamebooster.engines.vpn.policy

import android.Manifest
import android.content.Context
import com.thapp.gamebooster.BuildConfig
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.SystemClock
import android.system.OsConstants
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.LegacySystemDnsResolverLab
import com.thapp.gamebooster.core.net.OneShotScopeLease
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.core.net.FlowQosClass
import com.thapp.gamebooster.core.net.UidBandwidthLimiter
import com.thapp.gamebooster.core.net.TcpPacketCodec
import com.thapp.gamebooster.core.net.UdpPacketCodec
import com.thapp.gamebooster.core.net.VpnAdmissionReason
import com.thapp.gamebooster.core.net.VpnFlowAdmission
import com.thapp.gamebooster.engines.whitelist.NeverOptimizeList
import com.thapp.gamebooster.session.profile.GameProfileRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton 

// Address formatting uses network-byte-order integer widths.
private const val IPV4_VERSION = 4
private const val IPV6_VERSION = 6
private const val IPV4_ADDRESS_BYTES = 4
private const val IPV6_ADDRESS_BYTES = 16
private const val IPV6_WORD_BYTES = 8
private const val BITS_PER_BYTE = 8


/**
 * Offline-preparable policy verifier. Never starts a VPN or any socket.
 *
 * A connected VPN must capture only scope.capturedPackages using
 * Builder.addAllowedApplication, then the caller may install that exact
 * immutable scope. If current OS owner or the UID's complete package set
 * cannot be verified, NO traffic is forwarded. THROTTLE requires
 * a limiter installed for the exact verified UID. Mixed native diagnostics
 * use this verifier only through the explicit Debug-only transport;
 * Release remains behind its external validation gates.
 */
@Singleton
class VpnForwardingPolicyVerifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val policyRepository: AppNetPolicyRepository,
    private val gameProfiles: GameProfileRepository,
    private val neverOptimize: NeverOptimizeList,
    private val ownerResolver: ConnectionOwnerResolver,
) {
    data class Scope(
        val revision: Long,
        val repositoryMutationRevision: Long,
        val capturedPackages: Set<String>,
        val admission: VpnFlowAdmission,
        val throttleRatesByUid: Map<Int, Int> = emptyMap(),
        val blockedPackages: Set<String> = emptySet(),
    )

    // Prevent a public Scope data-class copy from becoming an authority.
    // Only the last identity-pinned plan prepared by this verifier is valid.
    private val prepared = OneShotScopeLease<Scope>()
    private val installed = AtomicReference<Scope?>(null)
    /** A THROTTLE scope is never installed without its verified accounts. */
    private val installedLimiter = AtomicReference<UidBandwidthLimiter?>(null)

    /**
     * Create a candidate from the *persisted* policy, not UI state.
     * Shared UIDs are excluded in this first release of the verifier,
     * since one selected package could otherwise capture another package.
     */
    suspend fun prepareAllowOnlyScope(): Scope? =
        prepareScope(includeThrottle = false, includeBlock = false)

    /**
     * Preparation is NOT enabling the proxy. All THROTTLE candidates
     * require a verified package UID, a valid rate, and an installed
     * limiter in installHybridVerified() before traffic may pass.
     */
    suspend fun prepareAllowThrottleScope(): Scope? =
        prepareScope(includeThrottle = true, includeBlock = false)

    /** BLOCK + ALLOW + THROTTLE must share a single Android TUN. */
    suspend fun prepareMixedScope(): Scope? =
        prepareScope(includeThrottle = true, includeBlock = true)

    /**
     * Non-production lab: capture exactly three disposable, independently
     * verified UIDs and leave every other saved user policy outside the TUN.
     * Any missing, shared-UID or ineligible lab package rejects the attempt.
     */
    suspend fun prepareMixedDisposableLabScope(packages: Set<String>): Scope? {
        val expected = setOf(
            "com.thapp.gamebooster.vpnprobe",
            "com.thapp.gamebooster.vpnprobe.laballow",
            "com.thapp.gamebooster.vpnprobe.labblock",
        )
        if (!BuildConfig.DEBUG || packages != expected) return null
        return prepareScope(
            includeThrottle = true,
            includeBlock = true,
            exactDebugPackages = expected,
        )
    }

    /** Capture ONLY the selected ALLOW/THROTTLE app for an opt-in debug run.
     * Other saved policies remain untouched and outside this Android TUN. */
    suspend fun prepareSingleDebugScope(packageName: String): Scope? =
        if (AppNetRule.isValidPackage(packageName))
            prepareScope(includeThrottle = true, includeBlock = false,
                singleDebugPackage = packageName)
        else null

    private suspend fun prepareScope(
        includeThrottle: Boolean,
        includeBlock: Boolean,
        singleDebugPackage: String? = null,
        exactDebugPackages: Set<String>? = null,
    ): Scope? {
        prepared.revoke()
        val mutationBefore = policyRepository.currentMutationRevision()
        val policies = policyRepository.snapshot()
        val excludedPackages = gameProfiles.allProfiles()
            .mapTo(hashSetOf()) { it.packageName }
            .also { it.add(context.packageName) }
        val pm = context.packageManager
        val allowCandidates = policies.values
            .filter {
                it.policy == AppNetPolicy.ALLOW ||
                    (includeBlock && it.policy == AppNetPolicy.BLOCK) ||
                    (includeThrottle && it.policy == AppNetPolicy.THROTTLE &&
                        it.limitBytesPerSecond?.let { rate ->
                            rate in UidBandwidthLimiter.MIN_RATE..
                                UidBandwidthLimiter.MAX_RATE
                        } == true)
            }
            .map { it.packageName }
            .filter { singleDebugPackage == null || it == singleDebugPackage }
            .filter { exactDebugPackages == null || it in exactDebugPackages }
            .filter { it !in excludedPackages && !neverOptimize.isExempt(it) }
            .filter { AppNetRule.isValidPackage(it) }
            .toSet()
        // Never silently omit a configured app because its ordinal exceeded
        // a fixed cap: all captured policy packages must be accounted for.
        if (allowCandidates.isEmpty() ||
            allowCandidates.size > MAX_CAPTURE_PACKAGES) return null

        val ownerGroups = linkedMapOf<Int, Set<String>>()
        val captured = linkedSetOf<String>()
        val throttleRates = linkedMapOf<Int, Int>()
        val blocked = linkedSetOf<String>()
        for (pkg in allowCandidates.sorted()) {
            val uid = try {
                @Suppress("DEPRECATION")
                val appInfo = pm.getApplicationInfo(pkg, 0)
                // Never capture a system or updated-system package even if
                // its UID happens to be in the application UID range.
                if (appInfo.flags and
                    (ApplicationInfo.FLAG_SYSTEM or
                        ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0) continue
                appInfo.uid
            } catch (_: PackageManager.NameNotFoundException) {
                continue
            } catch (_: SecurityException) {
                continue
            }
            if (uid < VpnFlowAdmission.FIRST_APPLICATION_UID) continue
            // Do not let a package without INTERNET form an outbound scope.
            if (pm.checkPermission(Manifest.permission.INTERNET, pkg) !=
                PackageManager.PERMISSION_GRANTED) continue
            val group = runCatching {
                pm.getPackagesForUid(uid)?.toSet()
            }.getOrNull() ?: continue
            // Conservative: no shared UID forwarding until verified
            // cross-package routing/isolation is implemented and tested.
            if (group.size != 1 || group.single() != pkg) continue
            if (group.any { it in excludedPackages || neverOptimize.isExempt(it) })
                continue
            val rule = policies[pkg] ?: continue
            if (rule.policy != AppNetPolicy.ALLOW &&
                (rule.policy != AppNetPolicy.BLOCK || !includeBlock) &&
                (rule.policy != AppNetPolicy.THROTTLE || !includeThrottle))
                continue
            if (rule.policy == AppNetPolicy.THROTTLE) {
                val rate = rule.limitBytesPerSecond ?: continue
                if (rate !in UidBandwidthLimiter.MIN_RATE..
                        UidBandwidthLimiter.MAX_RATE) continue
                throttleRates[uid] = rate
            }
            if (rule.policy == AppNetPolicy.BLOCK) blocked.add(pkg)
            ownerGroups[uid] = group
            captured.add(pkg)
        }
        if (captured.isEmpty() ||
            (singleDebugPackage != null &&
                captured != setOf(singleDebugPackage)) ||
            (exactDebugPackages != null && captured != exactDebugPackages) ||
            mutationBefore != policyRepository.currentMutationRevision()) return null
        if (includeBlock) {
            // A mixed VPN replaces the entire active Android per-app
            // allowlist. Never let a previously BLOCKed or THROTTLEd
            // package fall outside this TUN just because owner lookup
            // failed, a shared UID was ambiguous, or its quota was bad.
            // Fail the WHOLE transition, preserving the old BLOCK mode.
            val requested = policies.values.asSequence()
                .filter { it.policy != AppNetPolicy.BYPASS }
                .map { it.packageName }
                .filter { it !in excludedPackages &&
                    !neverOptimize.isExempt(it) }
                .filter { exactDebugPackages == null || it in exactDebugPackages }
                .toSet()
            if (captured != requested) return null
        }

        val revision = SystemClock.elapsedRealtimeNanos().coerceAtLeast(0L)
        val admission = VpnFlowAdmission(
            revision = revision,
            capturedPackages = captured,
            policies = policies.mapValues { it.value.policy },
            protectedPackages = excludedPackages,
            packagesByUid = ownerGroups,
            verifiedThrottleUids = throttleRates.keys,
        )
        // Public Scope fields are read-only *at runtime*, not merely
        // Kotlin List/Set interfaces wrapping mutable hash collections.
        // Even a forged MutableMap cast cannot alter a prepared plan.
        return Scope(
            revision, mutationBefore,
            Collections.unmodifiableSet(LinkedHashSet(captured)),
            admission,
            throttleRatesByUid = Collections.unmodifiableMap(
                LinkedHashMap(throttleRates),
            ),
            blockedPackages = Collections.unmodifiableSet(LinkedHashSet(blocked)),
        ).also(prepared::publish)
    }

    /**
     * Installs a candidate ONLY if a separate full-transport lifecycle
     * controller already verified that the actual Builder allowlist equals
     * scope.capturedPackages. This method never modifies VPN routing.
     */
    @Synchronized
    fun installVerified(
        scope: Scope,
        actualVpnAllowedPackages: Set<String>,
        fullTransportReady: Boolean,
    ): Boolean {
        // Caller supplies the exact list used in an established Builder;
        // this cannot be inferred from a prospective policy document.
        if (!fullTransportReady ||
            scope.throttleRatesByUid.isNotEmpty() ||
            scope.blockedPackages.isNotEmpty() ||
            scope.repositoryMutationRevision !=
                policyRepository.currentMutationRevision() ||
            scope.revision != scope.admission.revision ||
            scope.capturedPackages.isEmpty() ||
            scope.capturedPackages != actualVpnAllowedPackages
        ) return false
        // There can be only one active VPN-owned forwarding policy.
        // A second coordinator may not overwrite another session's scope.
        if (!prepared.consume(scope)) return false
        if (!installed.compareAndSet(null, scope)) return false
        installedLimiter.set(null)
        ownerResolver.clear()
        return true
    }

    /**
     * The only installation path for a mixed ALLOW/THROTTLE scope.
     * Both policy and exact Builder allowlist are checked again at
     * installation time. The UID accounts are created BEFORE publishing
     * the scope, so an admitted packet never sees an absent quota.
     * Nothing here starts a VPN; readiness remains false by default.
     */
    @Synchronized
    fun installHybridVerified(
        scope: Scope,
        actualVpnAllowedPackages: Set<String>,
        fullTransportReady: Boolean,
        limiter: UidBandwidthLimiter,
    ): Boolean {
        if (!fullTransportReady || installed.get() != null ||
            scope.repositoryMutationRevision !=
                policyRepository.currentMutationRevision() ||
            scope.revision != scope.admission.revision ||
            scope.capturedPackages.isEmpty() ||
            scope.capturedPackages != actualVpnAllowedPackages ||
            scope.throttleRatesByUid.size > UidBandwidthLimiter.MAX_UIDS)
            return false
        if (!prepared.consume(scope)) return false
        limiter.clear()
        for ((uid, rate) in scope.throttleRatesByUid) {
            if (!limiter.configure(uid, rate)) {
                limiter.clear()
                return false
            }
        }
        // A policy edit during configuration must fail closed.
        if (scope.repositoryMutationRevision !=
                policyRepository.currentMutationRevision() ||
            !installed.compareAndSet(null, scope)) {
            limiter.clear()
            return false
        }
        installedLimiter.set(limiter)
        ownerResolver.clear()
        return true
    }

    /** Called on policy change, VPN revoke, or session end. */
    @Synchronized
    fun revoke() {
        prepared.revoke()
        installed.set(null)
        installedLimiter.getAndSet(null)?.clear()
        ownerResolver.clear()
    }

    @Synchronized
    fun revokeIfRevision(expectedRevision: Long) {
        val previous = installed.get() ?: return
        if (previous.revision == expectedRevision &&
            installed.compareAndSet(previous, null)) {
            installedLimiter.getAndSet(null)?.clear()
            ownerResolver.clear()
        }
    }

    fun currentRevision(): Long? = installed.get()?.revision

    /** Used during Builder assembly before publishing an installed scope. */
    fun currentMutationRevisionMatches(scope: Scope): Boolean =
        scope.repositoryMutationRevision ==
            policyRepository.currentMutationRevision()

    /**
     * The scope generation alone is not sufficient. Live DataStore policy
     * edits revoke permission even if no new scope has yet been installed.
     * This inexpensive read is used by the active reader and watchdog.
     */
    fun isScopeStillCurrent(expectedRevision: Long): Boolean {
        val scope = installed.get() ?: return false
        return scope.revision == expectedRevision &&
            scope.repositoryMutationRevision ==
                policyRepository.currentMutationRevision() &&
            installed.get() === scope
    }

    fun permitTcp(
        key: TcpPacketCodec.FlowKey,
        transportReady: Boolean,
        expectedRevision: Long,
    ): Boolean = classifyTcp(key, transportReady, expectedRevision).let {
        it == FlowQosClass.Unmetered || it is FlowQosClass.Limited
    }

    fun classifyTcp(
        key: TcpPacketCodec.FlowKey,
        transportReady: Boolean,
        expectedRevision: Long,
    ): FlowQosClass = authorize(
        version = key.version,
        sourceHigh = key.sourceHigh,
        sourceLow = key.sourceLow,
        destinationHigh = key.destinationHigh,
        destinationLow = key.destinationLow,
        sourcePort = key.sourcePort,
        destinationPort = key.destinationPort,
        protocol = OsConstants.IPPROTO_TCP,
        transportReady = transportReady,
        expectedRevision = expectedRevision,
    )

    fun permitUdp(
        key: UdpPacketCodec.FlowKey,
        transportReady: Boolean,
        expectedRevision: Long,
    ): Boolean = classifyUdp(key, transportReady, expectedRevision).let {
        it == FlowQosClass.Unmetered || it is FlowQosClass.Limited
    }

    fun classifyUdp(
        key: UdpPacketCodec.FlowKey,
        transportReady: Boolean,
        expectedRevision: Long,
        // Only nonempty in the exact single-app Android 7-9 DEBUG lab.
        legacyDnsServers: Set<InetAddress> = emptySet(),
    ): FlowQosClass = authorize(
        version = key.version,
        sourceHigh = key.sourceHigh,
        sourceLow = key.sourceLow,
        destinationHigh = key.destinationHigh,
        destinationLow = key.destinationLow,
        sourcePort = key.sourcePort,
        destinationPort = key.destinationPort,
        protocol = OsConstants.IPPROTO_UDP,
        transportReady = transportReady,
        expectedRevision = expectedRevision,
        legacyDnsServers = legacyDnsServers,
    )

    @Suppress(
        "ComplexMethod",
        "CyclomaticComplexMethod",
        "LongMethod",
        "LongParameterList",
        "MagicNumber",
        "ReturnCount",
    )
    private fun authorize(
        version: Int,
        sourceHigh: Long,
        sourceLow: Long,
        destinationHigh: Long,
        destinationLow: Long,
        sourcePort: Int,
        destinationPort: Int,
        protocol: Int,
        transportReady: Boolean,
        expectedRevision: Long,
        legacyDnsServers: Set<InetAddress> = emptySet(),
    ): FlowQosClass {
        if (!transportReady || version != IPV4_VERSION && version != IPV6_VERSION)
            return FlowQosClass.Denied
        val scope = installed.get() ?: return FlowQosClass.Denied
        if (scope.revision != expectedRevision ||
            scope.repositoryMutationRevision !=
                policyRepository.currentMutationRevision())
            return FlowQosClass.Denied
        val source = address(version, sourceHigh, sourceLow)
            ?: return FlowQosClass.Denied
        val destination = address(version, destinationHigh, destinationLow)
            ?: return FlowQosClass.Denied
        val flow = NetFlowKey(protocol, source, sourcePort, destination, destinationPort)
        val observedUid = ownerResolver.resolve(flow)
        // getConnectionOwnerUid() can return INVALID_UID on some OEMs after
        // the handshake. Only a single-app, non-shared, OS-enforced Builder
        // allowlist can identify all packets by its one pinned UID. Mixed
        // sessions still require a separately OS-resolved UID per flow.
        // A RESOLVED but different UID never falls back to the singleton.
        val pinnedUid = scope.admission.singletonCapturedUid()
        val legacyDnsLab = LegacySystemDnsResolverLab.mayAttributeToCapturedApp(
            debugBuild = BuildConfig.DEBUG,
            androidSdk = android.os.Build.VERSION.SDK_INT,
            capturedPackages = scope.capturedPackages,
            blockedPackages = scope.blockedPackages,
            observedUid = observedUid,
            pinnedApplicationUid = pinnedUid,
            protocol = protocol,
            destinationPort = destinationPort,
            destination = destination,
            verifiedUnderlayDns = legacyDnsServers,
            transportReady = transportReady,
            policyRevisionCurrent = installed.get() === scope,
        )
        val uid = when {
            legacyDnsLab -> pinnedUid
            observedUid != null -> observedUid
            else -> pinnedUid
        } ?: return FlowQosClass.Denied
        if (legacyDnsLab && BuildConfig.DEBUG) {
            android.util.Log.i("GBVpnPolicyLab", "legacy-system-dns-proxy-lab accepted")
        }
        if (uid < VpnFlowAdmission.FIRST_APPLICATION_UID) {
            if (BuildConfig.DEBUG &&
                android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) {
                android.util.Log.w("GBVpnPolicyLab",
                    "reject reason=SYSTEM_UID protocol=" +
                        (if (protocol == OsConstants.IPPROTO_UDP) "UDP" else "TCP") +
                        " isDns=${destinationPort == 53}")
            }
            return FlowQosClass.Denied
        }
        val current = try {
            context.packageManager.getPackagesForUid(uid)?.toSet()
        } catch (_: SecurityException) {
            null
        } catch (_: RuntimeException) {
            null
        }
        val admission = scope.admission.decide(
            ownerUid = uid,
            currentPackagesForUid = current,
            expectedRevision = expectedRevision,
            transportReady = installed.get() === scope,
        )
        val decision = when (admission) {
            VpnAdmissionReason.BLOCK_BY_POLICY ->
                if (current != null && current.all { it in scope.blockedPackages } &&
                    installed.get() === scope) FlowQosClass.Blocked
                else FlowQosClass.Denied
            VpnAdmissionReason.ACCEPT_ALLOW -> FlowQosClass.Unmetered
            VpnAdmissionReason.ACCEPT_THROTTLE -> {
                // Never grant a THROTTLE flow without an active bucket
                // for the SAME OS-confirmed UID and this same revision.
                if (scope.throttleRatesByUid[uid] != null &&
                    installedLimiter.get()?.hasLimit(uid) == true &&
                    installed.get() === scope) FlowQosClass.Limited(uid)
                else FlowQosClass.Denied
            }
            else -> FlowQosClass.Denied
        }
        // DEBUG-only legacy diagnostics: no IP, hostname, port number, UID,
        // package name, packet bytes or credentials are emitted.
        if (BuildConfig.DEBUG &&
            android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q &&
            decision == FlowQosClass.Denied) {
            val pinned = scope.admission.singletonCapturedUid()
            android.util.Log.w("GBVpnPolicyLab",
                "reject reason=${admission.name} protocol=" +
                    (if (protocol == OsConstants.IPPROTO_UDP) "UDP" else "TCP") +
                    " isDns=${destinationPort == 53}" +
                    " owner=" + when {
                        observedUid == null -> "not-observed"
                        observedUid == pinned -> "pinned"
                        else -> "different"
                    } +
                    " packageSetVerified=${current != null}")
        }
        return decision
    }

    private fun address(version: Int, high: Long, low: Long): InetAddress? {
        if (version != IPV4_VERSION && version != IPV6_VERSION) return null
        val result = ByteArray(if (version == IPV4_VERSION) IPV4_ADDRESS_BYTES else IPV6_ADDRESS_BYTES)
        if (version == IPV4_VERSION) putLong(result, 0, low, IPV4_ADDRESS_BYTES)
        else {
            putLong(result, 0, high, IPV6_WORD_BYTES)
            putLong(result, IPV6_WORD_BYTES, low, IPV6_WORD_BYTES)
        }
        return runCatching { InetAddress.getByAddress(result) }.getOrNull()
    }

    private fun putLong(out: ByteArray, start: Int, value: Long, size: Int) {
        for (i in 0 until size) {
            out[start + i] = (value ushr ((size - i - 1) * BITS_PER_BYTE)).toByte()
        }
    }

    private companion object {
        const val MAX_CAPTURE_PACKAGES = 256
    }
}
