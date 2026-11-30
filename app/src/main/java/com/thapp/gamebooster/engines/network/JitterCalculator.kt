package com.thapp.gamebooster.engines.network

import kotlin.math.abs
import kotlin.math.sqrt

data class JitterReport(
    val sampleCount: Int,
    val meanRttMillis: Double,
    val meanAbsoluteDeviationMillis: Double,
    val packetDelayVariationMillis: Double,
    val standardDeviationMillis: Double,
    val worstGapMillis: Long,
) {
    val isReliable: Boolean
        get() = sampleCount >= JitterCalculator.MIN_RELIABLE_SAMPLES
}

object JitterCalculator {

    const val MIN_RELIABLE_SAMPLES = 4

    fun fromSamples(samples: List<PingSample>): JitterReport? {
        val rtts = samples
            .filter { sample -> sample.success && sample.roundTripMillis >= 0L }
            .map { sample -> sample.roundTripMillis }

        if (rtts.isEmpty()) return null

        val mean = rtts.average()

        val meanAbsolute = rtts
            .map { value -> abs(value - mean) }
            .average()

        var delayVariationSum = 0.0
        for (index in 1 until rtts.size) {
            delayVariationSum += abs(
                (rtts[index] - rtts[index - 1]).toDouble(),
            )
        }
        val pdv = if (rtts.size > 1) delayVariationSum / (rtts.size - 1) else 0.0

        val variance = rtts
            .map { value -> (value - mean) * (value - mean) }
            .average()
        val stdDev = sqrt(variance)

        var worstGap = 0L
        for (index in 1 until rtts.size) {
            val gap = abs(rtts[index] - rtts[index - 1])
            if (gap > worstGap) worstGap = gap
        }

        return JitterReport(
            sampleCount = rtts.size,
            meanRttMillis = mean,
            meanAbsoluteDeviationMillis = meanAbsolute,
            packetDelayVariationMillis = pdv,
            standardDeviationMillis = stdDev,
            worstGapMillis = worstGap,
        )
    }

    fun fromResult(result: PingResult): JitterReport? = fromSamples(result.samples)
}
