package com.thapp.gamebooster.domain.models

data class RootMutationResult(
    val applied: Boolean,
    val readbackVerified: Boolean,
    val rollbackPending: Boolean,
)
