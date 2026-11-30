package com.thapp.gamebooster.engines.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.net.PathMtuPolicy
import com.thapp.gamebooster.engines.vpn.relay.PhysicalUnderlayMtu
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Read-only, real-device compatibility test for OEM LinkProperties.mtu=0.
 * Never changes Wi-Fi/data, DNS settings, VPN consent, or app data.
 */
@RunWith(AndroidJUnit4::class)
class PhysicalUnderlayMtuDeviceTest {
    @Test fun validatedPhysicalNetworkHasVerifiedMtuWithoutGuessing() {
        val context = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        val network = cm.activeNetwork
        assertNotNull("No active default network", network)
        val caps = cm.getNetworkCapabilities(network!!)
        assertNotNull("No network capabilities", caps)
        assertTrue("Internet capability required",
            caps!!.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
        assertTrue("A validated underlay is required",
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        assertTrue("VPN is not a physical underlay",
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN))
        val links = cm.getLinkProperties(network)
        assertNotNull("No physical link properties", links)
        val observed = PhysicalUnderlayMtu.read(links!!)
        println("GAMEBOOSTER_MTU_OS=${links.mtu}; " +
            "GAMEBOOSTER_MTU_VERIFIED=${observed ?: -1}")
        assertNotNull("Both platform and physical interface lack verifiable MTU",
            observed)
        assertTrue("MTU is not safe for IPv6 TUN",
            PathMtuPolicy.safeTunMtu(observed, ipv6Required = true) != null)
    }
}
