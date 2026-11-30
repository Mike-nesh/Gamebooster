package com.thapp.gamebooster

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelRuntimeEntryPoint
import com.thapp.gamebooster.infrastructure.adb_wireless.MasterDaemonStart
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in, non-mutating verification: an existing ROOT daemon is reused and a
 * SELinux-blocked daemon is rejected without creating or replacing a process.
 */
@RunWith(AndroidJUnit4::class)
class NativeDaemonOwnerGuardDeviceTest {
    @Test
    fun userActionRejectsBlockedDaemonAndNeverLabelsShellAsRoot() = runBlocking {
        val expected = InstrumentationRegistry.getArguments()
            .getString("gbExpectedDaemonOwner")
        assumeTrue("Explicit daemon guard test opt-in required",
            expected == "root" || expected == "selinux-blocked" || expected == "no-root")

        val context = InstrumentationRegistry.getInstrumentation()
            .targetContext.applicationContext
        val daemon = EntryPointAccessors.fromApplication(
            context, AdbTunnelRuntimeEntryPoint::class.java,
        ).daemon()

        withTimeout(12_000L) {
            if (expected == "root") {
                assumeTrue("A running ROOT daemon is required",
                    daemon.isRunning() && daemon.status().contains("ready uid=0 "))
                val result = daemon.installAndStartByUserAction(userConfirmed = true)
                assertTrue("Expected reuse of existing ROOT daemon, got $result",
                    result is MasterDaemonStart.Spawned)
            } else if (expected == "no-root") {
                assumeTrue("An unprivileged emulator is required",
                    !daemon.isRunning())
                val result = daemon.installAndStartByUserAction(userConfirmed = true)
                assertTrue(
                    "Expected fail-closed no-root result, got $result",
                    result is MasterDaemonStart.Failure &&
                        result.reason.contains("Root no autorizado"),
                )
            } else {
                assumeTrue("SELinux-blocked socket must not report running", !daemon.isRunning())
                val result = daemon.installAndStartByUserAction(userConfirmed = true)
                assertTrue(
                    "Expected fail-closed SELinux result, got $result",
                    result is MasterDaemonStart.Failure &&
                        result.reason.contains("SELinux"),
                )
            }
        }
    }
}
