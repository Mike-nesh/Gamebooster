package com.thapp.gamebooster

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.ipc.LocalSocketClientAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Opt-in read-only diagnostic. Does not start, stop, or reconfigure the daemon. */
@RunWith(AndroidJUnit4::class)
class NativeDaemonSocketDiagnosticDeviceTest {
    @Test
    fun appCanReadStatusFromPrivilegedNativeDaemon() {
        assumeTrue(
            "Explicit native socket diagnostic opt-in required",
            InstrumentationRegistry.getArguments().getString("gbProbeDaemonIpc") == "true",
        )
        val response = try {
            runBlocking { LocalSocketClientAdapter().status() }
        } catch (failure: Exception) {
            throw AssertionError(
                "Native daemon socket failed: " + failure.javaClass.simpleName +
                    ": " + failure.message.orEmpty().take(180),
                failure,
            )
        }
        assertTrue(
            "Native daemon denied read-only STATUS: " + response.message,
            response.successful,
        )
    }
}
