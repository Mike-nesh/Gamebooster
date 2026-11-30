package com.thapp.gamebooster.engines.vpn.relay

import com.thapp.gamebooster.core.net.DnsDomainRules
import java.io.Closeable

/**
 * Private transport contract shared by debug and release source sets.
 * Release returns no implementation; this cannot grant production readiness.
 * The debug implementation can own a single application or one exact mixed
 * BLOCK/ALLOW/THROTTLE allowlist after separate opt-in and UID verification.
 */
internal interface NativeDebugVpnSession : Closeable {
    fun isOperational(): Boolean
    fun snapshot(): NativeTunPacketBridge.Stats
    fun updateDnsRules(rules: DnsDomainRules)
}
