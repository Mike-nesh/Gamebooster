package com.thapp.gamebooster.infrastructure.system_apis

/** Public metrics for a block-only local TUN, never fabricated FPS/RTT. */
data class VpnFirewallStatus(
    val running: Boolean = false,
    val blockedCount: Int = 0,
    val error: String? = null,
    val refusedConnections: Long = 0L,
    val droppedPackets: Long = 0L,
    val inspectedBytes: Long = 0L,
    val ipv4Packets: Long = 0L,
    val ipv6Packets: Long = 0L,
    val vipGraceActive: Boolean = false,
    /** True only for a short-lived BLOCK test in a debug APK. No VIP granted. */
    val debugTestActive: Boolean = false,
    val hybridExperimentActive: Boolean = false,
    val activeTcpConnections: Int = 0,
    val activeUdpFlows: Int = 0,
    val dnsCacheHits: Long = 0L,
    val dnsBlockedDomains: Long = 0L,
    val shapedUploadBytes: Long = 0L,
    val shapedDownloadBytes: Long = 0L,
    val limitedUidCount: Int = 0,
    val forwardingSupported: Boolean = false,
    val bandwidthThrottlingSupported: Boolean = false,
)
