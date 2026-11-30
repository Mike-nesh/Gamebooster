package com.thapp.gamebooster.ads

import android.content.Context
import com.thapp.gamebooster.R
import androidx.test.core.app.ApplicationProvider
import com.thapp.gamebooster.ads.backend.RewardBackend
import com.thapp.gamebooster.ads.backend.RewardCredentials
import com.thapp.gamebooster.ads.backend.RewardHttpClient
import com.thapp.gamebooster.ads.backend.RewardReceiptCache
import com.thapp.gamebooster.ads.backend.RewardSnapshot
import com.thapp.gamebooster.ads.bridge.PlayIntegritySdkBridge
import com.thapp.gamebooster.ads.security.PlayIntegrityVerifier
import com.thapp.gamebooster.ads.security.SignatureVerifier
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.ads.vip.VipPolicy
import com.thapp.gamebooster.ads.vip.VipStatus
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.session.GameSessionGate
import com.thapp.gamebooster.engines.session.TestAppStrings
import com.thapp.gamebooster.infrastructure.monetization.AesReceiptVault
import com.thapp.gamebooster.infrastructure.security.PlayIntegrityAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class VipPersistenceTest {

    private lateinit var context: Context
    private val vipPolicy = VipPolicy(TestAppStrings)
    private val gameSessionGate = object : GameSessionGate {
        override fun isSessionIdle(): Boolean = true
    }
    private val dispatcherProvider = object : DispatcherProvider {
        override val main = Dispatchers.Unconfined
        override val io = Dispatchers.Unconfined
        override val default = Dispatchers.Unconfined
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun debugRewardPersistsAcrossVipManagerRestarts() = runTest {
        val credentials = RewardCredentials(context)
        val integrityBridge = PlayIntegritySdkBridge(context)
        val signatureVerifier = SignatureVerifier(context)
        val integrityVerifier = PlayIntegrityVerifier(
            context,
            signatureVerifier,
            integrityBridge,
            dispatcherProvider,
        )
        val integrityAdapter =  PlayIntegrityAdapter(integrityBridge, integrityVerifier)
        val receiptCache = RewardReceiptCache(context, AesReceiptVault())
        val httpClient = RewardHttpClient()

        val backend = RewardBackend(
            context,
            credentials,
            integrityAdapter,
            dispatcherProvider,
            receiptCache,
            httpClient,
        )

        val manager1 = VipManager(context, backend, vipPolicy, gameSessionGate, dispatcherProvider, scope)
        val state1 = manager1.grantDebugRewardTwoHours("sdk-event-a")

        assertEquals(VipStatus.ACTIVE, state1.status)
        assertTrue(state1.remainingMillis > 0L)

        // Simulate app restart with fresh VipManager instance
        val manager2 = VipManager(context, backend, vipPolicy, gameSessionGate, dispatcherProvider, scope)
        // Restoration runs in the app scope; wait for the state instead of racing init.
        val state2 = kotlinx.coroutines.withTimeout(5_000L) {
            manager2.vipState.first { it.isUnlocked }
        }

        assertEquals(VipStatus.ACTIVE, state2.status)
        assertTrue(state2.remainingMillis > 0L)
        // A repeated SDK event after recreation is a no-op, not another 2 hours.
        val sameEvent = manager2.grantDebugRewardTwoHours("sdk-event-a")
        assertEquals(state2.totalAdsWatched, sameEvent.totalAdsWatched)
        assertEquals(state2.expiresAtMillis, sameEvent.expiresAtMillis)
        // A different event cannot bypass the existing 30-second cooldown.
        org.junit.Assert.assertThrows(IllegalStateException::class.java) {
            manager2.grantDebugRewardTwoHours("sdk-event-b")
        }
        // After a second legitimate ad, an older callback must remain consumed.
        // Adjust only the in-memory test clock to bypass the unrelated 30s cooldown.
        manager2.snapshot = manager2.snapshot?.copy(lastGrantMs = 0L)
        val secondReward = manager2.grantDebugRewardTwoHours("sdk-event-b")
        assertEquals(2, secondReward.totalAdsWatched)
        val repeatedOldEvent = manager2.grantDebugRewardTwoHours("sdk-event-a")
        assertEquals(secondReward.expiresAtMillis, repeatedOldEvent.expiresAtMillis)
        assertEquals(secondReward.totalAdsWatched, repeatedOldEvent.totalAdsWatched)

        val manager3 = VipManager(context, backend, vipPolicy, gameSessionGate, dispatcherProvider, scope)
        kotlinx.coroutines.withTimeout(5_000L) { manager3.vipState.first { it.isUnlocked } }
        val repeatedAfterRestart = manager3.grantDebugRewardTwoHours("sdk-event-a")
        assertEquals(secondReward.totalAdsWatched, repeatedAfterRestart.totalAdsWatched)
        assertEquals(secondReward.expiresAtMillis, repeatedAfterRestart.expiresAtMillis)
        // Simulate reopening the app one hour after a grant: restarting cannot
        // reanchor to the old issue time and add back an hour of VIP.
        val prefs = context.getSharedPreferences("gb_local_vip_v1", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        prefs.edit().putLong("issuedAtMs", now - 3_600_000L)
            .putLong("expiresAtMs", now + 3_600_000L)
            .commit()
        val manager4 = VipManager(context, backend, vipPolicy, gameSessionGate, dispatcherProvider, scope)
        val restored = kotlinx.coroutines.withTimeout(5_000L) {
            manager4.vipState.first { it.isUnlocked }
        }
        assertTrue("A restart must not reset the countdown", restored.remainingMillis <= 3_610_000L)
        assertTrue(restored.remainingMillis > 3_500_000L)

        // After expiration, daily quota and event deduplication still exist.
        prefs.edit().putLong("expiresAtMs", now - 1_000L).commit()
        val manager5 = VipManager(context, backend, vipPolicy, gameSessionGate, dispatcherProvider, scope)
        val expired = kotlinx.coroutines.withTimeout(5_000L) {
            manager5.vipState.first { it.status == VipStatus.EXPIRED }
        }
        assertEquals(0L, expired.remainingMillis)
        assertEquals(context.getString(R.string.gb3_vip_expired_message), expired.statusMessage)
        assertEquals(secondReward.totalAdsWatched, expired.totalAdsWatched)
        assertEquals(secondReward.adsWatchedToday, expired.adsWatchedToday)
        assertEquals(expired.totalAdsWatched, manager5.grantDebugRewardTwoHours("sdk-event-a").totalAdsWatched)
    }

    @Test
    fun lateRestoreCannotOverwriteAnAlreadyCreditedDebugReward() = runTest {
        val credentials = RewardCredentials(context)
        val integrityBridge = PlayIntegritySdkBridge(context)
        val signatureVerifier = SignatureVerifier(context)
        val integrityVerifier = PlayIntegrityVerifier(
            context,
            signatureVerifier,
            integrityBridge,
            dispatcherProvider,
        )
        val integrityAdapter = PlayIntegrityAdapter(integrityBridge, integrityVerifier)
        val backend = RewardBackend(
            context,
            credentials,
            integrityAdapter,
            dispatcherProvider,
            RewardReceiptCache(context, AesReceiptVault()),
            RewardHttpClient(),
        )
        val manager = VipManager(context, backend, vipPolicy, gameSessionGate, dispatcherProvider, scope)
        // The generation observed by an asynchronous restore before it suspends.
        val generationBeforeRestore = manager.localMutationGeneration
        val granted = manager.grantDebugRewardTwoHours("race-event")

        val stale = RewardSnapshot(
            issuedAtMs = 1_000L,
            expiresAtMs = 2_000L,
            totalAds = 0,
            adsToday = 0,
            day = 0L,
            lastGrantMs = 0L,
            pendingIntentId = null,
            pendingUntilMs = 0L,
            intentState = "granted",
            appVerified = true,
            deviceOk = true,
            anchorElapsedMs = 0L,
        )
        manager.restoreSnapshotIfUnchanged(stale, generationBeforeRestore)

        assertEquals(granted.expiresAtMillis, manager.snapshot?.expiresAtMs)
        assertEquals(granted.totalAdsWatched, manager.refreshFromMemoryClock().totalAdsWatched)
    }
}
