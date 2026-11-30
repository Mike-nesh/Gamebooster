package com.thapp.gamebooster.engines.vpn

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Reads only numeric debug VPN counters from the app's private cache. */
@RunWith(AndroidJUnit4::class)
class NativeVpnDataplaneCountersDeviceTest {
    @Test fun lastDebugVpnSessionHasAccountedNativePacketCounters() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File(context.cacheDir, "vpn-native-dataplane-final.txt")
        assertTrue("No completed debug VPN transport stats", file.isFile)
        val keys = setOf(
            "inspected", "forwardedBytes", "deliveredBytes",
            "nativeTunInputPackets", "nativeTunInputBytes",
            "nativeTunOutputPackets", "nativeTunOutputBytes",
            "forwarded", "delivered", "dropped", "ingressDenied",
            "nativeRepliesDenied", "allowedReplyQueueDrops",
            "nativeWriteBackpressureRetries", "nativeReplyMalformed",
            "nativeReplyMissingIpv4Flow", "nativeReplyMissingIpv6Flow",
            "nativeReplyExpired", "nativeReplyBadPreflight",
            "gatewayTcpAccepted", "gatewayTcpBytes", "gatewayUdpPackets",
            "gatewayDenied", "tcpDestinationRejected",
            "tcpProtectionRejected", "tcpIoFailures"
        )
        val metrics = file.readLines().mapNotNull { line ->
            val parts = line.split('=', limit = 2)
            if (parts.size != 2 || parts[0] !in keys) null
            else parts[0] to parts[1].toLongOrNull()
        }.filter { it.second != null }.toMap()
        assertTrue("Missing ingress metric", metrics.containsKey("inspected"))
        assertTrue("No native ingress sampled", (metrics["inspected"] ?: 0L) > 0L)
        assertTrue("Missing native transport bytes", metrics.containsKey("forwardedBytes"))
        val output = keys.sorted().mapNotNull { key ->
            metrics[key]?.let { key + "=" + it }
        }.joinToString("; ")
        Log.i("GbVpnDataplane", output)
        println("GB_VPN_NATIVE_COUNTS " + output)
    }
}
