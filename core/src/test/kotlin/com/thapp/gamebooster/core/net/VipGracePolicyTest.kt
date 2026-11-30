package com.thapp.gamebooster.core.net

import org.junit.Assert.assertEquals
import org.junit.Test

class VipGracePolicyTest {
    @Test fun expiryCannotInterruptActiveGame() {
        assertEquals(VipTunnelDecision.GRACE_UNTIL_SESSION_END,
            vipTunnelDecision(verifiedVipNow = false, gameSessionActive = true))
        assertEquals(VipTunnelDecision.STOP,
            vipTunnelDecision(verifiedVipNow = false, gameSessionActive = false))
        assertEquals(VipTunnelDecision.KEEP_ACTIVE,
            vipTunnelDecision(verifiedVipNow = true, gameSessionActive = false))
    }
}
