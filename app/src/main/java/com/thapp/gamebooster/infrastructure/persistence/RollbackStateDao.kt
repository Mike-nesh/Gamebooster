package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RollbackStateDao {
    @Query("SELECT * FROM rollback_states ORDER BY sequence")
    suspend fun loadAll(): List<RollbackStateEntity>

    @Query("SELECT * FROM rollback_states WHERE snapshotId = :snapshotId ORDER BY sequence")
    suspend fun findBySnapshot(snapshotId: String): List<RollbackStateEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(state: RollbackStateEntity)

    @Query("DELETE FROM rollback_states WHERE id = :id")
    suspend fun deleteById(id: String)
}
