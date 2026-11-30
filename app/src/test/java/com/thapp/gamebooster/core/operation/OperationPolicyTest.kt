package com.thapp.gamebooster.core.operation

import org.junit.Assert.assertEquals
import org.junit.Test

class OperationPolicyTest {
    @Test fun filtersAndDeduplicates() {
        assertEquals(listOf(21, 22, 25), OperationPolicy.filterBatch(listOf(1, 16, 21, 22, 25, 21, 27, 95, 108, 111)))
    }
    @Test fun rejectsUnknownAndPrivilegedActions() {
        assertEquals(emptyList<Int>(), OperationPolicy.filterBatch(listOf(-1, 0, 27, 86, 111, 135, 999)))
    }
    @Test fun keepsRequestedOrder() {
        assertEquals(listOf(25, 21), OperationPolicy.filterBatch(listOf(25, 21, 25)))
    }
    @Test fun emptyIsEmpty() {
        assertEquals(emptyList<Int>(), OperationPolicy.filterBatch(emptyList()))
    }
}
