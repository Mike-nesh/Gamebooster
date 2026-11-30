package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "rollback_states")
data class RollbackStateEntity(
    @PrimaryKey val id: String,
    val sequence: Long,
    val label: String,
    val command: String,
    val recordedAtMillis: Long,
    val snapshotId: String?,
)
