package com.thapp.gamebooster.domain.policies

data class VipRewardDecision(
    val denial: VipRewardDenial?,
    val newExpiresAtMillis: Long,
    val addedMillis: Long,
    val remainingCooldownMillis: Long,
    val remainingVipMillis: Long,
    val updatedAdsWatchedToday: Int,
    val currentDayIndex: Long,
) {
    val granted: Boolean get() = denial == null
}
