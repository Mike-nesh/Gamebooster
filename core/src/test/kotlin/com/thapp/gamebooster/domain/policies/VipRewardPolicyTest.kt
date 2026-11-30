package com.thapp.gamebooster.domain.policies

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VipRewardPolicyTest {
    private val policy = VipRewardPolicy()
    private val now = 86_400_000L

    @Test
    fun grantsExactlyTwoHours() {
        val result = policy.evaluate(VipRewardRequest(0L, now, true, false))
        assertTrue(result.granted)
        assertEquals(7_200_000L, result.addedMillis)
        assertEquals(now + 7_200_000L, result.newExpiresAtMillis)
        assertEquals(1, result.updatedAdsWatchedToday)
    }

    @Test
    fun rejectsPartialRewardAboveStackLimit() {
        val exactlyFits = policy.evaluate(VipRewardRequest(now + 22L * 3_600_000L, now, true, false))
        assertTrue(exactlyFits.granted)
        val oneMillisecondOver = policy.evaluate(VipRewardRequest(now + 22L * 3_600_000L + 1L, now, true, false))
        assertEquals(VipRewardDenial.MAX_STACK_REACHED, oneMillisecondOver.denial)
    }

    @Test
    fun rejectsCooldownWithoutExtendingVip() {
        val result = policy.evaluate(VipRewardRequest(
            currentExpiresAtMillis = now + 3_600_000L,
            trustedNowMillis = now,
            isClockTrusted = true,
            isGameSessionActive = false,
            lastAdGrantedAtMillis = now - 15_000L,
        ))
        assertFalse(result.granted)
        assertEquals(VipRewardDenial.COOLDOWN_ACTIVE, result.denial)
        assertEquals(15_000L, result.remainingCooldownMillis)
        assertEquals(now + 3_600_000L, result.newExpiresAtMillis)
    }

    @Test
    fun preservesDailyWindowAndResetsNextDay() {
        val lastDay = policy.evaluate(VipRewardRequest(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = now,
            isClockTrusted = true,
            isGameSessionActive = false,
            adsWatchedInWindow = 12,
            windowDayIndex = 1L,
        ))
        assertEquals(VipRewardDenial.DAILY_LIMIT, lastDay.denial)
        val nextDay = policy.evaluate(VipRewardRequest(
            currentExpiresAtMillis = 0L,
            trustedNowMillis = now + 86_400_000L,
            isClockTrusted = true,
            isGameSessionActive = false,
            adsWatchedInWindow = 12,
            windowDayIndex = 1L,
        ))
        assertTrue(nextDay.granted)
        assertEquals(1, nextDay.updatedAdsWatchedToday)
    }

    @Test
    fun deniesUntrustedClockAndActiveSession() {
        assertEquals(VipRewardDenial.CLOCK_UNTRUSTED,
            policy.evaluate(VipRewardRequest(0L, now, false, false)).denial)
        assertEquals(VipRewardDenial.GAME_SESSION_ACTIVE,
            policy.evaluate(VipRewardRequest(0L, now, true, true)).denial)
    }

    @Test
    fun dailyQuotaMatchesServerPolicy() {
        assertEquals(12, VipRewardPolicyConfig().maxAdsPerDay)
    }

    @Test
    fun rejectsArithmeticOverflow() {
        val result = policy.evaluate(VipRewardRequest(Long.MAX_VALUE - 1L, 1L, true, false))
        assertEquals(VipRewardDenial.MAX_STACK_REACHED, result.denial)
    }
}
