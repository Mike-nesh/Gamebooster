package com.thapp.gamebooster.core.measurement

data class TelemetrySample(
    val averageFps: Double?,
    val frameTimeMillis: Double?,
    val onePercentLowFps: Double?,
    val temperatureCelsius: Float?,
    val batteryCurrentUa: Int?,
    val batteryLevelPercent: Int?,
    val hasFrameTimePrivilege: Boolean,
    val capturedAtMillis: Long,
) {
    val hasFrameMetrics: Boolean
        get() = hasFrameTimePrivilege && frameTimeMillis != null
}

data class AbComparisonReport(
    val actionNumber: Int,
    val actionTitle: String,
    val before: TelemetrySample,
    val after: TelemetrySample,
    val frameTimeDeltaMillis: Double?,
    val onePercentLowDeltaFps: Double?,
    val temperatureDeltaCelsius: Float?,
    val batteryCurrentDeltaUa: Int?,
    val frameTimeImproved: Boolean,
    val onePercentLowImproved: Boolean,
    val temperatureImproved: Boolean,
    val batteryImproved: Boolean,
    val noMeasuredBenefit: Boolean,
    val recommendTurnOff: Boolean,
) {
    /** No A/B conclusion is possible without separate, comparable observations. */
    val hasComparableMeasurements: Boolean
        get() = before.capturedAtMillis < after.capturedAtMillis && (
            frameTimeDeltaMillis != null || onePercentLowDeltaFps != null ||
                temperatureDeltaCelsius != null || batteryCurrentDeltaUa != null
            )
}
