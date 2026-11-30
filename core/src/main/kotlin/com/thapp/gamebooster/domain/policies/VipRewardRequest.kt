package com.thapp.gamebooster.domain.policies

data class VipRewardRequest(
    val currentExpiresAtMillis: Long,
    val trustedNowMillis: Long,
    val isClockTrusted: Boolean,
    val isGameSessionActive: Boolean,
    val lastAdGrantedAtMillis: Long = 0L,
    val adsWatchedInWindow: Int = 0,
    val windowDayIndex: Long = 0L,
)
