package com.thapp.gamebooster.infrastructure.persistence.rollback

import com.thapp.gamebooster.infrastructure.persistence.PreferencesDataStore
import org.junit.Assert.assertEquals
import org.junit.Test

class RollbackPreferencesKeysTest {
    @Test
    fun historicalKeysAndStoreNameAreUnchanged() {
        assertEquals("emergency_boot_rollback", PreferencesDataStore.EMERGENCY_BOOT_ROLLBACK)
        assertEquals("pending_journal_v1", RollbackPreferencesKeys.JOURNAL.name)
        assertEquals("pending", RollbackPreferencesKeys.PENDING.name)
        assertEquals("label", RollbackPreferencesKeys.LABEL.name)
        assertEquals("restore_command", RollbackPreferencesKeys.RESTORE_COMMAND.name)
        assertEquals("recorded_at", RollbackPreferencesKeys.RECORDED_AT.name)
    }
}
