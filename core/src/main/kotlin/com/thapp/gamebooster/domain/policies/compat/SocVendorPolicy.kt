package com.thapp.gamebooster.domain.policies.compat

import com.thapp.gamebooster.domain.models.compat.SocVendor

object SocVendorPolicy {
    fun identify(socName: String?, gpuRenderer: String?): SocVendor {
        val soc = socName.orEmpty().lowercase()
        val gpu = gpuRenderer.orEmpty().lowercase()
        return when {
            "snapdragon" in soc || "qualcomm" in soc -> SocVendor.QUALCOMM
            "dimensity" in soc || "mediatek" in soc || "helio" in soc -> SocVendor.MEDIATEK
            "exynos" in soc -> SocVendor.EXYNOS
            "tensor" in soc -> SocVendor.TENSOR
            "adreno" in gpu && soc.isBlank() -> SocVendor.QUALCOMM
            else -> SocVendor.UNKNOWN
        }
    }
}
