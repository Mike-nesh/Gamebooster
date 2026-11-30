package com.thapp.gamebooster.domain.errors

class PermissionDeniedException(val permission: String) :
    BoosterDomainException("Permission unavailable: $permission")
