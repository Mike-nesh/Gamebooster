package com.thapp.gamebooster.domain.policies

import com.thapp.gamebooster.domain.models.PreferredPrivilegeChannel
import com.thapp.gamebooster.domain.models.PrivilegeAvailability
import com.thapp.gamebooster.domain.models.PrivilegeChannel
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelFallbackPolicyTest {
    private val both = PrivilegeAvailability(
        rootAuthorized = true,
        adbLegacyConnected = true,
        adbTlsPaired = true,
        adbTlsConnected = true,
    )

    @Test
    fun autoPrefersRootThenTlsThenLegacyThenNormal() {
        assertEquals(PrivilegeChannel.ROOT, ChannelFallbackPolicy.resolve(PreferredPrivilegeChannel.AUTO, both))
        assertEquals(PrivilegeChannel.SHELL_TLS, ChannelFallbackPolicy.resolve(
            PreferredPrivilegeChannel.AUTO,
            both.copy(rootAuthorized = false),
        ))
        assertEquals(PrivilegeChannel.SHELL_LEGACY, ChannelFallbackPolicy.resolve(
            PreferredPrivilegeChannel.AUTO,
            both.copy(rootAuthorized = false, adbTlsPaired = false, adbTlsConnected = false),
        ))
        assertEquals(PrivilegeChannel.NORMAL, ChannelFallbackPolicy.resolve(
            PreferredPrivilegeChannel.AUTO,
            both.copy(rootAuthorized = false, adbLegacyConnected = false, adbTlsConnected = false),
        ))
    }

    @Test
    fun explicitNormalDoesNotElevate() {
        assertEquals(PrivilegeChannel.NORMAL, ChannelFallbackPolicy.resolve(PreferredPrivilegeChannel.NORMAL, both))
    }

    @Test
    fun explicitAdbNeverFallsBackToRoot() {
        assertEquals(PrivilegeChannel.NORMAL, ChannelFallbackPolicy.resolve(
            PreferredPrivilegeChannel.SHELL_TLS,
            both.copy(adbTlsPaired = false),
        ))
    }

    @Test
    fun explicitLegacyNeverFallsBackToRootOrTls() {
        assertEquals(PrivilegeChannel.NORMAL, ChannelFallbackPolicy.resolve(
            PreferredPrivilegeChannel.SHELL_LEGACY,
            both.copy(adbLegacyConnected = false),
        ))
    }

    @Test
    fun explicitRootNeverFallsBackToAdb() {
        assertEquals(PrivilegeChannel.NORMAL, ChannelFallbackPolicy.resolve(
            PreferredPrivilegeChannel.ROOT,
            both.copy(rootAuthorized = false),
        ))
    }
}
