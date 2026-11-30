package com.thapp.gamebooster

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelRuntimeEntryPoint
import com.thapp.gamebooster.infrastructure.adb_wireless.MasterDaemonStart
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Hardware acceptance for APK-verified native GBMD daemon. Requires an
 * already authorized local wireless ADB TLS session. No hardware tuning.
 */
@RunWith(AndroidJUnit4::class)
class AdbNativeDaemonDeviceTest {
    @Test fun neverMislabelsExistingRootDaemonAsShellAndLaunchesOnlyWhenFree() {
        runBlocking {
            val port = InstrumentationRegistry.getArguments().getString("gbConnectPort")
                ?.toIntOrNull()?.takeIf { it in 1024..65535 }
                ?: error("Device-local ADB TLS port required")
            val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext
            val components = EntryPointAccessors.fromApplication(
                app, AdbTunnelRuntimeEntryPoint::class.java,
            )
            val daemon = components.daemon()
            val wasRunning = daemon.isRunning()
            try {
                withTimeout(45_000L) {
                    assertTrue("Local ADB TLS key not authorized",
                        components.pairing().connectExplicitly(port))
                    val statusBefore = if (wasRunning) daemon.status() else "none"
                    val start = daemon.installAndStartViaAdbByUserAction(true)
                    Log.i("GbNativeDaemon",
                        "existing=" + statusBefore + " requestedAdb=" + start)
                    if (wasRunning && statusBefore.contains("uid=0")) {
                        assertTrue("ROOT daemon must never be claimed as an ADB launch",
                            start is MasterDaemonStart.Failure)
                    } else {
                        assertTrue("APK-verified ADB daemon did not start: " + start,
                            start is MasterDaemonStart.Spawned)
                        assertTrue(daemon.isRunning())
                    }
                    Log.i("GbNativeDaemon", "protocol=" + daemon.inspectGbmdProtocol())
                }
            } finally {
                if (!wasRunning) {
                    withContext(NonCancellable) {
                        val shutdown = daemon.shutdownByUserAction(true)
                        Log.i("GbNativeDaemon", "shutdown=" + shutdown)
                        // An unavailable daemon after failed spawn needs no stop.
                        assertTrue("Native daemon remained running",
                            shutdown || !daemon.isRunning())
                    }
                }
            }
        }
    }
}
