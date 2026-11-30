package com.thapp.gamebooster.ads.vip

import com.thapp.gamebooster.R

import android.os.SystemClock
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.ads.backend.RewardBackend
import com.thapp.gamebooster.ads.backend.RewardSnapshot
import com.thapp.gamebooster.ads.backend.RewardTicket
import com.thapp.gamebooster.core.dispatchers.DispatcherProvider
import com.thapp.gamebooster.core.session.GameSessionGate
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class VipManager @Inject constructor(
    @param:dagger.hilt.android.qualifiers.ApplicationContext internal val context: android.content.Context,
    internal val backend: RewardBackend,
    internal val vipPolicy: VipPolicy,
    internal val gameSessionManager: GameSessionGate,
    internal val dispatcherProvider: DispatcherProvider,
    internal val scope: CoroutineScope,
) {
    internal val mutex = Mutex()
    @Volatile internal var snapshot: RewardSnapshot? = null
    @Volatile internal var lastMessage: String? = null
    /**
     * Incremented by mutations that do not hold [mutex] (the DEBUG reward path).
     * A late asynchronous restore compares this value and refuses to overwrite a
     * newer in-memory grant with the snapshot it read before suspension.
     */
    @Volatile internal var localMutationGeneration = 0L
    internal val mutableVipState = MutableStateFlow(VipState.Initial)
    val vipState: StateFlow<VipState> = mutableVipState.asStateFlow()
    val isVipEffectiveForCurrentSession: Boolean get() = refreshFromMemoryClock().isUnlocked
    val isBackendConfigured: Boolean get() = backend.isConfigured

    init {
        scope.launch(dispatcherProvider.io) {
            mutex.withLock {
                if (snapshot == null) {
                    val generationBeforeRestore = localMutationGeneration
                    // Production only trusts a cryptographically verified receipt. The unsigned
                    // local snapshot is strictly for the offline AdMob test flow.
                    val restored = backend.restoreCached() ?: if (BuildConfig.DEBUG && !backend.isConfigured) {
                        restoreLocalSnapshot()
                    } else null
                    restoreSnapshotIfUnchanged(restored, generationBeforeRestore)
                }
            }
        }
    }

    /**
     * Applies a restored snapshot only when no newer mutation happened while the
     * restore was suspended. Prevents a slow disk/network restore from rolling
     * back a DEBUG reward that was already credited in memory.
     */
    internal fun restoreSnapshotIfUnchanged(restored: RewardSnapshot?, generationBeforeRestore: Long) {
        if (restored == null || snapshot != null || generationBeforeRestore != localMutationGeneration) return
        accept(restored)
    }

    fun refreshFromMemoryClock(): VipState {
        val record = snapshot
        if (record == null) {
            return VipState.Initial.copy(
                statusMessage = lastMessage ?: context.getString(R.string
                    .rewards_message_connect_to_the_internet_to_check_your_vip_balance_46),
            ).also { mutableVipState.value = it }
        }
        val elapsed = SystemClock.elapsedRealtime() - record.anchorElapsedMs
        val now = if (elapsed >= 0L && elapsed < 365L * 24L * 3600L * 1000L) {
            record.issuedAtMs + elapsed
        } else {
            System.currentTimeMillis()
        }
        val remaining = (record.expiresAtMs - now).coerceAtLeast(0L)
        val today = if (now / VipPolicy.MILLIS_PER_DAY == record.day) record.adsToday else 0
        val cooldown = ((record.lastGrantMs + VipPolicy.MIN_COOLDOWN_BETWEEN_ADS_MILLIS - now + 999L)
            .coerceAtLeast(0L) / 1000L).toInt()
        val status = when {
            remaining > 0 -> VipStatus.ACTIVE
            record.expiresAtMs > 0 -> VipStatus.EXPIRED
            else -> VipStatus.INACTIVE
        }
        val message = when {
            record.pendingIntentId != null && now <= record.pendingUntilMs ->
                context.getString(R.string.rewards_message_reward_awaiting_confirmation_tap_refresh_you_do_not_nee_47)
            remaining > 0 && BuildConfig.DEBUG && !backend.isConfigured ->
                context.getString(R.string.gb3_vip_debug_reward)
            remaining > 0 -> context.getString(R.string.gb3_vip_active_message)
            record.expiresAtMs > 0 -> context.getString(R.string.gb3_vip_expired_message)
            else -> context.getString(R.string.gb3_vip_inactive_message)
        }
        return VipState(
            status = status,
            expiresAtMillis = record.expiresAtMs,
            remainingMillis = remaining,
            totalAdsWatched = record.totalAds,
            adsWatchedToday = today,
            maxAdsPerDay = VipPolicy.MAX_ADS_PER_DAY,
            cooldownRemainingSeconds = cooldown,
            isClockTrusted = elapsed >= 0L && backend.isConfigured,
            statusMessage = if (remaining == 0L) message else lastMessage ?: message,
        ).also { mutableVipState.value = it }
    }

    /** Solo disponible en compilaciones DEBUG sin backend para probar flujos VIP localmente. */
    @Synchronized
    fun grantDebugRewardTwoHours(rewardEventId: String): VipState {
        check(BuildConfig.DEBUG && !backend.isConfigured) { context.getString(R.string
            .rewards_message_vip_simulation_is_available_only_in_debug_builds_50) }
        require(rewardEventId.isNotBlank() && rewardEventId.length <= 128)
        val prefs = context.getSharedPreferences(LOCAL_VIP_PREFS_NAME, android.content.Context.MODE_PRIVATE)
        // The SDK may deliver an event again after a UI restart: never credit it twice.
        if (rewardEventId in prefs.getStringSet(DEBUG_APPLIED_EVENT_IDS, emptySet()).orEmpty() ||
            prefs.getString(DEBUG_LAST_EVENT_ID, null) == rewardEventId) return refreshFromMemoryClock()
        val nowElapsed = SystemClock.elapsedRealtime()
        val current = snapshot
        val nowWall = current?.let {
            it.issuedAtMs + (nowElapsed - it.anchorElapsedMs).coerceAtLeast(0L)
        } ?: System.currentTimeMillis()
        val grant = vipPolicy.evaluateGrant(
            currentExpiresAtMillis = current?.expiresAtMs ?: 0L,
            trustedNowMillis = nowWall,
            isClockTrusted = true, // DEBUG-only simulated clock; never production authority
            isGameSessionActive = !gameSessionManager.isSessionIdle(),
            lastAdGrantedAtMillis = current?.lastGrantMs ?: 0L,
            adsWatchedInWindow = current?.adsToday ?: 0,
            windowDayIndex = current?.day ?: nowWall / VipPolicy.MILLIS_PER_DAY,
        )
        check(grant is VipGrantEvaluation.Allowed) { "La recompensa de prueba ya no cumple las reglas VIP." }
        val newRemaining = grant.newExpiresAtMillis - nowWall
        val dayIndex = nowWall / VipPolicy.MILLIS_PER_DAY
        val previousToday = if (current != null && current.day == dayIndex) current.adsToday else 0
        val debugSnapshot = RewardSnapshot(
            issuedAtMs = nowWall,
            expiresAtMs = nowWall + newRemaining,
            totalAds = (current?.totalAds ?: 0) + 1,
            adsToday = (previousToday + 1).coerceAtMost(VipPolicy.MAX_ADS_PER_DAY),
            day = dayIndex,
            lastGrantMs = nowWall,
            pendingIntentId = null,
            pendingUntilMs = 0L,
            intentState = "granted",
            appVerified = true,
            deviceOk = true,
            anchorElapsedMs = nowElapsed,
        )
        check(saveLocalSnapshot(debugSnapshot, rewardEventId)) { "No se pudo guardar la recompensa de prueba." }
        // Invalidate any restore that was suspended before this new grant. A
        // duplicate callback must not invalidate a restore, because it does not
        // change the in-memory balance.
        localMutationGeneration += 1L
        snapshot = debugSnapshot
        lastMessage = context.getString(R.string.gb3_vip_debug_reward)
        return refreshFromMemoryClock()
    }

    suspend fun synchronize(intentId: String? = null): RewardSnapshot = withContext(dispatcherProvider.io) {
        mutex.withLock { backend.status(intentId).also { accept(it) } }
    }

    suspend fun prepareReward(): RewardTicket = withContext(dispatcherProvider.io) {
        mutex.withLock { backend.prepare().also { accept(it.snapshot) } }
    }

    suspend fun markPresenting(ticket: RewardTicket) = withContext(dispatcherProvider.io) {
        mutex.withLock { accept(backend.markPresenting(ticket)) }
    }

    suspend fun closePresentation(ticket: RewardTicket) = withContext(dispatcherProvider.io) {
        mutex.withLock { accept(backend.closePresentation(ticket)) }
    }

    suspend fun awaitReward(ticket: RewardTicket): Boolean = awaitConfirmation(ticket)

    suspend fun refreshOnVipScreenOpened(): VipState {
        try {
            if (backend.isConfigured) synchronize()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            lastMessage = error.message ?: context.getString(R.string
                .rewards_message_could_not_check_the_vip_balance_52)
        }
        return refreshFromMemoryClock()
    }

    suspend fun preflightCheckBeforeAd(): VipGrantEvaluation {
        if (!gameSessionManager.isSessionIdle()) {
            return VipGrantEvaluation.DeniedGameSessionActive(context.getString(R.string
                .rewards_message_ads_are_disabled_during_a_game_54))
        }
        if (BuildConfig.DEBUG && !backend.isConfigured) {
            val record = snapshot
            val elapsed = record?.let { SystemClock.elapsedRealtime() - it.anchorElapsedMs }
            val now = if (elapsed != null && elapsed >= 0L) {
                record.issuedAtMs + elapsed
            } else System.currentTimeMillis()
            return vipPolicy.evaluateGrant(
                currentExpiresAtMillis = record?.expiresAtMs ?: 0L,
                trustedNowMillis = now,
                isClockTrusted = true, // DEBUG local reward flow only
                isGameSessionActive = false,
                lastAdGrantedAtMillis = record?.lastGrantMs ?: 0L,
                adsWatchedInWindow = record?.adsToday ?: 0,
                windowDayIndex = record?.day ?: now / VipPolicy.MILLIS_PER_DAY,
            )
        }
        val record = try {
            synchronize()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return VipGrantEvaluation.DeniedUntrustedClock(error.message ?: context.getString(R.string
                .rewards_message_could_not_reach_the_rewards_service_55))
        }
        if (record.pendingIntentId != null && record.issuedAtMs <= record.pendingUntilMs) {
            return VipGrantEvaluation.DeniedPendingReward(context.getString(R.string
                .rewards_message_a_reward_is_pending_tap_refresh_to_retrieve_it_56))
        }
        return vipPolicy.evaluateGrant(
            currentExpiresAtMillis = record.expiresAtMs,
            trustedNowMillis = record.issuedAtMs,
            isClockTrusted = true,
            isGameSessionActive = false,
            lastAdGrantedAtMillis = record.lastGrantMs,
            adsWatchedInWindow = record.adsToday,
            windowDayIndex = record.day,
        )
    }

    internal fun accept(value: RewardSnapshot) {
        snapshot = value
        lastMessage = null
        if (BuildConfig.DEBUG && !backend.isConfigured) saveLocalSnapshot(value)
        refreshFromMemoryClock()
    }

    @android.annotation.SuppressLint("UseKtx")
    private fun saveLocalSnapshot(record: RewardSnapshot, rewardEventId: String? = null): Boolean =
        runCatching {
            val prefs = context.getSharedPreferences(LOCAL_VIP_PREFS_NAME, android.content.Context.MODE_PRIVATE)
            val editor = prefs.edit()
                .putLong("issuedAtMs", record.issuedAtMs)
                .putLong("expiresAtMs", record.expiresAtMs)
                .putInt("totalAds", record.totalAds)
                .putInt("adsToday", record.adsToday)
                .putLong("day", record.day)
                .putLong("lastGrantMs", record.lastGrantMs)
            if (rewardEventId != null) {
                // Preserve all credited debug callbacks, not just the most recent one.
                // SharedPreferences commits the pass and the event ledger in one transaction.
                val applied = prefs.getStringSet(DEBUG_APPLIED_EVENT_IDS, emptySet()).orEmpty().toMutableSet()
                prefs.getString(DEBUG_LAST_EVENT_ID, null)?.let(applied::add)
                applied.add(rewardEventId)
                editor.putStringSet(DEBUG_APPLIED_EVENT_IDS, applied)
                    .putString(DEBUG_LAST_EVENT_ID, rewardEventId)
            }
            editor.commit()
        }.getOrDefault(false)

    private fun restoreLocalSnapshot(): RewardSnapshot? {
        return runCatching {
            val prefs = context.getSharedPreferences(LOCAL_VIP_PREFS_NAME, android.content.Context.MODE_PRIVATE)
            val expiresAt = prefs.getLong("expiresAtMs", 0L)
            val now = System.currentTimeMillis()
            // Keep expired balances too: expiry must not erase daily quota or the last grant.
            if (expiresAt <= 0L) return null
            // Restart creates a new monotonic anchor at the CURRENT wall-clock time.
            // Reusing the original grant timestamp would incorrectly extend VIP on every restart.
            val issuedAt = now
            val totalAds = prefs.getInt("totalAds", 0)
            val adsToday = prefs.getInt("adsToday", 0)
            val day = prefs.getLong("day", now / VipPolicy.MILLIS_PER_DAY)
            val lastGrant = prefs.getLong("lastGrantMs", now)
            RewardSnapshot(
                issuedAtMs = issuedAt,
                expiresAtMs = expiresAt,
                totalAds = totalAds,
                adsToday = adsToday,
                day = day,
                lastGrantMs = lastGrant,
                pendingIntentId = null,
                pendingUntilMs = 0L,
                intentState = "granted",
                appVerified = true,
                deviceOk = true,
                anchorElapsedMs = SystemClock.elapsedRealtime(),
            )
        }.getOrNull()
    }

    companion object {
        private const val LOCAL_VIP_PREFS_NAME = "gb_local_vip_v1"
        private const val DEBUG_LAST_EVENT_ID = "lastRewardEventId"
        private const val DEBUG_APPLIED_EVENT_IDS = "creditedRewardEventIds"
    }
}
