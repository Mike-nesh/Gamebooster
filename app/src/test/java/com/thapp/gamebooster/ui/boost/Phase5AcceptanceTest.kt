package com.thapp.gamebooster.ui.boost

import com.thapp.gamebooster.core.command.FrameWindow
import com.thapp.gamebooster.core.measurement.AbBenchmarkEvaluator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5AcceptanceTest {
    @Test fun withoutVerifiedShellFrameTimeAndOnePercentLowsAreUnavailable() {
        val window = FrameWindow(fps = 90.0, p95Millis = 12.0, frames = 1800, seconds = 20.0, longestGapMillis =
            16.0, p99Millis = 15.0)
        val sample = AbBenchmarkEvaluator.fromFrameWindow(
            window = window,
            temperatureCelsius = 38.5f,
            batteryCurrentUa = -450_000,
            batteryLevelPercent = 80,
            hasFrameTimePrivilege = false,
            capturedAtMillis = 1000L,
        )
        assertFalse(sample.hasFrameTimePrivilege)
        assertFalse(sample.hasFrameMetrics)
        assertNull(sample.frameTimeMillis)
        assertNull(sample.onePercentLowFps)
        assertEquals(38.5f, sample.temperatureCelsius!!, 0.01f)
    }

    @Test fun unbeneficialFunctionIsMarkedNoMeasuredBenefitAndProposesTurnOff() {
        val before = AbBenchmarkEvaluator.fromFrameWindow(
            window = FrameWindow(fps = 60.0, p95Millis = 16.6, frames = 1200, seconds = 20.0, longestGapMillis =
                20.0, p99Millis = 18.0),
            temperatureCelsius = 39.0f,
            batteryCurrentUa = -500_000,
            batteryLevelPercent = 75,
            hasFrameTimePrivilege = true,
            capturedAtMillis = 1000L,
        )
        val after = AbBenchmarkEvaluator.fromFrameWindow(
            window = FrameWindow(fps = 59.5, p95Millis = 17.0, frames = 1190, seconds = 20.0, longestGapMillis =
                22.0, p99Millis = 19.0),
            temperatureCelsius = 39.4f,
            batteryCurrentUa = -520_000,
            batteryLevelPercent = 74,
            hasFrameTimePrivilege = true,
            capturedAtMillis = 25_000L,
        )
        val report = AbBenchmarkEvaluator.evaluate(30, "Resolución del juego", before, after)
        assertTrue("Debe marcar sin beneficio medido", report.noMeasuredBenefit)
        assertTrue("Debe proponer apagar la función", report.recommendTurnOff)
        assertFalse(report.frameTimeImproved)
        assertFalse(report.onePercentLowImproved)
    }

    @Test fun improvedFrameTimeAndOnePercentLowsClearNoBenefitFlag() {
        val before = AbBenchmarkEvaluator.fromFrameWindow(
            window = FrameWindow(fps = 50.0, p95Millis = 22.0, frames = 1000, seconds = 20.0, longestGapMillis =
                30.0, p99Millis = 25.0),
            temperatureCelsius = 40.0f,
            batteryCurrentUa = -550_000,
            batteryLevelPercent = 70,
            hasFrameTimePrivilege = true,
            capturedAtMillis = 1000L,
        )
        val after = AbBenchmarkEvaluator.fromFrameWindow(
            window = FrameWindow(fps = 60.0, p95Millis = 16.8, frames = 1200, seconds = 20.0, longestGapMillis =
                18.0, p99Millis = 17.5),
            temperatureCelsius = 39.5f,
            batteryCurrentUa = -490_000,
            batteryLevelPercent = 69,
            hasFrameTimePrivilege = true,
            capturedAtMillis = 25_000L,
        )
        val report = AbBenchmarkEvaluator.evaluate(43, "Game Mode por juego", before, after)
        assertFalse(report.noMeasuredBenefit)
        assertFalse(report.recommendTurnOff)
        assertTrue(report.frameTimeImproved)
        assertTrue(report.onePercentLowImproved)
    }
}
