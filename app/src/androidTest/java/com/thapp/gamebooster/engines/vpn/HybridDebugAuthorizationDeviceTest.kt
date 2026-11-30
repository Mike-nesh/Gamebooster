package com.thapp.gamebooster.engines.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.engines.vpn.relay.HybridDebugAuthorization
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Does not prepare/open Android VPN or unlock premium entitlement. */
@RunWith(AndroidJUnit4::class)
class HybridDebugAuthorizationDeviceTest {
    @After fun cleanup() = HybridDebugAuthorization.revoke()

    @Test fun diagnosticLeaseIsEphemeralPerPackageAndRevocable() {
        assertTrue(BuildConfig.DEBUG)
        val pkg = "com.example.localprobe"
        HybridDebugAuthorization.revoke()
        assertFalse(HybridDebugAuthorization.isValidFor(pkg))
        assertFalse(HybridDebugAuthorization.arm("invalid"))
        assertTrue(HybridDebugAuthorization.arm(pkg))
        assertTrue(HybridDebugAuthorization.isValidFor(pkg))
        assertFalse(HybridDebugAuthorization.isValidFor("com.other.package"))
        HybridDebugAuthorization.revoke()
        assertFalse(HybridDebugAuthorization.isValidFor(pkg))
    }
}
