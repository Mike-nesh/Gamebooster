package com.thapp.gamebooster.core.session

import com.thapp.gamebooster.engines.session.TestAppStrings
import com.thapp.gamebooster.session.GameSessionManager
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class GameSessionGateTest {
    @Test fun endingRemainsBlockedUntilDebounceCompletes() = runTest {
        val sessions = GameSessionManager(TestAppStrings, backgroundScope)
        val gate: GameSessionGate = sessions
        assertTrue(gate.isSessionIdle())
        sessions.startOrResumeSession("com.example.game", "Game", 1)
        assertFalse(gate.isSessionIdle())
        sessions.scheduleSessionEnd(2)
        assertFalse(gate.isSessionIdle())
        runCurrent()
        advanceTimeBy(7_000)
        runCurrent()
        assertTrue(gate.isSessionIdle())
    }

    @Test fun resumingCancelsPendingEndAndExplicitStopReopensGate() = runTest {
        val sessions = GameSessionManager(TestAppStrings, backgroundScope)
        val gate: GameSessionGate = sessions
        sessions.startOrResumeSession("com.example.game", "Game", 1)
        sessions.scheduleSessionEnd(2)
        runCurrent()
        sessions.startOrResumeSession("com.example.game", "Game", 3)
        advanceTimeBy(8_000)
        runCurrent()
        assertFalse(gate.isSessionIdle())
        sessions.stopSessionNow(4)
        assertTrue(gate.isSessionIdle())
    }
}
