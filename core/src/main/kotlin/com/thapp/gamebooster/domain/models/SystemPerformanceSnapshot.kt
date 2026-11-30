package com.thapp.gamebooster.domain.models

data class SystemPerformanceSnapshot(
    val measuredAtMillis: Long,
    val thermalStatus: Int?,
    val thermalHeadroom: Float?,
    val activeRefreshRateHz: Float?,
)
