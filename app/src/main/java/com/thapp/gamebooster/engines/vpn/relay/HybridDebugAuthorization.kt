package com.thapp.gamebooster.engines.vpn.relay

import android.os.SystemClock
import com.thapp.gamebooster.BuildConfig
import com.thapp.gamebooster.core.net.AppNetRule
import java.util.concurrent.atomic.AtomicReference

/**
 * Ephemeral, explicit authorization for the debug-only VPN transport lab.
 *
 * Does not grant, modify, store, or simulate VIP entitlements. It only allows
 * an opt-in, exactly-one-package, three-minute diagnostic on a debug APK.
 * The caller must have presented two risk confirmations before arming.
 * No disk persistence means process death revokes the authorization.
 */
internal object HybridDebugAuthorization {
    private data class Lease(
        val packageName: String,
        val expiresElapsedMillis: Long,
    )

    private val current = AtomicReference<Lease?>(null)
    private const val DURATION_MILLIS = 3L * 60_000L

    fun arm(packageName: String): Boolean {
        if (!BuildConfig.DEBUG || !AppNetRule.isValidPackage(packageName))
            return false
        val now = SystemClock.elapsedRealtime()
        current.set(Lease(packageName, now + DURATION_MILLIS))
        return isValidFor(packageName)
    }

    fun isValidFor(packageName: String): Boolean {
        if (!BuildConfig.DEBUG) return false
        val lease = current.get() ?: return false
        val remaining = lease.expiresElapsedMillis -
            SystemClock.elapsedRealtime()
        return lease.packageName == packageName &&
            remaining in 1L..DURATION_MILLIS
    }

    fun revoke() {
        current.set(null)
    }
}
