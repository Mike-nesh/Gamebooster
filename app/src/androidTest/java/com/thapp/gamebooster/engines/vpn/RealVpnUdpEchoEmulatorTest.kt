package com.thapp.gamebooster.engines.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.engines.vpn.relay.HybridDebugAuthorization
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in end-to-end non-DNS UDP relay test. Talks ONLY to the host's dedicated
 * echo listener at 10.0.2.2:40455, never an arbitrary app or internet server.
 * Requires gbUdpEchoLab=true and the Windows lab server to be running.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnUdpEchoEmulatorTest {
    private val probePackage = "com.thapp.gamebooster.vpnprobe"
    private val probeActivity = "com.thapp.gamebooster.engines.vpn.VpnProbeActivity"

    private fun probe(context: Context): String {
        val previous = VpnProbeResultReader.completedAt("udp_echo") ?: 0L
        context.startActivity(
            Intent().setClassName(probePackage, probeActivity)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_auto_mode", "udp_echo")
                .putExtra("gb_udp_echo_host", "10.0.2.2")
                .putExtra("gb_udp_echo_port", 40455),
        )
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        var stamp = VpnProbeResultReader.completedAt("udp_echo") ?: 0L
        while (stamp <= previous && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(100L)
            stamp = VpnProbeResultReader.completedAt("udp_echo") ?: 0L
        }
        assertTrue("UDP echo did not deliver a fresh test result", stamp > previous)
        return VpnProbeResultReader.result("udp_echo") ?: ""
    }

    @Test fun arbitraryUdpPortRoundTripsBeforeDuringAndAfterVpn() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue("Explicit emulator lab opt-in required",
            InstrumentationRegistry.getArguments().getString("gbUdpEchoLab") == "true")
        assumeTrue("No physical phones",
            Build.FINGERPRINT.contains("generic", ignoreCase = true))
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        assumeTrue("Android must grant VpnService consent through OS dialog",
            VpnService.prepare(ctx) == null)
        assertFalse(NetBlockerVpnService.status.value.running)
        val policies = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val previousRule = runBlocking { policies.snapshot()[probePackage] }
        val before = probe(ctx)
        assertTrue("Unprotected UDP baseline failed: $before",
            before.contains("VPN_NETWORK=false") &&
                before.contains("UDP_ECHO=PASS("))
        try {
            runBlocking {
                policies.setRule(AppNetRule(probePackage, AppNetPolicy.ALLOW))
            }
            assertTrue(HybridDebugAuthorization.arm(probePackage))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, probePackage, native = true, mixed = false)
            val deadline = SystemClock.elapsedRealtime() + 14_000L
            var state = NetBlockerVpnService.status.value
            while (!(state.running && state.forwardingSupported) &&
                SystemClock.elapsedRealtime() < deadline) {
                Thread.sleep(100L)
                state = NetBlockerVpnService.status.value
            }
            assertTrue("Native VPN failed to open: " + state.error,
                state.running && state.forwardingSupported)
            val during = probe(ctx)
            assertTrue("Real UDP echo must traverse VPN: $during",
                during.contains("VPN_NETWORK=true") &&
                    during.contains("UDP_ECHO=PASS("))
            Thread.sleep(1200L)
            state = NetBlockerVpnService.status.value
            assertTrue("No TUN ingress for UDP echo",
                state.running && state.inspectedBytes > 0L)
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previousRule == null) policies.removeRule(probePackage)
                else policies.setRule(previousRule)
            }
            assertTrue("TUN must be fully closed", stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
        var restored = false
        val detachedStart = SystemClock.elapsedRealtime()
        for (attempt in 1..5) {
            val after = probe(ctx)
            if (after.contains("VPN_NETWORK=false") &&
                after.contains("UDP_ECHO=PASS(")) {
                restored = true
                break
            }
            if (attempt < 5) Thread.sleep(400L)
        }
        val recoveryMs = SystemClock.elapsedRealtime() - detachedStart
        Log.i("GbVpnUdpEcho", "POST_STOP_RECOVERY_MS=$recoveryMs restored=$restored")
        assertTrue("UDP connectivity not recovered after VPN stop", restored)
        assertTrue("Network did not detach in the bounded recovery window",
            recoveryMs < 15_000L)
    }
}
