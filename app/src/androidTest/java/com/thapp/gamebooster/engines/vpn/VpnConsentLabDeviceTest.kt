package com.thapp.gamebooster.engines.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.thapp.gamebooster.MainActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in emulator-only manual Android consent test.
 * Never grants ACTIVATE_VPN via shell, AppOps or private Android APIs.
 * The OS permission dialog must be approved by a human/test-lab operator.
 * Excluded from ordinary instrumentation suites without the lab argument.
 */
@RunWith(AndroidJUnit4::class)
class VpnConsentLabDeviceTest {
    @Test fun androidOsVpnConsentIsExplicitlyApproved() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("Requires explicit opt-in", InstrumentationRegistry.getArguments()
            .getString("gbVpnConsentLab") == "true")
        // Modern Google API AVDs use google/sdk_gphone fingerprints rather than generic.
        // Keep consent testing strictly on emulated hardware; never grant it via shell.
        assumeTrue("Only dedicated Android emulator",
            Build.HARDWARE.equals("ranchu", ignoreCase = true) ||
                Build.HARDWARE.equals("goldfish", ignoreCase = true) ||
                Build.FINGERPRINT.contains("generic", ignoreCase = true))
        val context = instrumentation.targetContext
        val request = VpnService.prepare(context)
        if (request == null) {
            Log.i("GbVpnConsentLab", "ALREADY_GRANTED")
            return
        }
        // Instrumentation starts a foreground activity AFTER the runner
        // force-stops the target process; otherwise Android denies a
        // background attempt to launch the system confirmation dialog.
        val foreground = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        instrumentation.runOnMainSync {
            foreground.startActivityForResult(request, VPN_CONSENT_REQUEST_CODE)
        }
        Log.i("GbVpnConsentLab", "WAITING_FOR_ANDROID_OS_CONSENT")
        val deadline = SystemClock.elapsedRealtime() + 45_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (VpnService.prepare(context) == null) {
                Log.i("GbVpnConsentLab", "GRANTED_BY_ANDROID_DIALOG")
                return
            }
            Thread.sleep(250L)
        }
        assertNull("Android VPN consent was not approved; no network test was run",
            VpnService.prepare(context))
    }

    private companion object {
        const val VPN_CONSENT_REQUEST_CODE = 5109
    }
}
