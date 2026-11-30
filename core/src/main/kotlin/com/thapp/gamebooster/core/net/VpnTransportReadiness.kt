package com.thapp.gamebooster.core.net

/**
 * All prerequisites are explicit. No real app traffic may be routed to the
 * experimental proxy by merely creating a TCP and a UDP SocketChannel.
 *
 * Android's per-app allowlist captures every IP protocol for that package.
 * Unsupported IP protocols, options, MTU/fragmentation and real devices
 * require verification BEFORE enabling forwarding.
 *
 * This stage intentionally defaults all validation gates to false.
 */
data class VpnTransportReadiness(
    val userConsentedToVpn: Boolean = false,
    val vipAuthorized: Boolean = false,
    val perApplicationPolicyVerified: Boolean = false,
    val udpRelayReady: Boolean = false,
    val tcpRelayReady: Boolean = false,
    val replyQueueReady: Boolean = false,
    val appliedAllowlistVerified: Boolean = false,
    val protocolCoverageValidated: Boolean = false,
    val instrumentedDeviceValidated: Boolean = false,
) {
    /** Debug-only opt-in route. Does NOT assert that device or protocol
     * coverage has been validated; service still requires explicit user
     * acknowledgement, exact single-app capture and a short expiry. */
    val canRunDebugExperiment: Boolean
        get() = userConsentedToVpn &&
            vipAuthorized &&
            perApplicationPolicyVerified &&
            udpRelayReady &&
            tcpRelayReady &&
            replyQueueReady &&
            appliedAllowlistVerified

    val canForwardNetworkTraffic: Boolean
        get() = userConsentedToVpn &&
            vipAuthorized &&
            perApplicationPolicyVerified &&
            udpRelayReady &&
            tcpRelayReady &&
            replyQueueReady &&
            appliedAllowlistVerified &&
            protocolCoverageValidated &&
            instrumentedDeviceValidated
}
