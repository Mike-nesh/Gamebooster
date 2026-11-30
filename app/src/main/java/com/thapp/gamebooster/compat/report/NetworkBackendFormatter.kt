package com.thapp.gamebooster.compat.report

import android.content.Context
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.compat.model.NetworkBackendStatus
import com.thapp.gamebooster.compat.model.ProbeState

class NetworkBackendFormatter(private val context: Context) {
    private fun boolean(value: Boolean?): String = context.getString(when (value) {
        true -> R.string.probe_yes
        false -> R.string.probe_no
        null -> R.string.topology_unknown
    })
    private fun state(value: ProbeState): String = context.getString(when (value) {
        ProbeState.OBSERVED -> R.string.probe_observed
        ProbeState.UNAVAILABLE -> R.string.probe_unavailable
        ProbeState.UNVERIFIED -> R.string.topology_unknown
    })
    private fun value(value: Any?): String = value?.toString() ?: context.getString(R.string.topology_unknown)

    fun authorization(auth: AuthorizationState): String = context.getString(R.string.probe_authorization,
        value(auth.shellUid), boolean(auth.rootProbePerformed), value(auth.rootUid), value(auth
            .suBinaryPath)) + "\n" +
        context.getString(R.string.platform_root, value(auth.rootImplementation), value(auth.rootVersionEvidence))

    fun network(network: NetworkBackendStatus): String = buildString {
        appendLine(context.getString(R.string.probe_network_scope))
        appendLine(context.getString(R.string.probe_vpn, boolean(network.vpnVisible), value(network.vpnOwnerUid)))
        val always = if (network.alwaysOnVpnKnown) network.alwaysOnVpnPackage ?: context.getString(R.string.probe_none)
            else value(null)
        appendLine(context.getString(R.string.probe_lockdown, always, boolean(network.lockdown)))
        appendLine(context.getString(R.string.probe_dns, boolean(network.privateDnsActive), value(network
            .privateDnsHostname)))
        appendLine(context.getString(R.string.probe_transport, boolean(network.wifi), boolean(network.cellular)))
        appendLine(context.getString(R.string.probe_packages, state(network.allPackagesReadable), value(network
            .packageCount), value(network.systemPackageCount)))
        network.commands.forEach { (name, capability) ->
            appendLine(context.getString(R.string.topology_node, name, state(capability.state)))
            capability.advertisedFirewallOptions.forEach { appendLine(it) }
        }
    }.trim()
}
