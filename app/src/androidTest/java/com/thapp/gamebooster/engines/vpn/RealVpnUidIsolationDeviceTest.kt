package com.thapp.gamebooster.engines.vpn

import android.content.Intent
import android.content.pm.PackageManager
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

/**
 * Physical security regression: only one explicitly selected disposable UID
 * is captured. The other signed lab app is not allowed to enter that VPN,
 * and its data and policy are not modified by this test.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnUidIsolationDeviceTest {
    @Test fun uncapturedSeparateUidUsesPhysicalWifiWhileCapturedUidUsesVpn() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val originalPkg = "com.thapp.gamebooster.vpnprobe"
        val otherPkg = "$originalPkg.laballow"
        assumeTrue(Build.VERSION.SDK_INT >= 30 && VpnService.prepare(ctx) == null)
        val pm = ctx.packageManager
        val originalInfo = pm.getApplicationInfo(originalPkg, 0)
        val otherInfo = try { pm.getApplicationInfo(otherPkg, 0) }
            catch (_: PackageManager.NameNotFoundException) {
                assumeTrue("Disposable laballow APK must be installed", false)
                return
            }
        assertNotEquals("Test apps must have different Linux UIDs",
            originalInfo.uid, otherInfo.uid)
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val saved = runBlocking { repo.snapshot() }
        val otherRule = saved[otherPkg]
        try {
            runBlocking { repo.setRule(AppNetRule(originalPkg, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(originalPkg))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, originalPkg, native = true, mixed = false)
            val deadline = SystemClock.elapsedRealtime() + 15_000L
            while (!NetBlockerVpnService.status.value.running &&
                SystemClock.elapsedRealtime() < deadline) Thread.sleep(100L)
            assertTrue("Selected-UID VPN failed startup: " +
                NetBlockerVpnService.status.value.error,
                NetBlockerVpnService.status.value.running &&
                NetBlockerVpnService.status.value.forwardingSupported)

            fun probe(pkg: String): String {
                val before = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
                ctx.startActivity(Intent().setClassName(pkg,
                    "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("gamebooster_vpn_autorun", true))
                val deadline = SystemClock.elapsedRealtime() + 30_000L
                var finished = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
                while (finished <= before && SystemClock.elapsedRealtime() < deadline) {
                    assertTrue("VPN crashed before isolated UID probes completed",
                        NetBlockerVpnService.status.value.running)
                    Thread.sleep(200L)
                    finished = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
                }
                assertTrue("No new probe from " + pkg, finished > before)
                return VpnProbeResultReader.result(pkg, "result") ?: ""
            }

            val captured = probe(originalPkg)
            assertTrue("Selected UID not using VPN: " + captured,
                captured.contains("VPN_NETWORK=true"))
            for (value in listOf("TCP80=PASS", "UDP_DNS53=PASS", "HTTPS443=PASS")) {
                assertTrue("Selected-UID protocol failed: " + captured,
                    captured.contains(value))
            }
            val uncaptured = probe(otherPkg)
            assertTrue("SECURITY: non-selected UID entered VPN: " + uncaptured,
                uncaptured.contains("VPN_NETWORK=false"))
            for (value in listOf("TCP80=PASS", "UDP_DNS53=PASS", "HTTPS443=PASS")) {
                assertTrue("Non-selected UID lost normal Internet: " + uncaptured,
                    uncaptured.contains(value))
            }
            assertEquals("Test changed unrelated policy", otherRule,
                runBlocking { repo.snapshot()[otherPkg] })
            Thread.sleep(1_200L)
            assertTrue("Selected UID had no TUN capture",
                NetBlockerVpnService.status.value.inspectedBytes > 0)
            Log.i("GbVpnSecurity", "SELECTED=" + captured + "; UNCAPTURED=" +
                uncaptured + "; otherRulePreserved=true")
            println("GB_VPN_ISOLATION_PASS selectedViaVpn=true otherViaVpn=false")
        } finally {
            assertTrue("VPN STOP failed",
                runBlocking { NetBlockerVpnService.stopAndAwait(ctx) })
            HybridDebugAuthorization.revoke()
            runBlocking {
                val original = saved[originalPkg]
                if (original == null) repo.removeRule(originalPkg)
                else repo.setRule(original)
            }
        }
        assertFalse(NetBlockerVpnService.status.value.running)
        assertEquals(otherRule, runBlocking { repo.snapshot()[otherPkg] })
    }
}
