package com.thapp.gamebooster.engines.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.core.net.ThrottlePreset
import com.thapp.gamebooster.engines.vpn.relay.HybridDebugAuthorization
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android VPN acceptance for one disposable UID on a physical phone.
 * No release feature flag, unrelated package, privileged shell or OS setting.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnNativeThrottleDeviceTest {
    @Test fun nativeThrottleChargesBothDirectionsAndStops() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val probe = "com.thapp.gamebooster.vpnprobe"
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        assumeTrue("Android must already authorize this VPN",
            VpnService.prepare(ctx) == null)
        assertFalse("An active VPN must be stopped first",
            NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java
        ).networkPolicies()
        val previous = runBlocking { repo.snapshot()[probe] }
        val trace = File(ctx.cacheDir, "vpn-native-throttle-stage.txt")
        trace.writeText("STARTED\n")
        try {
            runBlocking { repo.setRule(AppNetRule(
                probe, AppNetPolicy.THROTTLE, ThrottlePreset.KB16
            )) }
            assertTrue(HybridDebugAuthorization.arm(probe))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, probe, native = true, mixed = false
            )
            val startupDeadline = SystemClock.elapsedRealtime() + 13_000L
            var ready = false
            do {
                val state = NetBlockerVpnService.status.value
                if (state.running && state.forwardingSupported &&
                    state.bandwidthThrottlingSupported &&
                    state.limitedUidCount == 1) {
                    ready = true
                    break
                }
                Thread.sleep(100)
            } while (SystemClock.elapsedRealtime() < startupDeadline)
            val started = NetBlockerVpnService.status.value
            trace.appendText("ACTIVE=" + ready +
                ",LIMITED=" + started.limitedUidCount +
                ",ERROR=" + started.error + "\n")
            assertTrue("Native THROTTLE startup failed: " + started.error, ready)
            val beforeProbe = VpnProbeResultReader.completedAt("result") ?: 0L
            ctx.startActivity(Intent().setClassName(
                probe, "com.thapp.gamebooster.engines.vpn.VpnProbeActivity"
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_autorun", true))
            val trafficDeadline = SystemClock.elapsedRealtime() + 35_000L
            var state = NetBlockerVpnService.status.value
            var completed = VpnProbeResultReader.completedAt("result") ?: 0L
            while (SystemClock.elapsedRealtime() < trafficDeadline &&
                state.running &&
                (state.shapedUploadBytes == 0L ||
                    state.shapedDownloadBytes == 0L ||
                    completed <= beforeProbe)) {
                Thread.sleep(200)
                state = NetBlockerVpnService.status.value
                completed = VpnProbeResultReader.completedAt("result") ?: 0L
            }
            trace.appendText("UP=" + state.shapedUploadBytes +
                ",DOWN=" + state.shapedDownloadBytes +
                ",PENDING=" + state.running +
                ",DROPPED=" + state.droppedPackets + "\n")
            assertTrue("THROTTLE stopped during traffic", state.running)
            assertEquals(1, state.limitedUidCount)
            assertTrue("No verified TUN upload was charged",
                state.shapedUploadBytes > 0L)
            assertTrue("No verified TUN download was charged",
                state.shapedDownloadBytes > 0L)
            assertTrue("The real THROTTLE probe did not finish",
                completed > beforeProbe)
            val result = VpnProbeResultReader.result("result")
            assertTrue("Probe traffic bypassed the VPN: $result",
                result?.contains("VPN_NETWORK=true") == true)
            for (protocol in listOf("TCP80", "UDP_DNS53", "HTTPS443")) {
                assertTrue("$protocol failed while THROTTLE was active: $result",
                    result?.contains("$protocol=PASS") == true)
            }
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previous == null) repo.removeRule(probe)
                else repo.setRule(previous)
            }
            trace.appendText("STOP=" + stopped +
                ",RUNNING=" + NetBlockerVpnService.status.value.running + "\n")
            assertTrue("THROTTLE TUN did not close", stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
