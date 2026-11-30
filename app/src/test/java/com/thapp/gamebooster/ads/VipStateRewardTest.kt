package com.thapp.gamebooster.ads

import com.thapp.gamebooster.ads.vip.VipPolicy
import com.thapp.gamebooster.ads.vip.VipState
import com.thapp.gamebooster.ads.vip.VipStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VipStateRewardTest {
    private fun state(remaining: Long) = VipState.Initial.copy(
        status = VipStatus.ACTIVE,
        remainingMillis = remaining,
    )

    @Test fun buttonAllowsExactlyOneRewardOfRoom() {
        assertTrue(state(VipPolicy.MAX_STACKED_MILLIS - VipPolicy.REWARD_INCREMENT_MILLIS).canWatchMoreAdsToday)
    }

    @Test fun buttonRejectsInsufficientRoom() {
        assertFalse(state(VipPolicy.MAX_STACKED_MILLIS - VipPolicy.REWARD_INCREMENT_MILLIS + 1L).canWatchMoreAdsToday)
    }

    @Test fun dailyLimitBlocksButton() {
        assertFalse(state(0L).copy(adsWatchedToday = VipPolicy.MAX_ADS_PER_DAY).canWatchMoreAdsToday)
    }

    @Test fun expiredVipStillAllowsRewards() {
        assertTrue(state(0L).copy(status = VipStatus.EXPIRED).canWatchMoreAdsToday)
    }
}
