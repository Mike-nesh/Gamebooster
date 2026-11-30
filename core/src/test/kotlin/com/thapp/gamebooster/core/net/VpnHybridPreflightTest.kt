package com.thapp.gamebooster.core.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnHybridPreflightTest {
    private val evidence = VpnTransportReadiness(
        userConsentedToVpn = true,
        vipAuthorized = true,
        protocolCoverageValidated = true,
        instrumentedDeviceValidated = true,
    )

    @Test fun noBuildOrConsentCanSkipDeviceEvidence() {
        assertFalse(VpnHybridPreflight.mayCreateTun(VpnTransportReadiness()))
        assertFalse(VpnHybridPreflight.mayCreateTun(
            evidence.copy(protocolCoverageValidated = false)))
        assertFalse(VpnHybridPreflight.mayCreateTun(
            evidence.copy(instrumentedDeviceValidated = false)))
        assertFalse(VpnHybridPreflight.mayCreateTun(
            evidence.copy(userConsentedToVpn = false)))
        assertFalse(VpnHybridPreflight.mayCreateTun(
            evidence.copy(vipAuthorized = false)))
        assertTrue(VpnHybridPreflight.mayCreateTun(evidence))
    }

    @Test fun debugPreflightIsNotProductionCertification() {
        val missingDevice = evidence.copy(
            instrumentedDeviceValidated = false,
            protocolCoverageValidated = false,
        )
        assertTrue(VpnHybridPreflight.mayCreateDebugTunnel(missingDevice))
        assertFalse(VpnHybridPreflight.mayCreateTun(missingDevice))
        assertFalse(VpnHybridPreflight.mayCreateDebugTunnel(
            missingDevice.copy(userConsentedToVpn = false)))
        assertFalse(VpnHybridPreflight.mayCreateDebugTunnel(
            missingDevice.copy(vipAuthorized = false)))
        assertFalse(VpnHybridPreflight.afterInstalledAllowlist(
            missingDevice, verifiedScope = true, exactAllowedPackages = true)
            .canForwardNetworkTraffic)
    }

    @Test fun scopeAndBuilderChecksAreSeparateFromPreflight() {
        assertFalse(evidence.canForwardNetworkTraffic)
        assertFalse(VpnHybridPreflight.afterInstalledAllowlist(
            evidence, verifiedScope = true, exactAllowedPackages = false)
            .canForwardNetworkTraffic)
        assertFalse(VpnHybridPreflight.afterInstalledAllowlist(
            evidence, verifiedScope = false, exactAllowedPackages = true)
            .canForwardNetworkTraffic)
        assertTrue(VpnHybridPreflight.afterInstalledAllowlist(
            evidence, verifiedScope = true, exactAllowedPackages = true)
            .canForwardNetworkTraffic)
    }

    @Test fun missingDeviceEvidenceRemainsDeniedAfterScopeChecks() {
        val untested = evidence.copy(instrumentedDeviceValidated = false)
        assertFalse(VpnHybridPreflight.afterInstalledAllowlist(
            untested, verifiedScope = true, exactAllowedPackages = true)
            .canForwardNetworkTraffic)
    }
}
