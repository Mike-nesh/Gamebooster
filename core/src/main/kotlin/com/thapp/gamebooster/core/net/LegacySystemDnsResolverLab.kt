package com.thapp.gamebooster.core.net

import java.net.InetAddress

/**
 * A narrow Android 7-9 emulator laboratory workaround, never a production
 * identity or authorization bypass. On old Android, netd can emit DNS/53
 * packets on behalf of an OS-allowlisted app with a SYSTEM/ROOT/DNS UID.
 *
 * The native gate still checks the exact Android TUN source address; the
 * verifier still checks the immutable single-app policy and owner package.
 * Only the currently validated underlay DNS server can receive this traffic.
 */
object LegacySystemDnsResolverLab {
    private const val DISPOSABLE_PROBE = "com.thapp.gamebooster.vpnprobe"
    private val SYSTEM_RESOLVER_UIDS = setOf(0, 1000, 1051)

    fun mayAttributeToCapturedApp(
        debugBuild: Boolean,
        androidSdk: Int,
        capturedPackages: Set<String>,
        blockedPackages: Set<String>,
        observedUid: Int?,
        pinnedApplicationUid: Int?,
        protocol: Int,
        destinationPort: Int,
        destination: InetAddress,
        verifiedUnderlayDns: Set<InetAddress>,
        transportReady: Boolean,
        policyRevisionCurrent: Boolean,
    ): Boolean =
        debugBuild && androidSdk in 24..28 &&
            capturedPackages == setOf(DISPOSABLE_PROBE) &&
            blockedPackages.isEmpty() &&
            observedUid in SYSTEM_RESOLVER_UIDS &&
            pinnedApplicationUid != null && pinnedApplicationUid >= 10_000 &&
            protocol == 17 && destinationPort == 53 &&
            destination in verifiedUnderlayDns &&
            verifiedUnderlayDns.isNotEmpty() &&
            transportReady && policyRevisionCurrent
}
