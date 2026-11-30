package com.thapp.gamebooster.compat.report

import android.content.Context
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.PlatformCapabilities

class PlatformCapabilityFormatter(private val context: Context) {
    private fun value(value: Any?) = value?.toString() ?: context.getString(R.string.topology_unknown)
    fun format(capabilities: PlatformCapabilities): String = buildString {
        appendLine(context.getString(R.string.platform_scope, capabilities.channel.name))
        appendLine(context.getString(R.string.platform_game, value(capabilities.ownGameMode)))
        appendLine(context.getString(R.string.platform_adpf, value(capabilities.preferredHintRateNanos)))
        appendLine(context.getString(R.string.platform_thermal, value(capabilities.thermalHeadroom), value(
            capabilities.thermalStatus)))
        appendLine(context.getString(R.string.platform_dns_freezer, value(capabilities.privateDnsMode), value(
            capabilities.freezerConfigured)))
        appendLine(context.getString(R.string.platform_candidates))
        capabilities.nodes.forEach { node ->
            appendLine(context.getString(R.string.platform_node, node.path, node.presence.name,
                value(node.value), value(node.writable)))
        }
    }.trim()
}
