package com.thapp.gamebooster.domain.policies.compat

import com.thapp.gamebooster.domain.models.compat.FeatureAvailability
import com.thapp.gamebooster.domain.models.compat.FeatureId

object FeatureMatrix {
    fun merge(
        base: Map<FeatureId, FeatureAvailability>,
        verified: Map<FeatureId, FeatureAvailability>,
    ): Map<FeatureId, FeatureAvailability> {
        require(base.all { (id, availability) -> id == availability.featureId })
        require(verified.all { (id, availability) -> id == availability.featureId })
        return base + verified
    }
}
