package com.thapp.gamebooster.domain.errors

sealed class BoosterDomainException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
