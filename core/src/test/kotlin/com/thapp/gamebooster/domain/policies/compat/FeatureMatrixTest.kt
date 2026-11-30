package com.thapp.gamebooster.domain.policies.compat

import com.thapp.gamebooster.domain.models.compat.FeatureAvailability
import com.thapp.gamebooster.domain.models.compat.FeatureId
import com.thapp.gamebooster.domain.models.compat.FeatureSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FeatureMatrixTest {
    @Test
    fun replacesOnlyFeaturesWithMatchingIdentities() {
        val baseline = FeatureAvailability(
            FeatureId.CPU_GOVERNOR_CONTROL,
            FeatureSupport.UNVERIFIED,
            "Unknown",
            "Node inspection",
            true,
        )
        val verified = baseline.copy(support = FeatureSupport.REQUIRES_ROOT)
        val result = FeatureMatrix.merge(
            mapOf(FeatureId.CPU_GOVERNOR_CONTROL to baseline),
            mapOf(FeatureId.CPU_GOVERNOR_CONTROL to verified),
        )
        assertEquals(verified, result.getValue(FeatureId.CPU_GOVERNOR_CONTROL))
        assertThrows(IllegalArgumentException::class.java) {
            FeatureMatrix.merge(
                emptyMap(),
                mapOf(FeatureId.ADPF_OWN_APP to verified),
            )
        }
    }
}
