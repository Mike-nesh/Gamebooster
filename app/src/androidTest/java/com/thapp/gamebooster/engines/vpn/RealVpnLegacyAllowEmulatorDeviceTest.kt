package com.thapp.gamebooster.engines.vpn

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
 * Explicit opt-in Android 7–10 emulator acceptance of REAL VpnService TUN
 * forwarding for only the isolated, debuggable VPN probe UID.
 * Never grants VPN consent; that must be approved via Android's own UI.
 * Never changes the default routing of other user/application UIDs.
 * Restores the previous per-package rule and stops the VPN in finally.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnLegacyAllowEmulatorDeviceTest {
    @Test fun isolatedProbeTcpAndHttpsTraverseNativeTunThenRestore() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val args = InstrumentationRegistry.getArguments()
        val packageName = "com.thapp.gamebooster.vpnprobe"
        assumeTrue("Legacy VPN lab must be explicitly enabled",
            args.getString("gbLegacyVpnAllowLab") == "true")
        assumeTrue(Build.VERSION.SDK_INT in 24..29)
        assumeTrue(Build.FINGERPRINT.contains("generic", ignoreCase = true))
        assumeTrue("Android user consent must be granted from the OS dialog",
            VpnService.prepare(context) == null)
        assertFalse("Stop prior VPN tests before legacy acceptance",
            NetBlockerVpnService.status.value.running)

        val repo = EntryPointAccessors.fromApplication(
            context.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java,
        ).networkPolicies()
        val previous = runBlocking { repo.snapshot()[packageName] }
        // elapsedRealtime restarts on emulator reboot; persisted probe timestamps do not.
        // Freshness is checked against this launch in the CURRENT boot.

        try {
            runBlocking { repo.setRule(AppNetRule(packageName, AppNetPolicy.ALLOW)) }
            assertTrue("Disposable test UID must be armed",
                HybridDebugAuthorization.arm(packageName))
            NetBlockerVpnService.startHybridDebugExperiment(
                context, packageName, native = true, mixed = false,
            )
            val launchDeadline = SystemClock.elapsedRealtime() + 15_000L
            var current = NetBlockerVpnService.status.value
            while (!(current.running && current.forwardingSupported) &&
                SystemClock.elapsedRealtime() < launchDeadline) {
                Thread.sleep(100L)
                current = NetBlockerVpnService.status.value
            }
            assertTrue("Legacy native VPN could not start: " + current.error,
                current.running && current.forwardingSupported)

            val launchStarted = SystemClock.elapsedRealtime()
            context.startActivity(Intent().setClassName(
                packageName, "com.thapp.gamebooster.engines.vpn.VpnProbeActivity",
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("gamebooster_vpn_autorun", true))
            // On API 24 the sequential TCP, DNS and TLS probe can take
            // longer than 25s. Keep the VPN alive until its result arrives,
            // instead of falsely blaming the transport for a lab timeout.
            val probeDeadline = SystemClock.elapsedRealtime() + 60_000L
            var completed = VpnProbeResultReader.completedAt("result") ?: 0L
            while ((completed < launchStarted ||
                    completed > SystemClock.elapsedRealtime()) &&
                SystemClock.elapsedRealtime() < probeDeadline) {
                assertTrue("VPN stopped during native TCP/HTTPS probes",
                    NetBlockerVpnService.status.value.running)
                Thread.sleep(150L)
                completed = VpnProbeResultReader.completedAt("result") ?: 0L
            }
            val result = VpnProbeResultReader.result("result")
            assertTrue("No fresh isolated probe result",
                completed >= launchStarted && completed <= SystemClock.elapsedRealtime())
            assertTrue("Selected UID must be captured through TUN: " + result,
                result?.contains("VPN_NETWORK=true") == true)
            for (name in listOf("TCP80", "HTTPS443")) {
                assertTrue("$name not forwarded by native VPN: $result",
                    result?.contains("$name=PASS") == true)
            }
            // Emulated UDP DNS may be ICMP-refused even with no VPN.
            // Report it but never present that case as passing.
            Log.i("GbLegacyRealVpn", "API=" + Build.VERSION.SDK_INT +
                " RESULT=" + result)

            val counterDeadline = SystemClock.elapsedRealtime() + 4_000L
            while (NetBlockerVpnService.status.value.inspectedBytes <= 0L &&
                SystemClock.elapsedRealtime() < counterDeadline) {
                Thread.sleep(150L)
            }
            current = NetBlockerVpnService.status.value
            assertTrue("No real TUN ingress or VPN stopped",
                current.running && current.inspectedBytes > 0L)
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(context) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previous == null) repo.removeRule(packageName)
                else repo.setRule(previous)
            }
            assertTrue("Native legacy VPN was not stopped", stopped)
            assertFalse("VPN must not remain enabled",
                NetBlockerVpnService.status.value.running)
        }
    }
}
