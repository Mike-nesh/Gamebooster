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
 * Physical Android mixed VPN: three separately installed disposable UIDs,
 * real BLOCK, ALLOW, THROTTLE. Never captures a user's other applications,
 * never grants VIP, and restores every saved rule after confirmed STOP.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnNativeMixedDeviceTest {
    @Test fun realMixedRulesAreIsolatedAndRestored() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val throttle = "com.thapp.gamebooster.vpnprobe"
        val allow = "$throttle.laballow"
        val block = "$throttle.labblock"
        val packages = listOf(block, allow, throttle)
        assumeTrue(Build.VERSION.SDK_INT >= 30)
        assumeTrue("VPN permission must already be granted by Android",
            VpnService.prepare(ctx) == null)
        assertFalse("A different VPN is already running",
            NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java
        ).networkPolicies()
        val saved = runBlocking { repo.snapshot() }
        // Existing user policies must remain unchanged and OUTSIDE the
        // TUN. The explicit disposableLab path captures ONLY these three
        // independently verified test UIDs, even when other rules exist.
        for (pkg in packages) {
            assertNotNull("Missing disposable app: $pkg",
                ctx.packageManager.getApplicationInfo(pkg, 0))
        }
        val oldCompletions = packages.associateWith {
            VpnProbeResultReader.completedAt(it, "result") ?: 0L
        }
        val trace = File(ctx.cacheDir, "vpn-native-real-mixed-stage.txt")
        trace.writeText("STARTED\n")
        try {
            runBlocking {
                repo.setRule(AppNetRule(block, AppNetPolicy.BLOCK))
                repo.setRule(AppNetRule(allow, AppNetPolicy.ALLOW))
                repo.setRule(AppNetRule(throttle, AppNetPolicy.THROTTLE,
                    ThrottlePreset.KB64))
            }
            assertTrue("Lab lease was not armed",
                HybridDebugAuthorization.arm(throttle))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, throttle, native = true, mixed = true,
                disposableLab = true,
            )
            val startup = SystemClock.elapsedRealtime() + 13_000L
            var state = NetBlockerVpnService.status.value
            while (SystemClock.elapsedRealtime() < startup &&
                !(state.running && state.forwardingSupported &&
                    state.blockedCount == 1 && state.limitedUidCount == 1)) {
                Thread.sleep(100L)
                state = NetBlockerVpnService.status.value
            }
            trace.appendText("ACTIVE=" + state.running +
                ",BLOCKED=" + state.blockedCount +
                ",LIMITED=" + state.limitedUidCount +
                ",ERROR=" + state.error + "\n")
            assertTrue("Native mixed VPN failed startup: " + state.error,
                state.running && state.forwardingSupported &&
                    state.blockedCount == 1 && state.limitedUidCount == 1)
            // Android 17 may suppress background activity starts when
            // three distinct packages are launched at once. Start one
            // foreground lab UID at a time and require a fresh completion
            // before moving on; the same mixed VPN remains continuously up.
            for (pkg in packages) {
                // Android 14+ can reject a third cross-UID activity launch
                // after the instrumentation owner becomes backgrounded.
                // Resume our own activity before each disposable test UID
                // without granting any OS privilege or relaxing VPN checks.
                InstrumentationRegistry.getInstrumentation().startActivitySync(
                    Intent(ctx, com.thapp.gamebooster.MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP),
                )
                ctx.startActivity(Intent().setClassName(pkg,
                    "com.thapp.gamebooster.engines.vpn.VpnProbeActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("gamebooster_vpn_autorun", true))
                // THROTTLE may need longer on a slow emulator; completion
                // must remain fresh and all protocol assertions unchanged.
                val deadline = SystemClock.elapsedRealtime() +
                    if (pkg == throttle) 50_000L else 30_000L
                var completed = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
                while (completed <= oldCompletions.getValue(pkg) &&
                    SystemClock.elapsedRealtime() < deadline) {
                    assertTrue("Mixed VPN stopped while probing $pkg",
                        NetBlockerVpnService.status.value.running)
                    Thread.sleep(300L)
                    completed = VpnProbeResultReader.completedAt(pkg, "result") ?: 0L
                }
                trace.appendText("PROBE_COMPLETED_$pkg=" + completed + "\n")
                assertTrue("$pkg did not complete fresh network probes",
                    completed > oldCompletions.getValue(pkg))
            }
            val blocked = VpnProbeResultReader.result(block, "result")
            val allowed = VpnProbeResultReader.result(allow, "result")
            val throttled = VpnProbeResultReader.result(throttle, "result")
            trace.appendText("BLOCK=" + blocked + "\nALLOW=" + allowed +
                "\nTHROTTLE=" + throttled + "\n")
            for (result in listOf(blocked, allowed, throttled)) {
                assertTrue("Every test UID must actually use the VPN: $result",
                    result?.contains("VPN_NETWORK=true") == true)
            }
            assertTrue("BLOCK must refuse actual TCP: $blocked",
                blocked?.contains("TCP80=FAIL") == true)
            assertTrue("BLOCK must refuse actual HTTPS: $blocked",
                blocked?.contains("HTTPS443=FAIL") == true)
            assertTrue("ALLOW TCP must work: $allowed",
                allowed?.contains("TCP80=PASS") == true)
            assertTrue("ALLOW HTTPS must work: $allowed",
                allowed?.contains("HTTPS443=PASS") == true)
            assertTrue("ALLOW DNS must work: $allowed",
                allowed?.contains("UDP_DNS53=PASS") == true)
            assertTrue("THROTTLE TCP must work: $throttled",
                throttled?.contains("TCP80=PASS") == true)
            assertTrue("THROTTLE DNS must work: $throttled",
                throttled?.contains("UDP_DNS53=PASS") == true)
            Thread.sleep(1_200L) // statistics publish every second
            state = NetBlockerVpnService.status.value
            trace.appendText("RUNNING=" + state.running +
                ",UP=" + state.shapedUploadBytes +
                ",DOWN=" + state.shapedDownloadBytes +
                ",REFUSED=" + state.refusedConnections +
                ",DROPPED=" + state.droppedPackets +
                ",ERROR=" + state.error + "\n")
            assertTrue("Mixed VPN stopped unexpectedly: " + state.error,
                state.running && state.forwardingSupported)
            assertEquals(1, state.blockedCount)
            assertEquals(1, state.limitedUidCount)
            assertTrue("No THROTTLE upload was charged",
                state.shapedUploadBytes > 0L)
            assertTrue("No THROTTLE download was charged",
                state.shapedDownloadBytes > 0L)
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                for (pkg in packages) {
                    val original = saved[pkg]
                    if (original == null) repo.removeRule(pkg)
                    else repo.setRule(original)
                }
            }
            trace.appendText("STOP=" + stopped +
                ",RUNNING=" + NetBlockerVpnService.status.value.running + "\n")
            assertTrue("Mixed VPN must release Android TUN", stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
