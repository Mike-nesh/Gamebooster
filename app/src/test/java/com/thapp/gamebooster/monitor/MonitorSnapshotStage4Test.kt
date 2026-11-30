package com.thapp.gamebooster.monitor

import com.thapp.gamebooster.infrastructure.system_apis.NetworkRouteSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorSnapshotStage4Test {
    @Test
    fun legacySnapshotStillConstructsWithOriginalArguments() {
        val snapshot = MonitorSnapshot(
            frameRate = null,
            battery = null,
            memory = null,
            capturedAtMillis = 123L,
        )
        assertEquals(123L, snapshot.capturedAtMillis)
        assertFalse(snapshot.hasAnyData)
    }

    @Test
    fun disconnectedNetworkIsNotMisclassifiedAsMeasuredPerformance() {
        val snapshot = MonitorSnapshot(
            frameRate = null,
            battery = null,
            memory = null,
            capturedAtMillis = 123L,
            networkRoute = NetworkRouteSnapshot(false, false, false, false, false, null, 123L),
        )
        assertFalse(snapshot.hasAnyData)
        assertTrue(snapshot.networkRoute != null)
    }

    @Test
    fun memoryPercentStaysBoundedWhenReadingIsInconsistent() {
        val reading = MemorySnapshot(
            totalBytes = 100,
            availableBytes = 150,
            isLowMemory = false,
        )
        assertEquals(0, reading.usedPercent)
        assertEquals(0L, reading.usedBytes)
    }
}
