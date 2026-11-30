package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface GameProfileDao {
    @Query("SELECT * FROM game_profiles ORDER BY packageName")
    suspend fun loadAll(): List<GameProfileEntity>

    @Query("SELECT * FROM game_profiles WHERE packageName = :packageName LIMIT 1")
    suspend fun findByPackage(packageName: String): GameProfileEntity?

    @Query("SELECT * FROM game_profiles WHERE isSelected = 1 LIMIT 1")
    suspend fun findSelected(): GameProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun save(profile: GameProfileEntity)

    @Query("DELETE FROM game_profiles WHERE packageName = :packageName")
    suspend fun deleteByPackage(packageName: String)
}
