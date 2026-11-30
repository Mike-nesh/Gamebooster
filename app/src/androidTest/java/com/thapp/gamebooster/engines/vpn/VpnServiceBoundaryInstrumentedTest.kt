package com.thapp.gamebooster.engines.vpn

import android.Manifest
import android.content.ComponentName
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.net.VpnTransportReadiness
import com.thapp.gamebooster.infrastructure.system_apis.LoopbackVpnFirewallService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Safe device boundary smoke test: reads manifest and capability flags.
 *
 * Does NOT call VpnService.prepare(), open TUN, interrupt other apps,
 * start a foreground service or request Root/ADB privileges.
 */
@RunWith(AndroidJUnit4::class)
class VpnServiceBoundaryInstrumentedTest {
    @Test fun vpnServiceIsOsProtectedAndAdvancedProxyStartsDisabled() {
        val app = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext
        @Suppress("DEPRECATION")
        val info = app.packageManager.getServiceInfo(
            ComponentName(app, LoopbackVpnFirewallService::class.java), 0,
        )
        // Android must be able to bind to VpnService, but no ordinary app
        // may start it without the system signature permission.
        assertTrue(info.exported)
        assertEquals(Manifest.permission.BIND_VPN_SERVICE, info.permission)

        val state = NetBlockerVpnService.status.value
        assertFalse(state.forwardingSupported)
        assertFalse(state.bandwidthThrottlingSupported)
        assertFalse(VpnTransportReadiness().canForwardNetworkTraffic)
    }
}
