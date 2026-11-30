package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.core.command.SurfaceFrameParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurfaceFrameParserTest {
    @Test fun usesPresentationTimestampAndRejectsPendingFrames() {
        val output = "16666666\n1 200 300\n2 0 30\n3 9223372036854775807 40\n4 200 500\n5 400 600\n"
        assertEquals(listOf(200L, 400L), SurfaceFrameParser.timestamps(output))
    }
    @Test fun reportsFrameIntervalsInsteadOfDisplayRefreshRate() {
        val result = SurfaceFrameParser.summarize((1L..601L).map { it * 33_333_333 })!!
        assertEquals(30.0, result.fps, 0.001)
        assertEquals(33.333, result.p95Millis, 0.001)
        assertEquals(33.333, result.p99Millis, 0.001)
    }
    @Test fun insufficientDataIsUnavailable() { assertNull(SurfaceFrameParser.summarize(listOf(1, 2, 3))) }
    @Test fun layerNamesCannotInjectShellCommands() {
        assertTrue(SurfaceFrameParser.allows(
            "dumpsys SurfaceFlinger --latency 'SurfaceView[com.example.game/Main]#123'"))
        assertFalse(SurfaceFrameParser.allows("dumpsys SurfaceFlinger --latency 'SurfaceView; reboot'"))
        assertFalse(SurfaceFrameParser.validLayer("SurfaceView$(id)"))
    }

    @Test fun trailingFreezeIsPartOfTheWholeWindow() {
        val start = 1_000_000_000L
        val frames = (1L..660L).map { start + it * 16_666_666L }
        val result = SurfaceFrameParser.summarize(frames, start, start + 20_000_000_000L)!!
        assertEquals(33.0, result.fps, 0.01)
        assertTrue(result.longestGapMillis >= 9000.0)
        assertEquals(20.0, result.seconds, 0.001)
    }
    @Test fun aKnownWindowWithoutNewPresentationHasZeroCount() {
        val result = SurfaceFrameParser.summarize(emptyList(), 1_000_000_000L, 21_000_000_000L)!!
        assertEquals(0, result.frames)
        assertEquals(0.0, result.fps, 0.0)
        assertEquals(20_000.0, result.longestGapMillis, 0.01)
    }
}
