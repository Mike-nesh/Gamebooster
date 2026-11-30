package com.thapp.gamebooster.infrastructure.persistence.rollback

import com.thapp.gamebooster.session.RollbackJournalEntry

object LegacyRollbackRecordDecoder {
    fun decode(
        pending: Boolean,
        label: String?,
        restoreCommand: String?,
        recordedAt: String?,
        fallbackLabel: () -> String,
        missingCommandMessage: () -> String,
    ): List<RollbackJournalEntry> {
        if (!pending) return emptyList()
        val command = requireNotNull(restoreCommand, missingCommandMessage)
        return listOf(
            RollbackJournalEntry(
                id = "legacy-v1",
                label = label ?: fallbackLabel(),
                command = command,
                recordedAtMillis = recordedAt?.toLongOrNull() ?: 0L,
            ),
        )
    }
}
