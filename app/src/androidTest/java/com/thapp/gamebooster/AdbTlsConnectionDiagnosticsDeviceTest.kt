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

/** Opt-in, read-only TLS diagnostics: never re-pairs or changes certificate pins. */
@RunWith(AndroidJUnit4::class)
class AdbTlsConnectionDiagnosticsDeviceTest {
    @Test
    fun pairedLoopbackTlsConnectionVerifiesShellUid() {
        assumeTrue(Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
        val port = InstrumentationRegistry.getArguments().getString("gbConnectPort")
            ?.toIntOrNull()
        assumeTrue("A local ADB connect port is required", port in 1024..65535)

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AdbKeyStoreVault(context)
        val handshake = AdbTls13Handshake(vault, AdbClientEngine(AdbRsaIdentity()))

        assertTrue("ADB pairing is not recorded", !vault.pairedGuid().isNullOrBlank())
        assertTrue("ADB server fingerprint is not enrolled",
            vault.pinnedServerFingerprint()?.size == 32)

        val verified = try {
            runBlocking { handshake.verifiedShellConnection(requireNotNull(port)) }
        } catch (failure: Exception) {
            val diagnostic = generateSequence<Throwable>(failure) { it.cause }
                .take(5)
                .joinToString(" -> ") {
                    it.javaClass.simpleName + ":" + it.message.orEmpty().take(150)
                }
            throw AssertionError("ADB TLS rejected: $diagnostic")
        }
        assertTrue("ADB shell UID 2000 was not verified", verified)
    }
}
