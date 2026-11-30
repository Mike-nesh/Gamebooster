package com.thapp.gamebooster.core.operation

import com.thapp.gamebooster.ui.boost.catalog.ActionLevelFilter
import com.thapp.gamebooster.ui.boost.catalog.BoostActionCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OperationRegistryTest {
    private fun descriptor(number: Int) = OperationRegistry.get(requireNotNull(OperationId.fromLegacyNumber(number)))

    @Test fun canonicalCatalogHasFifteenOrderedSectionsAndUniqueIdentities() {
        val all = OperationRegistry.descriptors
        assertEquals(82, all.size)
        assertEquals(15, OperationRegistry.sections.size)
        assertEquals(OperationRegistry.sections, all.map { it.category }.distinct())
        assertEquals(all.size, all.map { it.id }.distinct().size)
        assertEquals(all.size, all.map { it.advertisedTitle }.distinct().size)
        assertEquals(OperationId.entries.size, OperationId.entries.map { it.legacyNumber }.distinct().size)
        OperationId.entries.forEach { assertEquals(it, OperationId.fromLegacyNumber(it.legacyNumber)) }
    }

    @Test fun alternativesAreValuesNotSeparateFeatures() {
        assertEquals(listOf("100", "85", "75"), descriptor(30).options.map { it.value })
        assertEquals(listOf("60", "90", "120"), descriptor(27).options.map { it.value })
        assertEquals(listOf("30", "45", "60", "90", "120"), descriptor(141).options.map { it.value })
        assertEquals(4, descriptor(34).options.size)
        val exposed = OperationRegistry.descriptors.map { it.id.legacyNumber }
        for (alias in listOf(3, 6, 28, 29, 31, 35, 36, 37, 44, 46, 77, 87)) {
            assertFalse("Historical variant $alias must not be a second card", alias in exposed)
            assertNotNull(descriptor(alias).blockReason)
        }
    }

    @Test fun unsafeAndPlaceboActionsAreBlockedAndExperimentalWritesAreManual() {
        for (n in listOf(52, 66, 67, 95, 103, 104, 108, 109, 116, 118, 124, 125, 126, 127, 129)) {
            assertNotNull("Action $n", descriptor(n).blockReason)
        }
        for (n in listOf(105,106,107,117,119,120,121,122)) assertNotNull(descriptor(n).blockReason)
        assertTrue(OperationRegistry.descriptors.filter { it.requiresVip && it.blockReason == null && it.id
            .legacyNumber != 75 }.all { it.requiresGame })
        assertFalse(descriptor(157).requiresVip)
    }

    @Test fun selectorsRejectUnknownOrInjectedValues() {
        assertFalse(descriptor(34).accepts("google; reboot"))
        assertFalse(descriptor(141).accepts("1000"))
        assertFalse(descriptor(27).accepts(null))
        assertTrue(descriptor(30).accepts("85"))
    }
}
