package com.thapp.gamebooster.core.operation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Non-mutating checks for the 161 historical catalog identifiers.
 * Metadata and authorization rules, not a claim of hardware activation.
 */
class OperationCatalogPreproductionTest {
    @Test fun all161OperationIdsRoundTripWithoutDuplicatesOrGaps() {
        val all = OperationId.entries
        assertEquals(161, all.size)
        assertEquals((1..161).toList(), all.map { it.legacyNumber }.sorted())
        for (operation in all) {
            assertEquals(operation, OperationId.fromLegacyNumber(operation.legacyNumber))
            assertNotNull(operation.requiredMode)
        }
        assertNull(OperationId.fromLegacyNumber(0))
        assertNull(OperationId.fromLegacyNumber(162))
    }

    @Test fun everyVisibleOptionHasUniqueIdKnownSectionAndSafeInputs() {
        val visible = OperationRegistry.descriptors
        assertTrue(visible.isNotEmpty())
        assertEquals(visible.size, visible.map { it.id }.distinct().size)
        for (descriptor in visible) {
            assertTrue("Missing section for " + descriptor.id,
                descriptor.category in OperationRegistry.sections)
            assertEquals(descriptor.id.requiredMode, descriptor.requiredMode)
            assertEquals(descriptor.requiredMode != OperationMode.NORMAL, descriptor.requiresVip)
            assertEquals(descriptor.options.size, descriptor.options.map { it.value }.distinct().size)
            if (descriptor.options.isNotEmpty() && descriptor.inputKind == null) {
                for (option in descriptor.options) {
                    assertTrue("Offered choice not accepted by " + descriptor.id,
                        descriptor.accepts(option.value))
                }
            }
            assertEquals(descriptor.blockReason, OperationQuarantine.reason(descriptor.id))
        }
    }

    @Test fun historicalIdsOutsideVisibleCatalogStayQuarantined() {
        val visibleIds = OperationRegistry.descriptors.map { it.id }.toSet()
        for (operation in OperationId.entries) {
            val descriptor = OperationRegistry.get(operation)
            assertEquals(operation, descriptor.id)
            if (operation !in visibleIds) {
                assertNotNull("Historical action must fail closed: " + operation,
                    descriptor.blockReason)
            }
        }
    }

    @Test fun automaticBatchNeverEnablesMutatingOrPrivilegedOptions() {
        val selected = OperationPolicy.filterBatch((1..161).toList() + listOf(21, 22, 25))
        assertEquals(listOf(21, 22, 25), selected)
        assertEquals(selected.size, selected.distinct().size)
        assertFalse(selected.any { id ->
            OperationId.fromLegacyNumber(id)?.requiredMode != OperationMode.NORMAL
        })
        assertTrue(OperationPolicy.filterBatch(emptyList()).isEmpty())
    }
}
