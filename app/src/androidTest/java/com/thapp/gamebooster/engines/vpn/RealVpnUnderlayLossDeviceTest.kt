package com.thapp.gamebooster.engines.vpn

import android.content.Context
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

/**
 * External ADB harness MUST disable then restore Wi-Fi after
 * GB_VPN_UNDERLAY_READY is logged. Do not run as a standalone suite.
 * No cellular toggle, no stored-Wi-Fi deletion, no root or OS bypass.
 */
@RunWith(AndroidJUnit4::class)
class RealVpnUnderlayLossDeviceTest {
    @Test fun physicalNetworkLossMustFailClosedWithoutLeakingActiveVpn() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assumeTrue(Build.VERSION.SDK_INT >= 30 && VpnService.prepare(ctx) == null)
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        assumeTrue("This controlled test requires active Wi-Fi",
            cm.getNetworkCapabilities(cm.activeNetwork)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true)
        assertFalse("Stop any prior VPN first", NetBlockerVpnService.status.value.running)
        val pkg = "com.thapp.gamebooster.vpnprobe"
        val repo = EntryPointAccessors.fromApplication(
            ctx.applicationContext, VpnDeviceAcceptanceEntryPoint::class.java)
            .networkPolicies()
        val original = runBlocking { repo.snapshot()[pkg] }
        try {
            runBlocking { repo.setRule(AppNetRule(pkg, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(pkg))
            NetBlockerVpnService.startHybridDebugExperiment(
                ctx, pkg, native = true, mixed = false)
            // Cold startup on Magisk AVD can be slower; fail if not ready by 30s.
            val startDeadline = SystemClock.elapsedRealtime() + 30_000L
            while (!NetBlockerVpnService.status.value.running &&
                SystemClock.elapsedRealtime() < startDeadline) Thread.sleep(100L)
            assertTrue("VPN failed before network loss",
                NetBlockerVpnService.status.value.running &&
                NetBlockerVpnService.status.value.forwardingSupported)
            Log.i("GbVpnTransition", "GB_VPN_UNDERLAY_READY wifi=true")
            println("GB_VPN_UNDERLAY_READY")
            val deadline = SystemClock.elapsedRealtime() + 50_000L
            var stoppedAt = 0L
            while (SystemClock.elapsedRealtime() < deadline) {
                if (!NetBlockerVpnService.status.value.running) {
                    stoppedAt = SystemClock.elapsedRealtime()
                    break
                }
                Thread.sleep(200L)
            }
            val after = NetBlockerVpnService.status.value
            Log.i("GbVpnTransition", "STOPPED=" + (stoppedAt != 0L) +
                " running=" + after.running + " error=" + after.error)
            assertTrue("Security: old VPN kept running after underlay loss",
                stoppedAt != 0L && !after.running)
        } finally {
            val stopped = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (original == null) repo.removeRule(pkg) else repo.setRule(original)
            }
            Log.i("GbVpnTransition", "FINALLY_RESTORED=true")
            assertTrue("VPN could not release Android TUN", stopped)
        }
        assertFalse(NetBlockerVpnService.status.value.running)
    }
}
