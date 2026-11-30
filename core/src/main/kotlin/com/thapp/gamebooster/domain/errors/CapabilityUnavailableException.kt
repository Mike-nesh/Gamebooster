package com.thapp.gamebooster.domain.errors

class CapabilityUnavailableException(val feature: String) :
    BoosterDomainException("Capability not verified: $feature")
