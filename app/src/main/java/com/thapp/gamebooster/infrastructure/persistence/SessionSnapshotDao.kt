package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface SessionSnapshotDao {
    @Query("SELECT * FROM session_snapshots ORDER BY createdAtMillis DESC LIMIT 1")
    suspend fun findLatest(): SessionSnapshotEntity?

    @Query("SELECT * FROM session_snapshots WHERE snapshotId = :snapshotId LIMIT 1")
    suspend fun findById(snapshotId: String): SessionSnapshotEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(snapshot: SessionSnapshotEntity)

    @Query("DELETE FROM session_snapshots WHERE snapshotId = :snapshotId")
    suspend fun deleteById(snapshotId: String)
}
