package com.thapp.gamebooster.domain.policies.oem

import org.junit.Assert.assertEquals
import org.junit.Test

class OemPolicySelectorTest {
    @Test
    fun recognizesExistingManufacturerRules() {
        assertEquals("poco", OemPolicySelector.select("Xiaomi", "POCO", "POCO F5").adapterId)
        assertEquals("xiaomi", OemPolicySelector.select("Xiaomi", "Redmi", "Note 13").adapterId)
        assertEquals("samsung", OemPolicySelector.select("Samsung", "Samsung", "SM-S918B").adapterId)
        assertEquals("motorola", OemPolicySelector.select("Motorola", "moto", "Edge").adapterId)
        assertEquals("pixel", OemPolicySelector.select("Google", "google", "Pixel 8").adapterId)
        assertEquals("generic", OemPolicySelector.select("Unknown", "other", "model").adapterId)
    }
}
