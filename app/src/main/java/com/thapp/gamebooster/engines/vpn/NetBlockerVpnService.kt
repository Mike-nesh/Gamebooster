package com.thapp.gamebooster.engines.vpn

import android.content.Context
import com.thapp.gamebooster.infrastructure.system_apis.LoopbackVpnFirewallService

class NetBlockerVpnService : LoopbackVpnFirewallService() {
    companion object {
        const val ACTION_START = LoopbackVpnFirewallService.ACTION_START
        const val ACTION_STOP = LoopbackVpnFirewallService.ACTION_STOP
        const val EXTRA_PACKAGES = LoopbackVpnFirewallService.EXTRA_PACKAGES

        val status get() = LoopbackVpnFirewallService.status

        fun loadBlocked(context: Context): Set<String> =
            LoopbackVpnFirewallService.loadBlocked(context)

        fun saveBlocked(context: Context, packages: Set<String>) =
            LoopbackVpnFirewallService.saveBlocked(context, packages)

        fun startOrUpdate(context: Context, blocked: Set<String>) =
            LoopbackVpnFirewallService.startOrUpdate(context, blocked)

        fun startHybridDebugExperiment(
            context: Context, packageName: String, native: Boolean = false,
            mixed: Boolean = false, disposableLab: Boolean = false,
        ) = LoopbackVpnFirewallService.startHybridDebugExperiment(
            context, packageName, native, mixed, disposableLab)

        fun startHybridWhenValidated(context: Context) =
            LoopbackVpnFirewallService.startHybridWhenValidated(context)

        fun startTemporary(context: Context, blocked: Set<String>) =
            LoopbackVpnFirewallService.startTemporary(context, blocked)

        /** Debug APK only: time-limited BLOCK for exactly one app. */
        fun startDebugTest(context: Context, packageName: String) =
            LoopbackVpnFirewallService.startDebugTest(context, packageName)

        fun isTemporary(context: Context): Boolean =
            LoopbackVpnFirewallService.isTemporary(context)

        fun stopIfTemporary(context: Context) =
            LoopbackVpnFirewallService.stopIfTemporary(context)

        suspend fun stopTemporaryAndAwait(context: Context): Boolean =
            LoopbackVpnFirewallService.stopAndAwait(context, temporaryOnly = true)

        suspend fun stopAndAwait(context: Context): Boolean =
            LoopbackVpnFirewallService.stopAndAwait(context)

        fun stop(context: Context) =
            LoopbackVpnFirewallService.stop(context)
    }
}
