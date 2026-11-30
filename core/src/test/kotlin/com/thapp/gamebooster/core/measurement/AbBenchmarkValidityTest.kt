package com.thapp.gamebooster.core.measurement

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AbBenchmarkValidityTest {
    private fun sample(
        time: Long,
        fps: Double? = null,
        temp: Float? = null,
        current: Int? = null,
        privileged: Boolean = false,
    ) = TelemetrySample(
        averageFps = fps,
        frameTimeMillis = fps?.let { 1000.0 / it },
        onePercentLowFps = fps?.minus(5.0),
        temperatureCelsius = temp,
        batteryCurrentUa = current,
        batteryLevelPercent = null,
        hasFrameTimePrivilege = privileged,
        capturedAtMillis = time,
    )

    @Test fun sameReadingCannotClaimSuccessOrRecommendDisabling() {
        val current = sample(5000L, fps = 60.0, temp = 40f, current = -250_000, privileged = true)
        val result = AbBenchmarkEvaluator.evaluate(30, "test", current, current)
        assertFalse(result.hasComparableMeasurements)
        assertFalse(result.noMeasuredBenefit)
        assertFalse(result.recommendTurnOff)
        assertFalse(result.frameTimeImproved)
        assertNull(result.frameTimeDeltaMillis)
        assertNull(result.temperatureDeltaCelsius)
        assertNull(result.batteryCurrentDeltaUa)
    }

    @Test fun reversedTimestampsCannotClaimAnyImprovement() {
        val before = sample(6000L, fps = 45.0, temp = 41f, privileged = true)
        val after = sample(4000L, fps = 90.0, temp = 36f, privileged = true)
        val report = AbBenchmarkEvaluator.evaluate(43, "test", before, after)
        assertFalse(report.hasComparableMeasurements)
        assertFalse(report.frameTimeImproved)
        assertNull(report.frameTimeDeltaMillis)
        assertFalse(report.recommendTurnOff)
    }

    @Test fun distinctButUnavailableMetricsStayInconclusive() {
        val before = sample(1000L)
        val after = sample(2000L)
        val report = AbBenchmarkEvaluator.evaluate(43, "test", before, after)
        assertFalse(report.hasComparableMeasurements)
        assertFalse(report.noMeasuredBenefit)
        assertFalse(report.recommendTurnOff)
    }

    @Test fun distinctVerifiedFrameWindowsCanDetectImprovement() {
        val before = sample(1000L, fps = 45.0, privileged = true)
        val after = sample(2000L, fps = 60.0, privileged = true)
        val report = AbBenchmarkEvaluator.evaluate(27, "test", before, after)
        assertTrue(report.hasComparableMeasurements)
        assertTrue(report.frameTimeImproved)
        assertFalse(report.noMeasuredBenefit)
        assertFalse(report.recommendTurnOff)
    }

    @Test fun distinctStableMeasurementsMayRecommendDisabling() {
        val before = sample(1000L, temp = 40.0f, current = -400_000)
        val after = sample(2000L, temp = 40.1f, current = -410_000)
        val report = AbBenchmarkEvaluator.evaluate(27, "test", before, after)
        assertTrue(report.hasComparableMeasurements)
        assertTrue(report.noMeasuredBenefit)
        assertTrue(report.recommendTurnOff)
    }

    @Test fun frameMetricsRequireActualFramePrivilegeOnBothSamples() {
        val before = sample(1000L, fps = 45.0, privileged = false)
        val after = sample(2000L, fps = 60.0, privileged = true)
        val report = AbBenchmarkEvaluator.evaluate(27, "test", before, after)
        assertNull(report.frameTimeDeltaMillis)
        assertFalse(report.hasComparableMeasurements)
        assertFalse(report.frameTimeImproved)
    }
}
