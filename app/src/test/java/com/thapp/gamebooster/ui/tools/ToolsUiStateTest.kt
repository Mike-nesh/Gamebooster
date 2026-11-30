package com.thapp.gamebooster.ui.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsUiStateTest {
    @Test fun startsDisabled() {
        val state = ToolsUiState()
        assertFalse(state.breakRemindersEnabled)
        assertEquals(0, state.breakReminderConfiguredMinutes)
    }
    @Test fun editingDoesNotEnableReminder() {
        val state = ToolsUiState().copy(breakReminderIntervalInput = "30")
        assertTrue(state.isBreakReminderInputValid)
        assertFalse(state.breakRemindersEnabled)
    }
    @Test fun validatesIntervalWithoutClamping() {
        for (value in listOf("", "0", "-1", "241", "abc")) {
            assertFalse(ToolsUiState().copy(breakReminderIntervalInput = value).isBreakReminderInputValid)
        }
        assertTrue(ToolsUiState().copy(breakReminderIntervalInput = "1").isBreakReminderInputValid)
        assertTrue(ToolsUiState().copy(breakReminderIntervalInput = "240").isBreakReminderInputValid)
    }
    @Test fun configuredIntervalAndDisableAreDistinct() {
        val enabled = ToolsUiState().copy(breakReminderConfiguredMinutes = 45)
        assertTrue(enabled.breakRemindersEnabled)
        assertFalse(enabled.copy(breakReminderConfiguredMinutes = 0).breakRemindersEnabled)
    }
}
