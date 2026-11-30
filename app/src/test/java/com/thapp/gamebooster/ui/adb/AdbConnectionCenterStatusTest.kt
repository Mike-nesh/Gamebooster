package com.thapp.gamebooster.ui.adb

import com.thapp.gamebooster.infrastructure.adb_wireless.AdbPairingState
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelState
import org.junit.Assert.assertEquals
import org.junit.Test

class AdbConnectionCenterStatusTest {
    private val verifiedProbe = AdbPairingState.Connected(37123)

    @Test fun successfulAdbProbeWithoutBinderIsNotReportedAsConnectedTunnel() {
        assertEquals(
            ConnectionCenterStatus.ADB_VERIFIED_TUNNEL_INACTIVE,
            connectionCenterStatus(verifiedProbe, AdbTunnelState.Inactive, attempted = true),
        )
    }

    @Test fun onlyLiveVerifiedShellBinderGetsConnectedStatus() {
        assertEquals(
            ConnectionCenterStatus.CONNECTED_VERIFIED,
            connectionCenterStatus(verifiedProbe, AdbTunnelState.Ready(37123, 4L, listOf("shell-binder-v1")), true),
        )
        assertEquals(
            ConnectionCenterStatus.ADB_VERIFIED_TUNNEL_INACTIVE,
            connectionCenterStatus(verifiedProbe, AdbTunnelState.Recovering(1), true),
        )
    }

    @Test fun persistedPairingIsDistinctFromLiveVerifiedShell() {
        assertEquals(
            ConnectionCenterStatus.PAIRED_NEEDS_CONNECTION,
            connectionCenterStatus(AdbPairingState.PairedAwaitingConnection, AdbTunnelState.Inactive, false),
        )
        assertEquals(
            ConnectionCenterStatus.NEEDS_ACTIVATION,
            connectionCenterStatus(AdbPairingState.Unpaired, AdbTunnelState.Inactive, false),
        )
    }

    @Test fun pairingDoesNotMeanConnectedAndFailuresAreShown() {
        assertEquals(
            ConnectionCenterStatus.PAIRED_NEEDS_CONNECTION,
            connectionCenterStatus(AdbPairingState.PairedAwaitingConnection, AdbTunnelState.Inactive, true),
        )
        assertEquals(
            ConnectionCenterStatus.ERROR,
            connectionCenterStatus(verifiedProbe, AdbTunnelState.RestorationPending("rollback pending"), true),
        )
    }
}
