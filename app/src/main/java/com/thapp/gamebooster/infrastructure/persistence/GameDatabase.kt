package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [GameProfileEntity::class, SessionSnapshotEntity::class, RollbackStateEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class GameDatabase : RoomDatabase() {
    abstract fun gameProfileDao(): GameProfileDao

    abstract fun sessionSnapshotDao(): SessionSnapshotDao

    abstract fun rollbackStateDao(): RollbackStateDao

    companion object {
        const val DATABASE_NAME = "gamebooster_modular_room.db"
    }
}
