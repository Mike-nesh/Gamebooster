package com.thapp.gamebooster.engines.vpn

import android.net.VpnService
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
import org.junit.Test
import org.junit.runner.RunWith

/** Dedicated AVD test: keep the real Android VPN active during host-managed network chaos. */
@RunWith(AndroidJUnit4::class)
class QaVpnChaosDeviceTest {
    @Test fun keepNativeVpnRunningDuringHostChaosWindow() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        assertTrue("Explicit Android VPN consent required", VpnService.prepare(ctx) == null)
        val pkg = "com.thapp.gamebooster.vpnprobe"
        val repo = EntryPointAccessors.fromApplication(ctx.applicationContext,
            VpnDeviceAcceptanceEntryPoint::class.java).networkPolicies()
        val original = runBlocking { repo.snapshot()[pkg] }
        try {
            runBlocking { repo.setRule(AppNetRule(pkg, AppNetPolicy.ALLOW)) }
            assertTrue(HybridDebugAuthorization.arm(pkg))
            NetBlockerVpnService.startHybridDebugExperiment(ctx, pkg, native = true)
            val startup = SystemClock.elapsedRealtime() + 30_000L
            while (!NetBlockerVpnService.status.value.running && SystemClock.elapsedRealtime() < startup)
                Thread.sleep(100)
            assertTrue("Native VPN did not start for chaos test", NetBlockerVpnService.status.value.running)
            Log.i("GBVpnChaosQA", "READY start=" + SystemClock.elapsedRealtime())
            val deadline = SystemClock.elapsedRealtime() + 95_000L
            var wasStopped = false
            while (SystemClock.elapsedRealtime() < deadline) {
                val state = NetBlockerVpnService.status.value
                if (!state.running) wasStopped = true
                Log.i("GBVpnChaosQA", "SAMPLE running=" + state.running +
                    " inspectedBytes=" + state.inspectedBytes + " error=" + state.error)
                Thread.sleep(1000)
            }
            Log.i("GBVpnChaosQA", "FINISHED wasStopped=" + wasStopped +
                " final=" + NetBlockerVpnService.status.value)
        } finally {
            val released = runBlocking { NetBlockerVpnService.stopAndAwait(ctx) }
            HybridDebugAuthorization.revoke()
            runBlocking {
                if (original != null) repo.setRule(original) else repo.removeRule(pkg)
            }
            Log.i("GBVpnChaosQA", "CLEANUP released=" + released)
            assertTrue("Failed to release TUN after chaos", released)
            assertFalse(NetBlockerVpnService.status.value.running)
        }
    }
}
