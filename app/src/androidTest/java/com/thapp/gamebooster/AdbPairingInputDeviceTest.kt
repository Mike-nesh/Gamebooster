package com.thapp.gamebooster

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbKeyStoreVault
import com.thapp.gamebooster.infrastructure.adb_wireless.AdbTls13Handshake
import com.thapp.gamebooster.privileged.adb.AdbClientEngine
import com.thapp.gamebooster.privileged.adb.AdbRsaIdentity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/** Invalid input must neither touch stored trust nor retain a pairing secret. */
@RunWith(AndroidJUnit4::class)
class AdbPairingInputDeviceTest {
    @Test fun invalidPortErasesCodeAndPreservesPin() = verifyRejectedInput(0, "123456")

    @Test fun invalidCodeErasesInputAndPreservesPin() = verifyRejectedInput(12345, "bad")

    private fun verifyRejectedInput(port: Int, input: String) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val vault = AdbKeyStoreVault(context)
        val before = vault.pinnedServerFingerprint()
        val handshake = AdbTls13Handshake(vault, AdbClientEngine(AdbRsaIdentity()))
        val code = input.toCharArray()
        try {
            handshake.pairWithCode(port, code)
            fail("Invalid pairing input accepted")
        } catch (_: IllegalArgumentException) {
            assertArrayEquals(CharArray(code.size), code)
            assertArrayEquals(before, vault.pinnedServerFingerprint())
        }
    }
}
