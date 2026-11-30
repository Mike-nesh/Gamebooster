package com.thapp.gamebooster.compat.engine

import android.content.Context
import com.thapp.gamebooster.R
import com.thapp.gamebooster.compat.model.FeatureAvailability
import com.thapp.gamebooster.compat.model.FeatureId
import com.thapp.gamebooster.compat.model.FeatureSupport
import com.thapp.gamebooster.compat.model.PlatformCapabilities
import com.thapp.gamebooster.compat.model.ProbeState

/** Observation of a public service never establishes permission to control another game. */
internal fun refinePlatformFeatures(
    context: Context,
    base: Map<FeatureId, FeatureAvailability>,
    capabilities: PlatformCapabilities,
): Map<FeatureId, FeatureAvailability> = base.toMutableMap().apply {
    fun record(id: FeatureId, observed: Boolean, reason: String) {
        put(id, FeatureAvailability(id, if (observed) FeatureSupport.SUPPORTED else FeatureSupport.UNVERIFIED,
            reason, context.getString(R.string.platform_scope, capabilities.channel.name), true))
    }
    record(FeatureId.GAME_MODE_OWN_APP_ONLY, capabilities.gameModeService == ProbeState.OBSERVED,
        context.getString(R.string.platform_game, capabilities.ownGameMode ?: context.getString(R.string
            .topology_unknown)))
    record(FeatureId.THERMAL_HEADROOM_MONITOR, capabilities.thermalHeadroom?.isFinite() == true,
        context.getString(R.string.platform_thermal, capabilities.thermalHeadroom ?: context.getString(R.string
            .topology_unknown),
            capabilities.thermalStatus ?: context.getString(R.string.topology_unknown)))
    record(FeatureId.ADPF_OWN_APP, capabilities.adpfService == ProbeState.OBSERVED,
        context.getString(R.string.platform_adpf, capabilities.preferredHintRateNanos ?: context.getString(R
            .string.topology_unknown)))
    // Detection of a freezer switch or charge-control file is insufficient to allow external app control.
    record(FeatureId.FREEZER_DETECTION, false, context.getString(R.string.platform_dns_freezer,
        capabilities.privateDnsMode ?: context.getString(R.string.topology_unknown),
        capabilities.freezerConfigured ?: context.getString(R.string.topology_unknown)))
    record(FeatureId.BYPASS_OEM_DETECTION, false, context.getString(R.string.platform_candidates))
}
