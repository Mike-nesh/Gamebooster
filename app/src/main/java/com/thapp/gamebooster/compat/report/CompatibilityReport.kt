package com.thapp.gamebooster.compat.report

import com.thapp.gamebooster.compat.detector.DisplayCapabilities
import com.thapp.gamebooster.compat.detector.KernelLockStatus
import com.thapp.gamebooster.compat.detector.KernelNodesStatus
import com.thapp.gamebooster.compat.model.AuthorizationState
import com.thapp.gamebooster.compat.model.DeviceProfile
import com.thapp.gamebooster.compat.model.FeatureSupport
import com.thapp.gamebooster.compat.model.OemCompatibility

data class CompatibilityReport(
    val generatedAtMillis: Long,
    val deviceProfile: DeviceProfile,
    val authorizationState: AuthorizationState,
    val oemCompatibility: OemCompatibility,
    val displayCapabilities: DisplayCapabilities,
    val kernelNodesStatus: KernelNodesStatus,
    val kernelLockStatus: KernelLockStatus,
    val networkBackend: com.thapp.gamebooster.compat.model.NetworkBackendStatus? = null,
) {
    val supportedFeatureCount: Int
        get() = oemCompatibility.supportedFeatures.values.count { availability ->
            availability.support == FeatureSupport.SUPPORTED
        }

    val totalFeatureCount: Int
        get() = oemCompatibility.supportedFeatures.size
}
