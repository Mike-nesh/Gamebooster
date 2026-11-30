package com.thapp.gamebooster.engines.vpn

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VpnProbeResultReaderDeviceTest {
    @Test fun instrumentedProbeReaderCanObserveTestOnlyResult() {
        val result = VpnProbeResultReader.result("stress")
        assertNotNull("Disposable test app must expose its last stress result", result)
        assertTrue("Expected a bounded probe result", result!!.contains("passed="))
        assertTrue("Expected completion timestamp",
            (VpnProbeResultReader.completedAt("stress") ?: 0L) > 0L)
    }
}
