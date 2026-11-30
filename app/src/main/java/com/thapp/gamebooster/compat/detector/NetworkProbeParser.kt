package com.thapp.gamebooster.compat.detector

import com.thapp.gamebooster.compat.model.CommandCapability
import com.thapp.gamebooster.domain.policies.topology.NetworkProbeParser as DomainNetworkProbeParser

internal object NetworkProbeParser {
    fun help(success: Boolean, output: String): CommandCapability =
        DomainNetworkProbeParser.help(success, output)

    fun binary(success: Boolean, output: String, name: String): CommandCapability =
        DomainNetworkProbeParser.binary(success, output, name)

    fun packages(success: Boolean, output: String): Set<String>? =
        DomainNetworkProbeParser.packages(success, output)

    fun lockdown(success: Boolean, output: String): Boolean? =
        DomainNetworkProbeParser.lockdown(success, output)

    fun alwaysOn(success: Boolean, output: String): Pair<Boolean, String?> =
        DomainNetworkProbeParser.alwaysOn(success, output)
}
