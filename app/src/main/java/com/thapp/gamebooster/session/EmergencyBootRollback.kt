package com.thapp.gamebooster.session

import com.thapp.gamebooster.infrastructure.persistence.rollback.RollbackJournalPreferencesStore
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class EmergencyBootRollback @Inject constructor(
    private val storage: RollbackJournalPreferencesStore,
) {
    suspend fun recordPendingChange(
        actionLabel: String,
        restoreCommand: String,
        snapshotId: String? = null,
    ) {
        storage.record(actionLabel, restoreCommand, snapshotId)
    }

    suspend fun readAllPending(): List<PendingChange> = storage.readAll().map { entry ->
        PendingChange(
            entry.label,
            entry.command,
            entry.recordedAtMillis,
            entry.id,
            entry.snapshotId,
        )
    }

    suspend fun readPending(): PendingChange? = readAllPending().lastOrNull()

    suspend fun acknowledgeVerified(id: String) {
        storage.acknowledgeVerified(id)
    }

    suspend fun acknowledgeSnapshot(snapshotId: String, verifiedCommands: List<String>) {
        storage.acknowledgeSnapshot(snapshotId, verifiedCommands)
    }

    data class PendingChange(
        val actionLabel: String,
        val restoreCommand: String,
        val recordedAtMillis: Long,
        val restoreId: String = "legacy-v1",
        val snapshotId: String? = null,
    )
}
