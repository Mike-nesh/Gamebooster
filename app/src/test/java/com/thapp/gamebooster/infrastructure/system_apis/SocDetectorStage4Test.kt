package com.thapp.gamebooster.infrastructure.system_apis

import com.thapp.gamebooster.infrastructure.compat.detector.ExynosSocDetector
import com.thapp.gamebooster.infrastructure.compat.detector.MediaTekSocDetector
import com.thapp.gamebooster.infrastructure.compat.detector.QualcommSocDetector
import com.thapp.gamebooster.infrastructure.compat.detector.TensorSocDetector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SocDetectorStage4Test {
    @Test
    fun verifiedSocIdentitySelectsOneMatchingVendor() {
        assertTrue(QualcommSocDetector.matches("Snapdragon 8 Gen 3", null))
        assertTrue(MediaTekSocDetector.matches("Dimensity 9300", "Mali"))
        assertTrue(ExynosSocDetector.matches("Exynos 2400", null))
        assertTrue(TensorSocDetector.matches("Tensor G3", null))
        assertFalse(QualcommSocDetector.matches("unknown", "Mali"))
        assertFalse(MediaTekSocDetector.matches(null, null))
    }
}
