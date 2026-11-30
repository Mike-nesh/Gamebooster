package com.thapp.gamebooster.ads

import com.thapp.gamebooster.engines.session.TestAppStrings
import com.thapp.gamebooster.ads.vip.VipGrantEvaluation
import com.thapp.gamebooster.ads.vip.VipPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VipPolicyTest {

    private val policy = VipPolicy(TestAppStrings)

    @Test
    fun `evaluateGrant grants exactly 2 hours when inactive and clock is trusted`() {
        val nowMillis = 1_000_000L

        val result = policy.evaluateGrant(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = nowMillis,
            isClockTrusted = true,
            isGameSessionActive = false,
        )

        assertTrue(result is VipGrantEvaluation.Allowed)
        val allowed = result as VipGrantEvaluation.Allowed
        assertEquals(7_200_000L, allowed.addedMillis)
        assertEquals(nowMillis + VipPolicy.REWARD_INCREMENT_MILLIS, allowed.newExpiresAtMillis)
        assertFalse(allowed.cappedAtMax)
    }

    @Test
    fun `evaluateGrant denies reward when game session is active`() {
        val result = policy.evaluateGrant(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = 1_000_000L,
            isClockTrusted = true,
            isGameSessionActive = true,
        )

        assertTrue(result is VipGrantEvaluation.DeniedGameSessionActive)
    }

    @Test
    fun `evaluateGrant denies reward when clock is untrusted`() {
        val result = policy.evaluateGrant(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = 1_000_000L,
            isClockTrusted = false,
            isGameSessionActive = false,
        )

        assertTrue(result is VipGrantEvaluation.DeniedUntrustedClock)
    }

    @Test
    fun `evaluateGrant caps at 24 hours max stacked limit`() {
        val nowMillis = 10_000_000L
        val currentExpires = nowMillis + VipPolicy.MAX_STACKED_MILLIS

        val result = policy.evaluateGrant(
            currentExpiresAtMillis = currentExpires,
            trustedNowMillis = nowMillis,
            isClockTrusted = true,
            isGameSessionActive = false,
        )

        assertTrue(result is VipGrantEvaluation.DeniedMaxReached)
    }
}
