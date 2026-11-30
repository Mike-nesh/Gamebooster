package com.thapp.gamebooster.domain.errors

class VerificationRejectedException(
    val expected: String,
    val observed: String,
) : BoosterDomainException("Readback does not match the expected value")
