package com.thapp.gamebooster.domain.policies

data class VipRewardPolicyConfig(
    val rewardIncrementMillis: Long = 2L * 60L * 60L * 1000L,
    val maxStackedMillis: Long = 24L * 60L * 60L * 1000L,
    val minCooldownBetweenAdsMillis: Long = 30L * 1000L,
    val maxAdsPerDay: Int = 12,
    val requireTrustedClockForGrant: Boolean = true,
) {
    init {
        require(rewardIncrementMillis > 0L)
        require(maxStackedMillis >= rewardIncrementMillis)
        require(minCooldownBetweenAdsMillis >= 0L)
        require(maxAdsPerDay > 0)
    }
}
