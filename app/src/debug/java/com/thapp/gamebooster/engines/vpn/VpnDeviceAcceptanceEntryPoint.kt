package com.thapp.gamebooster.engines.vpn

import com.thapp.gamebooster.engines.vpn.policy.AppNetPolicyRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Debug-only test access; no release VPN permissions or hidden grants. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface VpnDeviceAcceptanceEntryPoint {
    fun networkPolicies(): AppNetPolicyRepository
}
