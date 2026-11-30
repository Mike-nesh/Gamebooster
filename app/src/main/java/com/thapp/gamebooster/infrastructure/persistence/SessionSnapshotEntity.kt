package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "session_snapshots")
data class SessionSnapshotEntity(
    @PrimaryKey val snapshotId: String,
    val createdAtMillis: Long,
    val targetPackageName: String?,
    val dndInterruptionFilter: Int?,
    val privateDnsMode: String,
    val privateDnsSpecifier: String?,
    val physicalResolution: String?,
    val overrideResolution: String?,
    val restrictedBackgroundUidsPayload: ByteArray,
    val rollbackCommandsPayload: ByteArray,
)
