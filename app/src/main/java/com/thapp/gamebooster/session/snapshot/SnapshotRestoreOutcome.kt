package com.thapp.gamebooster.session.snapshot

data class SnapshotRestoreOutcome(
    val snapshotFound: Boolean,
    val commandsExecuted: Int,
    val verificationReport: RestoreVerificationReport?,
    val summary: String,
)
