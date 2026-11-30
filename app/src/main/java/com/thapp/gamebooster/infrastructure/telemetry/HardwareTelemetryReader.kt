package com.thapp.gamebooster.infrastructure.telemetry

import com.thapp.gamebooster.engines.thermal.ThermalHeadroomReader
import com.thapp.gamebooster.engines.thermal.ThermalHeadroomReading
import com.thapp.gamebooster.infrastructure.system_apis.HardwarePropsAdapter
import com.thapp.gamebooster.infrastructure.system_apis.ThermalStatusAdapter
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HardwareTelemetryReader @Inject constructor(
    private val temperatures: HardwarePropsAdapter,
    private val thermalStatus: ThermalStatusAdapter,
    private val headroomReader: ThermalHeadroomReader,
) {
    fun snapshot(): HardwareTelemetrySnapshot? {
        val headroom = (headroomReader.read() as? ThermalHeadroomReading.Available)?.headroom
        return HardwareTelemetrySnapshot(
            cpuTemperaturesCelsius = temperatures.cpuTemperaturesCelsius(),
            gpuTemperaturesCelsius = temperatures.gpuTemperaturesCelsius(),
            thermalStatus = thermalStatus.current(),
            thermalHeadroom = headroom,
            capturedAtMillis = System.currentTimeMillis(),
        ).takeIf { it.hasMeasurements }
    }
}
