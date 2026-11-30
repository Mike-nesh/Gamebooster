package com.thapp.gamebooster.engines.vpn

import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.MainActivity
import org.junit.Assert.assertNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Explicitly authorized Xiaomi Android 16 lab consent. Only opens the public
 * Android VPN permission dialog. Does not grant AppOps or system privileges.
 * A lab operator must interact with the actual system dialog; otherwise
 * this test fails without creating a TUN or changing system network state.
 */
@RunWith(AndroidJUnit4::class)
class VpnConsentPhysicalXiaomiDeviceTest {
    @Test fun requestConsentUsingOfficialSystemDialog() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        assumeTrue("Explicit lab opt-in required",
            InstrumentationRegistry.getArguments()
                .getString("gbXiaomiVpnConsent") == "true")
        assumeTrue("Physical Xiaomi Android 16 only",
            Build.MANUFACTURER.equals("xiaomi", ignoreCase = true) &&
                Build.VERSION.SDK_INT == 36)
        val context = instrumentation.targetContext
        val prompt = VpnService.prepare(context)
        if (prompt == null) {
            Log.i("GbVpnPhysicalConsent", "ALREADY_GRANTED")
            return
        }
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        instrumentation.runOnMainSync {
            activity.startActivityForResult(prompt, 5110)
        }
        Log.i("GbVpnPhysicalConsent", "WAITING_FOR_ANDROID_DIALOG")
        val deadline = SystemClock.elapsedRealtime() + 65_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (VpnService.prepare(context) == null) {
                Log.i("GbVpnPhysicalConsent", "GRANTED_BY_ANDROID_DIALOG")
                return
            }
            Thread.sleep(250L)
        }
        assertNull("Android VPN consent remains denied; no live VPN test started",
            VpnService.prepare(context))
    }
}
