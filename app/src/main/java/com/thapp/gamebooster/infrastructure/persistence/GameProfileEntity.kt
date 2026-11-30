package com.thapp.gamebooster.infrastructure.persistence

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "game_profiles")
data class GameProfileEntity(
    @PrimaryKey val packageName: String,
    val displayName: String,
    val targetFps: Int?,
    val preferredRefreshRateHz: Float?,
    val preferredResolution: String?,
    val thermalMode: String,
    val preferredDns: String?,
    val doNotDisturbEnabled: Boolean,
    val gameMode: String,
    val isSelected: Boolean,
)
