package com.thapp.gamebooster.core.net

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacySystemDnsResolverLabTest {
    private val physical = InetAddress.getByName("10.0.2.3")
    private val other = InetAddress.getByName("1.1.1.1")
    private fun permits(
        debug: Boolean = true,
        sdk: Int = 24,
        captured: Set<String> = setOf("com.thapp.gamebooster.vpnprobe"),
        blocked: Set<String> = emptySet(),
        owner: Int? = 0,
        pinned: Int? = 10080,
        protocol: Int = 17,
        port: Int = 53,
        dest: InetAddress = physical,
        resolvers: Set<InetAddress> = setOf(physical),
        ready: Boolean = true,
        fresh: Boolean = true,
    ): Boolean = LegacySystemDnsResolverLab.mayAttributeToCapturedApp(
        debug,capturedPackages=captured,androidSdk=sdk,blockedPackages=blocked,
        observedUid=owner,pinnedApplicationUid=pinned,protocol=protocol,
        destinationPort=port,destination=dest,verifiedUnderlayDns=resolvers,
        transportReady=ready,policyRevisionCurrent=fresh,
    )

    @Test fun acceptsOnlySystemResolverForExactSingleAppAndUnderlayDns() {
        for (uid in listOf(0, 1000, 1051)) assertTrue(permits(owner=uid))
        assertFalse(permits(owner=2000))
        assertFalse(permits(owner=10080))
        assertFalse(permits(owner=null))
        assertFalse(permits(pinned=null))
        assertFalse(permits(pinned=2000))
    }

    @Test fun neverPermitsProductionOrNewerAndroidOrAnotherApp() {
        assertFalse(permits(debug=false))
        assertFalse(permits(sdk=23))
        assertFalse(permits(sdk=29))
        assertFalse(permits(captured=setOf("com.example.other")))
        assertFalse(permits(captured=setOf("com.thapp.gamebooster.vpnprobe","com.example.other")))
        assertFalse(permits(blocked=setOf("com.thapp.gamebooster.vpnprobe")))
    }

    @Test fun neverPermitsNonDnsOrUnvalidatedDestinationOrRevokedScope() {
        assertFalse(permits(protocol=6))
        assertFalse(permits(port=5353))
        assertFalse(permits(dest=other))
        assertFalse(permits(resolvers=emptySet()))
        assertFalse(permits(ready=false))
        assertFalse(permits(fresh=false))
    }
}
