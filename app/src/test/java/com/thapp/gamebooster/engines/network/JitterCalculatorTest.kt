package com.thapp.gamebooster.engines.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JitterCalculatorTest {
    private fun sample(rtt: Long, success: Boolean = true) = PingSample(
        host = "example.invalid",
        port = null,
        roundTripMillis = rtt,
        success = success,
        failureReason = if (success) null else "unreachable",
        measuredAtMillis = 0L,
    )

    @Test fun emptyOrFailedSamplesProduceNoReport() {
        assertNull(JitterCalculator.fromSamples(emptyList()))
        assertNull(JitterCalculator.fromSamples(listOf(sample(123L, false))))
    }

    @Test fun validSamplesProduceCorrectStatistics() {
        val report = requireNotNull(JitterCalculator.fromSamples(listOf(
            sample(10), sample(30), sample(20), sample(40), sample(999, false),
        )))
        assertEquals(4, report.sampleCount)
        assertEquals(25.0, report.meanRttMillis, 0.0001)
        assertEquals(10.0, report.meanAbsoluteDeviationMillis, 0.0001)
        assertEquals(50.0 / 3.0, report.packetDelayVariationMillis, 0.0001)
        assertEquals(20L, report.worstGapMillis)
        assertTrue(report.isReliable)
    }

    @Test fun malformedNegativeSuccessfulRttMustNotDistortMetrics() {
        val report = requireNotNull(JitterCalculator.fromSamples(listOf(
            sample(-100), sample(40),
        )))
        assertEquals(1, report.sampleCount)
        assertEquals(40.0, report.meanRttMillis, 0.0)
        assertEquals(0L, report.worstGapMillis)
    }
}
