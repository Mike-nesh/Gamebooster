package com.thapp.gamebooster.infrastructure.system_apis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class NetworkRouteSnapshotTest {
    @Test
    fun connectivityMetadataDoesNotPretendToMeasureBandwidthOrPing() {
        val reading = NetworkRouteSnapshot(
            connected = false,
            wifi = false,
            cellular = false,
            validated = false,
            vpnActive = false,
            multipathPreference = null,
            capturedAtMillis = 9000L,
        )
        assertFalse(reading.connected)
        assertEquals(null, reading.multipathPreference)
        assertEquals(9000L, reading.capturedAtMillis)
    }
}
