package com.thapp.gamebooster.core.measurement

import com.thapp.gamebooster.core.command.FrameWindow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class AbBenchmarkEvaluatorEdgeTest {
    private fun reading(currentUa: Int?, time: Long = 0L) = TelemetrySample(
        averageFps = null,
        frameTimeMillis = null,
        onePercentLowFps = null,
        temperatureCelsius = null,
        batteryCurrentUa = currentUa,
        batteryLevelPercent = null,
        hasFrameTimePrivilege = false,
        capturedAtMillis = time,
    )

    @Test fun invalidIntMinBatteryReadingCannotClaimImprovement() {
        val result = AbBenchmarkEvaluator.evaluate(
            actionNumber = 1, actionTitle = "test",
            before = reading(Int.MIN_VALUE),
            after = reading(0),
        )
        assertNull(result.batteryCurrentDeltaUa)
        assertFalse(result.batteryImproved)
    }

    @Test fun notFiniteFpsDoesNotGenerateInventedMetrics() {
        val sample = AbBenchmarkEvaluator.fromFrameWindow(
            window = FrameWindow(fps = Double.NaN, p95Millis = 16.0, frames = 1, seconds = 1.0),
            temperatureCelsius = null, batteryCurrentUa = null, batteryLevelPercent = null,
            hasFrameTimePrivilege = true, capturedAtMillis = 0,
        )
        assertNull(sample.frameTimeMillis)
        assertNull(sample.onePercentLowFps)
        assertFalse(sample.hasFrameMetrics)
    }

    @Test fun validBatteryDifferencePreserved() {
        val result = AbBenchmarkEvaluator.evaluate(
            actionNumber = 1, actionTitle = "test",
            before = reading(-200_000, 1000L),
            after = reading(-150_000, 2000L),
        )
        assertEquals(-50_000, result.batteryCurrentDeltaUa)
    }
}
