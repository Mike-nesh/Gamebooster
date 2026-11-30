package com.thapp.gamebooster.infrastructure.telemetry

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareTelemetrySnapshotTest {
    @Test
    fun emptyProtectedTemperaturesDoNotBecomeFabricatedReadings() {
        val unavailable = HardwareTelemetrySnapshot(
            cpuTemperaturesCelsius = null,
            gpuTemperaturesCelsius = null,
            thermalStatus = null,
            thermalHeadroom = null,
            capturedAtMillis = 1L,
        )
        assertFalse(unavailable.hasMeasurements)
    }

    @Test
    fun thermalStatusWithoutCpuTemperaturesIsStillARealMeasurement() {
        val status = HardwareTelemetrySnapshot(
            cpuTemperaturesCelsius = null,
            gpuTemperaturesCelsius = null,
            thermalStatus = 2,
            thermalHeadroom = null,
            capturedAtMillis = 2L,
        )
        assertTrue(status.hasMeasurements)
    }
}
