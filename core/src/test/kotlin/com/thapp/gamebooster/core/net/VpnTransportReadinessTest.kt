package com.thapp.gamebooster.core.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnTransportReadinessTest {
    private val verified = VpnTransportReadiness(
        userConsentedToVpn = true,
        vipAuthorized = true,
        perApplicationPolicyVerified = true,
        udpRelayReady = true,
        tcpRelayReady = true,
        replyQueueReady = true,
        appliedAllowlistVerified = true,
        protocolCoverageValidated = true,
        instrumentedDeviceValidated = true,
    )

    @Test fun udpAloneCanNeverEnablePerAppVpnRouting() {
        assertFalse(verified.copy(tcpRelayReady = false).canForwardNetworkTraffic)
        assertTrue(verified.canForwardNetworkTraffic)
    }

    @Test fun debugExperimentStillNeedsRealPermissionVipAndExactScope() {
        assertFalse(VpnTransportReadiness().canRunDebugExperiment)
        val unvalidated = verified.copy(
            instrumentedDeviceValidated = false,
            protocolCoverageValidated = false,
        )
        assertTrue(unvalidated.canRunDebugExperiment)
        assertFalse(unvalidated.canForwardNetworkTraffic)
        assertFalse(unvalidated.copy(userConsentedToVpn = false)
            .canRunDebugExperiment)
        assertFalse(unvalidated.copy(vipAuthorized = false)
            .canRunDebugExperiment)
        assertFalse(unvalidated.copy(perApplicationPolicyVerified = false)
            .canRunDebugExperiment)
        assertFalse(unvalidated.copy(appliedAllowlistVerified = false)
            .canRunDebugExperiment)
        assertFalse(unvalidated.copy(tcpRelayReady = false)
            .canRunDebugExperiment)
        assertFalse(unvalidated.copy(udpRelayReady = false)
            .canRunDebugExperiment)
        assertFalse(unvalidated.copy(replyQueueReady = false)
            .canRunDebugExperiment)
    }

    @Test fun codeWithoutDeviceAndCoverageValidationCannotEnableForwarding() {
        assertFalse(VpnTransportReadiness().canForwardNetworkTraffic)
        assertFalse(verified.copy(
            instrumentedDeviceValidated = false,
        ).canForwardNetworkTraffic)
        assertFalse(verified.copy(
            protocolCoverageValidated = false,
        ).canForwardNetworkTraffic)
        assertFalse(verified.copy(
            appliedAllowlistVerified = false,
        ).canForwardNetworkTraffic)
        assertFalse(verified.copy(
            perApplicationPolicyVerified = false,
        ).canForwardNetworkTraffic)
    }
}
