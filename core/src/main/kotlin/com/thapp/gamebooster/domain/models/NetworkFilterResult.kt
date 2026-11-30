package com.thapp.gamebooster.domain.models

data class NetworkFilterResult(
    val applied: Boolean,
    val blockedUids: Set<Int>,
    val restorationPending: Boolean,
)
