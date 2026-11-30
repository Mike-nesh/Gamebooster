package com.thapp.gamebooster.session.extras

import android.app.NotificationManager
import android.content.Context
import android.net.VpnService
import com.thapp.gamebooster.R
import com.thapp.gamebooster.ads.vip.VipManager
import com.thapp.gamebooster.engines.dnd.DndEngine
import com.thapp.gamebooster.engines.dnd.DndMode
import com.thapp.gamebooster.engines.dnd.DndResult
import com.thapp.gamebooster.engines.vpn.NetBlockerVpnService
import com.thapp.gamebooster.engines.vpn.policy.AppNetPolicyRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import androidx.core.content.edit

/**
 * Optional per-game DND and temporary VPN, with durable ownership markers.
 * Every owned change must have a recoverable record BEFORE it is applied.
 */
@Singleton
@android.annotation.SuppressLint("ApplySharedPref", "UseKtx")
class GameSessionExtras @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dnd: DndEngine,
    private val vip: VipManager,
    private val networkPolicies: AppNetPolicyRepository,
) {
    private val prefs =
        context.getSharedPreferences("gb3_session_extras", Context.MODE_PRIVATE)

    var focusEnabled: Boolean
        get() = prefs.getBoolean("focus_enabled", false)
        set(value) { prefs.edit { putBoolean("focus_enabled", value) } }

    var autoShieldEnabled: Boolean
        get() = prefs.getBoolean("auto_shield_enabled", false)
        set(value) { prefs.edit { putBoolean("auto_shield_enabled", value) } }

    /** Pending ownership is part of overall session recovery, not cosmetic UI. */
    fun pending(): Boolean =
        prefs.getBoolean("owns_dnd", false) ||
            prefs.getBoolean("owns_vpn", false)

    /** Only the explicitly user-initiated Optimize & Play path calls this. */
    suspend fun prepareForGame(gamePackage: String): List<String> {
        val notes = mutableListOf<String>()
        if (focusEnabled) {
            val desired = DndMode.PRIORITY_ONLY.interruptionFilter
            val snapshot = dnd.readState()
            when {
                prefs.getBoolean("owns_dnd", false) ->
                    notes += context.getString(R.string.gb3_focus_not_allowed)
                !snapshot.isKnown || !snapshot.hasPolicyAccess ->
                    notes += context.getString(R.string.gb3_focus_not_allowed)
                snapshot.interruptionFilter == desired -> Unit
                !prefs.edit()
                    .putInt("restore_dnd_filter", snapshot.interruptionFilter)
                    .putInt("set_dnd_filter", desired)
                    .putBoolean("owns_dnd", true)
                    .commit() ->
                    notes += context.getString(R.string.gb3_focus_not_allowed)
                else -> {
                    // The BEFORE state is now durably recorded. A changed
                    // observed filter is rejected instead of overwritten.
                    val result = try {
                        dnd.enableIfUnchanged(
                            DndMode.PRIORITY_ONLY,
                            snapshot.interruptionFilter,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        DndResult.Failed(error.message.orEmpty())
                    }
                    when (result) {
                        is DndResult.Applied ->
                            notes += context.getString(R.string.gb3_focus_applied)
                        is DndResult.Failed ->
                            notes += result.reason
                        is DndResult.PolicyAccessMissing,
                        is DndResult.VerificationFailed ->
                            notes += context.getString(R.string.gb3_focus_not_allowed)
                        is DndResult.AlreadyActive,
                        is DndResult.Restored -> Unit
                    }
                    if (result !is DndResult.Applied) {
                        val current = runCatching { dnd.readState() }.getOrNull()
                        // Clear only after observing that our requested
                        // filter was NOT applied. Unknown stays pending.
                        if (current?.isKnown == true &&
                            current.interruptionFilter != desired) {
                            prefs.edit().putBoolean("owns_dnd", false).commit()
                        }
                    }
                }
            }
        }

        if (autoShieldEnabled) {
            if (!vip.isVipEffectiveForCurrentSession) {
                notes += context.getString(R.string.gb3_shield_vip_required)
            } else if (VpnService.prepare(context) != null) {
                notes += context.getString(R.string.gb3_shield_unavailable)
            } else {
                // Durable DataStore is the authoritative source. The
                // legacy preference copy can lag after a process restart.
                // Never fall back to an unknown or stale blocked list.
                val blocked = try {
                    networkPolicies.blockedPackages() -
                        context.packageName - gamePackage
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    notes += context.getString(R.string.gb3_shield_unavailable)
                    emptySet()
                }
                if (blocked.isEmpty() ||
                    prefs.getBoolean("owns_vpn", false) ||
                    NetBlockerVpnService.status.value.running) {
                    notes += context.getString(R.string.gb3_shield_unavailable)
                } else if (!prefs.edit()
                        .putBoolean("owns_vpn", true).commit()) {
                    notes += context.getString(R.string.gb3_shield_unavailable)
                } else {
                    // Persist our ownership before requesting VPN startup.
                    try {
                        NetBlockerVpnService.startTemporary(context, blocked)
                        notes += context.getString(R.string.gb3_shield_requested)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        notes += error.message ?:
                            context.getString(R.string.gb3_shield_unavailable)
                        if (!NetBlockerVpnService.isTemporary(context) &&
                            !NetBlockerVpnService.status.value.running) {
                            prefs.edit().putBoolean("owns_vpn", false).commit()
                        }
                    }
                }
            }
        }
        return notes
    }

    /**
     * Idempotent best effort. Never overwrite DND changed by the user;
     * retain a marker if the original value cannot be verified.
     */
    suspend fun restore() {
        if (prefs.getBoolean("owns_dnd", false)) {
            try {
            val previous = prefs.getInt(
                "restore_dnd_filter",
                NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
            )
            val applied = prefs.getInt(
                "set_dnd_filter",
                NotificationManager.INTERRUPTION_FILTER_UNKNOWN,
            )
            val current = dnd.readState()
            if (current.isKnown && current.interruptionFilter == applied &&
                previous != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                when (dnd.restore(previous)) {
                    is DndResult.Restored,
                    is DndResult.AlreadyActive -> {
                        val verified = dnd.readState()
                        if (verified.isKnown &&
                            verified.interruptionFilter == previous) {
                            prefs.edit().putBoolean("owns_dnd", false).commit()
                        }
                    }
                    else -> Unit // Keep the journal when verification fails.
                }
            } else if (current.isKnown && current.interruptionFilter != applied) {
                // User/another app changed the filter. Preserve their setting.
                prefs.edit().putBoolean("owns_dnd", false).commit()
            }
            // If current state is unknown, do NOT silently discard recovery.
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Continue independent VPN cleanup, but keep the DND marker.
                android.util.Log.w(
                    "GameSessionExtras", "DND recovery remains pending", error)
            }
        }

        if (prefs.getBoolean("owns_vpn", false)) {
            try {
                if (NetBlockerVpnService.isTemporary(context)) {
                    if (NetBlockerVpnService.stopTemporaryAndAwait(context) &&
                        !NetBlockerVpnService.isTemporary(context)) {
                        prefs.edit().putBoolean("owns_vpn", false).commit()
                    }
                } else {
                    // A temporary VPN may have already stopped, or the user
                    // explicitly replaced it with a manual VPN. Never stop
                    // a manually owned connection.
                    prefs.edit().putBoolean("owns_vpn", false).commit()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w(
                    "GameSessionExtras",
                    "VPN cleanup incomplete; ownership record retained",
                    error,
                )
            }
        }
    }
}
