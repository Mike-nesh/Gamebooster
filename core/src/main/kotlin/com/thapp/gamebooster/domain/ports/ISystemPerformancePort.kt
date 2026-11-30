package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.SystemPerformanceSnapshot

interface ISystemPerformancePort {
    suspend fun sample(): SystemPerformanceSnapshot
    suspend fun requestRefreshRate(rateHz: Float): Boolean
}
