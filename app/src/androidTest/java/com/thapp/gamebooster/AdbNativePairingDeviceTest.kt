package com.thapp.gamebooster

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbKeyStoreVault
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTls13Handshake
import com.thapp.gamebooster.privileged.adb.AdbClientEngine
import com.thapp.gamebooster.privileged.adb.AdbRsaIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in real device interoperability, with the SIX-DIGIT one-time code
 * visible in Android Settings. Never supply a hardcoded secret.
 *
 * am instrument -w -e class ...AdbNativePairingDeviceTest \
 *   -e gbPairPort <port> -e gbPairCode <code> -e gbConnectPort <port> ...
 */
@RunWith(AndroidJUnit4::class)
class AdbNativePairingDeviceTest {
    @Test fun nativeSpake2PairingThenTls13ShellAuthentication() {
        assumeTrue("Requires Android 11+ wireless pairing", Build.VERSION.SDK_INT >= 30)
        val params = InstrumentationRegistry.getArguments()
        val pairPort = params.getString("gbPairPort")?.toIntOrNull()
        val connectPort = params.getString("gbConnectPort")?.toIntOrNull()
        val oneTimeCode = params.getString("gbPairCode")
        assumeTrue("Real pairing requires explicitly displayed one-time settings code",
            pairPort in 1024..65535 && connectPort in 1024..65535 &&
                oneTimeCode?.matches(Regex("[0-9]{6}")) == true)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AdbKeyStoreVault(context)
        val native = AdbTls13Handshake(vault, AdbClientEngine(AdbRsaIdentity()))
        val digits = requireNotNull(oneTimeCode).toCharArray()
        assertTrue("ADB PAKE pairing rejected", runBlocking {
            native.pairWithCode(requireNotNull(pairPort), digits)
        })
        assertTrue("Paired TLS ADB did not authenticate as uid 2000", runBlocking {
            native.verifiedShellConnection(requireNotNull(connectPort))
        })
        assertTrue("Certificate pin was not persisted", vault.pinnedServerFingerprint() != null)
    }
}
