package com.thapp.gamebooster.session.snapshot

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreCommandSpecReadbackTest {
    @Test fun sizeRequiresActualOverride() {
        val plan = requireNotNull(RestoreCommandSpec.parse("wm size 900x1600"))
        assertTrue(plan.verifies("Physical size: 1080x1920\nOverride size: 900x1600"))
        assertFalse(plan.verifies("Physical size: 900x1600"))
        assertFalse(plan.verifies("Override size: 900x16000"))
    }
    @Test fun resetRequiresReadablePhysicalStateAndNoOverride() {
        val plan = requireNotNull(RestoreCommandSpec.parse("wm size reset"))
        assertTrue(plan.verifies("Physical size: 1080x1920"))
        assertFalse(plan.verifies(""))
        assertFalse(plan.verifies("Physical size: 1080x1920\nOverride size: 900x1600"))
    }
    @Test fun densityIsComparedExactly() {
        val plan = requireNotNull(RestoreCommandSpec.parse("wm density 360"))
        assertTrue(plan.verifies("Physical density: 420\nOverride density: 360"))
        assertFalse(plan.verifies("Override density: 3600"))
    }
    @Test fun privateDnsModeRequiresExactReadback() {
        val plan = requireNotNull(RestoreCommandSpec.parse("settings put global private_dns_mode hostname"))
        assertTrue(plan.verifies("hostname\n"))
        assertFalse(plan.verifies("null"))
        assertFalse(plan.verifies(""))
    }
    @Test fun hostnameDeletionRequiresExplicitNull() {
        val plan = requireNotNull(RestoreCommandSpec.parse("settings delete global private_dns_specifier"))
        assertTrue(plan.verifies("null\n"))
        assertFalse(plan.verifies(""))
    }
}
