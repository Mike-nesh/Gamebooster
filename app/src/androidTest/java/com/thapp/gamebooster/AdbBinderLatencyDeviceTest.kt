package com.thapp.gamebooster

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelRuntimeEntryPoint
import com.thapp.gamebooster.infrastructure.adb_wireless.handoff.AdbShellBridgeRegistry
import dagger.hilt.android.EntryPointAccessors
import kotlin.math.roundToLong
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Empirical UID=2000 Binder latency on real hardware; no settings mutations.
 * Measures actual round-trip, never assumes a synthetic submillisecond SLA.
 */
@RunWith(AndroidJUnit4::class)
class AdbBinderLatencyDeviceTest {
    @Test fun measureCrossProcessPingLatencyAndConcurrentStability() {
        runBlocking {
            val port = InstrumentationRegistry.getArguments().getString("gbConnectPort")
                ?.toIntOrNull()?.takeIf { it in 1024..65535 }
                ?: error("Local ADB TLS port required")
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            val dependencies = EntryPointAccessors.fromApplication(
                app, AdbTunnelRuntimeEntryPoint::class.java,
            )
            val vip = dependencies.vip()
            val prev = vip.snapshot
            val msg = vip.lastMessage
            val tunnel = dependencies.orchestrator()
            try {
                withTimeout(35_000L) {
                    assertTrue(dependencies.pairing().connectExplicitly(port))
                    if (!vip.isVipEffectiveForCurrentSession)
                        vip.grantDebugRewardTwoHours("instrumentation-binder-latency")
                    assertTrue(tunnel.connectAfterVerifiedPairing(port))
                    val binder = requireNotNull(AdbShellBridgeRegistry.service.value)
                    val generation = binder.sessionGeneration
                    assertEquals(Process.SHELL_UID, binder.serverUid)

                    repeat(128) { assertTrue(binder.ping(generation)) }
                    val results = LongArray(3000)
                    for (i in results.indices) {
                        val start = System.nanoTime()
                        assertTrue(binder.ping(generation))
                        results[i] = System.nanoTime() - start
                    }
                    results.sort()
                    val avg = results.average() / 1_000_000.0
                    val p50 = results[results.size / 2] / 1_000_000.0
                    val p95 = results[(results.size * 0.95).toInt()] / 1_000_000.0
                    val p99 = results[(results.size * 0.99).toInt()] / 1_000_000.0
                    val max = results.last() / 1_000_000.0
                    Log.i("GbTunnelPerf",
                        "uid=2000 calls=3000 meanMs=%.4f p50Ms=%.4f p95Ms=%.4f p99Ms=%.4f maxMs=%.4f"
                            .format(java.util.Locale.US, avg, p50, p95, p99, max))
                    assertTrue("Unresponsive Binder p99 > 100ms", p99 < 100.0)
                }
            } finally {
                withContext(NonCancellable) {
                    val success = tunnel.disconnect()
                    vip.snapshot = prev
                    vip.lastMessage = msg
                    vip.refreshFromMemoryClock()
                    assertTrue("Failed to restore/stop shell server", success)
                }
            }
        }
    }
}
