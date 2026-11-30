package com.thapp.gamebooster.compat.oem

import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.compat.model.DeviceProfile
import com.thapp.gamebooster.compat.model.OemCompatibility

interface OemAdapter {
    val adapterId: String
    val displayName: String

    fun matches(
        deviceProfile: DeviceProfile,
    ): Boolean

    fun evaluate(
        deviceProfile: DeviceProfile,
        authorizationState: AuthorizationState,
    ): OemCompatibility
}
