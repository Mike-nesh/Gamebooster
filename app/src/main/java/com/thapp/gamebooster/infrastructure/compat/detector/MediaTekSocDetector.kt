package com.thapp.gamebooster.infrastructure.compat.detector

import com.thapp.gamebooster.domain.models.compat.SocVendor
import com.thapp.gamebooster.domain.policies.compat.SocVendorPolicy

object MediaTekSocDetector {
    fun matches(socName: String?, gpuRenderer: String?): Boolean =
        SocVendorPolicy.identify(socName, gpuRenderer) == SocVendor.MEDIATEK
}
