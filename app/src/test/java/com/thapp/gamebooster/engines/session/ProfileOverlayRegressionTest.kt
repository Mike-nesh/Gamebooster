package com.thapp.gamebooster.engines.session

import com.thapp.gamebooster.core.command.TuningSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileOverlayRegressionTest {
    @Test fun originalWithNoExtraLimitReplacesBothPreviousOverrides() {
        assertEquals("mode=2,downscaleFactor=1.0,fps=0,useAngle=true:mode=3,fps=30",
            TuningSpec.mergeOverlay("mode=2,downscaleFactor=0.75,fps=60,useAngle=true:mode=3,fps=30",
                2, "1.0", null, clearFps = true))
    }

    @Test fun batteryProfileEditsBatterySectionWithoutChangingPerformanceSection() {
        assertEquals("mode=2,fps=120:mode=3,downscaleFactor=0.75,fps=60",
            TuningSpec.mergeOverlay("mode=2,fps=120", 3, "0.75", 60, clearFps = false))
    }

    @Test fun scaleOnlyActionPreservesExistingLimit() {
        assertEquals("mode=3,fps=60,downscaleFactor=0.85",
            TuningSpec.mergeOverlay("mode=3,fps=60", 3, "0.85", null))
    }

    @Test fun verifiedKgslNodeMayContainCommaButShellPunctuationRemainsRejected() {
        val key = "/sys/class/devfreq/5000000.qcom,kgsl-3d0/governor"
        assertTrue(TuningSpec.validKey(key))
        assertTrue(TuningSpec.allowsWrite(TuningSpec.write(key, "msm-adreno-tz"), true))
        assertFalse(TuningSpec.validKey("/sys/class/devfreq/5000000.qcom,kgsl-3d0;id/governor"))
    }
}
