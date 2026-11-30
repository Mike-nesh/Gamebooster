package com.thapp.gamebooster.core.net

/**
 * Distinguishes user consent/Android revocation from ordinary VIP expiry.
 * This pure decision never overrides an explicit STOP or onRevoke event.
 */
enum class VipTunnelDecision { KEEP_ACTIVE, GRACE_UNTIL_SESSION_END, STOP }

fun vipTunnelDecision(
    verifiedVipNow: Boolean,
    gameSessionActive: Boolean,
): VipTunnelDecision = when {
    verifiedVipNow -> VipTunnelDecision.KEEP_ACTIVE
    gameSessionActive -> VipTunnelDecision.GRACE_UNTIL_SESSION_END
    else -> VipTunnelDecision.STOP
}
