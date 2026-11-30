package com.thapp.gamebooster.ads

import com.thapp.gamebooster.engines.session.TestAppStrings
import com.thapp.gamebooster.ads.vip.VipGrantEvaluation
import com.thapp.gamebooster.ads.vip.VipPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VipTwoHourRewardTest {
    private val hour = 3_600_000L
    private val policy = VipPolicy(TestAppStrings)

    private fun grant(remaining: Long): VipGrantEvaluation = policy.evaluateGrant(
        currentExpiresAtMillis = 1_000_000L + remaining,
        trustedNowMillis = 1_000_000L,
        isClockTrusted = true,
        isGameSessionActive = false,
    )

    @Test fun rewardIsTwoHours() {
        assertEquals(2L * hour, VipPolicy.REWARD_INCREMENT_MILLIS)
        val result = grant(0L) as VipGrantEvaluation.Allowed
        assertEquals(2L * hour, result.addedMillis)
        assertFalse(result.cappedAtMax)
    }

    @Test fun capIsTwentyFourHours() {
        assertEquals(24L * hour, VipPolicy.MAX_STACKED_MILLIS)
    }

    @Test fun fullRewardFitsAtTwentyTwoHours() {
        val result = grant(22L * hour) as VipGrantEvaluation.Allowed
        assertEquals(2L * hour, result.addedMillis)
        assertEquals(1_000_000L + 24L * hour, result.newExpiresAtMillis)
    }

    @Test fun partialRewardIsRejected() {
        assertTrue(grant(22L * hour + 1L) is VipGrantEvaluation.DeniedMaxReached)
        assertTrue(grant(24L * hour) is VipGrantEvaluation.DeniedMaxReached)
    }

    @Test fun activeSessionIsRejected() {
        val result = policy.evaluateGrant(0L, 1_000_000L, true, true)
        assertTrue(result is VipGrantEvaluation.DeniedGameSessionActive)
    }

    @Test fun untrustedClockIsRejected() {
        val result = policy.evaluateGrant(0L, 1_000_000L, false, false)
        assertTrue(result is VipGrantEvaluation.DeniedUntrustedClock)
    }

    @Test fun cooldownIsRejected() {
        val result = policy.evaluateGrant(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = 1_000_000L,
            isClockTrusted = true,
            isGameSessionActive = false,
            lastAdGrantedAtMillis = 1_000_000L - 10_000L,
        )
        assertTrue(result is VipGrantEvaluation.DeniedCooldownActive)
    }

    @Test fun dailyLimitIsRejected() {
        val result = policy.evaluateGrant(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = 1_000_000L,
            isClockTrusted = true,
            isGameSessionActive = false,
            adsWatchedInWindow = VipPolicy.MAX_ADS_PER_DAY,
            windowDayIndex = 1_000_000L / VipPolicy.MILLIS_PER_DAY,
        )
        assertTrue(result is VipGrantEvaluation.DeniedDailyLimitReached)
    }
}
