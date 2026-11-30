package com.thapp.gamebooster.domain.policies.topology

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TopologyParserTest {
    @Test
    fun parsesCpuSetsAndFrequencyListWithoutInventingValues() {
        assertEquals(listOf(0, 1, 2, 3, 7), TopologyParser.cpus("0-3, 2 7"))
        assertEquals(listOf(1000L, 2000L), TopologyParser.frequencies("2000 1000 1000"))
        assertNull(TopologyParser.cpus("0-999999999"))
        assertNull(TopologyParser.cpus("5-2"))
        assertNull(TopologyParser.frequencies("1000 bad 2000"))
        assertNull(TopologyParser.frequency("99999999999999999999999"))
    }
}
