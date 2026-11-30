package com.thapp.gamebooster.session

data class RollbackJournalEntry(
    val id: String,
    val label: String,
    val command: String,
    val recordedAtMillis: Long,
    val snapshotId: String? = null,
)
