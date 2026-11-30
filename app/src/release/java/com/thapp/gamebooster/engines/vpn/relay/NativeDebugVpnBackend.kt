package com.thapp.gamebooster.engines.vpn.relay

import android.net.Network
import android.net.VpnService
import android.os.ParcelFileDescriptor
import com.thapp.gamebooster.core.net.DnsDomainRules
import com.thapp.gamebooster.core.net.UnderlayMtuEpoch
import com.thapp.gamebooster.engines.vpn.policy.VpnForwardingPolicyVerifier
import java.io.IOException

/**
 * Release is intentionally unable to start an unvalidated native VPN.
 * Native JNI and the private diagnostic credentials are DEBUG-only.
 */
internal object NativeDebugVpnBackend {
    @Suppress("UNUSED_PARAMETER")
    fun start(
        service: VpnService,
        tunnel: ParcelFileDescriptor,
        mtu: Int,
        ipv4Source: ByteArray,
        ipv6Source: ByteArray,
        captured: Set<String>,
        scope: VpnForwardingPolicyVerifier.Scope,
        verifier: VpnForwardingPolicyVerifier,
        physicalNetwork: Network,
        epoch: UnderlayMtuEpoch,
        expectedGeneration: Long,
        rules: DnsDomainRules,
        ready: () -> Boolean,
        onFatal: (IOException) -> Unit,
        mixed: Boolean = false,
    ): NativeDebugVpnSession? = null
}
