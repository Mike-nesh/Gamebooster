package com.thapp.gamebooster.core.net

/**
 * Portable, deterministic admission policy for a future TCP/UDP VPN proxy.
 *
 * Android associates sockets with UID, not package: multiple packages can
 * share one UID. Never attribute such flows to the first matching package.
 *
 * The caller must supply a fresh OS-confirmed UID, an OS-confirmed complete
 * package set for that UID, an immutable package-policy snapshot and the
 * exact set of packages captured by VpnService.Builder.
 */
enum class VpnAdmissionReason {
    ACCEPT_ALLOW,
    /** Only when the same UID has an installed, verified rate account. */
    ACCEPT_THROTTLE,
    /** Explicit user BLOCK for this exact OS-confirmed app UID. */
    BLOCK_BY_POLICY,
    TRANSPORT_NOT_READY,
    POLICY_REVISION_CHANGED,
    UNRESOLVED_UID,
    SYSTEM_UID,
    OWNERSHIP_NOT_VERIFIED,
    PACKAGE_SET_CHANGED,
    PACKAGE_NOT_CAPTURED,
    PROTECTED_PACKAGE,
    POLICY_NOT_ALLOW,
}

/** Immutable after creation; use defensive copies when constructing it. */
class VpnFlowAdmission(
    val revision: Long,
    capturedPackages: Set<String>,
    policies: Map<String, AppNetPolicy>,
    protectedPackages: Set<String>,
    packagesByUid: Map<Int, Set<String>>,
    verifiedThrottleUids: Set<Int> = emptySet(),
) {
    private val throttleUids = verifiedThrottleUids.toSet()
    private val captured = capturedPackages.toSet()
    private val policyByPackage = policies.toMap()
    private val excludedPackages = protectedPackages.toSet()
    private val ownerGroups = packagesByUid.mapValues { (_, names) -> names.toSet() }

    init {
        require(revision >= 0)
        require(captured.size in 1..512)
        require(captured.all { AppNetRule.isValidPackage(it) })
        require(policyByPackage.keys.all { AppNetRule.isValidPackage(it) })
        require(excludedPackages.all { AppNetRule.isValidPackage(it) })
        require(ownerGroups.keys.all { it >= FIRST_APPLICATION_UID })
        require(throttleUids.all { it in ownerGroups && it >= FIRST_APPLICATION_UID })
        require(ownerGroups.values.all { it.isNotEmpty() && it.all { pkg -> AppNetRule.isValidPackage(pkg) } })
    }

    /**
     * Only explicit ALLOW is forwardable by default. THROTTLE can
     * become eligible ONLY when the verified limiter has an installed
     * account for that exact pinned UID. This model does not install
     * rate accounts or grant transport readiness by itself.
     * Unknown UIDs, stale snapshots and ambiguous shared UIDs DENY.
     */
    fun decide(
        ownerUid: Int?,
        currentPackagesForUid: Set<String>?,
        expectedRevision: Long,
        transportReady: Boolean,
    ): VpnAdmissionReason {
        if (!transportReady) return VpnAdmissionReason.TRANSPORT_NOT_READY
        if (expectedRevision != revision)
            return VpnAdmissionReason.POLICY_REVISION_CHANGED
        if (ownerUid == null || ownerUid < 0)
            return VpnAdmissionReason.UNRESOLVED_UID
        if (ownerUid < FIRST_APPLICATION_UID)
            return VpnAdmissionReason.SYSTEM_UID
        val pinned = ownerGroups[ownerUid]
            ?: return VpnAdmissionReason.OWNERSHIP_NOT_VERIFIED
        if (currentPackagesForUid.isNullOrEmpty() ||
            currentPackagesForUid != pinned)
            return VpnAdmissionReason.PACKAGE_SET_CHANGED
        if (pinned.any { it !in captured })
            return VpnAdmissionReason.PACKAGE_NOT_CAPTURED
        if (pinned.any { it in excludedPackages })
            return VpnAdmissionReason.PROTECTED_PACKAGE
        if (pinned.all { policyByPackage[it] == AppNetPolicy.BLOCK })
            return VpnAdmissionReason.BLOCK_BY_POLICY
        if (pinned.all { policyByPackage[it] == AppNetPolicy.ALLOW })
            return VpnAdmissionReason.ACCEPT_ALLOW
        if (ownerUid in throttleUids &&
            pinned.all { policyByPackage[it] == AppNetPolicy.THROTTLE })
            return VpnAdmissionReason.ACCEPT_THROTTLE
        return VpnAdmissionReason.POLICY_NOT_ALLOW
    }

    /**
     * The Android per-app TUN allowlist itself is an OS-enforced UID boundary
     * when it captures exactly one verified, non-shared application UID.
     * This does not prove any individual socket's UID: mixed/multi-app VPNs
     * must still resolve each connection separately and fail closed.
     */
    fun singletonCapturedUid(): Int? {
        if (captured.size != 1 || ownerGroups.size != 1) return null
        val entry = ownerGroups.entries.single()
        return entry.key.takeIf { entry.value == captured }
    }

    fun capturedPackageCount(): Int = captured.size
    fun pinnedUidCount(): Int = ownerGroups.size

    companion object {
        // Standard Android application-UID boundary, not a SoC/OEM setting.
        const val FIRST_APPLICATION_UID = 10_000
    }
}
