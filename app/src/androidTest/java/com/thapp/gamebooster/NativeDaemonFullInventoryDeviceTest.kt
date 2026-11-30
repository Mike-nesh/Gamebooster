package com.thapp.gamebooster

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.ipc.LocalSocketClientAdapter
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicit opt-in, read-only acceptance on a lab with a running, UID-authorized
 * native GBMD/v2 daemon. No hardware mutation or daemon start occurs here.
 * Unavailable hardware is recorded, never invented as a successful capability.
 */
@RunWith(AndroidJUnit4::class)
class NativeDaemonFullInventoryDeviceTest {
    @Test
    fun allSeventeenSubsystemsRespondWithStrictDiagnostics() = runBlocking {
        assumeTrue(
            "Only with an explicitly prepared native daemon lab",
            InstrumentationRegistry.getArguments().getString("gbProbeDaemonInventory") == "true",
        )
        val socket = LocalSocketClientAdapter()
        withTimeout(45_000L) {
            val identity = socket.status()
            assertTrue("GB/v1 STATUS failed: ${identity.message}", identity.successful)
            assertTrue("Native daemon must run with root UID: ${identity.message}",
                identity.message.contains("ready uid=0 "))
            var supportedCount = 0
            var unavailableCount = 0
            for (id in 1..17) {
                val result = socket.readDiagnostics(id)
                assertEquals("Wrong subsystem ID", id, result.subsystemId)
                assertTrue("Subsystem $id returned ${result.statusText}",
                    result.status == 0 || result.status == 5)
                if (result.successful) {
                    supportedCount++
                    assertEquals(true, result.supported)
                    assertTrue("No cycle counter for $id", result.cycles != null)
                    assertTrue("No error counter for $id", result.errors != null)
                } else {
                    unavailableCount++
                    assertEquals(null, result.supported)
                    assertEquals(null, result.cycles)
                    assertEquals(null, result.errors)
                }
                Log.i("GBMDInventoryAcceptance",
                    "subsystem=$id status=${result.statusText} " +
                        "cycles=${result.cycles} errors=${result.errors}")
            }
            assertEquals("Every subsystem must produce exactly one bounded response",
                17, supportedCount + unavailableCount)
        }
    }
}
