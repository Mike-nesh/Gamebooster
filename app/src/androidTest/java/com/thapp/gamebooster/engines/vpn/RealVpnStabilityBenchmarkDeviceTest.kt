package com.thapp.gamebooster.engines.vpn

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Real physical tests: repeating VPN start/stop and bounded Wi-Fi throughput comparisons.
 * No mobile data, other-app traffic, destructive settings, root, or release bypass.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnStabilityBenchmarkDeviceTest {
    private val probe = "com.thapp.gamebooster.vpnprobe"
    private val probeActivity = "com.thapp.gamebooster.engines.vpn.VpnProbeActivity"

    private fun launchAndWait(context: Context, key: String, check: (String) -> Boolean): Pair<String, Long> {
        val before = VpnProbeResultReader.completedAt(key) ?: 0L
        val intent = Intent().setClassName(probe, probeActivity)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (key == "result") intent.putExtra("gamebooster_vpn_autorun", true)
        else intent.putExtra("gamebooster_vpn_auto_mode", key)
        context.startActivity(intent)
        val deadline = SystemClock.elapsedRealtime() + 60_000L
        var completed = VpnProbeResultReader.completedAt(key) ?: 0L
        while (completed <= before && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(200L)
            completed = VpnProbeResultReader.completedAt(key) ?: 0L
        }
        assertTrue("No new result for " + key, completed > before)
        val result = VpnProbeResultReader.result(key) ?: ""
        assertTrue("Invalid real " + key + " result: " + result, check(result))
        val elapsed = Regex("elapsedMs=(\\d+)").find(result)
            ?.groupValues?.get(1)?.toLongOrNull()
        assertTrue("No elapsedMs for " + key + ": " + result, elapsed != null && elapsed > 0)
        return result to elapsed!!
    }

    private fun isWifi(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java)
        return cm.getNetworkCapabilities(cm.activeNetwork)
            ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun startVpn(context: Context) {
        assertTrue(HybridDebugAuthorization.arm(probe))
        NetBlockerVpnService.startHybridDebugExperiment(
            context, probe, native = true, mixed = false)
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val st = NetBlockerVpnService.status.value
            if (st.running && st.forwardingSupported && st.hybridExperimentActive) return
            Thread.sleep(100L)
        }
        fail("Native VPN never became ready: " + NetBlockerVpnService.status.value.error)
    }

    private fun simpleSuccess(value: String, vpn: Boolean): Boolean =
        value.contains("VPN_NETWORK=" + vpn) &&
            listOf("TCP80=PASS", "UDP_DNS53=PASS", "HTTPS443=PASS")
                .all { value.contains(it) }

    private fun stressSuccess(value: String): Boolean =
        value.startsWith("completed=true; passed=8/8; bytes=2097152; failures=0;")

    // Port 80 on an external test host may transiently refuse connections
    // after heavy parallel HTTPS. The throughput benchmark strictly requires
    // real HTTPS and DNS inside the expected network. TCP80 is reported
    // separately, never silently marked successful when it was not.
    private fun benchmarkConnectivity(value: String, vpn: Boolean): Boolean =
        value.contains("VPN_NETWORK=" + vpn) &&
            value.contains("UDP_DNS53=PASS") &&
            value.contains("HTTPS443=PASS")

    private fun median(values: List<Long>): Long = values.sorted()[values.size / 2]

    @Test fun repeatedStartStopWithIdleAndRealTraffic() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(Build.VERSION.SDK_INT >= 30 && VpnService.prepare(ctx) == null)
        assumeTrue("Wi-Fi only, not paid cellular", isWifi(ctx))
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val original = runBlocking { repo.snapshot()[probe] }
        try {
            runBlocking { repo.setRule(AppNetRule(probe, AppNetPolicy.ALLOW)) }
            for (cycle in 1..5) {
                startVpn(ctx)
                try {
                    var prior = 0L
                    for (round in 1..4) {
                        val (outcome, elapsed) = launchAndWait(ctx, "result") {
                            simpleSuccess(it, vpn = true)
                        }
                        assertTrue("VPN stopped during repeated probes",
                            NetBlockerVpnService.status.value.running)
                        Thread.sleep(1_400L) // stats publish each second
                        val st = NetBlockerVpnService.status.value
                        assertTrue("Captured TUN bytes never increased on cycle " + cycle,
                            st.inspectedBytes > prior)
                        assertTrue("Unexpected VPN runtime error: " + st.error, st.error == null)
                        prior = st.inspectedBytes
                        Log.i("GbVpnStability", "cycle=" + cycle + " round=" + round +
                            " probeMs=" + elapsed + " inspectedBytes=" + prior +
                            " result=" + outcome)
                        Thread.sleep(2_000L)
                    }
                    // Exercise an idle underlay without tricking the 3-minute debug lease.
                    Thread.sleep(17_000L)
                    assertTrue("VPN dropped while idle", NetBlockerVpnService.status.value.running)
                    launchAndWait(ctx, "result") { simpleSuccess(it, vpn = true) }
                } finally {
                    assertTrue("VPN did not close on cycle " + cycle,
                        runBlocking { NetBlockerVpnService.stopAndAwait(ctx) })
                    HybridDebugAuthorization.revoke()
                    assertFalse(NetBlockerVpnService.status.value.running)
                }
                Log.i("GbVpnStability", "cycle=" + cycle + " STOP=true")
            }
        } finally {
            runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (original == null) repo.removeRule(probe) else repo.setRule(original)
            }
        }
        assertFalse(NetBlockerVpnService.status.value.running)
    }

    @Test fun benchmarkSameHttpsPayloadWithAndWithoutVpnOnWifi() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(Build.VERSION.SDK_INT >= 30 && VpnService.prepare(ctx) == null)
        assumeTrue("Wi-Fi only, never spend mobile data", isWifi(ctx))
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val original = runBlocking { repo.snapshot()[probe] }
        val before = mutableListOf<Long>()
        val inside = mutableListOf<Long>()
        val after = mutableListOf<Long>()
        var tcpBefore = false
        var tcpDuring = false
        var tcpAfter = false
        var postStopDetachMs = 0L
        try {
            tcpBefore = launchAndWait(ctx, "result") {
                benchmarkConnectivity(it, vpn = false)
            }.first.contains("TCP80=PASS")
            repeat(3) {
                val (_, elapsed) = launchAndWait(ctx, "stress", ::stressSuccess)
                before += elapsed
            }
            runBlocking { repo.setRule(AppNetRule(probe, AppNetPolicy.ALLOW)) }
            startVpn(ctx)
            try {
                tcpDuring = launchAndWait(ctx, "result") {
                    benchmarkConnectivity(it, vpn = true)
                }.first.contains("TCP80=PASS")
                repeat(3) {
                    val (_, elapsed) = launchAndWait(ctx, "stress", ::stressSuccess)
                    inside += elapsed
                    assertTrue("Native VPN dropped during benchmark",
                        NetBlockerVpnService.status.value.running)
                }
                Thread.sleep(1_200L)
                assertTrue("No real TUN ingress during benchmark",
                    NetBlockerVpnService.status.value.inspectedBytes > 0L)
            } finally {
                assertTrue("VPN teardown failed after benchmark",
                    runBlocking { NetBlockerVpnService.stopAndAwait(ctx) })
                HybridDebugAuthorization.revoke()
            }
            assertFalse(NetBlockerVpnService.status.value.running)
            // Android may retain the prior per-UID VPN NetworkCapabilities
            // briefly after stopAndAwait() closed the TUN. Do not mislabel
            // those lingering observations as an unprotected baseline.
            val detachedAt = SystemClock.elapsedRealtime()
            var detached = false
            while (SystemClock.elapsedRealtime() - detachedAt < 12_000L) {
                val (observed, _) = launchAndWait(ctx, "result") {
                    it.contains("UDP_DNS53=PASS") &&
                        it.contains("HTTPS443=PASS")
                }
                if (observed.contains("VPN_NETWORK=false")) {
                    detached = true
                    tcpAfter = observed.contains("TCP80=PASS")
                    postStopDetachMs = SystemClock.elapsedRealtime() - detachedAt
                    break
                }
                Thread.sleep(400L)
            }
            assertTrue("Probe UID still uses VPN after confirmed STOP", detached)
            repeat(3) {
                val (_, elapsed) = launchAndWait(ctx, "stress", ::stressSuccess)
                after += elapsed
            }
        } finally {
            runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (original == null) repo.removeRule(probe) else repo.setRule(original)
            }
        }
        val baselineMedian = median(before + after)
        val vpnMedian = median(inside)
        val ratio = 100.0 * vpnMedian / baselineMedian
        // Never require VPN to be faster; networking and CDN variance are real.
        val data = "payloadPerRunBytes=2097152; flowCount=8; " +
            "baselineBeforeMs=" + before + "; vpnMs=" + inside +
            "; baselineAfterMs=" + after + "; baselineMedianMs=" + baselineMedian +
            "; vpnMedianMs=" + vpnMedian +
            "; vpnToBaselinePercent=" + "%.1f".format(java.util.Locale.US, ratio) +
            "; tcp80BaselineBeforePass=" + tcpBefore +
            "; tcp80VpnPass=" + tcpDuring +
            "; tcp80BaselineAfterPass=" + tcpAfter +
            "; postStopDetachMs=" + postStopDetachMs
        Log.i("GbVpnBenchmark", data)
        println("GB_VPN_BENCHMARK " + data)
        assertTrue(before.size == 3 && inside.size == 3 && after.size == 3)
    }
}
