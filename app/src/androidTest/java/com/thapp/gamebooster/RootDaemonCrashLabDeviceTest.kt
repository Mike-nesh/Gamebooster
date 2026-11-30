package com.thapp.gamebooster

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelRuntimeEntryPoint
import com.thapp.gamebooster.infrastructure.adb_wireless.MasterDaemonStart
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in crash recovery test for an app-owned daemon on a disposable Magisk AVD.
 * The host validates its exact PID and executable, then issues SIGKILL between tests.
 * All launches and shutdowns occur through the real app Root pathway.
 */
@RunWith(AndroidJUnit4::class)
class RootDaemonCrashLabDeviceTest {
    private fun entry() = EntryPointAccessors.fromApplication(
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
        AdbTunnelRuntimeEntryPoint::class.java,
    ).daemon()

    private fun requireLab() {
        assumeTrue(
            "Explicitly authorized isolated emulator only",
            InstrumentationRegistry.getArguments().getString("gbRootCrashLab") == "true",
        )
    }

    @Test fun prepareAppOwnedDaemonForSigkill() = runBlocking {
        requireLab()
        val daemon = entry()
        assertFalse("Refusing to replace a pre-existing daemon", daemon.isRunning())
        val launched = withTimeout(45_000L) {
            daemon.installAndStartByUserAction(userConfirmed = true)
        }
        Log.i("GBRootCrashQA", "PREPARE " + launched + " status=" + daemon.status())
        assertTrue("Expected verified app-owned ROOT launch: " + launched, launched is MasterDaemonStart.Spawned)
        assertTrue("Expected responding daemon", daemon.isRunning())
        assertTrue("Expected UID=0", daemon.status().contains("uid=0"))
        // Leave only this test-owned daemon alive until the host checks PID and kills it.
    }

    @Test fun verifyAndRestartAfterSigkill() = runBlocking {
        requireLab()
        val daemon = entry()
        val alreadyRecovered = daemon.isRunning()
        Log.i("GBRootCrashQA", "POST_SIGKILL autoRecovered=" + alreadyRecovered +
            " status=" + daemon.status())
        try {
            if (!alreadyRecovered) {
                val restarted = withTimeout(45_000L) {
                    daemon.installAndStartByUserAction(userConfirmed = true)
                }
                Log.i("GBRootCrashQA", "MANUAL_RESTART " + restarted)
                assertTrue(
                    "Root daemon failed to recover through normal user action: " + restarted,
                    restarted is MasterDaemonStart.Spawned,
                )
            }
            assertTrue("Daemon not reachable after recovery", daemon.isRunning())
            assertTrue("Recovered daemon identity is not root", daemon.status().contains("uid=0"))
        } finally {
            if (daemon.isRunning()) {
                val stopped = withTimeout(25_000L) { daemon.shutdownByUserAction(true) }
                assertTrue("SIGKILL recovery left daemon running after shutdown", stopped)
                assertFalse("Orphan native daemon after shutdown", daemon.isRunning())
            }
        }
    }
}
