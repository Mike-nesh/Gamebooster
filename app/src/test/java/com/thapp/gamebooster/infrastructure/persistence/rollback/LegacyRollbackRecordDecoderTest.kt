package com.thapp.gamebooster.infrastructure.persistence.rollback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyRollbackRecordDecoderTest {
    @Test
    fun legacyPendingRecordKeepsOriginalFields() {
        val decoded = LegacyRollbackRecordDecoder.decode(
            pending = true,
            label = "Anterior",
            restoreCommand = "wm size reset",
            recordedAt = "123",
            fallbackLabel = { "Legacy" },
            missingCommandMessage = { "Missing" },
        ).single()
        assertEquals("legacy-v1", decoded.id)
        assertEquals("Anterior", decoded.label)
        assertEquals("wm size reset", decoded.command)
        assertEquals(123L, decoded.recordedAtMillis)
    }

    @Test
    fun absentLegacyFlagDoesNotConstructARecord() {
        assertTrue(LegacyRollbackRecordDecoder.decode(
            pending = false,
            label = null,
            restoreCommand = null,
            recordedAt = null,
            fallbackLabel = { "Legacy" },
            missingCommandMessage = { "Missing" },
        ).isEmpty())
    }

    @Test
    fun pendingRecordWithoutRestoreCommandMustFailClosed() {
        assertThrows(IllegalArgumentException::class.java) {
            LegacyRollbackRecordDecoder.decode(
                pending = true,
                label = null,
                restoreCommand = null,
                recordedAt = null,
                fallbackLabel = { "Legacy" },
                missingCommandMessage = { "Missing" },
            )
        }
    }
}
