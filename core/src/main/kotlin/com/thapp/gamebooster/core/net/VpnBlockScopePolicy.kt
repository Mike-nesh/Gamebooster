package com.thapp.gamebooster.core.net

/**
 * A per-app VPN routes by Linux UID. Refuse a BLOCK scope unless the
 * requested package is the only known owner of an unprivileged UID.
 *
 * The Android caller must resolve ownership immediately before establishing
 * TUN. An unknown/incomplete result is not permission to capture a UID.
 */
object VpnBlockScopePolicy {
    fun isEligible(
        packageName: String,
        uid: Int,
        systemOrUpdatedSystem: Boolean,
        internetGranted: Boolean,
        packagesForUid: Set<String>?,
    ): Boolean =
        AppNetRule.isValidPackage(packageName) &&
            uid >= 10_000 &&
            !systemOrUpdatedSystem &&
            internetGranted &&
            packagesForUid == setOf(packageName)
}
