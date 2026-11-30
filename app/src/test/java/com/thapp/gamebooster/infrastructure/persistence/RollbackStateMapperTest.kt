package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.session.RollbackJournalEntry
import org.junit.Assert.assertEquals
import org.junit.Test

class RollbackStateMapperTest {
    @Test
    fun retainsRollbackReceiptAndOrder() {
        val entry = RollbackJournalEntry(
            id = "rollback-a",
            label = "Restore",
            command = "settings put global x 0",
            recordedAtMillis = 99L,
            snapshotId = "snapshot-a",
        )
        val entity = RollbackStateMapper.toEntity(entry, 7L)
        assertEquals(7L, entity.sequence)
        assertEquals(entry, RollbackStateMapper.toLegacy(entity))
    }
}
