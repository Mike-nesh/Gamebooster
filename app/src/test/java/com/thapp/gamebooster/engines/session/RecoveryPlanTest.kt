package com.thapp.gamebooster.engines.session

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecoveryPlanTest {
    @Test fun corruptedJournalStillAttemptsDndRecovery() = runTest {
        var restored = false
        val result = RecoveryPlan.run(TestAppStrings, { error("corrupt journal") }, { restored = true;
            TuningOutcome(true, false, "DND restored") })
        assertTrue(restored); assertTrue(result.pending); assertFalse(result.verified)
        assertTrue(result.detail.contains("corrupt journal")); assertTrue(result.detail.contains("DND restored"))
    }
    @Test fun privilegedTimeoutStillAttemptsDndRecovery() = runTest {
        var restored = false
        val result = RecoveryPlan.run(TestAppStrings, { withTimeout(100) { delay(1000); TuningOutcome(true,
            false, "") } },
            { restored = true; TuningOutcome(true, false, "DND restored") })
        assertTrue(restored); assertTrue(result.pending)
    }
    @Test fun bothErrorsRemainVisible() = runTest {
        val result = RecoveryPlan.run(TestAppStrings, { error("journal") }, { error("permission") })
        assertTrue(result.pending); assertTrue(result.detail.contains("journal")); assertTrue(result.detail
            .contains("permission"))
    }
}
