package com.thapp.gamebooster

import android.os.Process
import android.os.SystemClock
import android.util.Base64
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.handoff.AdbShellBridgeRegistry
import java.io.File
import java.security.SecureRandom
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Hardware test: HOST must start uid=2000 app_process after reading
 * cache/gb_shell_test_challenge through authorized adb run-as.
 * No privileged write or user-settings mutation is performed.
 */
@RunWith(AndroidJUnit4::class)
class AdbShellBinderDeviceTest {
    @Test
    fun shellUidBinderHandoffAndReadOnlyDiagnostics() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val nonce = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val token = InstrumentationRegistry.getArguments().getString("gbHostToken")
            ?.takeIf { it.matches(Regex("[A-Za-z0-9_-]{32,96}")) }
            ?: Base64.encodeToString(nonce, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        nonce.fill(0)
        val generation = AdbShellBridgeRegistry.expect(token)
        android.util.Log.i("GbShellHandoffProbe", "generation=" + generation + ";uid=" + Process.myUid())
        val challenge = File(context.cacheDir, "gb_shell_test_challenge")
        challenge.writeText(Process.myUid().toString() + "\n" + generation + "\n" +
            token + "\n" + context.applicationInfo.sourceDir + "\n")
        try {
            val deadline = SystemClock.elapsedRealtime() + 45_000L
            while (SystemClock.elapsedRealtime() < deadline &&
                AdbShellBridgeRegistry.service.value == null) {
                Thread.sleep(150)
            }
            val service = requireNotNull(AdbShellBridgeRegistry.service.value) {
                "No anonymous Binder was delivered from uid=2000"
            }
            assertEquals(1, service.protocolVersion)
            assertEquals(2000, service.serverUid)
            assertEquals(generation, service.sessionGeneration)
            assertTrue(service.ping(generation))
            assertTrue(service.readHardwareSnapshot().any { it.startsWith("api=") })
            assertTrue(service.readBatterySnapshot().isNotEmpty())
            assertTrue(service.readThermalSnapshot().size <= 32)
            val capabilities = service.capabilities
            assertTrue(capabilities.contains("shell-binder-v1"))
            android.util.Log.i("GbShellDiagnostics",
                "capabilities=" + capabilities.joinToString(","))
            android.util.Log.i("GbShellDiagnostics",
                "display=" + service.readDisplayModes(0).take(6).joinToString(";"))
            android.util.Log.i("GbShellDiagnostics",
                "process=" + service.readProcessState("com.thapp.gamebooster")
                    .take(4).joinToString(";"))
            assertTrue(service.rollbackAll())
            assertTrue(service.shutdownServer(generation))
        } finally {
            AdbShellBridgeRegistry.revoke()
            challenge.delete()
        }
    }
}
