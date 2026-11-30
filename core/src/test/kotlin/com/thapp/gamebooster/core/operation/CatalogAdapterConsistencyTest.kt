package com.thapp.gamebooster.core.operation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A source of truth for catalog adapter activation.
 * Hardware, privileged-channel and VIP checks are still performed downstream.
 */
class CatalogAdapterConsistencyTest {
    @Test fun replacementAdaptersAreNotRejectedByLegacyBlockReason() {
        val visible = OperationRegistry.descriptors.associateBy { it.id.legacyNumber }
        val overridden = CatalogExecutionPolicy.replacementAdapters
            .mapNotNull { visible[it] }
            .filter { it.blockReason != null }
        assertTrue("Expected legacy entries with real replacement adapters", overridden.isNotEmpty())
        overridden.forEach { descriptor ->
            assertNull("Registered adapter was still blocked: ${descriptor.id}",
                CatalogExecutionPolicy.blockReason(descriptor))
        }
    }

    @Test fun missingAdaptersStayQuarantined() {
        val remaining = OperationRegistry.descriptors.filter {
            it.blockReason != null &&
                it.id.legacyNumber !in CatalogExecutionPolicy.replacementAdapters
        }
        assertTrue("No missing adapters found", remaining.isNotEmpty())
        remaining.forEach { descriptor ->
            assertEquals("Unsupported operation became executable: ${descriptor.id}",
                descriptor.blockReason, CatalogExecutionPolicy.blockReason(descriptor))
        }
    }

    @Test fun archivedOperationsAreNeverImplicitlyEnabled() {
        val visible = OperationRegistry.descriptors.map { it.id }.toSet()
        OperationId.entries.filterNot { it in visible }.forEach { legacyId ->
            val descriptor = OperationRegistry.get(legacyId)
            assertTrue("Archived adapter was accidentally whitelisted: $legacyId",
                legacyId.legacyNumber !in CatalogExecutionPolicy.replacementAdapters)
            assertEquals(descriptor.blockReason, CatalogExecutionPolicy.blockReason(descriptor))
        }
    }
}
