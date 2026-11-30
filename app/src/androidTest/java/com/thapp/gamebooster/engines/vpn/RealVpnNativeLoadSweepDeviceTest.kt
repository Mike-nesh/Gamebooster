package com.thapp.gamebooster.engines.vpn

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

/** Real Wi-Fi load sweep, only the disposable external test UID is captured. */
@RunWith(AndroidJUnit4::class)
class RealVpnNativeLoadSweepDeviceTest {
    @Test fun compareTwoFourAndEightTcpTransfersOnDevice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val probe = "com.thapp.gamebooster.vpnprobe"
        assumeTrue(Build.VERSION.SDK_INT >= 30 && VpnService.prepare(context) == null)
        val cm = context.getSystemService(ConnectivityManager::class.java)
        assumeTrue("Test only on validated Wi-Fi; no cellular traffic",
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasTransport(
                NetworkCapabilities.TRANSPORT_WIFI) == true)
        assertFalse(NetBlockerVpnService.status.value.running)
        val repo = EntryPointAccessors.fromApplication(
            context.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java
        ).networkPolicies()
        val previous = runBlocking { repo.snapshot()[probe] }
        val trace = File(context.cacheDir, "vpn-native-loadsweep-stage.txt")
        trace.writeText("STARTED\n")
        try {
            runBlocking { repo.setRule(AppNetRule(probe, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(probe))
            NetBlockerVpnService.startHybridDebugExperiment(
                context, probe, native = true
            )
            val deadline = SystemClock.elapsedRealtime() + 13_000L
            while (!NetBlockerVpnService.status.value.running &&
                SystemClock.elapsedRealtime() < deadline) Thread.sleep(100)
            assertTrue("VPN must become active", NetBlockerVpnService.status.value.running)
            val runs = listOf(
                Triple("stress2", 2, 262_144),
                Triple("stress4", 4, 524_288),
                Triple("stress8small", 8, 524_288),
            )
            for ((mode, flows, expectedBytes) in runs) {
                val before = VpnProbeResultReader.completedAt(mode) ?: 0L
                context.startActivity(Intent().setClassName(
                    probe, "com.thapp.gamebooster.engines.vpn.VpnProbeActivity"
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("gamebooster_vpn_auto_mode", mode))
                val timeout = SystemClock.elapsedRealtime() + 55_000L
                var finished = VpnProbeResultReader.completedAt(mode) ?: 0L
                while (finished <= before && SystemClock.elapsedRealtime() < timeout) {
                    val live = NetBlockerVpnService.status.value
                    assertTrue("VPN stopped during $mode: ${live.error}",
                        live.running && live.forwardingSupported)
                    Thread.sleep(200)
                    finished = VpnProbeResultReader.completedAt(mode) ?: 0L
                }
                assertTrue("$mode produced no fresh traffic result", finished > before)
                val result = VpnProbeResultReader.result(mode)
                val success = "completed=true; passed=$flows/$flows; " +
                    "bytes=$expectedBytes; failures=0"
                assertTrue("$mode transferred fewer bytes than required: $result",
                    result?.startsWith(success) == true)
                val state = NetBlockerVpnService.status.value
                trace.appendText(mode + ": running=" + state.running +
                    " inspected=" + state.inspectedBytes +
                    " dropped=" + state.droppedPackets +
                    " realPassed=" + success + " error=" + state.error + "\n")
                assertTrue("VPN failed during " + mode, state.running &&
                    state.forwardingSupported && state.error == null)
            }
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(context) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (previous != null) repo.setRule(previous) else repo.removeRule(probe)
            }
            trace.appendText("STOP=" + stopped + "\n")
            assertTrue(stopped)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
