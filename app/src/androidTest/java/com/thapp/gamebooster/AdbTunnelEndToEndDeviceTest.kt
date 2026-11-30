package com.thapp.gamebooster

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelRuntimeEntryPoint
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTunnelState
import com.thapp.gamebooster.infrastructure.adb_wireless.handoff.AdbShellBridgeRegistry
import dagger.hilt.android.EntryPointAccessors
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real hardware end-to-end acceptance test over the phone's previously
 * authorized wireless adbd TLS port. No hardware tuning is applied.
 * The transient DEBUG VIP grant is restored in finally.
 */
@RunWith(AndroidJUnit4::class)
class AdbTunnelEndToEndDeviceTest {
    @Test fun authorizedWirelessAdbBootstrapsShellBinderWithVipGateAndShutdown() {
        runBlocking {
        val port = InstrumentationRegistry.getArguments().getString("gbConnectPort")
            ?.toIntOrNull()?.takeIf { it in 1024..65535 }
            ?: throw IllegalArgumentException("gbConnectPort must be a discovered local ADB TLS port")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val access = EntryPointAccessors.fromApplication(
            context.applicationContext, AdbTunnelRuntimeEntryPoint::class.java,
        )
        val vip = access.vip()
        val before = vip.snapshot
        val beforeMessage = vip.lastMessage
        val tunnel = access.orchestrator()
        try {
            withTimeout(45_000L) {
                val connectionVerified = access.pairing().connectExplicitly(port)
                assertTrue(
                    "ADB TLS verification failed: ${access.pairing().pairingState.value}",
                    connectionVerified,
                )
                if (!vip.refreshFromMemoryClock().isUnlocked) {
                    assertFalse("Tunnel must be VIP-gated",
                        tunnel.connectAfterVerifiedPairing(port))
                    assertTrue(tunnel.state.value is AdbTunnelState.VipRequired)
                }
                if (!vip.refreshFromMemoryClock().isUnlocked) {
                    assertTrue(vip.grantDebugRewardTwoHours("instrumentation-adb-e2e").isUnlocked)
                }
                assertTrue("Wireless ADB bootstrap to app_process must succeed",
                    tunnel.connectAfterVerifiedPairing(port))
                val ready = tunnel.state.value as? AdbTunnelState.Ready
                    ?: throw AssertionError("Shell Binder did not enter Ready state")
                val binder = requireNotNull(AdbShellBridgeRegistry.service.value)
                assertEquals(Process.SHELL_UID, binder.serverUid)
                assertEquals(ready.generation, binder.sessionGeneration)
                assertTrue(binder.ping(ready.generation))
                assertTrue(ready.capabilities.contains("shell-binder-v1"))
                assertTrue(binder.readHardwareSnapshot().isNotEmpty())
                Log.i("GbTunnelE2E", "verified=true port=" + port +
                    " generation=" + ready.generation +
                    " capabilities=" + ready.capabilities.joinToString(","))
                // Simulate a daemon death without modifying the OS:
                // the shell process exits voluntarily after rollback.
                assertTrue(binder.shutdownServer(ready.generation))
                val recovered = withTimeout(20_000L) {
                    tunnel.state.filterIsInstance<AdbTunnelState.Ready>()
                        .first { it.generation != ready.generation }
                }
                assertTrue(recovered.generation > ready.generation)
                assertEquals(Process.SHELL_UID,
                    requireNotNull(AdbShellBridgeRegistry.service.value).serverUid)
                Log.i("GbTunnelE2E", "watchdogRecovered=true newGeneration=" +
                    recovered.generation)
            }
        } finally {
            withContext(NonCancellable) {
                val restored = tunnel.disconnect()
                Log.i("GbTunnelE2E", "rollbackAndShutdown=" + restored)
                vip.snapshot = before
                vip.lastMessage = beforeMessage
                vip.refreshFromMemoryClock()
                assertTrue("Tunnel must restore settings before teardown", restored)
            }
        }
        }
    }
}
