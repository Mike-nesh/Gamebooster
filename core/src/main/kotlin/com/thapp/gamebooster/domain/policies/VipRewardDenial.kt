package com.thapp.gamebooster.domain.policies

enum class VipRewardDenial {
    GAME_SESSION_ACTIVE,
    CLOCK_UNTRUSTED,
    COOLDOWN_ACTIVE,
    DAILY_LIMIT,
    MAX_STACK_REACHED,
}
