package com.thapp.gamebooster.session.reminders

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BreakReminderScheduleTest {
    @Test fun startsWithFullInterval() {
        assertEquals(45L * 60_000L, BreakReminderSchedule.delayUntilNext(0L, 45))
    }
    @Test fun calculatesRemainingTime() {
        assertEquals(30_000L, BreakReminderSchedule.delayUntilNext(30_000L, 1))
    }
    @Test fun exactBoundaryDoesNotCreateImmediateRepeatedAlerts() {
        assertEquals(60_000L, BreakReminderSchedule.delayUntilNext(60_000L, 1))
    }
    @Test fun longDelayDoesNotGenerateCatchUpBurst() {
        assertEquals(50_000L, BreakReminderSchedule.delayUntilNext(610_000L, 1))
    }
    @Test fun validatesConfigurationAndSupportsExplicitDisable() {
        assertTrue(BreakReminderSchedule.isValidInterval(0))
        assertTrue(BreakReminderSchedule.isValidInterval(240))
        assertFalse(BreakReminderSchedule.isValidInterval(-1))
        assertFalse(BreakReminderSchedule.isValidInterval(241))
    }
    @Test(expected = IllegalArgumentException::class) fun zeroCannotStartTimer() {
        BreakReminderSchedule.delayUntilNext(0L, 0)
    }
}
