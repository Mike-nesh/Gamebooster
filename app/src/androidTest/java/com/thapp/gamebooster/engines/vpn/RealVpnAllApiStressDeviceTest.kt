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

import org.junit.Test
import org.junit.runner.RunWith

/** Strict read/write real-TUN VPN stress over 8 concurrent 256 KiB HTTPS flows across API 24-37. *\n * Requires OS VPN consent in a dedicated emulator and a disposable probe app. No skips. */
@RunWith(AndroidJUnit4::class)
class RealVpnAllApiStressDeviceTest {
    @Test fun nativeVpnCapturesEightConcurrentHttpsFlows() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pkg = "com.thapp.gamebooster.vpnprobe"
        // Optional focused traffic sweep; default remains the strict 8x256KiB.
        val mode = InstrumentationRegistry.getArguments().getString("gbStressMode")
            ?: "stress"
        val matrix = mapOf(
            "stress" to (8 to 2_097_152),
            "stress2" to (2 to 262_144),
            "stress4" to (4 to 524_288),
            "stress8small" to (8 to 524_288),
        )
        require(mode in matrix) { "Unrecognized stress mode" }
        val (expectedFlows, expectedBytes) = checkNotNull(matrix[mode])
        assertTrue("Native VPN lab supports Android API 24+", Build.VERSION.SDK_INT >= 24)
        assertTrue("Android VPN consent is required; do not skip the real stress test", VpnService.prepare(ctx) == null)
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val previous = runBlocking { repo.snapshot()[pkg] }
        val trace = File(ctx.cacheDir, "vpn-native-stress-stage.txt")
        trace.writeText("STARTED\n")
        try {
            runBlocking { repo.setRule(AppNetRule(pkg, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(pkg))
            NetBlockerVpnService.startHybridDebugExperiment(ctx, pkg, native = true)
            // Rooted AVD cold boots may establish the OS TUN just beyond 13 seconds.
            // Keep the assertion strict, but allow a bounded 30-second startup.
            val startup = SystemClock.elapsedRealtime() + 30_000L
            while (!NetBlockerVpnService.status.value.running &&
                SystemClock.elapsedRealtime() < startup) {
                Thread.sleep(100)
            }
            assertTrue("VPN never started", NetBlockerVpnService.status.value.running)
            // Emulators may reuse a persisted timestamp from a previous boot;
            // only a result from THIS launch (same elapsed clock) is fresh.
            val launchStarted = SystemClock.elapsedRealtime()
            ctx.startActivity(Intent().setClassName(pkg,
                "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_auto_mode", mode))
            // The probe persists its own result when all eight flows finish.
            // Wait for that exact fresh record instead of a fixed 58 s sleep.
            val probeDeadline = SystemClock.elapsedRealtime() + 65_000L
            var completion = VpnProbeResultReader.completedAt(mode) ?: 0L
            while ((completion < launchStarted ||
                    completion > SystemClock.elapsedRealtime()) &&
                SystemClock.elapsedRealtime() < probeDeadline) {
                Thread.sleep(200L)
                completion = VpnProbeResultReader.completedAt(mode) ?: 0L
            }
            val status = NetBlockerVpnService.status.value
            trace.appendText("ACTIVE=" + status.running +
                ",BYTES=" + status.inspectedBytes +
                ",DROPPED=" + status.droppedPackets +
                ",ERROR=" + status.error + "\n")
            assertTrue("VPN stopped during DNS diagnostics", status.running)
            assertTrue("No probe packets reached the VPN", status.inspectedBytes > 0)
            val result = VpnProbeResultReader.result(mode)
            assertTrue("No fresh stress result from disposable UID",
                completion >= launchStarted && completion <= SystemClock.elapsedRealtime())
            assertTrue("$mode HTTPS downloads must REALLY finish inside VPN: " + result,
                result?.startsWith("completed=true; passed=$expectedFlows/$expectedFlows; " +
                    "bytes=$expectedBytes; failures=0") == true)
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


