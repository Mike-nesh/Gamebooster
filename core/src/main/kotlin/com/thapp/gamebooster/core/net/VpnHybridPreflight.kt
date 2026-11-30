package com.thapp.gamebooster.core.net

/**
 * Phase 1: require consent, VIP and independent protocol/device evidence
 * BEFORE VpnService.Builder.establish().
 *
 * Phase 2 is performed only after the authoritative DataStore scope and
 * exact Android Builder package list have been checked. A standalone JVM
 * build must never be interpreted as the device evidence flag.
 */
object VpnHybridPreflight {
    fun mayCreateTun(evidence: VpnTransportReadiness): Boolean =
        evidence.userConsentedToVpn &&
            evidence.vipAuthorized &&
            evidence.protocolCoverageValidated &&
            evidence.instrumentedDeviceValidated

    /** Only for a debug, explicitly consented single-app experiment. */
    fun mayCreateDebugTunnel(evidence: VpnTransportReadiness): Boolean =
        evidence.userConsentedToVpn && evidence.vipAuthorized

    fun afterInstalledAllowlist(
        evidence: VpnTransportReadiness,
        verifiedScope: Boolean,
        exactAllowedPackages: Boolean,
    ): VpnTransportReadiness = evidence.copy(
        perApplicationPolicyVerified = verifiedScope,
        appliedAllowlistVerified = exactAllowedPackages,
        // Runtime.start() independently opens and supervises the relays.
        udpRelayReady = true,
        tcpRelayReady = true,
        replyQueueReady = true,
    )
}
