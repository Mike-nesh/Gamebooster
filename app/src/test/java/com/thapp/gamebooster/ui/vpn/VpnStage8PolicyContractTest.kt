package com.thapp.gamebooster.ui.vpn

import com.thapp.gamebooster.core.net.AppNetPolicy
import com.thapp.gamebooster.core.net.EffectiveNetAction
import com.thapp.gamebooster.core.net.ThrottlePreset
import com.thapp.gamebooster.core.net.effectiveWithoutProxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure presentation fixtures validated by the JVM unit test suite. */
class VpnStage8PolicyContractTest {
    private val game = VpnAppItem(
        packageName = "com.example.game",
        label = "Game",
        isSystem = false,
        blockEligible = true,
        policy = AppNetPolicy.BYPASS,
    )
    private val download = VpnAppItem(
        packageName = "com.example.download",
        label = "Downloader",
        isSystem = false,
        blockEligible = true,
        policy = AppNetPolicy.THROTTLE,
        preset = ThrottlePreset.KB16,
    )
    private val chat = VpnAppItem(
        packageName = "com.example.chat",
        label = "Chat",
        isSystem = false,
        blockEligible = true,
        policy = AppNetPolicy.BLOCK,
    )
    private val system = VpnAppItem(
        packageName = "com.example.system",
        label = "System",
        isSystem = true,
        policy = AppNetPolicy.ALLOW,
    )

    @Test fun defaultScreenDoesNotClaimUnvalidatedTransport() {
        val state = VpnContract.State()
        assertFalse(state.vpnActive)
        assertFalse(state.forwardingAvailable)
        assertFalse(state.bandwidthShapingAvailable)
        assertFalse(state.isVipStartAllowed)
        assertFalse(state.vipGraceActive)
    }

    @Test fun fourSavedIntentsDoNotImplyFourLiveEngines() {
        assertEquals(EffectiveNetAction.SINKHOLE,
            AppNetPolicy.BLOCK.effectiveWithoutProxy())
        assertEquals(EffectiveNetAction.DIRECT,
            AppNetPolicy.ALLOW.effectiveWithoutProxy())
        assertEquals(EffectiveNetAction.DIRECT,
            AppNetPolicy.BYPASS.effectiveWithoutProxy())
        assertEquals(EffectiveNetAction.UNSUPPORTED,
            AppNetPolicy.THROTTLE.effectiveWithoutProxy())
        assertFalse(download.isBlocked)
        assertTrue(download.isThrottleConfigured)
        assertTrue(chat.isBlocked)
        assertTrue(chat.blockEligible)
        assertFalse(system.blockEligible)
    }

    @Test fun appTabSearchPreservesModeAndDoesNotModifyPolicies() {
        val state = VpnContract.State(
            isLoading = false,
            allApps = listOf(game, download, chat, system),
            blockedPackages = setOf(chat.packageName),
        )
        assertEquals(3, state.displayedApps.size)
        assertEquals(1, state.requestedThrottleCount)
        assertEquals(setOf(chat.packageName), state.blockedPackages)
        assertEquals(
            listOf(download),
            state.copy(searchQuery = "download").displayedApps,
        )
        assertEquals(
            listOf(system),
            state.copy(selectedTab = VpnAppTab.SYSTEM).displayedApps,
        )
        assertEquals(AppNetPolicy.BYPASS, game.policy)
        assertEquals(AppNetPolicy.BLOCK, chat.policy)
    }

    @Test fun throttlePresetsArePersistableIntentNotProofOfAppliedLimit() {
        assertEquals(16 * 1024, ThrottlePreset.KB16.bytesPerSecond)
        assertEquals(64 * 1024, ThrottlePreset.KB64.bytesPerSecond)
        assertEquals(128 * 1024, ThrottlePreset.KB128.bytesPerSecond)
        assertEquals(256 * 1024, ThrottlePreset.KB256.bytesPerSecond)
        assertEquals(null, ThrottlePreset.CUSTOM.bytesPerSecond)
        assertFalse(VpnContract.State(
            allApps = listOf(download),
        ).bandwidthShapingAvailable)
    }
}
