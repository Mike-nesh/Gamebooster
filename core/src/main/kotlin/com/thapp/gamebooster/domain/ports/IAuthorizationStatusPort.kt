package com.thapp.gamebooster.domain.ports

import com.thapp.gamebooster.domain.models.PrivilegeAvailability

interface IAuthorizationStatusPort {
    suspend fun inspect(): PrivilegeAvailability
}
