package com.thapp.gamebooster

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelRuntimeEntryPoint
import com.thapp.gamebooster.infrastructure.adb_wireless.MasterDaemonStart
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicit lab-only acceptance for the actual app-owned ROOT daemon path.
 * Uses the app's verified-APK deployment, never a copied shell substitute.
 * Shuts down only a daemon started by this test.
 */
@RunWith(AndroidJUnit4::class)
class RootDaemonLifecycleInstrumentedTest {
    @Test fun daemonRootLaunchProtocolAndCleanShutdown() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
        val daemon = EntryPointAccessors.fromApplication(
            app, AdbTunnelRuntimeEntryPoint::class.java,
        ).daemon()
        val initiallyRunning = daemon.isRunning()
        var startedHere = false
        Log.i("GBRootDaemonQA", "before=" + daemon.status() + ",running=" + initiallyRunning)
        try {
            val result = withTimeout(45_000L) {
                daemon.installAndStartByUserAction(userConfirmed = true)
            }
            Log.i("GBRootDaemonQA", "launch=" + result)
            startedHere = !initiallyRunning && result is MasterDaemonStart.Spawned
            assertTrue(
                "ROOT DAEMON: verified app-owned daemon did not start: " + result,
                result is MasterDaemonStart.Spawned,
            )
            val active = daemon.isRunning()
            val identity = daemon.status()
            val protocol = daemon.inspectGbmdProtocol()
            Log.i("GBRootDaemonQA", "active=" + active + ",identity=" + identity +
                ",protocol=" + protocol)
            assertTrue("ROOT DAEMON: socket/ping unavailable", active)
            assertTrue("ROOT DAEMON: status lacks uid=0: " + identity, identity.contains("uid=0"))
            assertTrue(
                "ROOT DAEMON: GBMD protocol unsupported: " + protocol,
                protocol.contains("GBMD/v2"),
            )
            delay(500)
        } finally {
            if (startedHere) {
                val stop = withTimeout(25_000L) {
                    daemon.shutdownByUserAction(userConfirmed = true)
                }
                delay(800)
                Log.i("GBRootDaemonQA", "stop=" + stop + ",runningAfter=" + daemon.isRunning())
                assertTrue("ROOT DAEMON: failed authorized clean shutdown", stop)
                assertFalse("ROOT DAEMON: orphan still responding", daemon.isRunning())
            }
        }
    }
}
