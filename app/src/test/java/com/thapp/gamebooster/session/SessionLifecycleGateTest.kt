package com.thapp.gamebooster.session

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SessionLifecycleGateTest {
    @Test fun newSessionWaitsForOldRestoreAndOldCompletionCannotTouchNewSession() = runTest {
        val gate = SessionLifecycleGate()
        val first = gate.begin { it }
        val release = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        val ending = async { gate.ifCurrent(first) { events += "restore-start"; release.await();
            events += "restore-finished" } }
        runCurrent()
        val starting = async { gate.begin { events += "new-session"; it } }
        runCurrent()
        assertFalse(starting.isCompleted); assertEquals(first, gate.generation.value)
        release.complete(Unit); ending.await(); val second = starting.await()
        assertEquals(listOf("restore-start", "restore-finished", "new-session"), events)
        assertTrue(second > first)
        assertFalse(gate.ifCurrent(first) { error("Stale session modified new session") })
    }
    @Test fun completionWaitingBehindNewStartIsRejected() = runTest {
        val gate = SessionLifecycleGate(); val first = gate.begin { it }
        val release = CompletableDeferred<Unit>()
        val starting = async { gate.begin { release.await(); it } }; runCurrent()
        val ending = async { gate.ifCurrent(first) { error("Old restore ran") } }; runCurrent()
        release.complete(Unit); starting.await(); assertFalse(ending.await())
    }
    @Test fun finishChecksGenerationBeforeInvalidatingMeasurements() = runTest {
        val gate = SessionLifecycleGate()
        val first = gate.begin { it }
        val release = CompletableDeferred<Unit>()
        val starting = async { gate.begin { release.await(); it } }
        runCurrent()
        var invalidations = 0
        var restorations = 0
        val ending = async {
            gate.finishIfCurrent(first, false, { true }, { invalidations++ }) { restorations++ }
        }
        runCurrent()
        assertEquals(0, invalidations)
        release.complete(Unit)
        starting.await()
        assertFalse(ending.await())
        assertEquals(0, invalidations)
        assertEquals(0, restorations)
    }

    @Test fun idleOnlyFinishDoesNotInvalidateAnActiveSession() = runTest {
        val gate = SessionLifecycleGate()
        val generation = gate.begin { it }
        val calls = mutableListOf<String>()
        assertFalse(gate.finishIfCurrent(generation, true, { false }, { calls += "invalidate" }) { calls += "restore" })
        assertTrue(calls.isEmpty())
        assertTrue(gate.finishIfCurrent(generation, true, { true }, { calls += "invalidate" }) { calls += "restore" })
        assertEquals(listOf("invalidate", "restore"), calls)
    }

    @Test fun explicitRecoveryCanFinishCurrentGenerationWithoutIdleRequirement() = runTest {
        val gate = SessionLifecycleGate()
        gate.begin { }
        val calls = mutableListOf<String>()
        assertTrue(gate.finishIfCurrent(null, false, { false }, { calls += "invalidate" }) { calls += "restore" })
        assertEquals(listOf("invalidate", "restore"), calls)
    }

}
