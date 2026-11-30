package com.thapp.gamebooster.core.measurement

import com.thapp.gamebooster.core.command.FrameWindow
import kotlin.math.abs

object AbBenchmarkEvaluator {
    fun fromFrameWindow(
        window: FrameWindow?,
        temperatureCelsius: Float?,
        batteryCurrentUa: Int?,
        batteryLevelPercent: Int?,
        hasFrameTimePrivilege: Boolean,
        capturedAtMillis: Long,
    ): TelemetrySample {
        if (!hasFrameTimePrivilege || window == null || !window.fps.isFinite() || window.fps <= 0.0) {
            return TelemetrySample(
                averageFps = null,
                frameTimeMillis = null,
                onePercentLowFps = null,
                temperatureCelsius = temperatureCelsius,
                batteryCurrentUa = batteryCurrentUa,
                batteryLevelPercent = batteryLevelPercent,
                hasFrameTimePrivilege = hasFrameTimePrivilege,
                capturedAtMillis = capturedAtMillis,
            )
        }
        val meanFrameMs = 1000.0 / window.fps
        // 1% low requires an observed p99. p95, max and mean are not equivalent.
        val onePercentLow = window.p99Millis.takeIf { it.isFinite() && it > 0.0 }
            ?.let { 1000.0 / it }
        return TelemetrySample(
            averageFps = window.fps,
            frameTimeMillis = meanFrameMs,
            onePercentLowFps = onePercentLow,
            temperatureCelsius = temperatureCelsius,
            batteryCurrentUa = batteryCurrentUa,
            batteryLevelPercent = batteryLevelPercent,
            hasFrameTimePrivilege = true,
            capturedAtMillis = capturedAtMillis,
        )
    }

    fun evaluate(
        actionNumber: Int,
        actionTitle: String,
        before: TelemetrySample,
        after: TelemetrySample,
    ): AbComparisonReport {
        // A stale, equal or reversed pair is not an A/B measurement. Never infer gains from it.
        val distinctSamples = after.capturedAtMillis > before.capturedAtMillis
        val beforeFrame = before.frameTimeMillis
        val afterFrame = after.frameTimeMillis
        val frameDelta = if (distinctSamples && before.hasFrameMetrics && after.hasFrameMetrics &&
            beforeFrame != null && afterFrame != null) {
            afterFrame - beforeFrame
        } else null
        val beforeLow = before.onePercentLowFps
        val afterLow = after.onePercentLowFps
        val lowDelta = if (distinctSamples && before.hasFrameMetrics && after.hasFrameMetrics &&
            beforeLow != null && afterLow != null) {
            afterLow - beforeLow
        } else null
        val tempDelta = if (distinctSamples && before.temperatureCelsius != null &&
            after.temperatureCelsius != null) {
            after.temperatureCelsius - before.temperatureCelsius
        } else null
        // abs(Int.MIN_VALUE) overflows and would falsely report battery savings.
        val currentDelta = if (distinctSamples && before.batteryCurrentUa != null &&
            after.batteryCurrentUa != null &&
            before.batteryCurrentUa != Int.MIN_VALUE && after.batteryCurrentUa != Int.MIN_VALUE) {
            abs(after.batteryCurrentUa) - abs(before.batteryCurrentUa)
        } else null

        val frameImproved = frameDelta != null && frameDelta <= -0.3
        val lowImproved = lowDelta != null && lowDelta >= 1.0
        val tempImproved = tempDelta != null && tempDelta <= -0.3f
        val batImproved = currentDelta != null && currentDelta <= -25_000

        val anyBenefit = frameImproved || lowImproved || tempImproved || batImproved
        val hasComparableMetrics = frameDelta != null || lowDelta != null ||
            tempDelta != null || currentDelta != null
        val noBenefit = hasComparableMetrics && !anyBenefit
        return AbComparisonReport(
            actionNumber = actionNumber,
            actionTitle = actionTitle,
            before = before,
            after = after,
            frameTimeDeltaMillis = frameDelta,
            onePercentLowDeltaFps = lowDelta,
            temperatureDeltaCelsius = tempDelta,
            batteryCurrentDeltaUa = currentDelta,
            frameTimeImproved = frameImproved,
            onePercentLowImproved = lowImproved,
            temperatureImproved = tempImproved,
            batteryImproved = batImproved,
            noMeasuredBenefit = noBenefit,
            recommendTurnOff = noBenefit,
        )
    }
}
