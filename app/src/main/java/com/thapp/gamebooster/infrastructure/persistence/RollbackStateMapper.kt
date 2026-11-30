package com.thapp.gamebooster.infrastructure.persistence

import com.thapp.gamebooster.session.RollbackJournalEntry

object RollbackStateMapper {
    fun toEntity(entry: RollbackJournalEntry, sequence: Long): RollbackStateEntity =
        RollbackStateEntity(
            id = entry.id,
            sequence = sequence,
            label = entry.label,
            command = entry.command,
            recordedAtMillis = entry.recordedAtMillis,
            snapshotId = entry.snapshotId,
        )

    fun toLegacy(entity: RollbackStateEntity): RollbackJournalEntry =
        RollbackJournalEntry(
            id = entity.id,
            label = entity.label,
            command = entity.command,
            recordedAtMillis = entity.recordedAtMillis,
            snapshotId = entity.snapshotId,
        )
}
