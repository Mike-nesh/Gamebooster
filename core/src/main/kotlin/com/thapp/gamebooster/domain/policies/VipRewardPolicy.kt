package com.thapp.gamebooster.domain.policies

class VipRewardPolicy(
    val config: VipRewardPolicyConfig = VipRewardPolicyConfig(),
) {
    fun evaluate(request: VipRewardRequest): VipRewardDecision {
        val now = request.trustedNowMillis
        val day = now / 86_400_000L
        val watchedToday = if (day == request.windowDayIndex) request.adsWatchedInWindow else 0
        val effectiveBase = maxOf(now, request.currentExpiresAtMillis)
        val remaining = (effectiveBase - now).coerceAtLeast(0L)

        fun deny(reason: VipRewardDenial, cooldown: Long = 0L) = VipRewardDecision(
            denial = reason,
            newExpiresAtMillis = request.currentExpiresAtMillis,
            addedMillis = 0L,
            remainingCooldownMillis = cooldown,
            remainingVipMillis = remaining,
            updatedAdsWatchedToday = watchedToday,
            currentDayIndex = day,
        )

        if (request.isGameSessionActive) return deny(VipRewardDenial.GAME_SESSION_ACTIVE)
        if (config.requireTrustedClockForGrant && !request.isClockTrusted) {
            return deny(VipRewardDenial.CLOCK_UNTRUSTED)
        }
        if (request.lastAdGrantedAtMillis > 0L && now >= request.lastAdGrantedAtMillis) {
            val elapsed = now - request.lastAdGrantedAtMillis
            if (elapsed < config.minCooldownBetweenAdsMillis) {
                return deny(VipRewardDenial.COOLDOWN_ACTIVE, config.minCooldownBetweenAdsMillis - elapsed)
            }
        }
        if (watchedToday >= config.maxAdsPerDay) return deny(VipRewardDenial.DAILY_LIMIT)
        if (remaining > config.maxStackedMillis - config.rewardIncrementMillis ||
            effectiveBase > Long.MAX_VALUE - config.rewardIncrementMillis
        ) return deny(VipRewardDenial.MAX_STACK_REACHED)

        return VipRewardDecision(
            denial = null,
            newExpiresAtMillis = effectiveBase + config.rewardIncrementMillis,
            addedMillis = config.rewardIncrementMillis,
            remainingCooldownMillis = 0L,
            remainingVipMillis = remaining,
            updatedAdsWatchedToday = watchedToday + 1,
            currentDayIndex = day,
        )
    }
}
