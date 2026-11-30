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

/** Small real-VPN DNS / TLS transfer window for the separate test UID only. */
@RunWith(AndroidJUnit4::class)
class RealVpnNativeDnsDeviceTest {
    @Test fun nativeVpnCapturesExtendedDnsAndTlsDiagnostic() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pkg = "com.thapp.gamebooster.vpnprobe"
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        assumeTrue(VpnService.prepare(ctx) == null)
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val previous = runBlocking { repo.snapshot()[pkg] }
        val trace = File(ctx.cacheDir, "vpn-native-dns-stage.txt")
        trace.writeText("STARTED\n")
        try {
            runBlocking { repo.setRule(AppNetRule(pkg, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(pkg))
            NetBlockerVpnService.startHybridDebugExperiment(ctx, pkg, native = true)
            val startup = SystemClock.elapsedRealtime() + 13_000L
            while (!NetBlockerVpnService.status.value.running &&
                SystemClock.elapsedRealtime() < startup) {
                Thread.sleep(100)
            }
            assertTrue("VPN never started", NetBlockerVpnService.status.value.running)
            val previousCompletion = VpnProbeResultReader.completedAt("advanced") ?: 0L
            ctx.startActivity(Intent().setClassName(pkg,
                "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_auto_mode", "advanced"))
            // Wait for the disposable app's actual persisted result. A fixed
            // 24-second sleep could race with its 20-second socket timeout
            // and incorrectly report "no fresh result" before it finished.
            val probeDeadline = SystemClock.elapsedRealtime() + 40_000L
            var completion = VpnProbeResultReader.completedAt("advanced") ?: 0L
            while (completion <= previousCompletion &&
                SystemClock.elapsedRealtime() < probeDeadline) {
                Thread.sleep(200L)
                completion = VpnProbeResultReader.completedAt("advanced") ?: 0L
            }
            val status = NetBlockerVpnService.status.value
            trace.appendText("ACTIVE=" + status.running +
                ",BYTES=" + status.inspectedBytes +
                ",DROPPED=" + status.droppedPackets +
                ",ERROR=" + status.error + "\n")
            assertTrue("VPN stopped during DNS diagnostics", status.running)
            assertTrue("No probe packets reached the VPN", status.inspectedBytes > 0)
            val result = VpnProbeResultReader.result("advanced")
            assertTrue("No fresh HTTPS/DNS probe result", completion > previousCompletion)
            assertTrue("Real 1 MiB HTTPS download must succeed: " + result,
                result?.contains("HTTPS_1MiB=PASS(bytes=1048576)") == true)
            assertTrue("Real 1 MiB HTTPS upload must succeed: " + result,
                result?.contains("HTTPS_UPLOAD_1MiB=PASS(bytes=1048576)") == true)
            assertTrue("Native DNS AAAA must succeed: " + result,
                result?.contains("DNS_AAAA=PASS") == true)
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previous != null) repo.setRule(previous)
                else repo.removeRule(pkg)
            }
            trace.appendText("STOP=" + stopped + "\n")
            assertTrue(stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
