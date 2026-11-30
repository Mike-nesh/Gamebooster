package com.thapp.gamebooster.engines.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.AppNetRule
import com.thapp.gamebooster.engines.vpn.relay.HybridDebugAuthorization
import dagger.hilt.android.EntryPointAccessors
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real OS VPN / UID / protected lwIP route (not a fake socketpair).
 * The exact disposable app is the ONLY allowed Android VPN package.
 * This isolated test cannot enable production and restores saved policy.
 *
 * External tester may press vpnprobe's HTTP/DNS buttons during the live
 * diagnostic window, then check data-plane counters before confirmed STOP.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnNativeAllowDeviceTest {
    @Test fun nativeAllowedProbeStartsAndStopsWithoutLeakingPolicy() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pkg = "com.thapp.gamebooster.vpnprobe"
        val controlledHost = InstrumentationRegistry.getArguments().getString("gbTcpHost")
        assumeTrue("Native route needs Android 11+", Build.VERSION.SDK_INT >= 30)
        assumeTrue("Android VPN consent must come from the user",
            VpnService.prepare(ctx) == null)
        assertFalse("Stop any other VPN diagnostic first",
            NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val previous = runBlocking { repo.snapshot()[pkg] }
        val trace = File(ctx.cacheDir, "vpn-real-native-allow-stage.txt")
        trace.writeText("STARTED\n")
        val activity = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        runCatching {
            if (activity != null)
                ctx.startActivity(activity.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        var started = false
        try {
            if (controlledHost != null) {
                val previousBaseline = VpnProbeResultReader.completedAt("result") ?: 0L
                ctx.startActivity(Intent().setClassName(pkg,
                    "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("gamebooster_vpn_tcp_host", controlledHost)
                    .putExtra("gamebooster_vpn_autorun", true))
                val baselineDeadline = SystemClock.elapsedRealtime() + 30_000L
                while ((VpnProbeResultReader.completedAt("result") ?: 0L) <= previousBaseline &&
                    SystemClock.elapsedRealtime() < baselineDeadline) Thread.sleep(200L)
                val baseline = VpnProbeResultReader.result("result")
                assertTrue("Baseline probe did not complete", 
                    (VpnProbeResultReader.completedAt("result") ?: 0L) > previousBaseline)
                assertTrue("Controlled endpoint failed without VPN: $baseline",
                    baseline?.contains("TCP80=PASS") == true &&
                        baseline.contains("VPN_NETWORK=false") &&
                        baseline.contains("TCP_HOST=$controlledHost;"))
                trace.appendText("BASELINE=$baseline\n")
            }
            runBlocking { repo.setRule(AppNetRule(pkg, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(pkg))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, pkg, native = true, mixed = false)
            val deadline = SystemClock.elapsedRealtime() + 13_000L
            do {
                val st = NetBlockerVpnService.status.value
                if (st.running && st.hybridExperimentActive &&
                    st.forwardingSupported) {
                    started = true
                    break
                }
                if (st.error != null && !st.running && !st.hybridExperimentActive) {
                    trace.appendText("REJECTED=${st.error}\n")
                }
                Thread.sleep(100)
            } while (SystemClock.elapsedRealtime() < deadline)
            val active = NetBlockerVpnService.status.value
            trace.appendText("ACTIVE=$started,ERROR=${active.error}," +
                "FORWARD=${active.forwardingSupported}," +
                "LIMITED=${active.limitedUidCount}\n")
            assertTrue("Native VPN failed to start: ${active.error}", started)
            assertFalse("Only ALLOW was configured",
                active.bandwidthThrottlingSupported)
            println("GB_VPN_REAL_NATIVE_ALLOW_READY")
            val previousCompletion =
                VpnProbeResultReader.completedAt("result") ?: 0L
            // The disposable app is a DISTINCT Linux UID. The explicit
            // intent starts public test traffic while Android's VPN is active;
            // no system/browser/private application is touched.
            ctx.startActivity(Intent()
                .setClassName(pkg,
                    "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_autorun", true)
                .putExtra("gamebooster_vpn_tcp_host", controlledHost))
            trace.appendText("AUTORUN_REQUESTED\n")
            val trafficDeadline = SystemClock.elapsedRealtime() + 30_000L
            var completed = VpnProbeResultReader.completedAt("result") ?: 0L
            while (completed <= previousCompletion &&
                SystemClock.elapsedRealtime() < trafficDeadline) {
                assertTrue("Native VPN stopped before traffic finished",
                    NetBlockerVpnService.status.value.running)
                Thread.sleep(200)
                completed = VpnProbeResultReader.completedAt("result") ?: 0L
            }
            val result = VpnProbeResultReader.result("result")
            // A TUN packet counter alone is not proof of successful relay.
            // Require a fresh disposable-app result for every real protocol.
            assertTrue("The probe never completed through this VPN",
                completed > previousCompletion)
            assertTrue("Traffic must use the Android VPN: $result",
                result?.contains("VPN_NETWORK=true") == true)
            for (protocol in listOf("TCP80", "UDP_DNS53", "HTTPS443")) {
                assertTrue("$protocol did not succeed through native VPN: $result",
                    result?.contains("$protocol=PASS") == true)
            }
            // Counters are published once per second. Xiaomi may finish
            // these short protocol probes before the first nonzero tick;
            // wait for actual kernel/TUN accounting, never fabricate it.
            val metricDeadline = SystemClock.elapsedRealtime() + 6_000L
            var measured = NetBlockerVpnService.status.value
            while (measured.running && measured.inspectedBytes == 0L &&
                SystemClock.elapsedRealtime() < metricDeadline) {
                Thread.sleep(200L)
                measured = NetBlockerVpnService.status.value
            }
            trace.appendText("POST_RUNNING=${measured.running}," +
                "BYTES=${measured.inspectedBytes}," +
                "DROPPED=${measured.droppedPackets}," +
                "REFUSED=${measured.refusedConnections}," +
                "REAL_PROTOCOLS_PASS=true\n")
            assertTrue("Native transport stopped during probe",
                measured.running && measured.forwardingSupported)
            assertTrue("No IP datagrams were captured from the probe UID",
                measured.inspectedBytes > 0L)
        } finally {
            val stopped = runBlocking {
                NetBlockerVpnService.stopAndAwait(ctx)
            }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previous != null) repo.setRule(previous)
                else repo.removeRule(pkg)
            }
            trace.appendText("STOP_CONFIRMED=$stopped,STATUS=" +
                NetBlockerVpnService.status.value.running + "\n")
            assertTrue("Native VPN must stop cleanly", stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
