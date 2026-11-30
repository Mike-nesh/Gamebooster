package com.thapp.gamebooster.core.measurement

import com.thapp.gamebooster.core.command.FrameWindow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AbFramePercentileIntegrityTest {
    private fun sample(p99: Double, time: Long): TelemetrySample =
        AbBenchmarkEvaluator.fromFrameWindow(
            window = FrameWindow(fps = 60.0, p95Millis = 18.0, p99Millis = p99,
                frames = 120, seconds = 2.0),
            temperatureCelsius = null,
            batteryCurrentUa = null,
            batteryLevelPercent = null,
            hasFrameTimePrivilege = true,
            capturedAtMillis = time,
        )

    @Test fun p95CannotBeRelabelledAsOnePercentLow() {
        val reading = sample(0.0, 1000L)
        assertTrue(reading.hasFrameMetrics)
        assertEquals(1000.0 / 60.0, reading.frameTimeMillis!!, 0.0001)
        assertNull(reading.onePercentLowFps)
    }

    @Test fun invalidP99CannotProduceOnePercentLow() {
        assertNull(sample(Double.NaN, 1000L).onePercentLowFps)
        assertNull(sample(Double.POSITIVE_INFINITY, 1000L).onePercentLowFps)
    }

    @Test fun actualP99SupportsOnePercentLow() {
        assertEquals(40.0, sample(25.0, 1000L).onePercentLowFps!!, 0.0001)
    }

    @Test fun missingP99NeverProducesOnePercentLowComparison() {
        val report = AbBenchmarkEvaluator.evaluate(25, "benchmark",
            sample(0.0, 1000L), sample(20.0, 3000L))
        assertTrue(report.hasComparableMeasurements)
        assertNull(report.onePercentLowDeltaFps)
        assertFalse(report.onePercentLowImproved)
    }

    @Test fun sameAcquisitionCannotCompareEvenWithDifferentInputs() {
        val report = AbBenchmarkEvaluator.evaluate(25, "benchmark",
            sample(30.0, 1000L), sample(20.0, 1000L))
        assertFalse(report.hasComparableMeasurements)
        assertFalse(report.frameTimeImproved)
        assertNull(report.onePercentLowDeltaFps)
    }
}
