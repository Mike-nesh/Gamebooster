package com.thapp.gamebooster.domain.policies.compat

import com.thapp.gamebooster.domain.models.compat.FeatureAvailability
import com.thapp.gamebooster.domain.models.compat.FeatureId
import com.thapp.gamebooster.domain.models.compat.FeatureSupport
import com.thapp.gamebooster.domain.models.compat.PlatformCapabilities
import com.thapp.gamebooster.domain.models.compat.ProbeState

object PlatformFeatureMatrix {
    fun refine(
        base: Map<FeatureId, FeatureAvailability>,
        capabilities: PlatformCapabilities,
        explanation: (FeatureId) -> String,
        verification: (FeatureId) -> String,
    ): Map<FeatureId, FeatureAvailability> {
        val conditions = mapOf(
            FeatureId.GAME_MODE_OWN_APP_ONLY to (capabilities.gameModeService == ProbeState.OBSERVED),
            FeatureId.ADPF_OWN_APP to (capabilities.adpfService == ProbeState.OBSERVED),
            FeatureId.THERMAL_HEADROOM_MONITOR to (capabilities.thermalHeadroom?.isFinite() == true),
            FeatureId.FREEZER_DETECTION to false,
            FeatureId.BYPASS_OEM_DETECTION to false,
        )
        val observed = conditions.mapValues { (id, supported) ->
            FeatureAvailability(
                featureId = id,
                support = if (supported) FeatureSupport.SUPPORTED else FeatureSupport.UNVERIFIED,
                reason = explanation(id),
                verificationMethod = verification(id),
                canBeRechecked = true,
            )
        }
        return FeatureMatrix.merge(base, observed)
    }
}
