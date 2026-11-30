package com.thapp.gamebooster.compat

import com.thapp.gamebooster.compat.detector.HardwareTopologyDetector
import com.thapp.gamebooster.compat.detector.TopologyParser
import com.thapp.gamebooster.compat.detector.TopologySource
import com.thapp.gamebooster.compat.model.NodePresence
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Properties

class HardwareTopologyTest {
    private class Fixture(name: String) : TopologySource {
        private val data = Properties().apply {
            requireNotNull(HardwareTopologyTest::class.java.classLoader?.getResourceAsStream(
                "topology/$name.properties"))
                .use(::load)
        }
        override fun read(path: String): String? = data.getProperty(path)
        override fun children(path: String): List<String>? = data.getProperty("$path/@children")
            ?.split(',')?.filter { it.isNotEmpty() }
        override fun presence(path: String): NodePresence = data.getProperty("$path/@presence")
            ?.let(NodePresence::valueOf) ?: NodePresence.UNKNOWN
    }

    private fun detect(name: String) = HardwareTopologyDetector(Fixture(name)).detect(123L)

    @Test fun qualcommHasThreeIndependentPoliciesAndAdrenoDomain() {
        val result = detect("qualcomm")
        val cpuPolicies = requireNotNull(result.cpuPolicies)
        val gpuDomains = requireNotNull(result.gpuDomains)
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7), result.presentCpus)
        assertEquals(listOf(listOf(0, 1, 2, 3), listOf(4, 5, 6), listOf(7)), cpuPolicies.map { it.relatedCpus })
        assertEquals(2_800_000L, cpuPolicies.last().maximumKhz)
        assertEquals(800_000_000L, gpuDomains.single().maximumHz)
        assertEquals(NodePresence.PRESENT, result.nodePresence[HardwareTopologyDetector.KGSL])
        assertEquals(123L, result.collectedAtMillis)
    }

    @Test fun mediatekSinglePolicyRetainsOfflineCores() {
        val result = detect("mediatek")
        val cpuPolicies = requireNotNull(result.cpuPolicies)
        assertEquals(8, cpuPolicies.single().relatedCpus!!.size)
        assertEquals(listOf(0, 1, 2, 3), result.onlineCpus)
        assertEquals("schedutil", cpuPolicies.single().governor)
        assertEquals(listOf(500_000L, 1_000_000L, 2_000_000L), cpuPolicies.single().availableKhz)
    }

    @Test fun exynosGpuDiscoveryExcludesMemoryController() {
        val result = detect("exynos")
        val cpuPolicies = requireNotNull(result.cpuPolicies)
        val gpuDomains = requireNotNull(result.gpuDomains)
        assertEquals(2, cpuPolicies.size)
        assertTrue(gpuDomains.single().path.endsWith("13000000.mali"))
        assertNull(gpuDomains.single().availableHz)
        assertEquals(NodePresence.ABSENT, result.nodePresence[HardwareTopologyDetector.KGSL])
    }

    @Test fun tensorMissingReadsDoNotInventGpuLimitsOrCpuMembership() {
        val result = detect("tensor")
        val cpuPolicies = requireNotNull(result.cpuPolicies)
        val gpuDomains = requireNotNull(result.gpuDomains)
        assertEquals(3, cpuPolicies.size)
        assertNull(cpuPolicies.last().relatedCpus)
        assertNull(cpuPolicies.last().maximumKhz)
        assertNull(gpuDomains.single().maximumHz)
        assertEquals(NodePresence.UNKNOWN, result.nodePresence[HardwareTopologyDetector.KERNEL_GPU])
    }

    @Test fun deniedDirectoryIsUnknownWhileEmptyDirectoryStaysEmpty() {
        val source = object : TopologySource {
            override fun read(path: String): String? = null
            override fun children(path: String): List<String>? =
                if (path == HardwareTopologyDetector.DEVFREQ) emptyList() else null
            override fun presence(path: String) = NodePresence.UNKNOWN
        }
        val result = HardwareTopologyDetector(source).detect()
        assertNull(result.cpuPolicies)
        assertNull(result.presentCpus)
        assertEquals(emptyList<Any>(), result.gpuDomains)
        assertTrue(result.nodePresence.values.all { it == NodePresence.UNKNOWN })
    }

    @Test fun malformedAndHugeKernelValuesAreNotAcceptedAsMeasurements() {
        assertNull(TopologyParser.cpus("0-999999999"))
        assertNull(TopologyParser.cpus("5-2"))
        assertNull(TopologyParser.cpus("0-3 unknown"))
        assertEquals(listOf(0, 1, 2, 3, 7), TopologyParser.cpus("0-3, 2 7"))
        assertNull(TopologyParser.frequencies("1000 bad 2000"))
        assertNull(TopologyParser.frequencies("0 -1"))
        assertNull(TopologyParser.frequency("99999999999999999999999"))
        assertEquals(listOf(1000L, 2000L), TopologyParser.frequencies("2000 1000 1000"))
    }
}
