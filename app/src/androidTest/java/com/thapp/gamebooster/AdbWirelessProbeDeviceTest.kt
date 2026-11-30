package com.thapp.gamebooster

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbKeyStoreVault
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbMdnsDiscoveryManager
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTls13Handshake
import com.thapp.gamebooster.privileged.adb.AdbClientEngine
import com.thapp.gamebooster.privileged.adb.AdbRsaIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Probes local ADB discovery and previously paired TLS without any system
 * settings mutation. A failed TLS probe is not treated as consent to pair.
 */
@RunWith(AndroidJUnit4::class)
class AdbWirelessProbeDeviceTest {
    @Test fun discoverAndCheckPreviouslyAuthorizedAdbPort() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val port = InstrumentationRegistry.getArguments().getString("gbConnectPort")
            ?.toIntOrNull()?.takeIf { it in 1024..65535 }
        val discovery = AdbMdnsDiscoveryManager(context)
        val started = discovery.start()
        try {
            val until = android.os.SystemClock.elapsedRealtime() + 8_000L
            while (android.os.SystemClock.elapsedRealtime() < until &&
                discovery.services.value.none { !it.pairing }) {
                Thread.sleep(250)
            }
            val results = discovery.services.value
            Log.i("GbWirelessProbe", "mdnsStarted=$started found=" +
                results.joinToString(";") {
                    (if (it.pairing) "PAIR" else "TLS") + ":" + it.port +
                        ":" + (it.hostAddress ?: "unresolved")
                })
            assertTrue("mDNS result bound must be <=32", results.size <= 32)
        } finally {
            discovery.stop()
        }
        if (port != null) {
            val authorized = runBlocking {
                AdbTls13Handshake(AdbKeyStoreVault(context), AdbClientEngine(AdbRsaIdentity())).verifiedShellConnection(port)
            }
            Log.i("GbWirelessProbe", "port=$port previouslyPairedTlsUid2000=$authorized")
        }
    }
}
