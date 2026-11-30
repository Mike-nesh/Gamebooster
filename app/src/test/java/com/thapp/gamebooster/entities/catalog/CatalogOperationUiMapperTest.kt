package com.thapp.gamebooster.entities.catalog

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogOperationUiMapperTest {
    @Test
    fun mapsEveryLegacyOperationWithoutDuplicateIds() {
        val actions = CatalogOperationUiMapper { it.name }.all()
        assertEquals(161, actions.size)
        assertEquals((1..161).toList(), actions.map { it.number })
        assertTrue(actions.all { it.title.isNotBlank() && it.mechanism.isNotBlank() })
    }
}
