package com.thapp.gamebooster.engines.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
 * Long-lived physical Wi-Fi VPN acceptance for the disposable probe UID.
 * Runs ~2 minutes of TLS bulk, HTTP/3 negotiation and 8 concurrent flows.
 * Probe records persist in its own private preferences for ADB verification.
 * Never routes real user apps or changes cellular / Wi-Fi settings.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnNativeExtendedDeviceTest {
    @Test fun nativeAllowSurvivesBulkQuicStressAndConfirmedStop() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val probe = "com.thapp.gamebooster.vpnprobe"
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        assumeTrue("Android VPN consent required", VpnService.prepare(ctx) == null)
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE)
            as ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        assumeTrue("Stress tests require Wi-Fi, not paid cellular data",
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java
        ).networkPolicies()
        val previous = runBlocking { repo.snapshot()[probe] }
        val trace = File(ctx.cacheDir, "vpn-native-extended-stage.txt")
        trace.writeText("STARTED\n")
        try {
            runBlocking { repo.setRule(AppNetRule(probe, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(probe))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, probe, native = true, mixed = false
            )
            val deadline = SystemClock.elapsedRealtime() + 13_000L
            var ready = false
            do {
                val st = NetBlockerVpnService.status.value
                if (st.running && st.hybridExperimentActive &&
                    st.forwardingSupported) {
                    ready = true
                    break
                }
                Thread.sleep(100)
            } while (SystemClock.elapsedRealtime() < deadline)
            val initial = NetBlockerVpnService.status.value
            trace.appendText("ACTIVE=" + ready + ",ERROR=" + initial.error + "\n")
            assertTrue("Native ALLOW did not start", ready)
            // Validate fresh results, not merely that the tunnel stayed up
            // and received an IP header while upstream requests failed.
            val runs = buildList {
                add(Triple("advanced", 55_000L, listOf(
                    "HTTPS_1MiB=PASS", "HTTPS_UPLOAD_1MiB=PASS",
                    "DNS_AAAA=PASS")))
                // Android HttpEngine / HTTP3 is API 34+. Earlier supported
                // native VPN devices still exercise DNS, TCP and bulk TLS.
                if (Build.VERSION.SDK_INT >= 34) {
                    add(Triple("http3", 35_000L, listOf(
                        "HTTP3=PROTOCOL(h3)_HTTP_200")))
                }
                add(Triple("stress", 60_000L, listOf(
                    "completed=true", "passed=8/8",
                    "bytes=2097152", "failures=0")))
            }
            for ((mode, timeout, requiredResults) in runs) {
                val before = VpnProbeResultReader.completedAt(mode) ?: 0L
                ctx.startActivity(Intent().setClassName(
                    probe, "com.thapp.gamebooster.engines.vpn.VpnProbeActivity"
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("gamebooster_vpn_auto_mode", mode))
                val deadline = SystemClock.elapsedRealtime() + timeout
                var completed = VpnProbeResultReader.completedAt(mode) ?: 0L
                while (completed <= before &&
                    SystemClock.elapsedRealtime() < deadline) {
                    val running = NetBlockerVpnService.status.value
                    assertTrue("VPN stopped during $mode: ${running.error}",
                        running.running && running.forwardingSupported)
                    Thread.sleep(200)
                    completed = VpnProbeResultReader.completedAt(mode) ?: 0L
                }
                assertTrue("$mode produced no new physical traffic result",
                    completed > before)
                val result = VpnProbeResultReader.result(mode)
                for (expected in requiredResults) {
                    assertTrue("$mode did not prove $expected: $result",
                        result?.contains(expected) == true)
                }
                val state = NetBlockerVpnService.status.value
                trace.appendText(mode + "_ACTIVE=" + state.running +
                    ",INSPECTED=" + state.inspectedBytes +
                    ",DROPPED=" + state.droppedPackets +
                    ",REAL_RESULT_PASS=true,ERROR=" + state.error + "\n")
                assertTrue("VPN stopped during " + mode + ": " + state.error,
                    state.running && state.forwardingSupported)
                assertTrue("No TUN bytes during " + mode, state.inspectedBytes > 0)
            }
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previous == null) repo.removeRule(probe)
                else repo.setRule(previous)
            }
            trace.appendText("STOP=" + stopped + ",RUNNING=" +
                NetBlockerVpnService.status.value.running + "\n")
            assertTrue("VPN did not stop", stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
