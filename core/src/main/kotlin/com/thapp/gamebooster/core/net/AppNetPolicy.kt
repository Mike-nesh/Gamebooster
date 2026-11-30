package com.thapp.gamebooster.core.net

/**
 * Portable contract for all Android OEMs and API 24+. Policy names describe
 * user intent, never claim that an optional transport is supported.
 */
enum class AppNetPolicy { BYPASS, ALLOW, THROTTLE, BLOCK }

enum class ThrottlePreset(val bytesPerSecond: Int?) {
    KB16(16 * 1024),
    KB64(64 * 1024),
    KB128(128 * 1024),
    KB256(256 * 1024),
    CUSTOM(null),
}

data class AppNetRule(
    val packageName: String,
    val policy: AppNetPolicy,
    val preset: ThrottlePreset = ThrottlePreset.KB64,
    val customBytesPerSecond: Int? = null,
) {
    init {
        require(isValidPackage(packageName)) { "Invalid Android package name" }
        require(customBytesPerSecond == null ||
            customBytesPerSecond in MIN_CUSTOM_RATE..MAX_CUSTOM_RATE)
        require(preset != ThrottlePreset.CUSTOM || customBytesPerSecond != null)
    }

    val limitBytesPerSecond: Int?
        get() = if (policy != AppNetPolicy.THROTTLE) null
            else preset.bytesPerSecond ?: customBytesPerSecond

    companion object {
        const val MIN_CUSTOM_RATE = 1024
        const val MAX_CUSTOM_RATE = 16 * 1024 * 1024
        private val PACKAGE = Regex("[A-Za-z_][A-Za-z0-9_]*(\\.[A-Za-z_][A-Za-z0-9_]*)+")
        fun isValidPackage(name: String): Boolean =
            name.length in 3..220 && PACKAGE.matches(name)
    }
}

/** Real capabilities in the block-only first stage. */
data class NetPolicyCapabilities(
    val perApplicationBlocking: Boolean = true,
    val ipv4Blocking: Boolean = true,
    val ipv6Blocking: Boolean = true,
    val perUidBandwidthLimit: Boolean = false,
    val tcpWindowClamping: Boolean = false,
    val tcpUdpForwarding: Boolean = false,
    val protectedDnsProxy: Boolean = false,
    val hardwareDscpGuaranteed: Boolean = false,
)

enum class VpnEnginePhase {
    STOPPED, STARTING, ACTIVE_BLOCK_ONLY, GRACE_UNTIL_SESSION_END, ERROR,
}

data class VpnStatsState(
    val phase: VpnEnginePhase = VpnEnginePhase.STOPPED,
    val blockedApplicationCount: Int = 0,
    val refusedConnections: Long = 0L,
    val droppedPackets: Long = 0L,
    val bytesInspected: Long = 0L,
    val ipv4Packets: Long = 0L,
    val ipv6Packets: Long = 0L,
    val lastError: String? = null,
    val capabilities: NetPolicyCapabilities = NetPolicyCapabilities(),
)

enum class EffectiveNetAction { DIRECT, SINKHOLE, UNSUPPORTED }

/**
 * THROTTLE is not silently passed off as a working limiter.
 * Only BLOCK enters the TUN until TCP/UDP relay support is complete.
 */
fun AppNetPolicy.effectiveWithoutProxy(): EffectiveNetAction = when (this) {
    AppNetPolicy.BLOCK -> EffectiveNetAction.SINKHOLE
    AppNetPolicy.BYPASS, AppNetPolicy.ALLOW -> EffectiveNetAction.DIRECT
    AppNetPolicy.THROTTLE -> EffectiveNetAction.UNSUPPORTED
}
