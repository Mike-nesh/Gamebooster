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

/** Explicit ROOT lab: separate start and verify/stop across 300s deviceidle. */
@RunWith(AndroidJUnit4::class)
class RootDaemonDozeLabDeviceTest {
    private fun launcher() = EntryPointAccessors.fromApplication(
        InstrumentationRegistry.getInstrumentation().targetContext.applicationContext,
        AdbTunnelRuntimeEntryPoint::class.java,
    ).daemon()

    private fun requireLab() {
        assumeTrue(
            "User-approved isolated Magisk AVD only",
            InstrumentationRegistry.getArguments().getString("gbRootDozeLab") == "true",
        )
    }

    @Test fun startForFiveMinuteDozeLab() = runBlocking {
        requireLab()
        val daemon = launcher()
        val result = withTimeout(45_000L) {
            daemon.installAndStartByUserAction(userConfirmed = true)
        }
        val status = daemon.status()
        Log.i("GBRootDozeQA", "START result=" + result + " status=" + status)
        assertTrue("ROOT F4 Doze: app did not launch daemon: " + result,
            result is MasterDaemonStart.Spawned)
        assertTrue("ROOT F4 Doze: daemon not reachable", daemon.isRunning())
        assertTrue("ROOT F4 Doze: owner is not UID 0: " + status, status.contains("uid=0"))
        // Intentionally persists until second opted-in test. The emulator lab will always
        // run verifyAndStop after restoring Doze, even on failures.
    }

    @Test fun verifyAliveAfterFiveMinuteDozeAndStop() = runBlocking {
        requireLab()
        val daemon = launcher()
        val alive = daemon.isRunning()
        val status = daemon.status()
        Log.i("GBRootDozeQA", "AFTER-DOZE alive=" + alive + " status=" + status)
        try {
            assertTrue("ROOT F4 Doze: native daemon stopped or lost socket after 300s", alive)
            assertTrue("ROOT F4 Doze: daemon owner changed " + status, status.contains("uid=0"))
        } finally {
            if (alive) {
                val stopped = withTimeout(25_000L) { daemon.shutdownByUserAction(true) }
                assertTrue("ROOT F4 Doze: shutdown refused", stopped)
                assertFalse("ROOT F4 Doze: daemon still alive after stop", daemon.isRunning())
            }
        }
    }
}
