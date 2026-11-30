package com.thapp.gamebooster.engines.vpn

import android.content.Intent
import android.net.VpnService
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.system_apis.VpnFirewallStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real Android VpnService acceptance: only the disposable probe is captured.
 * Uses OS-granted VPN consent; never bypasses Android's permission dialog.
 * External lab automation may run the probe during the 18-second window.
 * Always requests confirmed STOP before exiting.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnBlockAcceptanceDeviceTest {
    @Test fun realAndroidTunCapturesOnlyDisposableProbeAndStopsCleanly() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val pkg = "com.thapp.gamebooster.vpnprobe"
        assumeTrue("Android VPN permission must be granted by the user",
            VpnService.prepare(ctx) == null)
        assertFalse("Stop other VPN tests first", NetBlockerVpnService.status.value.running)
        assertNotNull("Disposable probe not installed",
            ctx.packageManager.getApplicationInfo(pkg, 0))
        val ui = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)
        runCatching {
            if (ui != null) ctx.startActivity(ui.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        val trace = java.io.File(ctx.cacheDir, "vpn-real-block-stage.txt")
        trace.writeText("STARTED\n")
        try {
            NetBlockerVpnService.startDebugTest(ctx, pkg)
            val deadline = SystemClock.elapsedRealtime() + 12_000L
            var state: VpnFirewallStatus
            do {
                state = NetBlockerVpnService.status.value
                if (state.running && state.debugTestActive) break
                Thread.sleep(100)
            } while (SystemClock.elapsedRealtime() < deadline)
            trace.appendText("RUNNING=${state.running},BLOCKED=${state.blockedCount}," +
                "DEBUG=${state.debugTestActive},ERROR=${state.error}\n")
            assertTrue("Android BLOCK TUN did not activate: ${state.error}",
                state.running && state.debugTestActive)
            assertEquals("Only the disposable package must be captured", 1,
                state.blockedCount)
            assertFalse(state.forwardingSupported)
            assertFalse(state.bandwidthThrottlingSupported)
            println("GB_VPN_REAL_BLOCK_READY")
            // A running VPN alone is not a BLOCK acceptance result. Send
            // fresh TCP/DNS/HTTPS traffic from the isolated disposable UID.
            val before = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
            ctx.startActivity(Intent().setClassName(pkg,
                "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_autorun", true))
            val trafficDeadline = SystemClock.elapsedRealtime() + 35_000L
            var completed = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
            while (completed <= before &&
                SystemClock.elapsedRealtime() < trafficDeadline) {
                assertTrue("BLOCK tunnel stopped during traffic",
                    NetBlockerVpnService.status.value.running)
                Thread.sleep(200)
                completed = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
            }
            assertTrue("The BLOCK probe did not finish", completed > before)
            val result = VpnProbeResultReader.result(pkg, "result")
            assertTrue("TCP escaped BLOCK or was not tested: $result",
                result?.contains("TCP80=FAIL") == true)
            assertTrue("HTTPS escaped BLOCK or was not tested: $result",
                result?.contains("HTTPS443=FAIL") == true)
            val observed = NetBlockerVpnService.status.value
            trace.appendText("INSPECTED=${observed.inspectedBytes}," +
                "REFUSED=${observed.refusedConnections}," +
                "DROPPED=${observed.droppedPackets}," +
                "TCP_HTTPS_BLOCKED=true\n")
            assertTrue("The TUN stopped unexpectedly", observed.running)
            assertTrue("No captured traffic was inspected",
                observed.inspectedBytes > 0L)
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            trace.appendText("STOP_CONFIRMED=$stopped,STATUS=" +
                NetBlockerVpnService.status.value.running + "\n")
            assertTrue("Android TUN must close on explicit STOP", stopped)
            assertFalse("Status must not claim active after stop",
                NetBlockerVpnService.status.value.running)
        }
    }
}
