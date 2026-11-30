package com.thapp.gamebooster.domain.policies.compat

import com.thapp.gamebooster.domain.models.compat.SocVendor
import org.junit.Assert.assertEquals
import org.junit.Test

class SocVendorPolicyTest {
    @Test
    fun recognizesChipFamiliesOnlyWithEvidence() {
        assertEquals(SocVendor.QUALCOMM, SocVendorPolicy.identify("Snapdragon 8 Gen 2", null))
        assertEquals(SocVendor.MEDIATEK, SocVendorPolicy.identify("Dimensity 9300", null))
        assertEquals(SocVendor.EXYNOS, SocVendorPolicy.identify("Exynos 2400", null))
        assertEquals(SocVendor.TENSOR, SocVendorPolicy.identify("Google Tensor G3", null))
        assertEquals(SocVendor.UNKNOWN, SocVendorPolicy.identify("Unknown", "Mali"))
    }
}
