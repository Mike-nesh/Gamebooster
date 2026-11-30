package com.thapp.gamebooster

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.thapp.gamebooster.infrastructure.adb_wireless.MdnsAdbDiscovery
import com.thapp.gamebooster.ui.adb.localDeviceIpAddresses
import com.thapp.gamebooster.ui.adb.selectOwnAdbConnectPort
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Read-only on-device mDNS check: no shell, pairing codes, or root. */
@RunWith(AndroidJUnit4::class)
class AdbOwnMdnsDiscoveryDeviceTest {
    @Test
    fun detectsThisPhonesWirelessAdbConnectService() {
        assertTrue("ADB wireless needs API 30+", Build.VERSION.SDK_INT >= 30)
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        if (Build.VERSION.SDK_INT >= 37) {
            assertTrue(
                "ACCESS_LOCAL_NETWORK denied to Gamebooster",
                ContextCompat.checkSelfPermission(
                    context, Manifest.permission.ACCESS_LOCAL_NETWORK,
                ) == PackageManager.PERMISSION_GRANTED,
            )
        }
        val ownIps = localDeviceIpAddresses()
        assertTrue("Device has no local IP interfaces", ownIps.isNotEmpty())
        val discovery = MdnsAdbDiscovery(context)
        try {
            assertTrue("Android NsdManager could not start discovery", discovery.start())
            val selected = runBlocking {
                withTimeoutOrNull(14_000L) {
                    discovery.services.first { services ->
                        selectOwnAdbConnectPort(services, ownIps) != null
                    }
                }
            }
            assertNotNull(
                "No _adb-tls-connect._tcp service for this phone after 14s",
                selected,
            )
            val port = selectOwnAdbConnectPort(checkNotNull(selected), ownIps)
            assertTrue("Discovered invalid connection port", port != null && port in 1024..65535)
            android.util.Log.i("GB_ADB_MDNS_TEST", "Own device connect service found on port $port")
        } finally {
            discovery.stop()
        }
    }
}
