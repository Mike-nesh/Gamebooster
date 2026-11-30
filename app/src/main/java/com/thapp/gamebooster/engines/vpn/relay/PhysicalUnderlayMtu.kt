package com.thapp.gamebooster.engines.vpn.relay

import android.net.LinkProperties
import android.os.Build
import com.thapp.gamebooster.core.net.PathMtuPolicy
import java.net.NetworkInterface

/**
 * Resolves the MTU from Android's exact OS-provided link, never a guessed
 * fixed MTU. Xiaomi/Android 16 may report LinkProperties.mtu == 0 for
 * validated Wi-Fi; NetworkInterface can still expose the real interface MTU.
 *
 * Network identity, NOT_VPN and validation must already have been checked
 * by UnderlayConnectivityMonitor before this reader is used.
 */
internal object PhysicalUnderlayMtu {
    fun read(properties: LinkProperties): Int? {
        val platform = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
            properties.mtu else 0
        if (platform != 0) {
            // A positive-but-incompatible platform value is authoritative:
            // do not bypass it by falling back to an unrelated interface.
            return platform.takeIf {
                it in PathMtuPolicy.IPV6_MIN_MTU..
                    PathMtuPolicy.MAX_REASONABLE_UNDERLAY_MTU
            }
        }

        val name = properties.interfaceName?.takeIf {
            it.isNotBlank() && it.length <= 64 &&
                it.all { ch ->
                    ch.isLetterOrDigit() || ch == '_' ||
                        ch == '-' || ch == '.' || ch == ':'
                }
        } ?: return null

        return runCatching {
            NetworkInterface.getByName(name)?.mtu
        }.getOrNull()?.takeIf {
            it in PathMtuPolicy.IPV6_MIN_MTU..
                PathMtuPolicy.MAX_REASONABLE_UNDERLAY_MTU
        }
    }
}
